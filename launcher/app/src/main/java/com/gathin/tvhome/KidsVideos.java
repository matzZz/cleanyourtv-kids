package com.gathin.tvhome;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Environment;
import android.os.PowerManager;
import android.util.Log;

import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.ListExtractor;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.Page;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;
import org.schabi.newpipe.extractor.playlist.PlaylistInfo;
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper;
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamExtractor;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.AudioTrackType;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.extractor.stream.VideoStream;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * kids_playlist: the playlist's videos kept as MP4 files in Movies/&lt;playlist name&gt;/, so KidsPlayerActivity plays
 * them from the TV's own storage. sync() fetches what is new and removes what left the playlist; it runs every night
 * at NIGHTLY_HOUR, on tvhome://videos (Home Assistant), and when the screen goes off or HomeKeyService starts. NewPipeExtractor finds the streams; YouTube sends picture and sound
 * apart, so both are downloaded and joined into one file (MediaMuxer). Without ads, and nothing breaks mid-video.
 */
final class KidsVideos {
    private static final String TAG = "KidsVideos";
    private static final String PREFS = "kids_videos";
    /** The folder the playlist is saved in, and when the last complete sync ended. */
    private static final String FOLDER = "folder", SYNCED = "synced";
    /** A sync at most this often, unless the last one left videos missing. */
    private static final long SYNC_EVERY_MS = 6 * 60 * 60 * 1000L;
    private static final int MAX_HEIGHT = 1080;
    /** Below this a saved video counts as poor: each sync tries to swap it for a sharper one. */
    private static final int GOOD_HEIGHT = 720;
    private static final long MAX_BYTES = 3L * 1024 * 1024 * 1024;
    private static final int MAX_ITEMS = 200;
    /** One HTTP request per chunk: googlevideo refuses or throttles open-ended ones. */
    private static final long CHUNK = 8L * 1024 * 1024;
    private static final String WEB_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0";

    private static final Localization LOCALIZATION = new Localization("de", "DE");
    /** The nightly sync, about this hour (the alarm is inexact, so Android may bundle it with others). */
    private static final int NIGHTLY_HOUR = 3;
    private static final AtomicBoolean running = new AtomicBoolean();
    private static boolean newPipeReady;

    private KidsVideos() {
    }

    /** One downloaded video: its file and its title (the name without " [id].mp4"). */
    static final class Video {
        final File file;
        final String title;

        Video(File file, String title) {
            this.file = file;
            this.title = title;
        }
    }

    /**
     * Every MP4 in the playlist's folder, in random order: the downloaded ones and any put there by hand (those are
     * never deleted by a sync, which only removes its own " [id].mp4" files).
     */
    static List<Video> list(Context ctx) {
        List<Video> out = new ArrayList<>();
        String folder;
        try {
            folder = prefs(ctx).getString(FOLDER, null);
        } catch (IllegalStateException locked) {
            return out;
        }
        if (folder == null) return out;
        File[] files = new File(folder).listFiles((d, n) -> n.toLowerCase(java.util.Locale.ROOT).endsWith(".mp4")
                && !n.endsWith(".tmp.mp4") && !n.startsWith("."));
        if (files == null) return out;
        for (File f : files) out.add(video(f));
        Collections.shuffle(out);
        return out;
    }

    /** "Title [id].mp4" shows as Title, any other file by its name without ".mp4". */
    private static Video video(File f) {
        String n = f.getName();
        int end = n.lastIndexOf(" [");
        return new Video(f, end > 0 && idOf(n) != null ? n.substring(0, end) : n.substring(0, n.length() - 4));
    }

