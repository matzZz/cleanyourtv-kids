package com.gathin.tvhome;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The parents' Home easter egg, on the TV remote's person key: one of five little spells in Gryffindor red and
 * gold, in turn: the golden snitch (zig-zags over the screen; OK catches it) and Wingardium Leviosa (the dock's tiles
 * float like feathers). Drawn on one view in front of
 * everything, only while a spell plays (6 to 10 s); any key ends it at once.
 */
final class ParentsMagic {

    static final String SNITCH = "schnatz", LEVIOSA = "leviosa", NOX = "nox", REPARO = "reparo", INCENDIO = "incendio",
            ACCIO = "accio", ENGORGIO = "engorgio", PETRIFICUS = "petrificus", AGUAMENTI = "aguamenti",
            ALOHOMORA = "alohomora", MAP = "karte";
    private static final int GOLD = 0xFFE8B93C, RED = 0xFFC0262D;

    private final FrameLayout root;
    private final Supplier<List<View>> tiles;
    private final Consumer<Boolean> hideFocus;
    private final Random random = new Random();
    private final Stage stage;
    private ValueAnimator clock;
    private String spell;
    private String last;
    private final List<ViewGroup> unclipped = new ArrayList<>();
    private List<View> floating = new ArrayList<>();
    /** The snitch's turn: the tiles it may brush past, those it is over now, and their wobbles. */
    private List<View> brushable = new ArrayList<>();
    private final java.util.Set<View> brushed = new java.util.HashSet<>();
    private final List<Animator> wobbles = new ArrayList<>();

    ParentsMagic(FrameLayout root, Supplier<List<View>> tiles, Consumer<Boolean> hideFocus) {
        this.root = root;
        this.tiles = tiles;
        this.hideFocus = hideFocus;
        stage = new Stage(root.getContext());
        stage.setFocusable(false);
        stage.setTranslationZ(100);
        stage.setVisibility(View.GONE);
        root.addView(stage, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
    }

    /** Home left alone: a spell of its own every 6 to 8 minutes without a key. */
    private final android.os.Handler idle = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable idleSpell = new Runnable() {
        @Override
        public void run() {
            if (clock == null) playRandom();
            schedule();
        }
    };

    /** Home in front: the idle count starts. */
    void start() {
        schedule();
    }

    /** A key: the idle count starts over. */
    void poke() {
        schedule();
    }

    private void schedule() {
        idle.removeCallbacks(idleSpell);
        idle.postDelayed(idleSpell, 360_000L + random.nextInt(120_001));
    }

    static boolean isSpell(String name) {
        return SNITCH.equals(name) || LEVIOSA.equals(name) || NOX.equals(name) || REPARO.equals(name)
                || INCENDIO.equals(name) || ACCIO.equals(name) || ENGORGIO.equals(name) || PETRIFICUS.equals(name)
                || AGUAMENTI.equals(name) || ALOHOMORA.equals(name) || MAP.equals(name) || "zauber".equals(name);
    }

    boolean running() {
        return clock != null;
    }

    /** The person key: one of the eleven, not the same twice in a row. */
    void playRandom() {
        String[] all = {SNITCH, LEVIOSA, NOX, REPARO, INCENDIO, ACCIO, ENGORGIO, PETRIFICUS, AGUAMENTI, ALOHOMORA, MAP};
        String next;
        do {
            next = all[random.nextInt(all.length)];
        } while (next.equals(last));
        play(next);
    }

    void play(String name) {
        if (name == null || "zauber".equals(name)) {
            playRandom();
            return;
        }
        stop();
        if (root.getWidth() == 0) return;
        spell = name;
        last = name;
        stage.begin();
        if (SNITCH.equals(name)) stage.newRoute(touchPoint());
        if (REPARO.equals(name) || INCENDIO.equals(name)) {
            stage.dock = dockRect();
            if (stage.dock == null) {
                spell = null;
                return;
            }
            if (REPARO.equals(name) && !shatter()) {
                spell = null;
                return;
            }
        }
        stage.setVisibility(View.VISIBLE);
        if (!prepare(name)) {
            spell = null;
            stage.setVisibility(View.GONE);
            return;
        }
        float seconds = SNITCH.equals(name) ? stage.snitchSeconds + 0.5f : LEVIOSA.equals(name) ? 10.6f : NOX.equals(name) ? 8.2f
                : REPARO.equals(name) ? 5.8f : ACCIO.equals(name) ? 6.4f : ENGORGIO.equals(name) ? 10.6f
                : PETRIFICUS.equals(name) ? 7.2f : AGUAMENTI.equals(name) ? 9.2f : ALOHOMORA.equals(name) ? 7.4f
                : MAP.equals(name) ? MaraudersMap.SECONDS : 9.8f;
        if (LEVIOSA.equals(name)) {
            floating = tiles.get();
            for (View t : floating) unclip(t);
            hideFocus.accept(true);
        } else if (SNITCH.equals(name)) {
            brushable = tiles.get();
            // The clock pill wobbles too when the snitch brushes it.
            View pill = root.findViewById(R.id.btnSettings);
            if (pill != null && pill.isShown()) brushable.add(pill);
            for (View t : brushable) unclip(t);
        }
        clock = ValueAnimator.ofFloat(0f, seconds);
        clock.setDuration((long) (seconds * 1000));
        clock.setInterpolator(new LinearInterpolator());
        clock.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            if (LEVIOSA.equals(spell)) floatTiles(t);
            if (ACCIO.equals(spell)) accio(t);
            if (ENGORGIO.equals(spell)) engorgio(t);
            if (PETRIFICUS.equals(spell)) petrificus(t);
            if (AGUAMENTI.equals(spell)) aguamenti(t);
            if (ALOHOMORA.equals(spell)) alohomora(t);
            // Reparo: the real dock goes when its shards fly off, and is back when they fit together again.
            if (REPARO.equals(spell) && dockHost != null) dockHost.setAlpha(t >= 0.9f && t < 4.1f ? 0f : 1f);
            stage.at(t);
            if (SNITCH.equals(spell) && !stage.caught) brush();
        });
        clock.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(Animator animation) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (!cancelled) stop();
            }
        });
        clock.start();
    }

    /** Home left: no idle spell waits, and whatever plays stops. */
    void pause() {
        idle.removeCallbacks(idleSpell);
        stop();
    }

    /** A key: everything back in place at once. */
    void stop() {
        ValueAnimator c = clock;
        clock = null;
        if (c != null) c.cancel();
        if (!floating.isEmpty()) {
            for (View t : floating) {
                t.setTranslationY(0f);
                t.setRotation(0f);
            }
            floating = new ArrayList<>();
            hideFocus.accept(false);
        }
        for (Animator w : new ArrayList<>(wobbles)) w.cancel();
        wobbles.clear();
        for (View v : moved) {
            v.setTranslationX(0f);
            v.setTranslationY(0f);
            v.setRotation(0f);
            v.setScaleX(1f);
            v.setScaleY(1f);
            v.setTranslationZ(0f);
        }
        if (!moved.isEmpty()) hideFocus.accept(false);
        moved.clear();
        for (int i = 0; i < stoned.size(); i++) stoned.get(i).setLayerType(stonedLayer.get(i), null);
        stoned.clear();
        stonedLayer.clear();
        target = null;
        waved.clear();
        for (View t : brushable) {
            t.setRotation(0f);
            t.setTranslationY(0f);
        }
        brushable = new ArrayList<>();
        brushed.clear();
        for (ViewGroup g : unclipped) g.setClipChildren(true);
        unclipped.clear();
        if (dockHost != null) {
            dockHost.setAlpha(1f);
            dockHost = null;
            hideFocus.accept(false);
        }
        if (stage.shot != null) {
            stage.shot.recycle();
            stage.shot = null;
        }
        stage.shards.clear();
        spell = null;
        stage.setVisibility(View.GONE);
    }

    /**
     * Keys while a spell plays: OK catches the snitch (and is used up); any other key ends the spell and goes on to
     * Home as usual.
     */
    boolean onKey(KeyEvent event) {
        if (clock == null) return false;
        int code = event.getKeyCode();
        boolean ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
        if (SNITCH.equals(spell) && ok) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0 && !stage.caught
                    && stage.snitchShown()) {
                stage.catchIt();
                // Three more seconds for the points and the shower of sparks.
                float now = (float) clock.getAnimatedValue();
                ValueAnimator c = clock;
                clock = null;
                c.cancel();
                clock = ValueAnimator.ofFloat(now, now + 3.5f);
                clock.setDuration(3500);
                clock.setInterpolator(new LinearInterpolator());
                clock.addUpdateListener(a -> stage.at((float) a.getAnimatedValue()));
                clock.addListener(new AnimatorListenerAdapter() {
                    private boolean cancelled;

                    @Override
                    public void onAnimationCancel(Animator animation) {
                        cancelled = true;
                    }

                    @Override
                    public void onAnimationEnd(Animator animation) {
                        if (!cancelled) stop();
                    }
                });
                clock.start();
            }
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN) stop();
        return false;
    }

    // ---- Accio, Engorgio / Reducio, Petrificus Totalus, Aguamenti ----------------------------------------

    /** Views a spell moves, scales or turns (put back by stop()), and the ones turned to stone with their old layers. */
    private final List<View> moved = new ArrayList<>();
    private final List<View> stoned = new ArrayList<>();
    private final List<Integer> stonedLayer = new ArrayList<>();
    /** Alohomora: the dock tiles that hop one after the other as the lock springs. */
    private final List<View> waved = new ArrayList<>();
    /** Accio's tile or Engorgio's pill, and its place: centre x, y and size on the stage. */
    private View target;
    private float tx, ty, tw, th;

    /** The Marauder's Map, made once (its fonts and its plan). */
    private MaraudersMap map;

    /** Picks what the spell works on; false when there is nothing for it. */
    private boolean prepare(String name) {
        if (MAP.equals(name)) {
            if (map == null) map = new MaraudersMap(root.getContext(), random);
            map.begin();
            return true;
        }
        if (ACCIO.equals(name)) {
            List<View> shown = tiles.get();
            if (shown.isEmpty()) return false;
            return aim(shown.get(random.nextInt(shown.size())));
        }
        if (ENGORGIO.equals(name) || ALOHOMORA.equals(name)) {
            View pill = root.findViewById(R.id.btnSettings);
            if (pill == null || !pill.isShown() || !aim(pill)) return false;
            if (ALOHOMORA.equals(name)) {
                waved.clear();
                for (View t : tiles.get()) {
                    waved.add(t);
                    moved.add(t);
                }
            }
            return true;
        }
        if (PETRIFICUS.equals(name) || AGUAMENTI.equals(name)) {
            List<View> shown = tiles.get();
            if (shown.isEmpty()) return false;
            stage.places.clear();
            int[] at = new int[2], base = new int[2];
            stage.getLocationInWindow(base);
            for (View v : shown) {
                unclip(v);
                moved.add(v);
                View card = v.findViewById(R.id.card);
                View face = card != null ? card : v;
                face.getLocationInWindow(at);
                stage.places.add(new float[]{at[0] - base[0], at[1] - base[1], face.getWidth(), face.getHeight()});
            }
            hideFocus.accept(true);
            stage.makeCracks();
            if (PETRIFICUS.equals(name)) {
                android.graphics.ColorMatrix grey = new android.graphics.ColorMatrix();
                grey.setSaturation(0f);
                android.graphics.ColorMatrix dim = new android.graphics.ColorMatrix(new float[]{
                        0.72f, 0, 0, 0, 10, 0, 0.72f, 0, 0, 10, 0, 0, 0.72f, 0, 12, 0, 0, 0, 1, 0});
                grey.postConcat(dim);
                Paint stone = new Paint();
                stone.setColorFilter(new android.graphics.ColorMatrixColorFilter(grey));
                stage.stonePaint = stone;
            }
            return true;
        }
        return true;
    }

    private boolean aim(View v) {
        if (v.getWidth() == 0) return false;
        int[] at = new int[2], base = new int[2];
        v.getLocationInWindow(at);
        stage.getLocationInWindow(base);
        target = v;
        tw = v.getWidth();
        th = v.getHeight();
        tx = at[0] - base[0] + tw / 2f;
        ty = at[1] - base[1] + th / 2f;
        unclip(v);
        moved.add(v);
        v.setTranslationZ(50f);   // over the dock and the top bar while it flies
        hideFocus.accept(true);
        return true;
    }

    private static float ease(float u) {
        u = Math.max(0f, Math.min(1f, u));
        return u * u * (3 - 2 * u);
    }

    /** Accio: the tile is pulled on a golden thread to the middle (1-2.4 s), turns once there, and drops back. */
    private void accio(float s) {
        if (target == null) return;
        float w = root.getWidth(), h = root.getHeight();
        float cx = w / 2f - tx, cy = h * 0.42f - ty;
        float k, rot = 0f, sc = 1f;
        if (s < 1f) k = 0f;
        else if (s < 2.4f) {
            k = ease((s - 1f) / 1.4f);
            rot = (float) Math.sin((s - 1f) * 6) * 8f * (1 - k);
            sc = 1f + 0.25f * k;
        } else if (s < 4.2f) {
            k = 1f;
            rot = (s - 2.4f) / 1.8f * 360f;
            sc = 1.25f;
        } else if (s < 5.2f) {
            float u = s - 4.2f;
            k = 1f - u * u;
            sc = 1.25f - 0.25f * u;
        } else {
            float u = Math.min(1f, s - 5.2f);
            k = 0f;
            rot = (float) Math.sin(u * 18) * 6f * (1 - u);
        }
        target.setTranslationX(cx * k);
        target.setTranslationY(cy * k);
        target.setRotation(rot);
        target.setScaleX(sc);
        target.setScaleY(sc);
        stage.threadTo(tx + cx * k, ty + cy * k - th * sc / 2f, s);
    }

    /** Engorgio / Reducio: the clock pill flies to the middle, grows huge and wobbles; then shrinks tiny and pops back. */
    private void engorgio(float s) {
        if (target == null) return;
        float w = root.getWidth(), h = root.getHeight();
        float cx = w / 2f - tx, cy = h * 0.5f - ty;
        float sc = 1f, k = 0f, rot = 0f;
        if (s < 0.9f) {
            sc = 1f;
        } else if (s < 3.2f) {
            float u = ease((s - 0.9f) / 2.3f);
            sc = 1f + u * 3f;
            k = u;
        } else if (s < 5.2f) {
            sc = 4f + (float) Math.sin((s - 3.2f) * 10) * 0.12f;
            k = 1f;
            rot = (float) Math.sin((s - 3.2f) * 7) * 3f;
        } else if (s < 7.0f) {
            float u = ease((s - 5.2f) / 1.8f);
            sc = 4f - u * 3.8f;
            k = 1f - u;
        } else if (s < 9.2f) {
            sc = 0.2f + (float) Math.sin((s - 7.0f) * 9) * 0.03f;
        } else {
            float u = Math.min(1f, (s - 9.2f) / 0.8f);
            sc = 0.2f + 0.8f * (1f + (float) Math.sin(u * Math.PI) * 0.35f * (1f - u)) * u;
            if (!stage.popped && u > 0.4f) {
                stage.popped = true;
                for (int i = 0; i < 24; i++) stage.spark(tx, ty, i % 2 == 0 ? GOLD : 0xFFFFF3C4, 1, 2.2f);
            }
        }
        target.setTranslationX(cx * k);
        target.setTranslationY(cy * k);
        target.setRotation(rot);
        target.setScaleX(sc);
        target.setScaleY(sc);
    }

    /** Alohomora's pill: open 0..1 (3.6-4.0 s it springs open, 5.8-6.3 s it shuts), swelling and rattling a little. */
    private float pillOpen(float s) {
        return s < 3.6f ? 0f : s < 4.0f ? ease((s - 3.6f) / 0.4f) : s < 5.8f ? 1f : 1f - ease((s - 5.8f) / 0.5f);
    }

    private void alohomora(float s) {
        if (target == null) return;
        float open = pillOpen(s), k = root.getWidth() / 900f;
        // the lock fights back while the key turns: the pill rattles
        float rattle = s > 2.6f && s < 3.6f ? (float) Math.sin(s * 55) * 2.5f * k : 0f;
        target.setTranslationX(rattle);
        target.setTranslationY(rattle * 0.4f);
        target.setScaleX(1f + open * 0.2f);
        target.setScaleY(1f + open * 0.2f);
        target.setRotation((float) Math.sin(s * 30) * open * 2f);
        // the dock answers the click with a little wave
        for (int i = 0; i < waved.size(); i++) {
            float u = s - 3.7f - i * 0.12f;
            waved.get(i).setTranslationY(u > 0f && u < 0.5f ? -(float) Math.sin(u / 0.5f * Math.PI) * 14f * k : 0f);
        }
    }

    /** Petrificus Totalus: the tiles turn to cracked grey stone (0.8-1.6 s), crumble at 4.2 s and shake themselves free. */
    private void petrificus(float s) {
        boolean stone = s >= 0.8f && s < 4.6f;
        if (stone && stoned.isEmpty()) {
            for (View v : moved) {
                stoned.add(v);
                stonedLayer.add(v.getLayerType());
                v.setLayerType(View.LAYER_TYPE_HARDWARE, stage.stonePaint);
            }
        } else if (!stone && !stoned.isEmpty()) {
            for (int i = 0; i < stoned.size(); i++) stoned.get(i).setLayerType(stonedLayer.get(i), null);
            stoned.clear();
            stonedLayer.clear();
        }
        for (int i = 0; i < moved.size(); i++) {
            float shake = s > 4.2f && s < 5.6f ? (float) Math.sin(s * 40 + i) * 4f * (5.6f - s) : 0f;
            moved.get(i).setTranslationX(shake * root.getWidth() / 900f);
            moved.get(i).setRotation(shake * 0.4f);
        }
    }

    /** Aguamenti: a jet fills the picture with water (1-3.4 s), the tiles float like boats, then it drains (6.2-8.4 s). */
    private void aguamenti(float s) {
        float h = root.getHeight();
        float top = h * (1f - 0.8f * stage.waterLevel(s));
        for (int i = 0; i < moved.size(); i++) {
            float[] r = stage.places.get(i);
            float sub = Math.max(0f, Math.min(1f, (r[1] + r[3] - top) / (r[3] * 1.5f)));
            float lift = Math.max(0f, (r[1] + r[3] * 0.8f) - top) * sub;
            float bob = (float) Math.sin(s * 2.4f + i * 1.3f) * 6f * sub;
            View v = moved.get(i);
            v.setTranslationX((float) Math.sin(s * 1.2f + i) * 6f * sub);
            v.setTranslationY(-Math.min(lift, h * 0.35f) + bob);
            v.setRotation((float) Math.sin(s * 1.8f + i * 2) * 6f * sub);
        }
    }

    /** Wingardium Leviosa: the words first; 2 s later the tiles float for 8 s (up 1.2 s, down 1.2 s). */
    private void floatTiles(float time) {
        float t = time - 2f;
        float lift = t < 0f ? 0f : t < 1.2f ? t / 1.2f : t > 6.8f ? Math.max(0f, 1f - (t - 6.8f) / 1.2f) : 1f;
        float h = root.getHeight();
        for (int i = 0; i < floating.size(); i++) {
            View v = floating.get(i);
            v.setTranslationY(-lift * (h * 0.12f + (float) Math.sin(t * 1.6f + i * 1.3f) * h * 0.03f));
            v.setRotation(lift * (float) Math.sin(t * 1.2f + i) * 6f);
            if (lift > 0.3f && random.nextFloat() < 0.08f) {
                int[] at = new int[2], base = new int[2];
                v.getLocationInWindow(at);
                stage.getLocationInWindow(base);
                stage.spark(at[0] - base[0] + random.nextFloat() * v.getWidth(), at[1] - base[1] + v.getHeight(),
                        0xD9E8B93C, 1, 0.5f);
            }
        }
    }

    /**
     * Where the snitch must pass once, as fractions of the screen: the middle of the clock pill or of a dock tile (one
     * of the two at random); null when neither shows.
     */
    private float[] touchPoint() {
        List<View> targets = new ArrayList<>();
        View pill = root.findViewById(R.id.btnSettings);
        List<View> dock = tiles.get();
        if (pill != null && pill.isShown() && (dock.isEmpty() || random.nextBoolean())) targets.add(pill);
        else targets.addAll(dock);
        if (targets.isEmpty() || root.getWidth() == 0) return null;
        View v = targets.get(random.nextInt(targets.size()));
        int[] at = new int[2], base = new int[2];
        v.getLocationInWindow(at);
        root.getLocationInWindow(base);
        return new float[]{(at[0] - base[0] + v.getWidth() / 2f) / root.getWidth(),
                (at[1] - base[1] + v.getHeight() / 2f) / root.getHeight()};
    }

    /** The grid that draws the dock (its band and tiles), hidden while Reparo's shards fly. */
    private View dockHost;

    /** The dock band around the visible tiles, in the stage's coordinates; null when no tile shows. */
    private android.graphics.RectF dockRect() {
        List<View> shown = tiles.get();
        if (shown.isEmpty()) return null;
        int[] at = new int[2], base = new int[2];
        root.getLocationInWindow(base);
        android.graphics.RectF r = null;
        for (View t : shown) {
            t.getLocationInWindow(at);
            android.graphics.RectF b = new android.graphics.RectF(at[0] - base[0], at[1] - base[1],
                    at[0] - base[0] + t.getWidth(), at[1] - base[1] + t.getHeight());
            if (r == null) r = b;
            else r.union(b);
        }
        // The band reaches past the tiles (dock padding): about 40 px at the sides, 30 above and below on 1920.
        float s = root.getWidth() / 1920f;
        r.inset(-40 * s, -30 * s);
        return r;
    }

    /** Reparo: a picture of the dock (the grid with its band), cut into triangles that fly apart and back. */
    private boolean shatter() {
        List<View> shown = tiles.get();
        if (shown.isEmpty() || !(shown.get(0).getParent() instanceof View)) return false;
        View grid = (View) shown.get(0).getParent();
        android.graphics.RectF r = stage.dock;
        int w = Math.max(1, Math.round(r.width())), h = Math.max(1, Math.round(r.height()));
        android.graphics.Bitmap shot;
        try {
            shot = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
        } catch (OutOfMemoryError e) {
            return false;
        }
        int[] at = new int[2], base = new int[2];
        grid.getLocationInWindow(at);
        root.getLocationInWindow(base);
        Canvas c = new Canvas(shot);
        c.translate(at[0] - base[0] - r.left, at[1] - base[1] - r.top);
        grid.draw(c);
        stage.shot = shot;
        dockHost = grid;
        hideFocus.accept(true);
        // A 7 x 2 grid of cells, each split into two triangles; inner points jittered so the cracks look natural.
        int cols = 7, rows = 2;
        float[][][] pt = new float[rows + 1][cols + 1][];
        for (int y = 0; y <= rows; y++) {
            for (int x = 0; x <= cols; x++) {
                boolean inner = y > 0 && y < rows && x > 0 && x < cols;
                pt[y][x] = new float[]{(x / (float) cols + (inner ? (random.nextFloat() - 0.5f) * 0.08f : 0f)) * w,
                        (y / (float) rows + (inner ? (random.nextFloat() - 0.5f) * 0.3f : 0f)) * h};
            }
        }
        float sw = root.getWidth(), sh = root.getHeight();
        for (int y = 0; y < rows; y++) {
            for (int x = 0; x < cols; x++) {
                float[] a = pt[y][x], b = pt[y][x + 1], d = pt[y + 1][x + 1], e = pt[y + 1][x];
                float[][][] tris = (x + y) % 2 == 1 ? new float[][][]{{a, b, d}, {a, d, e}} : new float[][][]{{a, b, e}, {b, d, e}};
                for (float[][] tr : tris) {
                    Path p = new Path();
                    p.moveTo(tr[0][0], tr[0][1]);
                    p.lineTo(tr[1][0], tr[1][1]);
                    p.lineTo(tr[2][0], tr[2][1]);
                    p.close();
                    float cx = (tr[0][0] + tr[1][0] + tr[2][0]) / 3f, cy = (tr[0][1] + tr[1][1] + tr[2][1]) / 3f;
                    float ux = cx / w * 100f - 50f, uy = cy / h * 100f - 50f;
                    float dx = ux * 0.012f * sw * (0.7f + random.nextFloat() * 0.6f) + (random.nextFloat() - 0.5f) * sw * 0.05f;
                    float dy = (uy * 0.004f - 0.25f - random.nextFloat() * 0.25f) * sh;
                    stage.shards.add(new Shard(p, cx, cy, dx, dy, (random.nextFloat() - 0.5f) * 120f));
                }
            }
        }
        return true;
    }

    private static final class Shard {
        final Path path;
        final float cx, cy, dx, dy, rot;

        Shard(Path path, float cx, float cy, float dx, float dy, float rot) {
            this.path = path;
            this.cx = cx;
            this.cy = cy;
            this.dx = dx;
            this.dy = dy;
            this.rot = rot;
        }
    }

    /** A tile the snitch flies into wobbles and hops once; again only after the snitch has left it. */
    private void brush() {
        int[] at = new int[2], base = new int[2];
        stage.getLocationInWindow(base);
        float x = stage.sx + base[0], y = stage.sy + base[1], reach = stage.getWidth() / 900f * 10f;
        for (View t : brushable) {
            t.getLocationInWindow(at);
            boolean over = x > at[0] - reach && x < at[0] + t.getWidth() + reach
                    && y > at[1] - reach && y < at[1] + t.getHeight() + reach;
            if (!over) {
                brushed.remove(t);
                continue;
            }
            if (!brushed.add(t)) continue;
            float s = root.getWidth() / 1920f;
            android.animation.AnimatorSet w = new android.animation.AnimatorSet();
            w.playTogether(android.animation.ObjectAnimator.ofFloat(t, View.ROTATION, 0f, -5f, 5f, -3f, 2f, 0f),
                    android.animation.ObjectAnimator.ofFloat(t, View.TRANSLATION_Y, 0f, -12 * s, 0f, -5 * s, 0f));
            w.setDuration(650);
            w.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    wobbles.remove(animation);
                }
            });
            wobbles.add(w);
            w.start();
        }
    }

    private void unclip(View tile) {
        for (android.view.ViewParent p = tile.getParent(); p instanceof ViewGroup; p = p.getParent()) {
            ViewGroup g = (ViewGroup) p;
            if (g.getClipChildren()) {
                g.setClipChildren(false);
                unclipped.add(g);
            }
            if (g == root) break;
        }
    }

    /** The drawing: the snitch, the golden words and the sparks. Sizes follow the preview (width / 900). */
    private final class Stage extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint words = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Typeface cinzel;
        private final List<float[]> sparks = new ArrayList<>();   // x, y, vx, vy, life, colour, radius
        private final Path path = new Path();
        private float t, lastT;
        boolean caught;
        private float caughtAt;
        float sx, sy;
        android.graphics.RectF dock;
        android.graphics.Bitmap shot;
        final List<Shard> shards = new ArrayList<>();
        private final List<float[]> flames = new ArrayList<>();   // u, side, seed, height, width
        private final List<float[]> embers = new ArrayList<>();   // x, y, vx, vy, life, radius
        private boolean sparkled;
        /** Petrificus and Aguamenti: the tiles' places {x, y, w, h}, their cracks, the stone colours, rubble, bubbles. */
        final List<float[]> places = new ArrayList<>();
        private final List<List<float[]>> cracks = new ArrayList<>();
        Paint stonePaint;
        private final List<float[]> rubble = new ArrayList<>();   // x, y, vx, vy, size, grey
        private final List<float[]> bubbles = new ArrayList<>();  // x, y, radius, speed
        private final List<float[]> glitter = new ArrayList<>();  // x, y, vx, vy, life, size, is a key, turn
        boolean popped;
        /** Accio's thread: from the top of the screen to the tile's top, while the tile is pulled. */
        private float threadX, threadY, threadT = -1f;

        Stage(Context c) {
            super(c);
            Typeface face;
            try {
                face = c.getResources().getFont(R.font.cinzel_bold);
            } catch (RuntimeException e) {
                face = Typeface.create(Typeface.SERIF, Typeface.BOLD);
            }
            cinzel = face;
        }

        void begin() {
            t = 0f;
            lastT = 0f;
            caught = false;
            sparks.clear();
            embers.clear();
            flames.clear();
            sparkled = false;
            rubble.clear();
            bubbles.clear();
            glitter.clear();
            popped = false;
            threadT = -1f;
        }

        void threadTo(float x, float y, float s) {
            threadX = x;
            threadY = y;
            threadT = s;
        }

        void makeCracks() {
            cracks.clear();
            for (float[] r : places) {
                List<float[]> lines = new ArrayList<>();
                for (int j = 0; j < 4; j++) {
                    float x = r[0] + random.nextFloat() * r[2], y = r[1];
                    List<Float> pts = new ArrayList<>();
                    pts.add(x);
                    pts.add(y);
                    while (y < r[1] + r[3]) {
                        y = Math.min(r[1] + r[3], y + r[3] * (0.15f + random.nextFloat() * 0.2f));
                        x += (random.nextFloat() - 0.5f) * r[2] * 0.25f;
                        pts.add(x);
                        pts.add(y);
                    }
                    float[] line = new float[pts.size()];
                    for (int q = 0; q < line.length; q++) line[q] = pts.get(q);
                    lines.add(line);
                }
                cracks.add(lines);
            }
        }

        /** 0..1: how high Aguamenti's water stands at s. */
        float waterLevel(float s) {
            return s < 1f ? 0f : s < 3.4f ? ease((s - 1f) / 2.4f) : s < 6.2f ? 1f : Math.max(0f, 1f - ease((s - 6.2f) / 2.2f));
        }

        void at(float time) {
            t = time;
            invalidate();
        }

        void catchIt() {
            caught = true;
            caughtAt = t;
            for (int i = 0; i < 60; i++) spark(sx, sy, i % 2 == 0 ? GOLD : RED, 1, 3f);
        }

        void spark(float x, float y, int colour, int n, float speed) {
            float k = getWidth() / 900f;
            for (int i = 0; i < n; i++) {
                sparks.add(new float[]{x, y, (random.nextFloat() - 0.5f) * 40f * speed * k,
                        (random.nextFloat() * 30f + 10f) * speed * k, 1f, colour, (random.nextFloat() * 2f + 1f) * k});
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight(), k = w / 900f;
            float dt = Math.max(0f, Math.min(0.1f, t - lastT));
            lastT = t;
            if (SNITCH.equals(spell)) drawSnitchSpell(canvas, w, h, k);
            else if (LEVIOSA.equals(spell)) {
                float a = t < 0.5f ? t / 0.5f : t > 10f ? Math.max(0f, 1f - (t - 10f) / 0.6f) : 1f;
                say(canvas, "Wingardium Leviosa", w / 2f, h * 0.22f, w * 0.042f, a);
            } else if (NOX.equals(spell)) drawNox(canvas, w, h);
            else if (REPARO.equals(spell)) drawReparo(canvas, w, h);
            else if (INCENDIO.equals(spell)) drawIncendio(canvas, w, h, k, dt);
            else if (ACCIO.equals(spell)) drawAccio(canvas, w, h, k);
            else if (ENGORGIO.equals(spell)) {
                say(canvas, "Engorgio", w / 2f, h * 0.22f, w * 0.042f, window(0f, 5.2f));
                say(canvas, "Reducio", w / 2f, h * 0.22f, w * 0.042f, window(5.2f, 10.6f));
            } else if (PETRIFICUS.equals(spell)) drawPetrificus(canvas, w, h, k, dt);
            else if (AGUAMENTI.equals(spell)) drawAguamenti(canvas, w, h, k, dt);
            else if (ALOHOMORA.equals(spell)) drawAlohomora(canvas, w, h, k, dt);
            else if (MAP.equals(spell) && map != null) map.draw(canvas, t, w, h);
            // Sparks drift down and fade over about a second.
            Iterator<float[]> it = sparks.iterator();
            while (it.hasNext()) {
                float[] p = it.next();
                p[0] += p[2] * dt;
                p[1] += p[3] * dt;
                p[4] -= dt * 60f / 70f;
                if (p[4] <= 0f) {
                    it.remove();
                    continue;
                }
                int c = (int) p[5];
                paint.setShader(null);
                paint.setColor(c);
                paint.setAlpha((int) (Math.max(0f, p[4]) * ((c >>> 24) & 0xFF)));
                canvas.drawCircle(p[0], p[1], p[6], paint);
            }
            paint.setAlpha(255);
        }

        /** Golden words with a soft glow, centred on x with their top at y. */
        private void say(Canvas canvas, String text, float x, float y, float size, float alpha) {
            if (alpha <= 0f) return;
            words.setTypeface(cinzel);
            words.setTextSize(size);
            words.setTextAlign(Paint.Align.CENTER);
            words.setColor(GOLD);
            words.setAlpha((int) (alpha * 255));
            words.setShadowLayer(size * 0.3f, 0f, size * 0.07f, ((int) (alpha * 0x99) << 24) | 0x000000);
            canvas.drawText(text, x, y + size, words);
            words.setShadowLayer(size * 0.28f, 0f, 0f, ((int) (alpha * 0x99) << 24) | 0xE8B93C);
            canvas.drawText(text, x, y + size, words);
            words.clearShadowLayer();
        }

        /** Fades in over 0.5 s at from, out over 0.5 s before to. */
        private float window(float from, float to) {
            if (t < from || t > to) return 0f;
            return Math.min(1f, Math.min((t - from) / 0.5f, (to - t) / 0.5f));
        }

        // ---- Accio, Petrificus Totalus, Aguamenti ----

        private void drawAccio(Canvas c, float w, float h, float k) {
            float s = t;
            if (threadT >= 0f && s > 0.9f && s < 4.3f) {
                float a = Math.min(1f, (s - 0.9f) / 0.3f) * (s > 4f ? Math.max(0f, (4.3f - s) / 0.3f) : 1f);
                paint.setShader(null);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(2f * k);
                paint.setColor(GOLD);
                paint.setAlpha((int) (a * 204));
                paint.setPathEffect(new android.graphics.DashPathEffect(new float[]{6 * k, 6 * k}, -s * 60 * k));
                path.rewind();
                path.moveTo(w / 2f, -10);
                path.quadTo(w / 2f + (float) Math.sin(s * 3) * 30 * k, threadY / 2f, threadX, threadY);
                c.drawPath(path, paint);
                paint.setPathEffect(null);
                paint.setStyle(Paint.Style.FILL);
                for (int j = 0; j < 6; j++) {
                    float u = (s * 1.4f + j / 6f) % 1f;
                    paint.setColor(0xFFFFE68C);
                    paint.setAlpha((int) (a * (1 - u) * 255));
                    c.drawCircle(w / 2f + (threadX - w / 2f) * u, -10 + (threadY + 10) * u, 3.5f * k, paint);
                }
                paint.setAlpha(255);
            }
            say(c, "Accio", w / 2f, h * 0.22f, w * 0.042f, window(0f, 6.4f));
        }

        private void drawPetrificus(Canvas c, float w, float h, float k, float dt) {
            float s = t;
            float stone = s < 0.8f ? 0f : s < 1.6f ? (s - 0.8f) / 0.8f : s < 4.2f ? 1f : Math.max(0f, 1f - (s - 4.2f) / 0.6f);
            paint.setShader(null);
            if (stone > 0f) {
                float grow = Math.max(0f, Math.min(1f, (s - 1.2f) / 1.2f));
                for (int i = 0; i < places.size(); i++) {
                    float[] r = places.get(i);
                    float dx = moved.size() > i ? moved.get(i).getTranslationX() : 0f;
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(0x59969696);
                    paint.setAlpha((int) (stone * 0x59));
                    c.drawRoundRect(r[0] + dx, r[1], r[0] + dx + r[2], r[1] + r[3], r[3] * 0.12f, r[3] * 0.12f, paint);
                    if (grow > 0f && i < cracks.size()) {
                        paint.setStyle(Paint.Style.STROKE);
                        paint.setStrokeWidth(1.6f * k);
                        paint.setColor(0xE6282828);
                        paint.setAlpha((int) (stone * 0xE6));
                        for (float[] line : cracks.get(i)) {
                            int n = Math.max(2, Math.round(line.length / 2f * grow));
                            path.rewind();
                            path.moveTo(line[0] + dx, line[1]);
                            for (int q = 1; q < n; q++) path.lineTo(line[q * 2] + dx, line[q * 2 + 1]);
                            c.drawPath(path, paint);
                        }
                    }
                }
                paint.setStyle(Paint.Style.FILL);
                paint.setAlpha(255);
            }
            if (s > 4.2f && rubble.isEmpty()) {
                for (float[] r : places) {
                    for (int j = 0; j < 26; j++) {
                        rubble.add(new float[]{r[0] + random.nextFloat() * r[2], r[1] + random.nextFloat() * r[3],
                                (random.nextFloat() - 0.5f) * 80 * k, -random.nextFloat() * 120 * k, (2 + random.nextFloat() * 5) * k,
                                0.45f + random.nextFloat() * 0.25f});
                    }
                }
            }
            for (float[] p : rubble) {
                p[3] += 600 * k * dt;
                p[0] += p[2] * dt;
                p[1] += p[3] * dt;
                int g = (int) (p[5] * 255);
                paint.setColor(0xFF000000 | (g << 16) | (g << 8) | g);
                c.drawRect(p[0], p[1], p[0] + p[4], p[1] + p[4], paint);
            }
            say(c, "Petrificus Totalus", w / 2f, h * 0.22f, w * 0.042f, window(0f, 7.2f));
        }

        private void drawAguamenti(Canvas c, float w, float h, float k, float dt) {
            float s = t, level = waterLevel(s), top = h * (1f - 0.8f * level);
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            if (s > 0.8f && s < 3.6f) {   // the jet from the top while it fills
                float a = Math.min(1f, (s - 0.8f) / 0.3f) * (s > 3.3f ? (3.6f - s) / 0.3f : 1f);
                paint.setShader(new android.graphics.LinearGradient(0, 0, 0, top, new int[]{0x00B4E6FF,
                        ((int) (a * 0xBF) << 24) | 0x96D7FF, ((int) (a * 0x99) << 24) | 0x78C8FF}, new float[]{0f, 0.2f, 1f},
                        Shader.TileMode.CLAMP));
                float jw = w * 0.03f + (float) Math.sin(s * 20) * 2 * k;
                path.rewind();
                path.moveTo(w * 0.5f - jw * 0.4f, 0);
                path.lineTo(w * 0.5f + jw * 0.4f, 0);
                path.lineTo(w * 0.5f + jw, top);
                path.lineTo(w * 0.5f - jw, top);
                path.close();
                c.drawPath(path, paint);
                paint.setShader(null);
            }
            if (level > 0f) {
                path.rewind();
                path.moveTo(0, h);
                for (int i = 0; i <= 40; i++) {
                    float x = w * i / 40f;
                    path.lineTo(x, surface(x, w, h, top, s));
                }
                path.lineTo(w, h);
                path.close();
                paint.setColor(0x613C96DC);
                c.drawPath(path, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(2f * k);
                paint.setColor(0x99DCF5FF);
                path.rewind();
                for (int i = 0; i <= 40; i++) {
                    float x = w * i / 40f, y = surface(x, w, h, top, s);
                    if (i == 0) path.moveTo(x, y);
                    else path.lineTo(x, y);
                }
                c.drawPath(path, paint);
                if (random.nextFloat() < 0.4f) bubbles.add(new float[]{random.nextFloat() * w, h, (2 + random.nextFloat() * 5) * k,
                        (40 + random.nextFloat() * 60) * k});
            }
            paint.setStrokeWidth(1.4f * k);
            paint.setColor(0xB3E6FAFF);
            Iterator<float[]> it = bubbles.iterator();
            while (it.hasNext()) {
                float[] b = it.next();
                b[1] -= b[3] * dt;
                b[0] += (float) Math.sin(b[1] / 12f) * 0.5f;
                if (b[1] < top) {
                    it.remove();
                    continue;
                }
                c.drawCircle(b[0], b[1], b[2], paint);
            }
            paint.setStyle(Paint.Style.FILL);
            say(c, "Aguamenti", w / 2f, h * 0.22f, w * 0.042f, window(0f, 9.2f));
        }

        /**
         * Alohomora: a golden key swoops to the clock pill, slides in (the part inside is hidden, so it looks plugged
         * in), turns; the pill springs open with a golden glow and glitter, shuts, and the key draws back out.
         */
        private void drawAlohomora(Canvas c, float w, float h, float k, float dt) {
            float s = t;
            if (target != null) {
                float pl = tx - tw / 2f, pt = ty - th / 2f, kx = pl + 6 * k, ky = ty;
                float px, py, rot = 0f, alpha = 1f;
                boolean show = true;
                if (s < 2.2f) {
                    float u = ease(s / 2.2f);
                    px = w * 0.1f + (kx - 70 * k - w * 0.1f) * u;
                    py = h * 0.75f + (ky - h * 0.75f) * u - (float) Math.sin(u * Math.PI) * h * 0.25f;
                    rot = (1 - u) * -1.2f;
                } else if (s < 2.6f) {
                    px = kx - 70 * k + ease((s - 2.2f) / 0.4f) * 40 * k;
                    py = ky;
                } else if (s < 6.3f) {
                    px = kx - 30 * k;
                    py = ky;
                } else if (s < 6.9f) {
                    float u = ease((s - 6.3f) / 0.6f);
                    px = kx - 30 * k - u * 60 * k;
                    py = ky - u * 20 * k;
                    alpha = 1f - u;
                } else {
                    px = py = 0f;
                    show = false;
                }
                float turn = s < 2.6f ? 0f : Math.min(1f, (s - 2.6f) / 0.9f);
                if (show) {
                    int save = c.save();
                    // everything but the pill: the bit inside it is hidden
                    path.rewind();
                    path.setFillType(Path.FillType.EVEN_ODD);
                    path.addRect(0, 0, w, h, Path.Direction.CW);
                    path.addRoundRect(new android.graphics.RectF(pl, pt, pl + tw, pt + th), th / 2f, th / 2f, Path.Direction.CW);
                    c.clipPath(path);
                    path.setFillType(Path.FillType.WINDING);
                    c.translate(px, py);
                    c.rotate((float) Math.toDegrees(rot));
                    c.scale(k * 1.1f, k * 1.1f * (float) Math.cos(turn * Math.PI * 4));   // two turns in the lock
                    drawKey(c, (int) (alpha * 255));
                    c.restoreToCount(save);
                    if (s < 2.4f && random.nextFloat() < 0.7f) spark(px, py, 0xFFFFE082, 1, 0.6f);
                }
                float open = pillOpen(s);
                paint.setShader(null);
                paint.setStyle(Paint.Style.FILL);
                // click: a warm flash over everything and a shock ring running out from the pill
                if (s > 3.55f && s < 4.4f) {
                    float u = (s - 3.55f) / 0.85f;
                    paint.setColor(0xFFFFDC8C);
                    paint.setAlpha((int) (0.35f * (1 - u) * (1 - u) * 255));
                    c.drawRect(0, 0, w, h, paint);
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(6 * k * (1 - u) + 1);
                    paint.setColor(0xFFFFE6A0);
                    paint.setAlpha((int) ((1 - u) * 255));
                    c.drawCircle(tx, ty, 20 * k + u * w * 0.45f, paint);
                    paint.setStyle(Paint.Style.FILL);
                }
                // golden rays turning behind the open pill, as from a treasure chest
                if (open > 0f) {
                    int save = c.save();
                    c.translate(tx, ty);
                    c.rotate((float) Math.toDegrees(s * 0.6f));
                    paint.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.ADD));
                    for (int i = 0; i < 14; i++) {
                        c.rotate(360f / 14f);
                        float len = w * 0.28f * open * (0.8f + 0.2f * (float) Math.sin(s * 5 + i));
                        if (len < 1f) continue;
                        paint.setShader(new android.graphics.LinearGradient(0, 0, len, 0,
                                ((int) (0.45f * open * 255) << 24) | 0xFFD76E, 0x00FFD76E, Shader.TileMode.CLAMP));
                        path.rewind();
                        path.moveTo(0, 0);
                        path.lineTo(len, -len * 0.06f);
                        path.lineTo(len, len * 0.06f);
                        path.close();
                        c.drawPath(path, paint);
                    }
                    paint.setShader(null);
                    paint.setXfermode(null);
                    c.restoreToCount(save);
                    // the golden glow over the open pill
                    paint.setColor(GOLD);
                    paint.setAlpha((int) (open * 77));
                    float gw = tw * (1f + open * 0.2f), gh = th * (1f + open * 0.2f);
                    c.drawRoundRect(tx - gw / 2f, ty - gh / 2f, tx + gw / 2f, ty + gh / 2f, gh / 2f, gh / 2f, paint);
                    paint.setAlpha(255);
                }
                // a fountain of glitter, with a little golden key now and then
                if (s > 3.7f && s < 5.8f) {
                    for (int i = 0; i < 9; i++) {
                        glitter.add(new float[]{tx + (random.nextFloat() - 0.5f) * tw * 0.6f, ty,
                                (random.nextFloat() - 0.5f) * 320 * k, -(60 + random.nextFloat() * 260) * k, 1f,
                                (1.5f + random.nextFloat() * 3f) * k, random.nextFloat() < 0.08f ? 1f : 0f, random.nextFloat() * 6f});
                    }
                }
            }
            Iterator<float[]> it = glitter.iterator();
            while (it.hasNext()) {
                float[] g = it.next();
                g[0] += g[2] * dt;
                g[1] += g[3] * dt;
                g[3] += 220 * k * dt;
                g[4] -= dt * 0.75f;
                if (g[4] <= 0f) {
                    it.remove();
                    continue;
                }
                if (g.length > 6 && g[6] > 0f) {   // a tiny key, tumbling
                    g[7] += dt * 5f;
                    int save = c.save();
                    c.translate(g[0], g[1]);
                    c.rotate((float) Math.toDegrees(g[7]));
                    c.scale(k * 0.4f, k * 0.4f);
                    drawKey(c, (int) (g[4] * 255));
                    c.restoreToCount(save);
                    continue;
                }
                paint.setColor(random.nextBoolean() ? 0xFFFFE082 : 0xFFFFFFFF);
                paint.setAlpha((int) (g[4] * 255));
                path.rewind();
                for (int j = 0; j < 8; j++) {
                    float rr = j % 2 == 1 ? g[5] * 0.35f : g[5] * 1.6f;
                    double a = j * Math.PI / 4;
                    float gx = g[0] + (float) Math.cos(a) * rr, gy = g[1] + (float) Math.sin(a) * rr;
                    if (j == 0) path.moveTo(gx, gy);
                    else path.lineTo(gx, gy);
                }
                path.close();
                c.drawPath(path, paint);
            }
            paint.setAlpha(255);
            say(c, "Alohomora", w / 2f, h * 0.22f, w * 0.042f, window(0f, 7.4f));
        }

        /** The golden key, bow at 0,0 and the bit to the right. */
        private void drawKey(Canvas c, int alpha) {
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(GOLD);
            paint.setAlpha(alpha);
            path.rewind();
            path.setFillType(Path.FillType.EVEN_ODD);
            path.addCircle(0, 0, 16, Path.Direction.CW);
            path.addCircle(0, 0, 7, Path.Direction.CW);
            c.drawPath(path, paint);
            path.setFillType(Path.FillType.WINDING);
            c.drawRect(14, -3.5f, 60, 3.5f, paint);
            c.drawRect(50, 3, 56, 13, paint);
            c.drawRect(38, 3, 44, 10, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2);
            paint.setColor(0xFF8D6E00);
            paint.setAlpha(alpha);
            c.drawCircle(0, 0, 16, paint);
            c.drawCircle(0, 0, 7, paint);
            c.drawRect(14, -3.5f, 60, 3.5f, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setAlpha(255);
        }

        private float surface(float x, float w, float h, float top, float s) {
            return top + (float) Math.sin(x / w * 12 + s * 3) * h * 0.012f + (float) Math.sin(x / w * 5 - s * 2) * h * 0.01f;
        }

        // ---- Nox and Lumos Maxima ----

        private void drawNox(Canvas c, float w, float h) {
            // Nox: the screen goes dark over 1.4 s (eased in) and stays dark until the light floods it at 6.2 s.
            float l = t - 4.6f;
            float dark = t < 1.4f ? (t / 1.4f) * (t / 1.4f) : l < 1.6f ? 1f : Math.max(0f, 1f - (l - 1.6f) / 0.5f);
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF030408);
            paint.setAlpha((int) (dark * 255));
            c.drawRect(0, 0, w, h, paint);
            paint.setAlpha(255);
            if (l > 0f) {
                float cx = w / 2f, cy = h * 0.45f;
                if (l < 1.9f) {
                    // Lumos Maxima: a point of light swells to a ball.
                    float grow = Math.min(1f, l / 1.6f), r = w * (0.015f + 0.06f * grow) * (1f + 0.05f * (float) Math.sin(l * 9));
                    paint.setShader(new RadialGradient(cx, cy, r * 3f, new int[]{0xFFFFFFF5, 0xE6FFF5D2, 0x59FFDC96, 0x00FFD28C},
                            new float[]{0f, 0.25f, 0.6f, 1f}, Shader.TileMode.CLAMP));
                    c.drawCircle(cx, cy, r * 3f, paint);
                }
                if (l >= 1.6f) {
                    // ...and floods the screen with a warm flash as the dark goes.
                    float u = Math.min(1f, (l - 1.6f) / 1.4f), big = w * (0.2f + u * 1.1f);
                    float a = u < 0.25f ? u / 0.25f : 1f - (u - 0.25f) / 0.75f;
                    paint.setShader(new RadialGradient(cx, cy, big, new int[]{((int) (a * 0xF2) << 24) | 0xFFFAEB,
                            ((int) (a * 0x99) << 24) | 0xFFF0C8, 0x00FFE6B4}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                    c.drawRect(0, 0, w, h, paint);
                }
                paint.setShader(null);
            }
            // "Nox" goes at 2.6 s: two seconds of plain black before Lumos Maxima.
            say(c, "Nox", w / 2f, h * 0.22f, w * 0.042f, window(0f, 2.6f));
            say(c, "Lumos Maxima", w / 2f, h * 0.22f, w * 0.042f, window(4.6f, 8.2f));
        }

        // ---- Reparo ----

        private void drawReparo(Canvas c, float w, float h) {
            float u = t - 0.9f;
            if (shot != null && u >= 0f && dock != null) drawShards(c, u);
            // The words last, in front of the flying shards.
            say(c, "Reparo", w / 2f, h * 0.22f, w * 0.042f, window(0f, 5.8f));
        }

        private void drawShards(Canvas c, float u) {
            float out = 0.9f, hold = 0.9f, back = 1.4f, k;
            if (u < out) {
                float v = u / out;
                k = 1f - (1f - v) * (1f - v) * (1f - v);
            } else if (u < out + hold) {
                k = 1f;
            } else {
                float v = Math.min(1f, (u - out - hold) / back);
                k = 1f - (v < 0.5f ? 4f * v * v * v : 1f - (float) Math.pow(-2f * v + 2f, 3) / 2f);
            }
            if (u < out + hold + back) {
                float wob = u > out && u < out + hold ? (float) Math.sin(u * 1000f / 180f) : 0f;
                int i = 0;
                for (Shard s : shards) {
                    c.save();
                    c.translate(dock.left + s.dx * k, dock.top + s.dy * k + wob * 3f * (i++ % 3 - 1));
                    c.rotate(s.rot * k, s.cx, s.cy);
                    c.clipPath(s.path);
                    c.drawBitmap(shot, 0, 0, null);
                    c.restore();
                }
            } else if (!sparkled) {
                // Whole again: a little golden glitter over the mended dock.
                sparkled = true;
                for (int n = 0; n < 40; n++) {
                    spark(dock.left + random.nextFloat() * dock.width(), dock.top + random.nextFloat() * dock.height(),
                            GOLD, 1, 1.5f);
                }
            }
        }

        // ---- Incendio ----

        private void drawIncendio(Canvas c, float w, float h, float k, float dt) {
            if (dock == null) return;
            if (flames.isEmpty()) {
                for (int i = 0; i < 34; i++) {
                    flames.add(new float[]{i / 33f, 0, random.nextFloat() * 100f, 0.7f + random.nextFloat() * 0.6f,
                            0.8f + random.nextFloat() * 0.5f});
                }
                for (int side = -1; side <= 1; side += 2) {
                    for (int i = 0; i < 5; i++) {
                        flames.add(new float[]{i / 5f, side, random.nextFloat() * 100f, 0.5f + random.nextFloat() * 0.4f,
                                0.7f + random.nextFloat() * 0.4f});
                    }
                }
            }
            float L = dock.left, T = dock.top, rw = dock.width(), rh = dock.height();
            float spread = Math.min(1f, Math.max(0f, (t - 0.9f) / 1.8f));
            float fade = t > 7f ? Math.max(0f, 1f - (t - 7f) / 1.6f) : 1f;
            float glow = spread * fade;
            if (glow > 0f) {
                // A soft oval of warm light over the dock's top edge, fading out on every side.
                float r = rw * 0.56f;
                c.save();
                c.translate(L + rw / 2f, T);
                c.scale(1f, rh * 0.9f / r);
                paint.setShader(new RadialGradient(0, 0, r, new int[]{((int) (0.34f * glow * 255) << 24) | 0xFF6E1E,
                        ((int) (0.18f * glow * 255) << 24) | 0xFF6E1E, 0x00FF6E1E}, new float[]{0f, 0.6f, 1f},
                        Shader.TileMode.CLAMP));
                c.drawCircle(0, 0, r, paint);
                c.restore();
                paint.setShader(null);
            }
            for (float[] f : flames) {
                float u = f[0], side = f[1], seed = f[2];
                float x, y, delay;
                boolean on;
                if (side == 0) {
                    x = L + rh * 0.25f + u * (rw - rh * 0.5f);
                    y = T + 1;
                    on = Math.abs(u - 0.5f) * 2f <= spread;
                    delay = Math.abs(u - 0.5f) * 1.8f;
                } else {
                    x = side < 0 ? L + 2 : L + rw - 2;
                    y = T + rh * 0.15f + u * rh * 0.7f;
                    on = spread >= 1f && (t - 2.7f) > u * 0.6f;
                    delay = 1.8f + u * 0.6f;
                }
                if (!on) continue;
                float life = Math.max(0f, Math.min(1f, (t - 0.9f - delay) / 0.4f));
                float flick = 0.75f + 0.25f * (float) Math.sin(t * 9 + seed) + 0.12f * (float) Math.sin(t * 23 + seed * 3);
                float hh = rh * 0.55f * f[3] * flick * life * fade, ww = rw / 20f * f[4];
                if (side == 0) {
                    flame(c, x, y, ww, hh, fade, seed);
                } else {
                    c.save();
                    c.translate(x, y);
                    c.rotate(side * 90f * 0.85f);
                    flame(c, 0, 0, ww * 0.8f, hh * 0.7f, fade, seed);
                    c.restore();
                }
                if (random.nextFloat() < 0.05f * fade) {
                    embers.add(new float[]{x + (random.nextFloat() - 0.5f) * ww, y - hh * 0.6f,
                            (random.nextFloat() - 0.5f) * 20f * k, -(30f + random.nextFloat() * 40f) * k, 1f,
                            (1f + random.nextFloat() * 1.5f) * k});
                }
            }
            Iterator<float[]> it = embers.iterator();
            while (it.hasNext()) {
                float[] p = it.next();
                p[0] += p[2] * dt;
                p[1] += p[3] * dt;
                p[4] -= dt;
                if (p[4] <= 0f) {
                    it.remove();
                    continue;
                }
                paint.setColor(0xFFFF0000 | (150 + Math.round(80 * p[4])) << 8 | 60);
                paint.setAlpha((int) (p[4] * 255));
                c.drawCircle(p[0], p[1], p[5], paint);
            }
            paint.setAlpha(255);
            say(c, "Incendio", w / 2f, h * 0.22f, w * 0.042f, window(0f, 9.8f));
        }

        /** One tongue of flame standing on x, y: orange at the foot, pale yellow at the tip, with a bright core. */
        private void flame(Canvas c, float x, float y, float w, float h, float a, float seed) {
            if (h <= 1f) return;
            float sway = (float) Math.sin(t * 7 + seed) * w * 0.35f + (float) Math.sin(t * 13 + seed * 2) * w * 0.15f;
            int al = (int) (a * 255);
            paint.setShader(new android.graphics.LinearGradient(0, y, 0, y - h,
                    new int[]{((int) (0.85f * al) << 24) | 0xFF5A14, ((int) (0.8f * al) << 24) | 0xFFA028,
                            ((int) (0.55f * al) << 24) | 0xFFDC78, 0x00FFF0C8},
                    new float[]{0f, 0.35f, 0.75f, 1f}, Shader.TileMode.CLAMP));
            path.reset();
            path.moveTo(x - w / 2f, y);
            path.cubicTo(x - w * 0.7f, y - h * 0.45f, x + sway - w * 0.2f, y - h * 0.7f, x + sway, y - h);
            path.cubicTo(x + sway + w * 0.2f, y - h * 0.7f, x + w * 0.7f, y - h * 0.45f, x + w / 2f, y);
            path.close();
            c.drawPath(path, paint);
            paint.setShader(new android.graphics.LinearGradient(0, y, 0, y - h * 0.55f, ((int) (0.7f * al) << 24) | 0xFFFAD2,
                    0x00FFFAD2, Shader.TileMode.CLAMP));
            c.drawOval(x + sway * 0.3f - w * 0.18f, y - h * 0.18f - h * 0.22f, x + sway * 0.3f + w * 0.18f,
                    y - h * 0.18f + h * 0.22f, paint);
            paint.setShader(null);
        }

        // ---- Golden snitch ----

        /** The snitch's route (fractions of the screen) and how long it is on screen: new each time. */
        private float[][] pts;
        float snitchSeconds;

        /** A fresh zig-zag: in at one side, a turn about every 1.2 s anywhere on screen, out at the other side. */
        void newRoute(float[] visit) {
            snitchSeconds = 4f + random.nextFloat() * 5f;
            int turns = Math.max(3, Math.round(snitchSeconds / 1.1f));
            boolean ltr = random.nextBoolean();
            pts = new float[turns + 2][];
            pts[0] = new float[]{ltr ? -0.05f : 1.05f, 0.1f + random.nextFloat() * 0.6f};
            boolean high = random.nextBoolean();
            for (int i = 1; i <= turns; i++) {
                // Big zig-zags over the whole screen: anywhere across, and up high and down low by turns.
                float y = high ? 0.06f + random.nextFloat() * 0.34f : 0.5f + random.nextFloat() * 0.4f;
                high = !high;
                pts[i] = new float[]{0.05f + random.nextFloat() * 0.9f, y};
            }
            pts[turns + 1] = new float[]{ltr ? 1.05f : -0.05f, 0.1f + random.nextFloat() * 0.6f};
            // One turn, somewhere along the way, right on a dock tile or the clock pill.
            if (visit != null) pts[1 + random.nextInt(turns)] = visit;
        }

        boolean snitchShown() {
            return pts != null && t < snitchSeconds;
        }

        private void drawSnitchSpell(Canvas c, float w, float h, float k) {
            if (!caught) {
                if (pts == null || t >= snitchSeconds) return;
                int n = pts.length - 1;
                float u = Math.min(t / snitchSeconds, 0.9999f) * n;
                int i = (int) u;
                float f = u - i, e = f * f * (3 - 2 * f);
                sx = (pts[i][0] + (pts[i + 1][0] - pts[i][0]) * e) * w + (float) Math.sin(t * 13) * 6 * k / 1.3f;
                sy = (pts[i][1] + (pts[i + 1][1] - pts[i][1]) * e) * h + (float) Math.cos(t * 11) * 5 * k / 1.3f;
                snitch(c, sx, sy, k, t * 20f);
                spark(sx, sy, 0xCCFFDC78, 1, 0.4f);
            } else {
                float age = t - caughtAt;
                float a = age < 0.6f ? age / 0.6f : age > 2.9f ? Math.max(0f, 1f - (age - 2.9f) / 0.6f) : 1f;
                say(c, "150 Punkte für Gryffindor!", w / 2f, h * 0.40f, w * 0.042f, a);
            }
        }

        private void snitch(Canvas c, float x, float y, float s, float ph) {
            drawSnitch(c, paint, path, x, y, s, ph);
        }
    }

    /** The golden snitch at x, y: a gold ball with two fluttering wings, on a 900-wide grid times s. */
    static void drawSnitch(Canvas c, Paint paint, Path path, float x, float y, float s, float ph) {
        c.save();
        c.translate(x, y);
        c.scale(s, s);
        float f = (float) Math.sin(ph * 3);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xD9FFFFF0);
        for (int d = -1; d <= 1; d += 2) {
            c.save();
            c.scale(d, 1);
            c.rotate((float) Math.toDegrees(-0.3f + f * 0.5f));
            path.reset();
            path.moveTo(6, -2);
            path.quadTo(26, -16, 40, -8);
            path.quadTo(28, -2, 6, 2);
            path.close();
            c.drawPath(path, paint);
            c.restore();
        }
        paint.setShadowLayer(14f, 0f, 0f, 0xE6FFD250);
        paint.setShader(new RadialGradient(-2, -3, 9, new int[]{0xFFFFF3B0, GOLD, 0xFF8A6410},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(0, 0, 8, paint);
        paint.setShader(null);
        paint.clearShadowLayer();
        c.restore();
    }

    /** One fly-by at a time over an app. */
    private static View flying;

    /**
     * An app in front (parents' mode): the snitch darts once across the screen in about 2.5 s, over the app, in an
     * accessibility overlay that takes no keys and no touches, then goes.
     */
    static void flyBy(android.accessibilityservice.AccessibilityService service) {
        if (flying != null) return;
        android.view.WindowManager wm = service.getSystemService(android.view.WindowManager.class);
        if (wm == null) return;
        Random random = new Random();
        // 3 to 6 s on screen, zig-zagging anywhere: in at one side, a turn about every second, out at the other.
        final float seconds = 3f + random.nextFloat() * 3f;
        boolean ltr = random.nextBoolean();
        int turns = Math.max(2, Math.round(seconds));
        final float[][] route = new float[turns + 2][];
        route[0] = new float[]{ltr ? -0.06f : 1.06f, 0.1f + random.nextFloat() * 0.7f};
        boolean high = random.nextBoolean();
        for (int i = 1; i <= turns; i++) {
            route[i] = new float[]{0.05f + random.nextFloat() * 0.9f,
                    high ? 0.06f + random.nextFloat() * 0.38f : 0.5f + random.nextFloat() * 0.42f};
            high = !high;
        }
        route[turns + 1] = new float[]{ltr ? 1.06f : -0.06f, 0.1f + random.nextFloat() * 0.7f};
        final float[] now = {0f};
        View fly = new View(service) {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Path path = new Path();
            private final List<float[]> sparks = new ArrayList<>();
            private float lastT;

            @Override
            protected void onDraw(Canvas c) {
                float t = now[0];
                float w = getWidth(), h = getHeight(), k = w / 900f;
                float dt = Math.max(0f, Math.min(0.1f, t - lastT));
                lastT = t;
                float u = t / seconds;
                float v = Math.min(u, 0.9999f) * (route.length - 1);
                int i0 = (int) v;
                float f = v - i0, e = f * f * (3 - 2 * f);
                float x = (route[i0][0] + (route[i0 + 1][0] - route[i0][0]) * e) * w + (float) Math.sin(t * 13) * 5 * k;
                float y = (route[i0][1] + (route[i0 + 1][1] - route[i0][1]) * e) * h + (float) Math.cos(t * 11) * 4 * k;
                if (u < 1f) {
                    for (int i = 0; i < 2; i++) {
                        sparks.add(new float[]{x, y, (random.nextFloat() - 0.5f) * 16f * k,
                                (random.nextFloat() * 12f + 4f) * k, 1f, (random.nextFloat() * 2f + 1f) * k});
                    }
                }
                Iterator<float[]> it = sparks.iterator();
                paint.setShader(null);
                paint.setStyle(Paint.Style.FILL);
                while (it.hasNext()) {
                    float[] p = it.next();
                    p[0] += p[2] * dt;
                    p[1] += p[3] * dt;
                    p[4] -= dt * 1.4f;
                    if (p[4] <= 0f) {
                        it.remove();
                        continue;
                    }
                    paint.setColor(0xFFFFDC78);
                    paint.setAlpha((int) (p[4] * 0xCC));
                    c.drawCircle(p[0], p[1], p[5], paint);
                }
                paint.setAlpha(255);
                if (u < 1f) drawSnitch(c, paint, path, x, y, k, t * 20f);
            }
        };
        android.view.WindowManager.LayoutParams lp = new android.view.WindowManager.LayoutParams(
                android.view.WindowManager.LayoutParams.MATCH_PARENT, android.view.WindowManager.LayoutParams.MATCH_PARENT,
                android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                android.graphics.PixelFormat.TRANSLUCENT);
        try {
            wm.addView(fly, lp);
        } catch (RuntimeException e) {
            return;
        }
        flying = fly;
        // The snitch is gone after its seconds; its last sparks fade for another 0.7 s.
        ValueAnimator clock = ValueAnimator.ofFloat(0f, seconds + 0.7f);
        clock.setDuration((long) ((seconds + 0.7f) * 1000));
        clock.setInterpolator(new LinearInterpolator());
        clock.addUpdateListener(a -> {
            now[0] = (float) a.getAnimatedValue();
            fly.invalidate();
        });
        clock.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                try {
                    wm.removeView(fly);
                } catch (RuntimeException ignored) {
                    // already gone with the service
                }
                flying = null;
            }
        });
        clock.start();
    }
}