    /** Starts a sync in the background unless one runs or the last finished one is recent (force skips that). */
    static void sync(Context ctx, String configured, boolean force) {
        String playlist = KidsPlayerActivity.playlistUrl(configured);
        if (playlist == null) return;
        SharedPreferences p;
        try {
            p = prefs(ctx);
            if (!force && System.currentTimeMillis() - p.getLong(SYNCED, 0) < SYNC_EVERY_MS) return;
        } catch (IllegalStateException locked) {
            return;   // credential-protected storage before the first unlock (HomeKeyService at boot)
        }
        if (!running.compareAndSet(false, true)) return;
        Context app = ctx.getApplicationContext();
        Thread t = new Thread(() -> {
            PowerManager pm = app.getSystemService(PowerManager.class);
            PowerManager.WakeLock lock = pm == null ? null : pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tvhome:kidsvideos");
            if (lock != null) lock.acquire(60 * 60 * 1000L);
            try {
                if (syncNow(app, playlist)) p.edit().putLong(SYNCED, System.currentTimeMillis()).apply();
            } catch (Exception e) {
                Log.w(TAG, "sync", e);
            } finally {
                if (lock != null && lock.isHeld()) lock.release();
                running.set(false);
            }
        }, "kids-videos");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    /** Sets the alarm for the next night's sync; HomeKeyService calls it at start, the alarm itself each night. */
    static void scheduleNightly(Context ctx) {
        AlarmManager alarms = ctx.getSystemService(AlarmManager.class);
        if (alarms == null) return;
        java.util.Calendar next = java.util.Calendar.getInstance();
        next.set(java.util.Calendar.HOUR_OF_DAY, NIGHTLY_HOUR);
        next.set(java.util.Calendar.MINUTE, 0);
        next.set(java.util.Calendar.SECOND, 0);
        if (next.getTimeInMillis() <= System.currentTimeMillis()) next.add(java.util.Calendar.DAY_OF_YEAR, 1);
        PendingIntent pi = PendingIntent.getBroadcast(ctx, 0, new Intent(ctx, Nightly.class), PendingIntent.FLAG_IMMUTABLE);
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.getTimeInMillis(), pi);
    }

    /** The nightly alarm: sync now, and set tomorrow's. */
    public static final class Nightly extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            scheduleNightly(context);
            KidsVideos.sync(context, Config.load(context).kidsPlaylist, true);
        }
    }

    /** True when every video of the playlist is on the TV (or there was no room for more). */
    private static boolean syncNow(Context ctx, String playlist) throws Exception {
        initNewPipe();
        PlaylistInfo info = PlaylistInfo.getInfo(ServiceList.YouTube, playlist);
        List<StreamInfoItem> items = new ArrayList<>();
        addStreams(items, info.getRelatedItems());
        Page page = info.getNextPage();
        while (Page.isValid(page) && items.size() < MAX_ITEMS) {
            ListExtractor.InfoItemsPage<StreamInfoItem> more = PlaylistInfo.getMoreItems(ServiceList.YouTube, playlist, page);
            addStreams(items, more.getItems());
            page = more.getNextPage();
        }
        File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), safeName(info.getName()));
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("no folder " + dir);
        List<String> ids = new ArrayList<>();
        for (StreamInfoItem item : items) {
            String id = videoId(item.getUrl());
            if (id == null || ids.contains(id)) continue;
            ids.add(id);
        }
        prefs(ctx).edit().putString(FOLDER, dir.getAbsolutePath()).apply();

        // Gone from the playlist: gone from the TV. Only this launcher's own files (" [id].mp4").
        File[] present = dir.listFiles();
        long used = 0;
        if (present != null) {
            for (File f : present) {
                String id = idOf(f.getName());
                if (id != null && !ids.contains(id) || f.getName().endsWith(".tmp.mp4")) {
                    if (!f.delete()) Log.w(TAG, "could not delete " + f);
                } else {
                    used += f.length();
                }
            }
        }
        boolean complete = true;
        File work = new File(ctx.getCacheDir(), "kids-videos");
        work.mkdirs();
        for (StreamInfoItem item : items) {
            String id = videoId(item.getUrl());
            if (id == null) continue;
            File have = find(dir, id);
            if (have != null) {
                // YouTube refuses HD now and then; a video that came in 360p or 480p gets another try each time.
                if (height(have) >= GOOD_HEIGHT || used >= MAX_BYTES) continue;
                try {
                    File better = download(item.getUrl(), id, dir, work, MAX_HEIGHT, GOOD_HEIGHT);
                    if (!better.equals(have) && !have.delete()) Log.w(TAG, "could not delete " + have);
                    used += better.length() - have.length();
                } catch (Exception e) {
                    deleteAll(work);
                    Log.i(TAG, "still no HD for " + id + ": " + e.getMessage());
                }
                continue;
            }
            if (used >= MAX_BYTES) {
                Log.w(TAG, "3 GB used, stopping");
                break;
            }
            try {
                File done = download(item.getUrl(), id, dir, work);
                used += done.length();
                // The order now knows its file: the player sees it at once.
            } catch (Exception e) {
                complete = false;
                Log.w(TAG, "video " + item.getUrl(), e);
            }
        }
        deleteAll(work);
        Log.i(TAG, "sync done: " + ids.size() + " in the playlist, " + (complete ? "all" : "not all") + " on the TV");
        return complete;
    }

    /**
     * YouTube refuses some videos' HD streams to this client (403) while lower ones still come: up to 1080p first,
     * then up to 480p, then the single 360p stream with sound.
     */
    private static File download(String url, String id, File dir, File work) throws Exception {
        Exception last = null;
        int[] heights = {MAX_HEIGHT, 480, 0};
        for (int attempt = 0; attempt < heights.length; attempt++) {
            try {
                return download(url, id, dir, work, heights[attempt], 0);
            } catch (IOException e) {
                last = e;
                Log.i(TAG, "attempt " + attempt + " " + id + ": " + e.getMessage());
                deleteAll(work);
            }
        }
        throw last;
    }

    /** One try: picture up to maxHeight (0: the single stream with sound), at least minHeight or it fails. */
    private static File download(String url, String id, File dir, File work, int maxHeight, int minHeight) throws Exception {
        StreamInfo info = StreamInfo.getInfo(ServiceList.YouTube, url);
        VideoStream video = null;
        for (VideoStream v : info.getVideoOnlyStreams()) {
            if (v.getFormat() != org.schabi.newpipe.extractor.MediaFormat.MPEG_4 || v.getCodec() == null
                    || !v.getCodec().startsWith("avc1") || !v.isUrl() || v.getHeight() > maxHeight) continue;
            if (video == null || v.getHeight() > video.getHeight()
                    || (v.getHeight() == video.getHeight() && v.getFps() < video.getFps())) video = v;
        }
        AudioStream audio = null;
        for (AudioStream a : info.getAudioStreams()) {
            if (a.getFormat() != org.schabi.newpipe.extractor.MediaFormat.M4A || !a.isUrl()) continue;
            if (a.getAudioTrackType() != null && a.getAudioTrackType() != AudioTrackType.ORIGINAL) continue;
            if (audio == null || a.getAverageBitrate() > audio.getAverageBitrate()) audio = a;
        }
        if (minHeight > 0 && (video == null || video.getHeight() < minHeight)) throw new IOException("no stream of " + minHeight + "p");
        File out = new File(work, id + ".mp4");
        if (video != null && audio != null && maxHeight > 0) {
            File v = new File(work, id + ".video"), a = new File(work, id + ".audio");
            fetch(video.getContent(), v);
            fetch(audio.getContent(), a);
            mux(v, a, out);
            v.delete();
            a.delete();
        } else {
            VideoStream muxed = null;
            for (VideoStream v : info.getVideoStreams()) {
                if (v.isUrl() && (muxed == null || v.getHeight() > muxed.getHeight())) muxed = v;
            }
            if (muxed == null) throw new IOException("no stream");
            fetch(muxed.getContent(), out);
        }
        // Copy under a temporary name, then rename: a half-copied file never looks like a finished video.
        File tmp = new File(dir, id + ".tmp.mp4");
        File target = new File(dir, safeName(info.getName()) + " [" + id + "].mp4");
        copy(out, tmp);
        out.delete();
        if (!tmp.renameTo(target)) throw new IOException("rename " + tmp);
        Log.i(TAG, "saved " + target.getName());
        return target;
    }

    /** Downloads url to file in CHUNK-sized range requests, carrying on where an earlier try stopped. */
    private static void fetch(String url, File file) throws IOException {
        String ua = YoutubeParsingHelper.isIosStreamingUrl(url) ? YoutubeParsingHelper.getIosUserAgent(LOCALIZATION)
                : YoutubeParsingHelper.isAndroidStreamingUrl(url) ? YoutubeParsingHelper.getAndroidUserAgent(LOCALIZATION) : WEB_UA;
        long total = -1;
        try (RandomAccessFile out = new RandomAccessFile(file, "rw")) {
            long at = out.length();
            out.seek(at);
            int failures = 0;
            byte[] buf = new byte[64 * 1024];
            while (total < 0 || at < total) {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                try {
                    c.setConnectTimeout(15_000);
                    c.setReadTimeout(30_000);
                    c.setRequestProperty("User-Agent", ua);
                    c.setRequestProperty("Range", "bytes=" + at + "-" + (at + CHUNK - 1));
                    int code = c.getResponseCode();
                    if (code == 416 && total < 0) break;   // nothing (more) to fetch
                    if (code != 206 && code != 200) {
                        Uri u = Uri.parse(url);
                        throw new IOException("HTTP " + code + " itag=" + u.getQueryParameter("itag") + " c=" + u.getQueryParameter("c") + " at=" + at);
                    }
                    String range = c.getHeaderField("Content-Range");
                    if (range != null && range.contains("/")) total = Long.parseLong(range.substring(range.indexOf('/') + 1).trim());
                    else if (code == 200) total = c.getContentLengthLong();
                    long before = at;
                    try (InputStream in = c.getInputStream()) {
                        for (int n; (n = in.read(buf)) > 0; ) {
                            out.write(buf, 0, n);
                            at += n;
                        }
                    }
                    if (at == before) throw new IOException("empty response");
                    failures = 0;
                } catch (IOException e) {
                    // A refused address stays refused; only dropped connections are worth another try.
                    if (String.valueOf(e.getMessage()).startsWith("HTTP 4") || ++failures >= 4) throw e;
                    try {
                        Thread.sleep(2000L * failures);
                    } catch (InterruptedException stop) {
                        throw e;
                    }
                } finally {
                    c.disconnect();
                }
            }
        }
    }

    /** YouTube's separate H.264 picture and AAC sound as one MP4. */
    private static void mux(File videoFile, File audioFile, File out) throws IOException {
        MediaExtractor video = new MediaExtractor(), audio = new MediaExtractor();
        MediaMuxer muxer = null;
        try {
            video.setDataSource(videoFile.getAbsolutePath());
            audio.setDataSource(audioFile.getAbsolutePath());
            muxer = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int v = track(video, "video/"), a = track(audio, "audio/");
            if (v < 0 || a < 0) throw new IOException("tracks");
            video.selectTrack(v);
            audio.selectTrack(a);
            int vOut = muxer.addTrack(video.getTrackFormat(v)), aOut = muxer.addTrack(audio.getTrackFormat(a));
            muxer.start();
            ByteBuffer buf = ByteBuffer.allocate(4 * 1024 * 1024);
            copySamples(video, muxer, vOut, buf);
            copySamples(audio, muxer, aOut, buf);
            muxer.stop();
        } finally {
            video.release();
            audio.release();
            if (muxer != null) {
                try {
                    muxer.release();
                } catch (IllegalStateException ignored) {
                }
            }
        }
    }

    private static int track(MediaExtractor ex, String prefix) {
        for (int i = 0; i < ex.getTrackCount(); i++) {
            String mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith(prefix)) return i;
        }
        return -1;
    }

    private static void copySamples(MediaExtractor ex, MediaMuxer muxer, int track, ByteBuffer buf) {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (true) {
            buf.clear();
            int size = ex.readSampleData(buf, 0);
            if (size < 0) break;
            info.set(0, size, ex.getSampleTime(), (ex.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                    ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
            muxer.writeSampleData(track, buf, info);
            ex.advance();
        }
    }

    // ---- helpers -----------------------------------------------------------------------------------

    /** The picture height of a saved video; 0 if unreadable. */
    private static int height(File f) {
        android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
        try {
            r.setDataSource(f.getAbsolutePath());
            String h = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
            return h == null ? 0 : Integer.parseInt(h);
        } catch (RuntimeException unreadable) {
            return 0;
        } finally {
            try {
                r.release();
            } catch (IOException | RuntimeException ignored) {
            }
        }
    }

    private static File find(File dir, String id) {
        File[] f = dir.listFiles((d, n) -> n.endsWith(" [" + id + "].mp4"));
        return f == null || f.length == 0 ? null : f[0];
    }

    /** The id in "Title [id].mp4", or null for any other file. */
    private static String idOf(String name) {
        if (!name.endsWith("].mp4")) return null;
        int open = name.lastIndexOf(" [");
        return open < 0 ? null : name.substring(open + 2, name.length() - 5);
    }

    private static String videoId(String url) {
        return url == null ? null : Uri.parse(url).getQueryParameter("v");
    }

    /** A title as a file name: no path or reserved characters, not too long. */
    static String safeName(String s) {
        String n = (s == null ? "" : s).replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}\\[\\]]", " ").replaceAll("\\s+", " ").trim();
        if (n.length() > 80) n = n.substring(0, 80).trim();
        return n.isEmpty() ? "Video" : n;
    }

    private static void addStreams(List<StreamInfoItem> into, List<? extends InfoItem> from) {
        for (InfoItem item : from) if (item instanceof StreamInfoItem) into.add((StreamInfoItem) item);
    }

    private static void copy(File from, File to) throws IOException {
        try (InputStream in = new FileInputStream(from); OutputStream out = new FileOutputStream(to)) {
            byte[] buf = new byte[256 * 1024];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        }
    }

    private static void deleteAll(File dir) {
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) f.delete();
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static synchronized void initNewPipe() {
        if (newPipeReady) return;
        NewPipe.init(new HttpDownloader(), LOCALIZATION, new ContentCountry("DE"));
        // The iOS client gives the separate HD picture and sound without a PO token; the others only 360p.
        YoutubeStreamExtractor.setFetchIosClient(true);
        newPipeReady = true;
    }

    /** NewPipeExtractor's HTTP: plain HttpURLConnection, the launcher has no HTTP library. */
    private static final class HttpDownloader extends Downloader {
        @Override
        public Response execute(Request request) throws IOException {
            HttpURLConnection c = (HttpURLConnection) new URL(request.url()).openConnection();
            try {
                c.setRequestMethod(request.httpMethod());
                c.setConnectTimeout(15_000);
                c.setReadTimeout(30_000);
                c.setRequestProperty("User-Agent", WEB_UA);
                for (Map.Entry<String, List<String>> h : request.headers().entrySet()) {
                    for (String v : h.getValue()) c.addRequestProperty(h.getKey(), v);
                }
                byte[] body = request.dataToSend();
                if (body != null) {
                    c.setDoOutput(true);
                    try (OutputStream out = c.getOutputStream()) {
                        out.write(body);
                    }
                }
                int code = c.getResponseCode();
                String text = "";
                try (InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream()) {
                    if (in != null) {
                        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                        byte[] buf = new byte[16384];
                        for (int n; (n = in.read(buf)) > 0; ) bytes.write(buf, 0, n);
                        text = bytes.toString("UTF-8");
                    }
                }
                return new Response(code, c.getResponseMessage(), c.getHeaderFields(), text, c.getURL().toString());
            } finally {
                c.disconnect();
            }
        }
    }
}
