package com.gathin.tvhome;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.input.InputManager;
import android.media.AudioManager;
import android.media.tv.TvContract;
import android.media.tv.TvInputManager;
import android.net.Uri;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.UserManager;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.provider.Settings;
import android.service.dreams.DreamService;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.InputDevice;
import android.view.WindowManager;
import android.widget.TextView;
import android.view.KeyEvent;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityEvent;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Toast;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Locale;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Sends the remote's Home button to this launcher on remotes that emit KEYCODE_ALL_APPS for Home
 * (Xiaomi sticks and boxes). Android TV 9 routes that key only to the system-image launcher, so once
 * the stock launcher is disabled the button does nothing. Every other key passes through untouched.
 *
 * With stock_home_redirect set, it also sends the stock launcher's home screen back here, for firmware that turns
 * that launcher on again after it was disabled (XGIMI's xrmservice does, on its own remote keys), or that cannot be
 * disabled at all, and a short press of Home opens this launcher even when the stock home is already on screen.
 *
 * With power_on_home set, a Live TV window (live_tv_package) that the firmware opens by itself at power-on is sent
 * back here too, until the first key press after boot or after the screen turns on (Changhong / Homwee boards).
 * With power_on_home_always set, Home comes up at every power-on whatever is in front, for TVs that resume their
 * last source: a Philips back on an HDMI input sends no window event until the input has a picture.
 *
 * With home_long_press_home set, it takes every Home press, so one held past the long-press timeout opens this launcher
 * instead of Android's ALL_APPS action, which nothing answers once the stock launcher is disabled (Philips TPM191E).
 *
 * Enable over adb:
 *   settings put secure enabled_accessibility_services com.gathin.tvhome/.HomeKeyService
 *   settings put secure accessibility_enabled 1
 */
public class HomeKeyService extends AccessibilityService {

    /** restore_key_services was on when the config was read: this helper is noted for ServiceRepair. */
    private boolean repairRecord;
    /** Remote buttons that should open Settings (config.xml, settings_key_scancodes and settings_key_keycodes). */
    private int[] settingsScancodes = new int[0];
    private int[] settingsKeycodes = new int[0];
    private boolean settingsPanel;
    private boolean settingsClearTask;
    /** consume_volume_keys: Volume Up/Down go to VolumeKeys instead of on to the firmware. */
    private boolean consumeVolumeKeys;
    /** app_keys, the same maps InputKeyService reads, for setups that run only this service. */
    private Map<Integer, String> appKeys = Collections.emptyMap();
    private Map<Integer, String> appScancodes = Collections.emptyMap();
    private Map<Integer, String> holdAppKeys = Collections.emptyMap();
    private Map<Integer, String> holdAppScancodes = Collections.emptyMap();
    /** kids_apps is set, so kids mode can be on (Kids). */
    private boolean kidsConfigured;
    /** In kids mode, windows of any other package send the TV back to Home: the kids' apps, Home, system UI, keyboards, screensavers. */
    private final Set<String> kidsAllowed = new HashSet<>();
    /**
     * kids_inputs (a games console's HDMI port): while one has a signal, the TV's input player may show it, but not
     * its input picker; when the signal goes, back to Home. kidsInputPlayer is the package that shows TV inputs.
     */
    private final Set<String> kidsInputs = new HashSet<>();
    private final Set<String> inputPickers = new HashSet<>();
    private final Set<String> kidsApps = new HashSet<>();
    // ---- kids_time (KidsTime) ---------------------------------------------------------------------

    /** The config read at connect, for KidsTime's starting limits; null until then. */
    private Config config;
    private final Handler timeHandler = new Handler(Looper.getMainLooper());
    private final Runnable timeTick = new Runnable() {
        @Override
        public void run() {
            tickKidsTime();
            timeHandler.postDelayed(this, KidsTime.TICK_MS);
        }
    };
    /** Kids time ran out: KidsTime.STANDBY_MS on the notice, then standby (rechecked then, parents may have added time). */
    private final Runnable timeSleep = new Runnable() {
        @Override
        public void run() {
            timeSleepPending = false;
            PowerManager power = getSystemService(PowerManager.class);
            if (power != null && power.isInteractive() && Kids.on(HomeKeyService.this) && timeBlocked() && !hdmiBypassing && !standbyHeld
                    && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
            }
        }
    };
    private boolean timeSleepPending, timeWarned, timeSentHome;
    /** The parents' break (KidsTime.pauseAt) whose "1 more minute" notice has shown. */
    private long pauseAnnounced;
    /** The parents' PIN or menu is open on Home: no standby meanwhile, and a fresh STANDBY_MS once it closes. */
    private boolean standbyHeld;
    /** The last COUNTDOWN_MS before a break or the end for today, counted down at the top; null while none shows. */
    private static final long COUNTDOWN_MS = 30_000L;
    private TextView countdown;
    /** When the countdown reaches 0 (wall clock); 0: none planned. Only the clock limit counts on Home too. */
    private long countdownEnd;
    private boolean countdownClock;
    private final Runnable countdownStep = new Runnable() {
        @Override
        public void run() {
            long rest = countdownEnd - System.currentTimeMillis();
            if (rest <= 0 || (!countdownClock && (!watchingKids || dreaming))) {
                boolean due = rest <= 0;
                stopCountdown();
                // Count now rather than at the next tick, so the stop notice follows the 0 at once.
                if (due) {
                    timeHandler.removeCallbacks(timeTick);
                    timeHandler.post(timeTick);
                }
                return;
            }
            int seconds = (int) ((rest + 999) / 1000);
            // Just the seconds: the kids can read a number, not the sentence around it.
            String text = String.valueOf(seconds);
            if (countdown == null) {
                countdown = noticeView(text);
                countdown.setTextSize(48f);
                WindowManager wm = getSystemService(WindowManager.class);
                try {
                    if (wm == null) throw new IllegalStateException();
                    wm.addView(countdown, noticeParams());
                } catch (RuntimeException notNow) {
                    countdown = null;
                }
            } else {
                countdown.setText(text);
            }
            timeHandler.postDelayed(this, rest - (seconds - 1) * 1000L);
        }
    };
    /** A kids' app or the console (kids_inputs) is in front: the time that counts. Set by the window events. */
    private boolean watchingKids;
    /** The screensaver is on, over a paused kids' app too: no screen time meanwhile (ACTION_DREAMING_*). */
    private boolean dreaming;
    private BroadcastReceiver timeScreenReceiver;
    private final java.util.concurrent.ExecutorService poster = java.util.concurrent.Executors.newSingleThreadExecutor();
    private String lastPosted = "";
    private long lastPostedAt;

    private void watchKidsTime() {
        timeHandler.removeCallbacks(timeTick);
        if (timeScreenReceiver != null) unregisterReceiver(timeScreenReceiver);
        timeScreenReceiver = null;
        if (!kidsConfigured || config == null || !config.kidsTime) return;
        timeScreenReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                // Count from now on; a TV switched on with the time used up shows the notice again.
                timeSentHome = false;
                timeHandler.removeCallbacks(timeTick);
                timeHandler.post(timeTick);
            }
        };
        IntentFilter screen = new IntentFilter(Intent.ACTION_SCREEN_ON);
        screen.addAction(Intent.ACTION_SCREEN_OFF);
        registerReceiver(timeScreenReceiver, screen);
        timeHandler.post(timeTick);
    }

    /** True while kids mode's time stops the kids: a break, the day used up, or outside the hours. */
    /** Kids mode: an app that plays no sound and gets no key for this long goes back to the kids' Home. */
    private static final long APP_IDLE_MS = 5 * 60_000L;
    private long lastKeyAt, kidsAppSoundAt;

    /** Checked with the screen time tick: a paused KiKA or unicorn video doesn't sit on screen for hours. */
    private void checkKidsAppIdle(boolean kids, boolean screenOn) {
        long now = SystemClock.elapsedRealtime();
        AudioManager audio = getSystemService(AudioManager.class);
        if (!kids || !screenOn || !watchingKids || showingKidsInput || hdmiBypassing
                || audio != null && audio.isMusicActive()) {
            kidsAppSoundAt = now;
            return;
        }
        if (now - Math.max(kidsAppSoundAt, lastKeyAt) >= APP_IDLE_MS) {
            kidsAppSoundAt = now;
            goHome();   // where kids_idle_off takes over
        }
    }

    /**
     * Kids mode never shows the screensaver: an invisible overlay keeps the screen on. kids_idle_off (Home) and
     * checkKidsAppIdle (a paused app) end the evening instead.
     */
    private View awake;
    /** Kids mode switched on or off (Kids.set): the screen keeps awake, or may sleep, at once. */
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener kidsSwitch = (prefs, key) -> {
        PowerManager power = getSystemService(PowerManager.class);
        keepAwake(Kids.on(this) && power != null && power.isInteractive());
    };

    private void keepAwake(boolean on) {
        WindowManager wm = getSystemService(WindowManager.class);
        if (wm == null || on == (awake != null)) return;
        if (on) {
            View v = new View(this);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(1, 1,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                    PixelFormat.TRANSLUCENT);
            try {
                wm.addView(v, lp);
                awake = v;
            } catch (RuntimeException notNow) {
                // tried again with the next tick
            }
        } else {
            try {
                wm.removeView(awake);
            } catch (RuntimeException gone) {
                // already removed
            }
            awake = null;
        }
    }

    private boolean timeBlocked() {
        if (config == null || !config.kidsTime || !kidsConfigured) return false;
        KidsTime t = KidsTime.load(this, config);
        return t.block(KidsTime.Moment.of(System.currentTimeMillis())) != KidsTime.Block.NONE;
    }

    private void tickKidsTime() {
        if (config == null || !config.kidsTime || !kidsConfigured) return;
        PowerManager power = getSystemService(PowerManager.class);
        boolean screenOn = power != null && power.isInteractive();
        boolean kids = Kids.on(this);
        keepAwake(kids && screenOn);
        checkKidsAppIdle(kids, screenOn);
        KidsTime t = KidsTime.load(this, config);
        KidsTime.Moment m = KidsTime.Moment.of(System.currentTimeMillis());
        // The console going off ends its turn even before Home's window shows up.
        if (watchingKids && showingKidsInput && !kidsInputOn()) watchingKids = false;
        t.tick(m, screenOn && kids && watchingKids && !dreaming);
        t.save(this);
        KidsTime.Block block = t.block(m);
        if (kids && screenOn && block != KidsTime.Block.NONE && !hdmiBypassing) {
            stopCountdown();
            // Home shows why (MainActivity); the TV goes to standby a while later.
            if (!timeSentHome) goHome();
            timeSentHome = true;
            timeWarned = false;
            if (!timeSleepPending && !standbyHeld) {
                timeSleepPending = true;
                timeHandler.postDelayed(timeSleep, KidsTime.STANDBY_MS);
                // Home counts down to this (MainActivity's out-of-time notice).
                getSharedPreferences(KidsTime.PREFS, MODE_PRIVATE).edit()
                        .putLong(KidsTime.SLEEP_AT, System.currentTimeMillis() + KidsTime.STANDBY_MS).apply();
            }
        } else {
            timeSentHome = false;
            // Unlocked, the break ended or parents added time: the standby planned for the old notice is off.
            if (timeSleepPending) {
                timeHandler.removeCallbacks(timeSleep);
                timeSleepPending = false;
                getSharedPreferences(KidsTime.PREFS, MODE_PRIVATE).edit().remove(KidsTime.SLEEP_AT).apply();
            }
            long left = t.leftMs(m);
            // Not over the Apple TV that switched the TV on (kids_hdmi_wake_bypass), and not once time is up.
            // A break the parents just asked for (?pause_in) is announced at once, whatever "warn" says.
            boolean asked = t.pauseAt != 0 && left == t.askedPauseLeftMs(m);
            if (kids && screenOn && !hdmiBypassing && block == KidsTime.Block.NONE && asked && t.pauseAt != pauseAnnounced) {
                pauseAnnounced = t.pauseAt;
                showTimeNotice(timeNotice(t, m, left));
                timeWarned = true;
            } else if (kids && screenOn && !hdmiBypassing && block == KidsTime.Block.NONE && t.warn > 0 && left <= t.warn * 60_000L) {
                if (!timeWarned) showTimeNotice(timeNotice(t, m, left));
                timeWarned = true;
            } else {
                timeWarned = false;
            }
            // The clock and the parents' break run on Home too; the day's and the sitting's minutes only while the kids watch.
            boolean clock = left == t.windowLeftMs(m) || asked;
            if (kids && screenOn && !hdmiBypassing && left <= 2 * KidsTime.TICK_MS && (clock || (watchingKids && !dreaming))) {
                planCountdown(t, m, left, clock);
            } else {
                stopCountdown();
            }
        }
        postTimeStatus(t, m, kids, screenOn);
    }

    /** Counts down the last COUNTDOWN_MS before what stops the kids, starting at once when less is left. */
    private void planCountdown(KidsTime t, KidsTime.Moment m, long left, boolean clock) {
        long end = m.millis + left;
        if (clock && t.extraUntil - m.millis < left) {
            // The minute of the day is whole minutes; "until" is exactly on the minute.
            java.util.Calendar c = java.util.Calendar.getInstance();
            c.setTimeInMillis(m.millis);
            c.set(java.util.Calendar.HOUR_OF_DAY, 0);
            c.set(java.util.Calendar.MINUTE, 0);
            c.set(java.util.Calendar.SECOND, 0);
            c.set(java.util.Calendar.MILLISECOND, 0);
            c.add(java.util.Calendar.MINUTE, t.until);
            end = Math.min(end, c.getTimeInMillis());
        }
        countdownClock = clock;
        // A little after the end, so the count that follows finds the time up.
        countdownEnd = end + 300;
        if (countdown != null) return;
        timeHandler.removeCallbacks(countdownStep);
        timeHandler.postDelayed(countdownStep, Math.max(0, countdownEnd - System.currentTimeMillis() - COUNTDOWN_MS));
    }

    private void stopCountdown() {
        timeHandler.removeCallbacks(countdownStep);
        countdownEnd = 0;
        if (countdown == null) return;
        WindowManager wm = getSystemService(WindowManager.class);
        try {
            if (wm != null) wm.removeView(countdown);
        } catch (RuntimeException gone) {
            // already removed
        }
        countdown = null;
    }

    private String timeNotice(KidsTime t, KidsTime.Moment m, long left) {
        int minutes = (int) Math.max(1, (left + 59_999L) / 60_000L);
        if (left == t.sessionLeftMs(m) || left == t.askedPauseLeftMs(m)) {
            return getResources().getQuantityString(R.plurals.kids_time_notice_break, minutes, minutes);
        }
        if (left == t.dayLeftMs(m)) return getResources().getQuantityString(R.plurals.kids_time_notice_day, minutes, minutes);
        return getResources().getQuantityString(R.plurals.kids_time_notice_late, minutes, minutes);
    }

    /** A notice at the top of the screen, over whatever app is open, for 12 seconds. */
    private void showTimeNotice(String text) {
        showTimeNotice(text, 12_000L);
    }

    /** The same, for as long as given (the console's "Kids mode!" stays 15 s). */
    private void showTimeNotice(String text, long showMs) {
        WindowManager wm = getSystemService(WindowManager.class);
        if (wm == null) return;
        TextView v = noticeView(text);
        try {
            wm.addView(v, noticeParams());
        } catch (RuntimeException notNow) {
            return;
        }
        timeHandler.postDelayed(() -> {
            try {
                wm.removeView(v);
            } catch (RuntimeException gone) {
                // already removed
            }
        }, showMs);
    }

    /** The notices' look: white text on a rounded blue pill. */
    private TextView noticeView(String text) {
        float dp = getResources().getDisplayMetrics().density;
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextColor(0xFFFFFFFF);
        v.setTextSize(24f);
        int pad = Math.round(20 * dp);
        v.setPadding(pad, pad / 2, pad, pad / 2);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xE6203A5C);
        bg.setCornerRadius(24 * dp);
        v.setBackground(bg);
        return v;
    }

    /** At the top of the screen, over whatever app is open, never taking the focus. */
    private WindowManager.LayoutParams noticeParams() {
        float dp = getResources().getDisplayMetrics().density;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.y = Math.round(48 * dp);
        return lp;
    }

    /** kids_time_webhook: the status as JSON, when it changed or every ten minutes while the TV is on. */
    private void postTimeStatus(KidsTime t, KidsTime.Moment m, boolean kids, boolean screenOn) {
        String url = config.kidsTimeWebhook;
        if (url.isEmpty() || !screenOn) return;
        KidsTime.Block block = t.block(m);
        String status = block == KidsTime.Block.LOCKED ? "gesperrt" : !kids ? "kindermodus_aus"
                : t.unlimited && t.day == m.day ? "ohne_limit"
                : block == KidsTime.Block.PAUSE ? "pause" : block == KidsTime.Block.DAY_USED ? "aufgebraucht"
                : block == KidsTime.Block.OUTSIDE ? "ausserhalb" : "frei";
        // "Today": the day's minutes, but no later than the clock allows ("until", or past it with added time).
        // Whole minutes rounded up, as Home shows them ("Noch 25 Minuten" with 24:30 left).
        long left = t.leftMs(m), day = Math.min(t.dayLeftMs(m), t.windowLeftMs(m));
        String json = String.format(Locale.ROOT,
                "{\"kids\":%b,\"status\":\"%s\",\"left\":%d,\"day_left\":%d,\"used\":%d,\"allowance\":%d,"
                        + "\"pause_until\":\"%s\",\"from\":\"%s\",\"until\":\"%s\",\"weekday\":%d,\"weekend\":%d,"
                        + "\"session\":%d,\"break\":%d}",
                kids, status, left == Long.MAX_VALUE ? 999 : (left + 59_999L) / 60_000L, day == Long.MAX_VALUE ? 999 : (day + 59_999L) / 60_000L,
                (t.day == m.day ? t.usedMs : 0) / 60_000L, t.allowanceMinutes(m) + (t.day == m.day ? t.bonusMs : 0) / 60_000L,
                block == KidsTime.Block.PAUSE ? KidsTime.clock(KidsTime.Moment.of(t.pauseUntil).minuteOfDay) : "",
                KidsTime.clock(t.from), KidsTime.clock(t.until), t.weekday, t.weekend, t.session, t.pause);
        // A PIN the parents changed on the TV rides along until Home Assistant has taken it (digits only, no escaping).
        String pin = Kids.pinToReport(this);
        if (pin != null) json = json.substring(0, json.length() - 1) + ",\"pin\":\"" + pin + "\"}";
        final String body = json;
        long now = SystemClock.elapsedRealtime();
        if (json.equals(lastPosted) && now - lastPostedAt < 10 * 60_000L) return;
        lastPosted = json;
        lastPostedAt = now;
        poster.execute(() -> {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(5000);
                c.setReadTimeout(5000);
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream out = c.getOutputStream()) {
                    out.write(body.getBytes(StandardCharsets.UTF_8));
                }
                int code = c.getResponseCode();
                if (pin != null && code >= 200 && code < 300) Kids.pinReported(this, pin);
            } catch (IOException | RuntimeException unreachable) {
                lastPosted = "";   // try again next tick
            } finally {
                if (c != null) c.disconnect();
            }
        });
    }

    /** Screen on and off times (elapsedRealtime), for device_keys' power: the press that woke the TV doesn't send it back. */
    private long screenOnAt, screenOffAt;
    private boolean powerKeyWoke;
    private BroadcastReceiver screenStateReceiver;
    /**
     * wake_devices: remotes that drop their Bluetooth link while the TV sleeps and lose the press that brings it back
     * (the Fire TV Remote). When one connects again with the screen off, Home turns the screen on.
     */
    private final Set<String> wakeDevices = new HashSet<>();
    private InputManager inputs;
    private final InputManager.InputDeviceListener wakeListener = new InputManager.InputDeviceListener() {
        @Override
        public void onInputDeviceAdded(int deviceId) {
            InputDevice device = InputDevice.getDevice(deviceId);
            PowerManager power = getSystemService(PowerManager.class);
            if (device == null || !wakeDevices.contains(device.getName()) || power == null || power.isInteractive()) return;
            startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(getPackageName())
                    .putExtra(MainActivity.EXTRA_WAKE, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }

        @Override
        public void onInputDeviceRemoved(int deviceId) {
        }

        @Override
        public void onInputDeviceChanged(int deviceId) {
        }
    };
    /** device_keys: "device name|keycode|action" for one remote only, e.g. a second remote without volume keys. */
    private final Map<String, String> deviceKeys = new java.util.HashMap<>();
    /** scancode_devices: the remotes the scancode maps are for; empty means every input device. */
    private final Set<String> scancodeDevices = new HashSet<>();
    /**
     * kids_hdmi_wake_bypass: the TV switched on by a device over HDMI-CEC (the Apple TV's own remote) shows that
     * device even in kids mode, with no limits, until Home or a kids' app comes back. It counts as that when the
     * input player comes up within 30 s of the screen going on, with no key pressed on the TV's remotes since and
     * the console (kids_inputs) off. Kids mode goes back to Home whenever the screen goes off, so a TV switched on with
     * its own remote starts on Home, not on the input it showed last.
     */
    private boolean hdmiWakeBypass, hdmiBypassing, keySinceScreenOn;
    /** The last wake came over HDMI-CEC (a device's remote), not from the TV's own remotes. */
    private boolean hdmiWoke;
    private long screenOnSince;
    private BroadcastReceiver bypassScreenReceiver;
    /** kids_on_standby: switches kids mode on each time the screen goes off, so the TV always comes back on in it. */
    private BroadcastReceiver kidsOnStandbyReceiver;
    /** parents_from–parents_until: on and off in that time, the TV switches to the parents' mode. */
    private BroadcastReceiver parentsTimeReceiver;

    private boolean parentsTime() {
        return config != null && KidsTime.load(this, config).parentsTime(KidsTime.Moment.of(System.currentTimeMillis()));
    }
    /** kids_idle_off: the kids' Home on screen with no app started; the TV goes to standby when it runs out. */
    private final Runnable idleOff = new Runnable() {
        @Override
        public void run() {
            if (!idleOffApplies()) return;
            // The parents' PIN or menu is open: try again later.
            if (standbyHeld) {
                scheduleIdleOff();
                return;
            }
            performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
        }
    };
    /** When the scheduled kids_idle_off runs (wall clock), for Home's countdown. */
    private long idleOffDue;
    // Nothing is cancelled when the parents take over (PIN, Apple TV): the notice asks the same questions as idleOff.
    private final Runnable idleOffNotice = () -> {
        if (!idleOffApplies() || standbyHeld) return;
        // On the kids' Home: in its own screen time line, not as a pill squeezed in at the top.
        if (!MainActivity.showIdleOff(idleOffDue)) showTimeNotice(getString(R.string.kids_time_stop_standby), IDLE_NOTICE_MS);
    };

    /** Still the kids' Home, on screen, with nothing started: kids_idle_off may go ahead. */
    private boolean idleOffApplies() {
        PowerManager power = getSystemService(PowerManager.class);
        return power != null && power.isInteractive() && Kids.on(this) && !watchingKids && !showingKidsInput
                && !hdmiBypassing;
    }
    private static final long IDLE_NOTICE_MS = 30_000L;
    private BroadcastReceiver idleScreenReceiver, dreamReceiver;

    /** Starts (or restarts) kids_idle_off's count; nothing when it is 0. */
    private void scheduleIdleOff() {
        cancelIdleOff();
        if (config == null || !kidsConfigured) return;
        int minutes = KidsTime.load(this, config).idleOff;
        if (minutes <= 0) return;
        long ms = minutes * 60_000L;
        idleOffDue = System.currentTimeMillis() + ms;
        handler.postDelayed(idleOff, ms);
        if (ms > IDLE_NOTICE_MS) handler.postDelayed(idleOffNotice, ms - IDLE_NOTICE_MS);
    }

    /**
     * The kids' Home came to the front. Window events say so too, but none comes for a Home that was already up
     * when this service (re)connected, after an update or a force stop, and then the TV stayed on for hours.
     */
    /** A tvhome://time link changed the screen time: tell Home Assistant now, not at the next 30 s tick. */
    static void timeChanged() {
        HomeKeyService service = running;
        if (service != null) service.timeHandler.post(service::tickKidsTime);
    }

    static void homeInFront() {
        HomeKeyService service = running;
        if (service == null || !service.kidsConfigured || !Kids.on(service)) return;
        PowerManager power = service.getSystemService(PowerManager.class);
        if (power == null || !power.isInteractive()) return;
        service.watchingKids = false;
        service.showingKidsInput = false;
        service.scheduleIdleOff();
    }

    /**
     * Package of the last other app whose activity came to the front, so Home can focus its tile when the Home key
     * leaves it (MainActivity.takeLeftApp). Keyboards don't count.
     */
    private static volatile String leftApp;

    private void noteLeftApp(AccessibilityEvent event) {
        CharSequence p = event.getPackageName(), c = event.getClassName();
        if (p == null || c == null) return;
        String pkg = p.toString();
        if (pkg.equals(getPackageName()) || "android".equals(pkg) || "com.android.systemui".equals(pkg)) return;
        // Not only activities: Plex reports its windows as android.widget.FrameLayout. Keyboards are left out.
        InputMethodManager ime = getSystemService(InputMethodManager.class);
        if (ime != null) for (InputMethodInfo m : ime.getEnabledInputMethodList()) if (pkg.equals(m.getPackageName())) return;
        leftApp = pkg;
    }

    /** The app left for Home, once; null when none is known (HomeKeyService off, or already taken). */
    static String takeLeftApp() {
        String pkg = leftApp;
        leftApp = null;
        return pkg;
    }

    private void cancelIdleOff() {
        handler.removeCallbacks(idleOff);
        handler.removeCallbacks(idleOffNotice);
        MainActivity.cancelIdleOff();
    }

    /** kids_playlist: the videos are fetched while the screen is off (KidsVideos). */
    private BroadcastReceiver kidsVideosReceiver;

    /** kids_volume_max, or -1; and the receivers that hold it and put kids_volume back each time the TV comes on. */
    private int kidsVolumeMax = -1;
    private BroadcastReceiver kidsScreenOnReceiver, volumeReceiver;
    /** The system's broadcast after any volume change (AudioManager.VOLUME_CHANGED_ACTION, not in the public SDK). */
    private static final String VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION";
    private String kidsInputPlayer;
    private TvInputManager tvInputs;
    /** The last window in kids mode was the input player showing a kids input. */
    private boolean showingKidsInput;
    private final TvInputManager.TvInputCallback kidsInputCallback = new TvInputManager.TvInputCallback() {
        @Override
        public void onInputStateChanged(String inputId, int state) {
            if (!kidsInputs.contains(inputId) || state == TvInputManager.INPUT_STATE_CONNECTED) return;
            if (showingKidsInput && !kidsInputOn() && Kids.on(HomeKeyService.this)) {
                showingKidsInput = false;
                goHome();
            }
        }
    };

    /** Waits for the user to unlock when Android binds this service at boot; null once the config is read. */
    private BroadcastReceiver unlockReceiver;
    /** The stock launcher's HOME activities (stock_home_redirect), disabled ones included. */
    private final Set<String> stockHome = new HashSet<>();
    /** stock_home_redirect, the stock launcher's package. */
    private String stockHomePackage = "";
    /** power_on_home: the Live TV package to send back to Home, empty when off; armed until this uptime or a key. */
    private String powerOnLiveTv = "";
    private long powerOnUntil;
    /** home_long_press_home: this service takes every Home press, held ones included. */
    private boolean homeLongPressHome;
    /** app_keys "front:" entries; the package in front goes to RemoteKeys.frontPackage, for both helpers. */
    private Map<Integer, String> frontAppKeys = Collections.emptyMap();
    private Map<Integer, String> frontAppScancodes = Collections.emptyMap();
    /** power_on_home_always: Home at every power-on, not only over Live TV. */
    private boolean powerOnAlways;
    /** power_on_home: re-arms after the screen turns on; null unless the key is on. */
    private BroadcastReceiver screenOnReceiver;
    /** Stops key filtering while a game controller is connected or after a volume change; null unless gamepad_passthrough or volume_pauses_filter, and key_filter, or before the unlock. */
    private GamepadPassthrough gamepads;
    /** Screen-off receiver while guard_off_in_standby is set; null otherwise. */
    private BroadcastReceiver standbyExit;
    /** disableSelf is how this service leaves for standby, not the user turning it off. */
    private boolean steppingOut;
    /** The bound helper, so the opt-in broadcast can arm it without waiting for a new connection. */
    static HomeKeyService running;

    /** The snitch's fly-by over whatever is in front; false while the service is off. */
    static boolean snitchFlyBy() {
        HomeKeyService s = running;
        if (s == null) return false;
        ParentsMagic.flyBy(s);
        return true;
    }

    /**
     * The Ugoos UR02's microphone key never reaches onKeyEvent: the system takes VOICE_ASSIST and starts a voice
     * search (VoiceKeyActivity). In kids mode that carries the tiles off, as the CHiQ remote's microphone key does.
     */
    static void kidsCarryFromVoiceKey() {
        HomeKeyService s = running;
        if (s == null || !s.kidsConfigured || !Kids.on(s)) return;
        if (KidsSurprise.lockedUntil > SystemClock.elapsedRealtime()) return;
        if (!MainActivity.askSurprise("stealall")) {
            KidsSurprise.lockedUntil = SystemClock.elapsedRealtime() + 27_000L;
            s.goHome();
        }
    }

    /** The running service, for Home to ask for a tick at once when its out-of-time notice comes up. */
    private static java.lang.ref.WeakReference<HomeKeyService> kidsRunning = new java.lang.ref.WeakReference<>(null);

    /** Count now instead of at the next tick: the notice is up, so the minute to standby starts now. */
    /** MainActivity: the parents' PIN or menu opened (true) or the last of them closed (false). */
    static void holdStandby(boolean hold) {
        HomeKeyService s = kidsRunning.get();
        if (s == null) return;
        s.standbyHeld = hold;
        if (hold && s.timeSleepPending) {
            s.timeHandler.removeCallbacks(s.timeSleep);
            s.timeSleepPending = false;
            s.getSharedPreferences(KidsTime.PREFS, MODE_PRIVATE).edit().remove(KidsTime.SLEEP_AT).apply();
        }
        tickNow();
    }

    static void tickNow() {
        HomeKeyService s = kidsRunning.get();
        if (s == null) return;
        s.timeHandler.removeCallbacks(s.timeTick);
        s.timeHandler.post(s.timeTick);
    }

    @Override
    protected void onServiceConnected() {
        kidsRunning = new java.lang.ref.WeakReference<>(this);
        super.onServiceConnected();
        running = this;
        settingsScancodes = getResources().getIntArray(R.array.settings_key_scancodes);
        // The service is directBootAware: Android 11 skips a service that is not while the user is still
        // locked at boot, writes accessibility_enabled=0 and, on TCL G03 firmware, never binds it after the
        // unlock. Config.load reads credential-protected storage, so wait for the unlock before reading it.
        UserManager users = getSystemService(UserManager.class);
        if (users.isUserUnlocked()) {
            loadConfig();
            return;
        }
        unlockReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                stopWaitingForUnlock();
                loadConfig();
            }
        };
        registerReceiver(unlockReceiver, new IntentFilter(Intent.ACTION_USER_UNLOCKED));
        // The unlock may have happened between the check and the registration.
        if (users.isUserUnlocked()) {
            stopWaitingForUnlock();
            loadConfig();
        }
    }

    private void stopWaitingForUnlock() {
        if (unlockReceiver == null) return;
        unregisterReceiver(unlockReceiver);
        unlockReceiver = null;
    }

    /** The opt-in broadcast: arm this binding now, or drop the receiver if the opt-in was turned off. */
    static void applyStandbyOptIn() {
        HomeKeyService service = running;
        if (service == null) return;
        if (GuardKeep.offInStandby(service)) service.armStandbyExit();
        else service.disarmStandbyExit();
    }

    @Override
    public void onDestroy() {
        keepAwake(false);
        if (running == this) running = null;
        handler.removeCallbacks(recheckRedirect);
        RemoteKeys.frontPackage = "";
        RemoteKeys.release(this);
        stopWaitingForUnlock();
        if (tvInputs != null) tvInputs.unregisterCallback(kidsInputCallback);
        if (kidsScreenOnReceiver != null) unregisterReceiver(kidsScreenOnReceiver);
        if (volumeReceiver != null) unregisterReceiver(volumeReceiver);
        if (screenStateReceiver != null) unregisterReceiver(screenStateReceiver);
        if (bypassScreenReceiver != null) unregisterReceiver(bypassScreenReceiver);
        if (kidsVideosReceiver != null) unregisterReceiver(kidsVideosReceiver);
        if (idleScreenReceiver != null) unregisterReceiver(idleScreenReceiver);
        if (dreamReceiver != null) unregisterReceiver(dreamReceiver);
        cancelIdleOff();
        if (kidsOnStandbyReceiver != null) unregisterReceiver(kidsOnStandbyReceiver);
        if (parentsTimeReceiver != null) unregisterReceiver(parentsTimeReceiver);
        if (inputs != null) inputs.unregisterInputDeviceListener(wakeListener);
        stopCountdown();
        timeHandler.removeCallbacksAndMessages(null);
        handler.removeCallbacks(consoleCheck);
        if (timeScreenReceiver != null) unregisterReceiver(timeScreenReceiver);
        poster.shutdown();
        if (screenOnReceiver != null) unregisterReceiver(screenOnReceiver);
        if (standbyExit != null) {
            try {
                unregisterReceiver(standbyExit);
            } catch (RuntimeException ignored) {
            }
            standbyExit = null;
        }
        if (gamepads != null) gamepads.stop();
        if (headphones != null) headphones.release();
        handler.removeCallbacks(btTick);
        hideStartSplash();
        if (consumeVolumeKeys) VolumeKeys.stop();
        super.onDestroy();
    }

    /** Some TCL boards never wake from the remote while this helper stays bound with the screen off. */
    private void armStandbyExit() {
        if (standbyExit != null || !GuardKeep.offInStandby(this)) return;
        standbyExit = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (!Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) return;
                leaveForStandby();
            }
        };
        registerReceiver(standbyExit, new IntentFilter(Intent.ACTION_SCREEN_OFF));
        PowerManager power = getSystemService(PowerManager.class);
        if (power != null && !power.isInteractive()) leaveForStandby();
    }

    private void disarmStandbyExit() {
        if (standbyExit == null) return;
        try {
            unregisterReceiver(standbyExit);
        } catch (RuntimeException ignored) {
        }
        standbyExit = null;
    }

    private void leaveForStandby() {
        steppingOut = true;
        GuardKeep.stepOut(this);
    }

    private void loadConfig() {
        // Keycodes and the panel choice can also come from a theme; theme.sh restarts this service.
        Config config = Config.load(this);
        // restore_key_services: note that this helper runs, so Home can put it back after a force stop. Here, not
        // in onServiceConnected: the note is in credential-protected storage too, readable only after the unlock.
        repairRecord = config.restoreKeyServices;
        if (repairRecord) ServiceRepair.connected(this, getClass());
        settingsKeycodes = config.settingsKeycodes;
        deviceKeys.clear();
        for (String entry : getResources().getStringArray(R.array.device_keys)) {
            String[] part = entry.split("\\|");
            if (part.length == 3) deviceKeys.put(part[0].trim() + "|" + part[1].trim(), part[2].trim());
        }
        if (screenStateReceiver != null) unregisterReceiver(screenStateReceiver);
        screenStateReceiver = null;
        if (deviceKeys.containsValue("power")) {
            screenStateReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) screenOnAt = SystemClock.elapsedRealtime();
                    else screenOffAt = SystemClock.elapsedRealtime();
                }
            };
            IntentFilter screen = new IntentFilter(Intent.ACTION_SCREEN_ON);
            screen.addAction(Intent.ACTION_SCREEN_OFF);
            registerReceiver(screenStateReceiver, screen);
        }
        if (inputs != null) inputs.unregisterInputDeviceListener(wakeListener);
        inputs = null;
        wakeDevices.clear();
        Collections.addAll(wakeDevices, getResources().getStringArray(R.array.wake_devices));
        if (!wakeDevices.isEmpty()) {
            inputs = getSystemService(InputManager.class);
            if (inputs != null) inputs.registerInputDeviceListener(wakeListener, new Handler(Looper.getMainLooper()));
        }
        scancodeDevices.clear();
        Collections.addAll(scancodeDevices, getResources().getStringArray(R.array.scancode_devices));
        settingsPanel = config.settingsKeyPanel;
        settingsClearTask = config.settingsKeyClearTask;
        consumeVolumeKeys = config.consumeVolumeKeys;
        appKeys = RemoteKeys.parseAppKeys(config.appKeys);
        appScancodes = RemoteKeys.parseAppScancodes(config.appKeys);
        RemoteKeys.applyKeyFilter(this, config.keyFilter);
        homeLongPressHome = config.homeLongPressHome;
        frontAppKeys = RemoteKeys.parseFrontAppKeys(config.appKeys);
        frontAppScancodes = RemoteKeys.parseFrontAppScancodes(config.appKeys);
        boolean watchFront = !frontAppKeys.isEmpty() || !frontAppScancodes.isEmpty();
        stockHome.clear();
        stockHomePackage = config.stockHomeRedirect;
        if (!config.stockHomeRedirect.isEmpty()) {
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(config.stockHomeRedirect);
            for (ResolveInfo ri : getPackageManager().queryIntentActivities(home, PackageManager.MATCH_DISABLED_COMPONENTS)) {
                stockHome.add(ri.activityInfo.name);
            }
        }
        // power_on_home, off by default. Not with boot_to_live_tv, or with Live TV picked as the Open on start app:
        // those open Live TV on purpose at boot.
        String openOnStart = config.openOnStartChoice
                ? getSharedPreferences(Config.SETTINGS_NAME, MODE_PRIVATE).getString(OpenOnStart.KEY, "") : "";
        powerOnLiveTv = config.powerOnHome && !config.bootToLiveTv && !config.liveTvPackage.equals(openOnStart)
                ? config.liveTvPackage : "";
        powerOnAlways = config.powerOnHomeAlways && !config.bootToLiveTv && openOnStart.isEmpty();
        if (!powerOnLiveTv.isEmpty() || powerOnAlways) {
            armPowerOnHome();
        } else if (screenOnReceiver != null) {
            unregisterReceiver(screenOnReceiver);
            screenOnReceiver = null;
            powerOnUntil = 0;
        }
        // home_key_service.xml subscribes to no events, so the redirects ask for window changes only when one is on.
        AccessibilityServiceInfo info = getServiceInfo();
        if (info != null && (!stockHome.isEmpty() || !powerOnLiveTv.isEmpty() || watchFront || !config.kidsApps.isEmpty())) {
            info.eventTypes |= AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
            // setServiceInfo() rewrites flags and drops the XML's flagRequestFilterKeyEvents, so a
            // key_filter build that also uses a window-watching redirect loses key filtering (gear/app
            // keys stop reaching the helper). Re-assert the filter flag here when key_filter is on.
            if (config.keyFilter) info.flags |= AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
            setServiceInfo(info);
        }
        if (!stockHome.isEmpty() || !powerOnLiveTv.isEmpty()) probeAtBoot();
        armStandbyExit();
        holdAppKeys = RemoteKeys.parseHoldAppKeys(config.appKeys);
        holdAppScancodes = RemoteKeys.parseHoldAppScancodes(config.appKeys);
        // gamepad_passthrough and volume_pauses_filter, off by default.
        if (gamepads == null) gamepads = GamepadPassthrough.start(this, config);
        kidsConfigured = !config.kidsApps.isEmpty();
        kidsAllowed.clear();
        kidsApps.clear();
        if (kidsConfigured) {
            kidsApps.addAll(config.kidsApps);
            kidsAllowed.addAll(config.kidsApps);
            Collections.addAll(kidsAllowed, getPackageName(), "android", "com.android.systemui",
                    "com.google.android.permissioncontroller", "com.android.permissioncontroller");
            InputMethodManager ime = getSystemService(InputMethodManager.class);
            if (ime != null) for (InputMethodInfo m : ime.getEnabledInputMethodList()) kidsAllowed.add(m.getPackageName());
            for (ResolveInfo ri : getPackageManager().queryIntentServices(new Intent(DreamService.SERVICE_INTERFACE), 0)) {
                kidsAllowed.add(ri.serviceInfo.packageName);
            }
        }
        watchKidsInputs(kidsConfigured ? config.kidsInputs : Collections.emptyList());
        this.config = config;
        watchKidsTime();
        kidsVolumeMax = kidsConfigured ? config.kidsVolumeMax : -1;
        hdmiWakeBypass = kidsConfigured && config.kidsHdmiWakeBypass;
        if (bypassScreenReceiver != null) unregisterReceiver(bypassScreenReceiver);
        bypassScreenReceiver = null;
        if (hdmiWakeBypass) {
            bypassScreenReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                        // Off in kids mode: back to the kids' Home behind the dark screen, so switching on with the TV's
                        // remote shows Home and the TV doesn't route to (and wake) the Apple TV it showed last.
                        hdmiBypassing = false;
                        hideStartSplash();
                        if (Kids.on(context)) goHome();
                        return;
                    }
                    screenOnSince = SystemClock.elapsedRealtime();
                    keySinceScreenOn = false;
                    hdmiBypassing = false;
                    // Android says why it woke (SCREEN_ON's EXTRA_WAKE_REASON): 8, WAKE_REASON_HDMI, is a device's
                    // remote over HDMI-CEC; the TV's own remotes give 1 (power button) or 6 (wake key).
                    hdmiWoke = intent.getIntExtra("android.intent.extra.EXTRA_WAKE_REASON", -1) == WAKE_REASON_HDMI;
                    if (Kids.on(context) && hdmiWoke) showStartSplash(true);
                }
            };
            IntentFilter screen = new IntentFilter(Intent.ACTION_SCREEN_ON);
            screen.addAction(Intent.ACTION_SCREEN_OFF);
            registerReceiver(bypassScreenReceiver, screen);
        }
        if (kidsOnStandbyReceiver != null) unregisterReceiver(kidsOnStandbyReceiver);
        kidsOnStandbyReceiver = null;
        if (parentsTimeReceiver != null) unregisterReceiver(parentsTimeReceiver);
        parentsTimeReceiver = null;
        if (kidsConfigured) {
            parentsTimeReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (!Kids.on(context) || !parentsTime()) return;
                    // As tvhome://normal from Home Assistant: no PIN, the parents' evening (parents_from) asked for it.
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(Kids.SCHEME + "://normal"))
                            .setClass(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                }
            };
            IntentFilter onOff = new IntentFilter(Intent.ACTION_SCREEN_ON);
            onOff.addAction(Intent.ACTION_SCREEN_OFF);
            registerReceiver(parentsTimeReceiver, onOff);
        }
        if (kidsConfigured && config.kidsOnStandby) {
            kidsOnStandbyReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (Kids.on(context) || parentsTime()) return;
                    // Switched off in the parents' evening (parents_from to parents_until), on again after it: kids mode
                    // now, as if it had gone off after the evening. Not when the Apple TV woke it over HDMI-CEC: a
                    // grown-up is watching, and the next standby switches.
                    if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())
                            && intent.getIntExtra("android.intent.extra.EXTRA_WAKE_REASON", -1) == WAKE_REASON_HDMI) return;
                    // The same link Home Assistant sends: Home switches and rebuilds behind the dark screen.
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(Kids.SCHEME + "://kids"))
                            .setClass(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                }
            };
            IntentFilter standby = new IntentFilter(Intent.ACTION_SCREEN_OFF);
            standby.addAction(Intent.ACTION_SCREEN_ON);
            registerReceiver(kidsOnStandbyReceiver, standby);
            kidsAtBoot();
        }
        getSharedPreferences(Kids.PREFS, MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(kidsSwitch);
        if (kidsConfigured) getSharedPreferences(Kids.PREFS, MODE_PRIVATE).registerOnSharedPreferenceChangeListener(kidsSwitch);
        if (idleScreenReceiver != null) unregisterReceiver(idleScreenReceiver);
        idleScreenReceiver = null;
        if (dreamReceiver != null) unregisterReceiver(dreamReceiver);
        dreamReceiver = null;
        dreaming = false;
        if (kidsConfigured) {
            // kids_idle_off: off with the screen; back on in kids mode on Home, the count starts again.
            idleScreenReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (Intent.ACTION_SCREEN_ON.equals(intent.getAction()) && Kids.on(context) && !watchingKids) scheduleIdleOff();
                    else cancelIdleOff();
                }
            };
            IntentFilter screen = new IntentFilter(Intent.ACTION_SCREEN_ON);
            screen.addAction(Intent.ACTION_SCREEN_OFF);
            registerReceiver(idleScreenReceiver, screen);
            // The screensaver over a paused app: screen time stops, and goes on when it ends.
            dreamReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    dreaming = Intent.ACTION_DREAMING_STARTED.equals(intent.getAction());
                    tickNow();
                }
            };
            IntentFilter dreams = new IntentFilter(Intent.ACTION_DREAMING_STARTED);
            dreams.addAction(Intent.ACTION_DREAMING_STOPPED);
            registerReceiver(dreamReceiver, dreams);
            if (MainActivity.inFront) homeInFront();
        }
        if (kidsVideosReceiver != null) unregisterReceiver(kidsVideosReceiver);
        kidsVideosReceiver = null;
        if (kidsConfigured && !config.kidsPlaylist.isEmpty()) {
            String playlist = config.kidsPlaylist;
            kidsVideosReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    KidsVideos.sync(context, playlist, false);
                }
            };
            registerReceiver(kidsVideosReceiver, new IntentFilter(Intent.ACTION_SCREEN_OFF));
            KidsVideos.sync(this, playlist, false);
            KidsVideos.scheduleNightly(this);
        }
        if (volumeReceiver != null) unregisterReceiver(volumeReceiver);
        volumeReceiver = null;
        if (kidsVolumeMax >= 0) {
            volumeReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    clampKidsVolume();
                }
            };
            registerReceiver(volumeReceiver, new IntentFilter(VOLUME_CHANGED));
        }
        if (kidsScreenOnReceiver != null) unregisterReceiver(kidsScreenOnReceiver);
        kidsScreenOnReceiver = null;
        if (kidsConfigured && config.kidsVolume >= 0) {
            kidsScreenOnReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (Kids.on(context)) Kids.startVolume(context, Config.load(context));
                }
            };
            registerReceiver(kidsScreenOnReceiver, new IntentFilter(Intent.ACTION_SCREEN_ON));
        }
        // headphones_manual: headphones connect only when someone asked for it, never by themselves.
        if (headphones != null) headphones.release();
        headphones = null;
        if (getResources().getBoolean(R.bool.headphones_manual)) {
            headphones = new Headphones(this, (device, up, initial) -> {
                // Found connected at bind: only right after boot is that the TV connecting on its own.
                if (!up || device == null || (initial && SystemClock.elapsedRealtime() > BOOT_WINDOW_MS)) return;
                if (SystemClock.elapsedRealtime() < headphonesAllowedUntil || settingsInFront()) return;
                String name = Headphones.name(device);
                handler.postDelayed(() -> startHeadphoneFlow(false, name), HEADPHONES_SETTLE_MS);
            });
        }
    }

    // ---- headphones_manual: connect or disconnect by working the TV settings' accessory screen ----

    private static final String TV_SETTINGS = "com.android.tv.settings";
    private static final String[] ACCESSORIES = {"Fernbedienungen & Zubehör", "Remotes & Accessories"};
    private static final String[] DISCONNECT = {"Verbindung trennen", "Disconnect"};
    private static final String[] CONNECT = {"Koppeln", "Verbinden", "Pair", "Connect"};
    private static final String[] CONFIRM = {"Ja", "OK", "Yes"};
    /** How long after "Connect headphones" a connection counts as asked for. */
    private static final long HEADPHONES_ALLOW_MS = 60 * 1000L;
    /** Lets a connection that just came up settle before the settings open over it. */
    private static final long HEADPHONES_SETTLE_MS = 1500;
    private static final long HEADPHONES_FLOW_MS = 15 * 1000L;
    private static final long HEADPHONES_TICK_MS = 400;
    private Headphones headphones;
    private long headphonesAllowedUntil;
    /** The flow runs: kids mode lets the settings be. */
    private boolean btBusy;
    private boolean btConnect;
    private String btName;
    /** 0 open Remotes & Accessories, 1 open the device, 2 press (Dis)connect, 3 confirm, 4 back out of the settings. */
    private int btStep;
    private int btBacks;
    private long btUntil;
    /** Step 3 waits this long for a confirmation (disconnecting asks one), then backs out. */
    private long btConfirmUntil;
    private final Runnable btTick = this::headphoneStep;
    /** Covers the settings while the flow works them, so it looks like it happens in the background. */
    private View btCover;

    /** MainActivity's clock menu: false if this service does not run, so the caller opens the settings itself. */
    static boolean switchHeadphones(boolean connect, String name) {
        HomeKeyService s = running;
        if (s == null || name == null) return false;
        if (connect) s.headphonesAllowedUntil = SystemClock.elapsedRealtime() + HEADPHONES_ALLOW_MS;
        s.startHeadphoneFlow(connect, name);
        return true;
    }

    private boolean settingsInFront() {
        if (btBusy) return false;
        android.view.accessibility.AccessibilityNodeInfo root = getRootInActiveWindow();
        return root != null && TV_SETTINGS.equals(String.valueOf(root.getPackageName()));
    }

    private void startHeadphoneFlow(boolean connect, String name) {
        if (name == null || name.trim().isEmpty()) return;
        btConnect = connect;
        btName = name.trim();
        btStep = 0;
        btBacks = 0;
        btUntil = SystemClock.elapsedRealtime() + HEADPHONES_FLOW_MS;
        btBusy = true;
        showHeadphoneCover(connect);
        try {
            startActivity(new Intent(Settings.ACTION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        } catch (ActivityNotFoundException e) {
            endHeadphoneFlow();
            return;
        }
        handler.removeCallbacks(btTick);
        handler.postDelayed(btTick, 800);
    }

    private void headphoneStep() {
        if (!btBusy) return;
        // This service asks for no window events, so nothing tells the node cache the screen changed.
        if (Build.VERSION.SDK_INT >= 34) clearCache();
        android.view.accessibility.AccessibilityNodeInfo root = getRootInActiveWindow();
        boolean inSettings = root != null && TV_SETTINGS.equals(String.valueOf(root.getPackageName()));
        if (btStep == 4) {
            // Back out the way the settings came, to whatever was on screen before (Home, or the app watched).
            if (!inSettings || btBacks >= 5) {
                endHeadphoneFlow();
                return;
            }
            performGlobalAction(GLOBAL_ACTION_BACK);
            btBacks++;
            handler.postDelayed(btTick, HEADPHONES_TICK_MS);
            return;
        }
        if (SystemClock.elapsedRealtime() > btUntil) {
            btStep = 4;
        } else if (btStep == 3 && SystemClock.elapsedRealtime() > btConfirmUntil) {
            btStep = 4;
        } else if (inSettings) {
            String[] want = btStep == 0 ? ACCESSORIES : btStep == 1 ? new String[]{btName}
                    : btStep == 2 ? (btConnect ? CONNECT : DISCONNECT) : CONFIRM;
            android.view.accessibility.AccessibilityNodeInfo hit = findLabel(root, want);
            if (hit != null) {
                if (press(root, hit)) btStep++;
                if (btStep == 3) btConfirmUntil = SystemClock.elapsedRealtime() + 2500;
                // Let the press take effect before backing out.
                if (btStep == 4) {
                    handler.postDelayed(btTick, 1500);
                    return;
                }
            } else if (btStep <= 1) {
                // The row is further down: step there the way the remote would; the list follows the focus.
                if (Build.VERSION.SDK_INT < 33 || !performGlobalAction(GLOBAL_ACTION_DPAD_DOWN)) scrollDown(root);
            } else if (btStep == 2 && findLabel(root, btConnect ? DISCONNECT : CONNECT) != null) {
                btStep = 4;   // already as wanted
            }
        }
        handler.postDelayed(btTick, HEADPHONES_TICK_MS);
    }

    private void endHeadphoneFlow() {
        btBusy = false;
        // A moment more, so the settings are gone under it.
        View cover = btCover;
        btCover = null;
        if (cover != null) handler.postDelayed(() -> {
            try {
                getSystemService(WindowManager.class).removeView(cover);
            } catch (RuntimeException gone) {
                // already removed
            }
        }, 600);
    }

    /** Full screen, dark, with the notice in the middle; it never takes the focus, so the settings under it work on. */
    private void showHeadphoneCover(boolean connect) {
        WindowManager wm = getSystemService(WindowManager.class);
        if (wm == null || btCover != null) return;
        android.widget.FrameLayout cover = new android.widget.FrameLayout(this);
        cover.setBackgroundColor(0xFF0E1116);
        TextView text = noticeView(getString(connect ? R.string.headphones_connecting : R.string.headphones_disconnecting));
        cover.addView(text, new android.widget.FrameLayout.LayoutParams(android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.OPAQUE);
        try {
            wm.addView(cover, lp);
            btCover = cover;
        } catch (RuntimeException notNow) {
            // the flow runs uncovered
        }
    }

    // ---- the start screen while the Apple TV takes over (kids_hdmi_wake_bypass) ----

    private static final long SPLASH_MIN_MS = 3_000L;
    private static final long SPLASH_MAX_MS = 8_000L;
    private View splash;
    private long splashSince;
    /** Up at screen-on, before the Apple TV's input shows: it waits for that (kidsWindow) or gives up. */
    private boolean splashWaiting;
    /** How long a splash from screen-on waits for the device's input (the Apple TV takes about 10 s). */
    private static final long SPLASH_WAIT_MS = 15_000L;
    private final Runnable splashGiveUp = this::hideStartSplash;

    /** PowerManager.WAKE_REASON_HDMI (hidden). */
    private static final int WAKE_REASON_HDMI = 8;

    /** "mareTV" on deep petrol to night blue; it gives way to the picture. */
    private void showStartSplash(boolean waiting) {
        WindowManager wm = getSystemService(WindowManager.class);
        if (wm == null || splash != null) return;
        android.widget.FrameLayout v = new android.widget.FrameLayout(this);
        // A dithered gradient: dark blues this close together show bands without it.
        android.graphics.drawable.ShapeDrawable bg = new android.graphics.drawable.ShapeDrawable(new android.graphics.drawable.shapes.RectShape());
        bg.setShaderFactory(new android.graphics.drawable.ShapeDrawable.ShaderFactory() {
            @Override
            public android.graphics.Shader resize(int w, int h) {
                return new android.graphics.LinearGradient(0, 0, w, h, new int[]{0xFF0F3B47, 0xFF0D2638, 0xFF0B1530}, null,
                        android.graphics.Shader.TileMode.CLAMP);
            }
        });
        bg.getPaint().setDither(true);
        v.setBackground(bg);
        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView title = new TextView(this);
        android.text.SpannableString name = new android.text.SpannableString("mareTV");
        name.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 4, 6, 0);
        title.setText(name);
        title.setTypeface(android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL));
        title.setTextSize(72f);
        title.setLetterSpacing(0.04f);
        title.setTextColor(0xFFF5EFE6);
        box.addView(title);
        v.addView(box, new android.widget.FrameLayout.LayoutParams(android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        // 32-bit: OPAQUE may get a 16-bit surface, which bands the gradient too.
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.RGBA_8888);
        try {
            wm.addView(v, lp);
        } catch (RuntimeException notNow) {
            return;
        }
        splash = v;
        splashSince = SystemClock.elapsedRealtime();
        // A slow breath, so it is plainly at work.
        android.animation.ObjectAnimator pulse = android.animation.ObjectAnimator.ofFloat(title, View.ALPHA, 1f, 0.65f);
        pulse.setDuration(1400);
        pulse.setRepeatMode(android.animation.ValueAnimator.REVERSE);
        pulse.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        pulse.start();
        v.setTag(pulse);
        splashWaiting = waiting;
        if (waiting) handler.postDelayed(splashGiveUp, SPLASH_WAIT_MS);
        else handler.postDelayed(splashCheck, SPLASH_MIN_MS);
    }

    /** After the minimum: gone once the input player no longer says "no signal", at the latest after the maximum. */
    private final Runnable splashCheck = new Runnable() {
        @Override
        public void run() {
            if (splash == null) return;
            boolean noSignal = false;
            if (Build.VERSION.SDK_INT >= 34) clearCache();
            android.view.accessibility.AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null) {
                for (android.view.accessibility.AccessibilityNodeInfo n : root.findAccessibilityNodeInfosByViewId(NO_SIGNAL_VIEW)) {
                    if (n.isVisibleToUser()) noSignal = true;
                }
            }
            if (noSignal && SystemClock.elapsedRealtime() - splashSince < SPLASH_MAX_MS) {
                handler.postDelayed(this, 500);
                return;
            }
            hideStartSplash();
        }
    };

    private void hideStartSplash() {
        View v = splash;
        splash = null;
        splashWaiting = false;
        handler.removeCallbacks(splashCheck);
        handler.removeCallbacks(splashGiveUp);
        if (v == null) return;
        v.animate().alpha(0f).setDuration(300).withEndAction(() -> {
            if (v.getTag() instanceof android.animation.Animator) ((android.animation.Animator) v.getTag()).cancel();
            try {
                getSystemService(WindowManager.class).removeView(v);
            } catch (RuntimeException gone) {
                // already removed
            }
        }).start();
    }

    /** The node whose text is one of the labels (the settings write some with no-break spaces). */
    private static android.view.accessibility.AccessibilityNodeInfo findLabel(
            android.view.accessibility.AccessibilityNodeInfo n, String[] labels) {
        if (n == null) return null;
        CharSequence t = n.getText();
        if (t != null) {
            String text = t.toString().replace('\u00a0', ' ').trim();
            // A row, not a pane's title that says the same.
            for (String label : labels) if (text.equals(label) && row(n) != null) return n;
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            android.view.accessibility.AccessibilityNodeInfo hit = findLabel(n.getChild(i), labels);
            if (hit != null) return hit;
        }
        return null;
    }

    /** The clickable row a label is in, or null. */
    private static android.view.accessibility.AccessibilityNodeInfo row(android.view.accessibility.AccessibilityNodeInfo n) {
        for (android.view.accessibility.AccessibilityNodeInfo p = n; p != null; p = p.getParent()) if (p.isClickable()) return p;
        return null;
    }

    /**
     * Works like the remote: the settings open the row in focus, whichever one is clicked, so step the focus to the
     * row (up, down, or across to the other pane) and press OK once it is there. True once OK went.
     */
    private boolean press(android.view.accessibility.AccessibilityNodeInfo root, android.view.accessibility.AccessibilityNodeInfo n) {
        android.view.accessibility.AccessibilityNodeInfo r = row(n);
        if (r == null || Build.VERSION.SDK_INT < 33) return false;
        android.view.accessibility.AccessibilityNodeInfo f = root.findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT);
        if (f == null) {
            r.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_FOCUS);
            return false;
        }
        if (f.equals(r)) return performGlobalAction(GLOBAL_ACTION_DPAD_CENTER);
        android.graphics.Rect want = new android.graphics.Rect();
        android.graphics.Rect at = new android.graphics.Rect();
        r.getBoundsInScreen(want);
        f.getBoundsInScreen(at);
        if (want.right <= at.left) performGlobalAction(GLOBAL_ACTION_DPAD_LEFT);
        else if (want.left >= at.right) performGlobalAction(GLOBAL_ACTION_DPAD_RIGHT);
        else performGlobalAction(want.centerY() < at.centerY() ? GLOBAL_ACTION_DPAD_UP : GLOBAL_ACTION_DPAD_DOWN);
        return false;
    }

    /** Scrolls the menu list on the left (the first list), not the panes' horizontal scroller around it. */
    private static boolean scrollDown(android.view.accessibility.AccessibilityNodeInfo n) {
        if (n == null) return false;
        CharSequence cls = n.getClassName();
        if (n.isScrollable() && cls != null && (cls.toString().endsWith("GridView") || cls.toString().endsWith("RecyclerView"))) {
            n.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
            return true;
        }
        for (int i = 0; i < n.getChildCount(); i++) if (scrollDown(n.getChild(i))) return true;
        return false;
    }

    private void watchKidsInputs(java.util.List<String> ids) {
        if (tvInputs != null) tvInputs.unregisterCallback(kidsInputCallback);
        tvInputs = null;
        kidsInputs.clear();
        inputPickers.clear();
        kidsInputPlayer = null;
        if (ids.isEmpty()) return;
        tvInputs = getSystemService(TvInputManager.class);
        if (tvInputs == null) return;
        kidsInputs.addAll(ids);
        // The app that shows an HDMI port is whichever handles the passthrough URI the Inputs menu opens.
        Intent view = new Intent(Intent.ACTION_VIEW).setDataAndType(
                TvContract.buildChannelUriForPassthroughInput(ids.get(0)), "vnd.android.cursor.item/channel");
        ResolveInfo player = getPackageManager().resolveActivity(view, 0);
        if (player != null && player.activityInfo != null) kidsInputPlayer = player.activityInfo.packageName;
        for (ResolveInfo ri : getPackageManager().queryIntentActivities(new Intent("com.android.tv.action.VIEW_INPUTS"), 0)) {
            if (ri.activityInfo != null && !getPackageName().equals(ri.activityInfo.packageName)) inputPickers.add(ri.activityInfo.name);
        }
        tvInputs.registerCallback(kidsInputCallback, new Handler(Looper.getMainLooper()));
    }

    /** The input player's "HDMI n – no signal" view: the console went to sleep in its dock (its port stays connected). */
    private static final String NO_SIGNAL_VIEW = "com.google.android.tv.inputplayer:id/empty_input_status_block_view";
    private static final long CONSOLE_CHECK_MS = 3_000L;
    private int noSignalSeen;

    /** Kids mode, console on screen: back to the kids' Home once it has shown "no signal" on two checks in a row. */
    private final Runnable consoleCheck = new Runnable() {
        @Override
        public void run() {
            if (!showingKidsInput || !Kids.on(HomeKeyService.this)) return;
            android.view.accessibility.AccessibilityNodeInfo root = getRootInActiveWindow();
            boolean noSignal = false;
            if (root != null) {
                for (android.view.accessibility.AccessibilityNodeInfo n : root.findAccessibilityNodeInfosByViewId(NO_SIGNAL_VIEW)) {
                    if (n.isVisibleToUser()) noSignal = true;
                }
            }
            noSignalSeen = noSignal ? noSignalSeen + 1 : 0;
            if (noSignalSeen >= 2) {
                showingKidsInput = false;
                watchingKids = false;
                goHome();
                return;
            }
            handler.postDelayed(this, CONSOLE_CHECK_MS);
        }
    };

    /** How long an HDMI window waits for the firmware to name its source (it takes about 150 ms). */
    private static final long SOURCE_SETTLE_MS = 500L;

    /** Kids mode's guard for one window; true when it dealt with it (sent Home, or let it be). */
    private boolean kidsWindow(String pkg, String window, boolean retried) {
        // kids_hdmi_wake_bypass: the Apple TV switched the TV on, so it is a grown-up watching.
        boolean player = pkg.equals(kidsInputPlayer) && (window == null || !inputPickers.contains(window));
        // An HDMI window comes up a moment before the firmware names its source: look again once it has.
        if (player && !retried && "mm".equals(shownSource())) {
            handler.postDelayed(() -> {
                if (Kids.on(this)) kidsWindow(pkg, window, true);
            }, SOURCE_SETTLE_MS);
            return true;
        }
        // Only when the device woke the TV: switched on with the TV's remote, the TV itself may still route to the
        // input it showed last (CEC wakes the Apple TV a few seconds later), and that is no grown-up asking for it.
        if (!hdmiBypassing && hdmiWakeBypass && hdmiWoke && player && !keySinceScreenOn && !kidsInputShown()
                && SystemClock.elapsedRealtime() - screenOnSince < 20_000L) {
            hdmiBypassing = true;
            // Say what is happening: kids mode steps aside for the device that switched the TV on.
            if (splash != null) {
                // Up since the screen came on: from now on it waits for the picture.
                splashWaiting = false;
                handler.removeCallbacks(splashGiveUp);
                splashSince = SystemClock.elapsedRealtime();
                handler.postDelayed(splashCheck, SPLASH_MIN_MS);
            } else {
                showStartSplash(false);
            }
        }
        // Home itself, not the launcher's other windows: this service's notices (overlay TextViews) and the invisible
        // link receiver (KidsTimeLinkActivity) must not end the console's turn.
        boolean home = pkg.equals(getPackageName()) && window != null && MainActivity.class.getName().equals(window);
        // kids_playlist's player counts like a kids' app: screen time runs, and none left sends it Home.
        if (pkg.equals(getPackageName()) && KidsPlayerActivity.class.getName().equals(window)) {
            hdmiBypassing = false;
            showingKidsInput = false;
            watchingKids = true;
            cancelIdleOff();
            if (timeBlocked()) goHome();
            return true;
        }
        if (pkg.equals(getPackageName()) && !home) return true;
        if (home || kidsApps.contains(pkg)) hdmiBypassing = false;
        if (hdmiBypassing && (player || !pkg.equals(getPackageName()))) return true;
        // Out of screen time: nothing but Home (and the system's own windows) until parents add some.
        if (!pkg.equals(getPackageName()) && !"android".equals(pkg) && !"com.android.systemui".equals(pkg)
                && !isCurrentKeyboard(pkg) && timeBlocked()) {
            goHome();
            return true;
        }
        boolean kidsInput = pkg.equals(kidsInputPlayer) && (window == null || !inputPickers.contains(window))
                && kidsInputShown();
        // The console comes up in kids mode: say so over its picture, so nobody mistakes it for the parents' TV.
        if (kidsInput && !showingKidsInput) showTimeNotice(getString(R.string.kids_console_notice), 15_000L);
        // Overlays (volume, keyboard) keep the console's state; Home or a kids' app ends it.
        if (kidsInput && !showingKidsInput) {
            noSignalSeen = 0;
            handler.postDelayed(consoleCheck, CONSOLE_CHECK_MS);
        }
        if (kidsInput) showingKidsInput = true;
        else if (home || kidsApps.contains(pkg)) showingKidsInput = false;
        // Screen time counts only while a kids' app or the console is in front, not on Home; overlays keep it.
        if (kidsInput || kidsApps.contains(pkg)) watchingKids = true;
        else if (home) watchingKids = false;
        // kids_idle_off counts on the kids' Home only; an app or the console stops it.
        if (kidsInput || kidsApps.contains(pkg)) cancelIdleOff();
        else if (home) scheduleIdleOff();
        if (!kidsInput && !kidsAllowed.contains(pkg) && !isCurrentKeyboard(pkg)) {
            goHome();
            return true;
        }
        return false;
    }

    /** The name of the input on screen as the Inputs menu shows it: the CEC device ("Apple TV"), else the port. */
    private String shownInputLabel() {
        String source = shownSource();
        if (source == null || !source.startsWith("hdmi")) return "HDMI";
        try {
            return inputLabel("/HW" + (Integer.parseInt(source.substring(4)) + 1), "HDMI " + source.substring(4));
        } catch (NumberFormatException e) {
            return "HDMI";
        }
    }

    /** The input ending in hw ("/HW2") by its CEC device name, else its own label; fallback (or "HDMI") if none. */
    private String inputLabel(String hw, String fallback) {
        TvInputManager tim = getSystemService(TvInputManager.class);
        if (tim != null) {
            try {
                // The device on that port by its HDMI-CEC name first, as the Inputs menu lists it.
                for (android.media.tv.TvInputInfo info : tim.getTvInputList()) {
                    String parent = info.getParentId();
                    CharSequence name = parent != null && parent.endsWith(hw) ? info.loadLabel(this) : null;
                    if (name != null && name.length() > 0) return name.toString();
                }
                for (android.media.tv.TvInputInfo info : tim.getTvInputList()) {
                    if (!info.getId().endsWith(hw)) continue;
                    CharSequence custom = info.loadCustomLabel(this);
                    if (custom != null && custom.length() > 0) return custom.toString();
                    CharSequence label = info.loadLabel(this);
                    if (label != null && label.length() > 0) return label.toString();
                }
            } catch (RuntimeException ignored) {
            }
        }
        return fallback != null ? fallback : "HDMI";
    }

    /** MediaTek: the source on screen, "hdmi1" or "mm" (apps and Home), from Settings.Global TvSourcesStatus; null elsewhere. */
    private String shownSource() {
        String status = Settings.Global.getString(getContentResolver(), "TvSourcesStatus");
        if (status == null || status.isEmpty()) return null;
        int bar = status.indexOf('|');
        return bar < 0 ? status : status.substring(0, bar);
    }

    /**
     * One of kids_inputs is on screen. The firmware's source name decides where there is one (HWn is "hdmi" n-1): a
     * docked Switch reports its port connected while it sleeps, which would let the Apple TV pass for the console.
     * Elsewhere: one of them has a signal.
     */
    private boolean kidsInputShown() {
        String source = shownSource();
        if (source == null || !source.startsWith("hdmi")) return kidsInputOn();
        for (String id : kidsInputs) {
            java.util.regex.Matcher hw = java.util.regex.Pattern.compile("/HW(\\d+)$").matcher(id);
            if (hw.find() && source.equals("hdmi" + (Integer.parseInt(hw.group(1)) - 1))) return true;
        }
        return false;
    }

    /** One of kids_inputs has a signal now (the console is on). */
    private boolean kidsInputOn() {
        if (tvInputs == null) return false;
        for (String id : kidsInputs) if (tvInputs.getInputState(id) == TvInputManager.INPUT_STATE_CONNECTED) return true;
        return false;
    }

    private void goHome() {
        startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(getPackageName())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
    }

    /**
     * kids_volume_max: a louder volume goes straight back down to it in kids mode. The volume keys never reach this
     * service on some TVs (the system handles them first), so this watches the volume itself, keys held down too.
     */
    private void clampKidsVolume() {
        if (kidsVolumeMax < 0 || !Kids.on(this) || hdmiBypassing) return;
        AudioManager audio = getSystemService(AudioManager.class);
        if (audio == null || audio.getStreamVolume(AudioManager.STREAM_MUSIC) <= kidsVolumeMax) return;
        try {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, kidsVolumeMax, AudioManager.FLAG_SHOW_UI);
        } catch (SecurityException doNotDisturb) {
            // left as it is
        }
    }

    /** The keyboard in use now: its window comes up over a kids' app when a text field is chosen. */
    private boolean isCurrentKeyboard(String pkg) {
        String ime = Settings.Secure.getString(getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        return ime != null && ime.startsWith(pkg + "/");
    }

    /** In kids mode the keys that open another app, Settings, Inputs or voice search do nothing. */
    private boolean blockedForKids(KeyEvent event) {
        if (!kidsConfigured || !Kids.on(this)) return false;
        int scan = scanCode(event), code = event.getKeyCode();
        return appScancodes.containsKey(scan) || holdAppScancodes.containsKey(scan)
                || appKeys.containsKey(code) || holdAppKeys.containsKey(code)
                || isSettingsKey(event) || Kids.blocksKey(code);
    }

    /**
     * device_keys: this key from this remote does something else. volume_down and volume_up change the media volume
     * (held down too; in kids mode never above kids_volume_max); center sends OK (DPAD_CENTER, Android 13+); power sends the TV to standby (the lock-screen
     * action, which a TV without a keyguard takes as sleep). Waking is the remote's own doing: its key wakes the TV
     * before this service sees it, so that press is left alone.
     */
    private boolean remappedForDevice(KeyEvent event) {
        if (deviceKeys.isEmpty()) return false;
        InputDevice device = InputDevice.getDevice(event.getDeviceId());
        if (device == null) return false;
        String action = deviceKeys.get(device.getName() + "|" + event.getKeyCode());
        if (action == null) return false;
        if ("power".equals(action)) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                // A key from a Bluetooth remote wakes the TV by itself before it gets here; that press only wakes.
                PowerManager power = getSystemService(PowerManager.class);
                powerKeyWoke = power == null || !power.isInteractive() || screenOffAt > screenOnAt
                        || SystemClock.elapsedRealtime() - screenOnAt < 1500;
            } else if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled() && !powerKeyWoke
                    && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
            }
            return true;
        }
        if ("center".equals(action)) {
            // A remote whose OK is the keypad's Enter (the Fire TV remote): apps such as Plex take only DPAD_CENTER.
            if (Build.VERSION.SDK_INT < 33) return false;
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) performGlobalAction(GLOBAL_ACTION_DPAD_CENTER);
            return true;
        }
        if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
        AudioManager audio = getSystemService(AudioManager.class);
        if (audio == null) return true;
        boolean up = "volume_up".equals(action);
        if (!up && !"volume_down".equals(action)) return false;
        if (up && kidsVolumeMax >= 0 && Kids.on(this)
                && audio.getStreamVolume(AudioManager.STREAM_MUSIC) >= kidsVolumeMax) return true;
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                up ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
        return true;
    }

    /**
     * The key's scancode for the scancode maps, or -1 when it comes from a remote other than scancode_devices: a
     * second remote (a Bluetooth one) can send the same scancode for an ordinary key, such as OK as KEY_KPENTER.
     */
    /** The CHiQ remote's microphone key, as it reaches this service (keycode 232, scancode 578). */
    private static final int CARRY_SCANCODE = 578;
    /** The CHiQ remote's person (profile) key: keycode 288, scancode 497. */
    private static final int MAGIC_SCANCODE = 497;

    private static boolean fromTvRemote(KeyEvent event) {
        InputDevice d = InputDevice.getDevice(event.getDeviceId());
        return d != null && d.getName() != null && d.getName().contains("IR Receiver");
    }

    /** The Ugoos UR02's microphone key: KEY_VOICECOMMAND, scancode 582. */
    private static final int UGOOS_MIC_SCANCODE = 582;

    /** The parents' second remote: the Ugoos UR02 over Bluetooth ("UR02 Keyboard"). */
    private static boolean fromUgoosRemote(KeyEvent event) {
        InputDevice d = InputDevice.getDevice(event.getDeviceId());
        return d != null && d.getName() != null && d.getName().startsWith("UR02");
    }

    /** The kids' remote: Amazon's Fire TV remote (vendor 0x1949) paired over Bluetooth. */
    private static boolean fromKidsRemote(KeyEvent event) {
        InputDevice d = InputDevice.getDevice(event.getDeviceId());
        return d != null && (d.getVendorId() == 0x1949 || d.getName() != null && d.getName().startsWith("Amazon"));
    }

    private int scanCode(KeyEvent event) {
        if (scancodeDevices.isEmpty()) return event.getScanCode();
        InputDevice device = InputDevice.getDevice(event.getDeviceId());
        return device != null && scancodeDevices.contains(device.getName()) ? event.getScanCode() : -1;
    }

    /** A tap's target: the "front:" entry while the button's own app is already in front, else the usual one. */
    private String inFront(Map<Integer, String> keys, Map<Integer, String> front, int code) {
        return RemoteKeys.tap(keys.get(code), front.get(code));
    }

    private boolean isSettingsScancode(KeyEvent event) {
        for (int code : settingsScancodes) if (scanCode(event) == code) return true;
        return false;
    }

    private boolean isSettingsKey(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_SETTINGS) return true;
        if (isSettingsScancode(event)) return true;
        for (int code : settingsKeycodes) if (event.getKeyCode() == code) return true;
        return false;
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        // Kids mode: while a carry-off started by hand plays, the kids' Amazon remote does nothing.
        if (KidsSurprise.lockedUntil > SystemClock.elapsedRealtime() && fromKidsRemote(event)) return true;
        // Kids mode: the microphone key on the TV's own remote has the tiles carried off (all of them).
        // The Ugoos UR02's microphone key (KEY_VOICECOMMAND, scancode 582) does the same there.
        if (kidsConfigured && (event.getScanCode() == CARRY_SCANCODE && fromTvRemote(event)
                || event.getScanCode() == UGOOS_MIC_SCANCODE && fromUgoosRemote(event)) && Kids.on(this)) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0
                    && !MainActivity.askSurprise("stealall")) {
                KidsSurprise.lockedUntil = SystemClock.elapsedRealtime() + 27_000L;
                goHome();
            }
            return true;
        }
        // The parents' Home: the person key casts a spell (ParentsMagic). Elsewhere it goes on as before.
        // Over an app, an HDMI input or anywhere in kids mode only the snitch darts across once.
        // The Ugoos UR02's delete key (KEY_BACKSPACE) does the same, so it no longer deletes anywhere.
        if (event.getScanCode() == MAGIC_SCANCODE && fromTvRemote(event)
                || event.getKeyCode() == KeyEvent.KEYCODE_DEL && fromUgoosRemote(event)) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0
                    && (kidsConfigured && Kids.on(this) || !MainActivity.askMagic())) {
                ParentsMagic.flyBy(this);
            }
            return true;
        }
        lastKeyAt = SystemClock.elapsedRealtime();
        if (code != KeyEvent.KEYCODE_POWER && code != KeyEvent.KEYCODE_WAKEUP && code != KeyEvent.KEYCODE_SLEEP
                && code != KeyEvent.KEYCODE_TV_POWER) {
            keySinceScreenOn = true;
            // Someone uses the TV's remote: no Apple TV start after all, show what is under the splash.
            if (splashWaiting) hideStartSplash();
        }
        // power_on_home: the first key after power-on hands the TV to the user (power and wake keys don't count).
        if (powerOnUntil != 0 && event.getAction() == KeyEvent.ACTION_DOWN
                && event.getKeyCode() != KeyEvent.KEYCODE_POWER && event.getKeyCode() != KeyEvent.KEYCODE_WAKEUP) {
            powerOnUntil = 0;
        }
        if (consumeVolumeKeys && VolumeKeys.handle(this, event)) return true;
        if (remappedForDevice(event)) return true;
        if (blockedForKids(event)) return true;
        // A scancode entry is more specific than any keycode, so it goes first.
        if (RemoteKeys.handle(this, event, inFront(appScancodes, frontAppScancodes, scanCode(event)),
                holdAppScancodes.get(scanCode(event)))) return true;
        // A keycode app_keys entry with a tap target wins over the Settings keycodes (InputKeyService opens it too, and
        // RemoteKeys answers a press once), but not over a button named in settings_key_scancodes. A hold-only entry
        // leaves the tap to Settings and still runs its hold.
        boolean settingsKey = isSettingsKey(event);
        String tap = inFront(appKeys, frontAppKeys, event.getKeyCode());
        String hold = holdAppKeys.get(event.getKeyCode());
        if ((!settingsKey || (tap != null && !isSettingsScancode(event))) && RemoteKeys.handle(this, event, tap, hold)) {
            return true;
        }
        // The stock launcher handled the remote's Settings button; with it disabled the button does nothing.
        if (settingsKey) {
            RemoteKeys.handle(this, event, null, hold);
            boolean held = hold != null && event.getEventTime() - event.getDownTime() >= RemoteKeys.HOLD_MS;
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled() && !held) {
                Intent open = settingsPanel ? new Intent(this, QuickSettingsActivity.class)
                        : SystemSettings.intent(this, Settings.ACTION_SETTINGS);
                // settings_key_clear_task: on MediaTek boards KEYCODE_SETTINGS is also a global key that opens Display &
                // Sound in the Settings task before this helper sees it; cleared, Back from Settings goes Home, not there.
                if (settingsClearTask && !settingsPanel) open.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK);
                try {
                    startActivity(open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (ActivityNotFoundException | SecurityException unavailable) {
                    Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
                }
            }
            return true;
        }
        // home_long_press_home: Android never sees the Home key, so a held press cannot turn into ALL_APPS.
        if (homeLongPressHome && event.getKeyCode() == KeyEvent.KEYCODE_HOME) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) openHome();
            return true;
        }
        if (event.getKeyCode() == KeyEvent.KEYCODE_HOME && !stockHome.isEmpty()) {
            redirectHomeKey(event);
            return false;
        }
        if (event.getKeyCode() != KeyEvent.KEYCODE_ALL_APPS) return false;
        if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) openHome();
        return true;
    }

    /** Unbound by Android: the user turned the helper off, so Home doesn't put it back (ServiceRepair). */
    @Override
    public boolean onUnbind(Intent intent) {
        RemoteKeys.release(this);
        if (repairRecord && !steppingOut) ServiceRepair.disconnected(this, getClass());
        return super.onUnbind(intent);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (kidsConfigured && event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            PowerManager power = getSystemService(PowerManager.class);
            keepAwake(Kids.on(this) && power != null && power.isInteractive());
        }
        // Kids mode: something opened another app or a system screen (the Inputs key, a voice command): back to Home.
        // The console in kids_inputs may take the screen while it is on (it asks for it over HDMI-CEC).
        // headphones_manual: the settings the headphone flow opened are not a kid wandering off.
        if (btBusy) return;
        if (kidsConfigured && event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && event.getPackageName() != null && Kids.on(this)) {
            CharSequence cls = event.getClassName();
            if (kidsWindow(event.getPackageName().toString(), cls == null ? null : cls.toString(), false)) return;
        }
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        noteLeftApp(event);
        // app_keys "front:" entries: only activities count, so a toast or the volume bar doesn't change the app in front.
        if ((!frontAppKeys.isEmpty() || !frontAppScancodes.isEmpty())
                && event.getPackageName() != null && event.getClassName() != null) {
            try {
                ComponentName window = new ComponentName(event.getPackageName().toString(), event.getClassName().toString());
                getPackageManager().getActivityInfo(window, 0);
                RemoteKeys.frontPackage = window.getPackageName();
            } catch (PackageManager.NameNotFoundException notAnActivity) {
                // a dialog, panel or overlay: the app under it is still in front
            }
        }
        // power_on_home: the firmware opened Live TV by itself at power-on, before anyone pressed a key.
        if (powerOnRedirect(powerOnLiveTv, event.getPackageName(), SystemClock.elapsedRealtime(), powerOnUntil)) {
            openHome();
            return;
        }
        // stock_home_redirect: the firmware turned the stock launcher back on and its home screen came up.
        CharSequence cls = event.getClassName();
        if (!stockHome.isEmpty() && cls != null && stockHome.contains(cls.toString())) {
            redirectFromStockHome();
        } else if (!isOwnHome(event.getPackageName(), cls) && !isStockHomePanel(event.getPackageName(), cls)) {
            // Any other window (an app, a panel, the quick panel): the person moved on, so no second look.
            otherWindowSinceRedirect = true;
        }
    }

    /** A view or dialog of the stock launcher, not one of its activities: its home screen is still what is in front. */
    private boolean isStockHomePanel(CharSequence pkg, CharSequence cls) {
        if (pkg == null || cls == null || !stockHomePackage.contentEquals(pkg)) return false;
        try {
            getPackageManager().getActivityInfo(new ComponentName(stockHomePackage, cls.toString()), 0);
            return false;
        } catch (PackageManager.NameNotFoundException notAnActivity) {
            return true;
        }
    }

    private boolean isOwnHome(CharSequence pkg, CharSequence cls) {
        return pkg != null && cls != null && getPackageName().contentEquals(pkg)
                && MainActivity.class.getName().contentEquals(cls);
    }

    /** stock_home_redirect: how long after a redirect the helper looks again, and how many times at most. */
    static final long REDIRECT_RECHECK_MS = 1200L;
    static final int REDIRECT_RECHECKS = 2;
    private int rechecksLeft;
    private boolean otherWindowSinceRedirect;
    private final Runnable recheckRedirect = this::recheckRedirect;

    /** stock_home_redirect: open this launcher, then look again shortly after. Google TV's launcherx restarts its
     *  own home screen when it has been in the background for a while ("Background timeout reached, starting home
     *  intent"), a few milliseconds after the Home key brought it up; that start can land just after the redirect
     *  and before this launcher's window is active, and then no window event comes for it (Sony XR-55X90K). */
    private void redirectFromStockHome() {
        if (running != this) return; // the Home key's delayed post, after onDestroy
        otherWindowSinceRedirect = false;
        rechecksLeft = REDIRECT_RECHECKS;
        openHome();
        handler.removeCallbacks(recheckRedirect);
        handler.postDelayed(recheckRedirect, REDIRECT_RECHECK_MS);
    }

    private void recheckRedirect() {
        if (!redirectAgain(MainActivity.inFront, otherWindowSinceRedirect, rechecksLeft)) return;
        rechecksLeft--;
        openHome();
        handler.postDelayed(recheckRedirect, REDIRECT_RECHECK_MS);
    }

    /** Again only while Home is not in front and nothing but the stock home or Home itself came up meanwhile. */
    static boolean redirectAgain(boolean homeInFront, boolean otherWindowSince, int rechecksLeft) {
        return !homeInFront && !otherWindowSince && rechecksLeft > 0;
    }

    /** How long power_on_home stays armed after the screen turns on without a reboot. */
    static final long SCREEN_ON_WINDOW_MS = 60 * 1000L;

    /** power_on_home: armed for the boot window (if this bind is part of the boot) and after every screen-on. */
    private void armPowerOnHome() {
        if (SystemClock.elapsedRealtime() < BOOT_WINDOW_MS) {
            powerOnUntil = BOOT_WINDOW_MS;
            if (powerOnAlways) handler.postDelayed(this::homeAtPowerOn, POWER_ON_ALWAYS_DELAY_MS);
        }
        if (screenOnReceiver != null) return;
        screenOnReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                powerOnUntil = SystemClock.elapsedRealtime() + SCREEN_ON_WINDOW_MS;
                if (powerOnAlways) handler.postDelayed(HomeKeyService.this::homeAtPowerOn, POWER_ON_ALWAYS_DELAY_MS);
            }
        };
        registerReceiver(screenOnReceiver, new IntentFilter(Intent.ACTION_SCREEN_ON));
    }

    /** power_on_home_always: after the firmware has brought its last source back (Philips: within 0.5 s). */
    static final long POWER_ON_ALWAYS_DELAY_MS = 800L;

    /** power_on_home_always: Home, unless a key was pressed since the screen came on (the user has the TV). */
    private void homeAtPowerOn() {
        if (stillArmed(SystemClock.elapsedRealtime(), powerOnUntil)) openHome();
    }

    static boolean stillArmed(long now, long armedUntil) {
        return now < armedUntil;
    }

    /** power_on_home: a key on Home hands the TV to the user too. With key_filter false this service sees no keys,
     *  so an input picked from the Inputs menu was sent back to Home until the window ran out. */
    static void keyOnHome() {
        HomeKeyService service = running;
        if (service == null) return;
        service.powerOnUntil = 0;
        // Home has the keys, so the redirect worked; what the key opens may send its window event late (an HDMI input).
        service.handler.removeCallbacks(service.recheckRedirect);
    }

    /** The settings menu offers Restart only while this helper is bound: it opens the system power menu. */
    static boolean canOpenPowerMenu() {
        return running != null;
    }

    /** The system power menu (Restart, and Power off where the firmware has it); the TV asks before it acts. */
    static void openPowerMenu() {
        HomeKeyService service = running;
        if (service != null) service.performGlobalAction(GLOBAL_ACTION_POWER_DIALOG);
    }

    static boolean powerOnRedirect(String liveTv, CharSequence pkg, long now, long armedUntil) {
        return !liveTv.isEmpty() && pkg != null && liveTv.contentEquals(pkg) && now < armedUntil;
    }

    /** How long after boot the first bind still counts as "at boot" for probeAtBoot. */
    static final long BOOT_WINDOW_MS = 3 * 60 * 1000L;

    /** stock_home_redirect at boot: the stock home is often on screen before Android binds this service, so no
     *  window event for it arrives (#1116). Once per boot, open ProbeActivity: when it closes, whatever was in
     *  front comes back and sends a window event, and onAccessibilityEvent covers it only if it is the stock home.
     *  An HDMI input or an app that the TV resumed at boot is left alone. */
    private void probeAtBoot() {
        int boot = Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        SharedPreferences prefs = getSharedPreferences("boot", MODE_PRIVATE);
        if (!firstBindAfterBoot(boot, prefs.getInt("probe_boot", -1), SystemClock.elapsedRealtime())) return;
        prefs.edit().putInt("probe_boot", boot).apply();
        try {
            startActivity(new Intent(this, ProbeActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        } catch (ActivityNotFoundException | SecurityException ignored) {
        }
    }

    /** kids_on_standby after a full restart: the screen was already on before this service bound, so neither
     *  SCREEN_OFF nor SCREEN_ON reached kidsOnStandbyReceiver. Switched off in the parents' evening and restarted
     *  after it, the TV would stay in the parents' mode. Once per boot, as the receiver would have done. */
    private void kidsAtBoot() {
        int boot = Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        SharedPreferences prefs = getSharedPreferences("boot", MODE_PRIVATE);
        if (!firstBindAfterBoot(boot, prefs.getInt("kids_boot", -1), SystemClock.elapsedRealtime())) return;
        prefs.edit().putInt("kids_boot", boot).apply();
        if (Kids.on(this) || parentsTime()) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(Kids.SCHEME + "://kids"))
                    .setClass(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException | SecurityException ignored) {
        }
    }

    static boolean firstBindAfterBoot(int boot, int lastBoot, long uptimeMs) {
        return boot >= 0 && boot != lastBoot && uptimeMs < BOOT_WINDOW_MS;
    }

    /** Lets the system see the key, so a long press still does what the firmware gives it. */
    private static final long HOME_KEY_DELAY_MS = 250;
    private final Handler handler = new Handler(Looper.getMainLooper());

    /** stock_home_redirect on the Home key: when the stock home is already on screen (it came up at boot, before
     *  Android bound this service), Home brings it up again with no window change, so the redirect above never
     *  fires and the TV stays on the stock home until another app opens (#1116). A short press opens this
     *  launcher shortly after the system has handled the key; a long press (Google TV's quick settings) is left
     *  alone. Held time, not repeats: key repeats are made after accessibility filtering, so none arrive here. */
    private void redirectHomeKey(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()
                && isShortPress(event.getDownTime(), event.getEventTime(), ViewConfiguration.getLongPressTimeout())) {
            handler.postDelayed(this::redirectFromStockHome, HOME_KEY_DELAY_MS);
        }
    }

    static boolean isShortPress(long downTime, long upTime, long longPressTimeout) {
        return upTime - downTime < longPressTimeout;
    }

    private void openHome() {
        Intent open = stockHomeStays() ? new Intent(this, MainActivity.class)
                : new Intent(Intent.ACTION_MAIN).setPackage(getPackageName());
        startActivity(open.addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
    }

    /** stock_home_redirect while Android's Home is still the stock launcher (launcherx on Google TV outranks this
     *  one). A Home intent would then put this launcher in the home task and make it the home process, and from
     *  Android 10 the stock launcher, no longer exempt from the limits on background activity starts, can't open
     *  apps for the remote's YouTube and Netflix buttons (#1274). openHome starts it like an app instead:
     *  CATEGORY_HOME without ACTION_MAIN is not a Home intent, but still sends MainActivity back to the first tile.
     *  A MainActivity already in the home task, as the install scripts' first start leaves it, is reused as it is
     *  until that task goes (a restart or a reinstall). With this launcher or Android's chooser as Home, openHome
     *  keeps the Home intent. */
    private boolean stockHomeStays() {
        if (stockHome.isEmpty() || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false;
        ResolveInfo home = getPackageManager().resolveActivity(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY);
        return home != null && stockHomePackage.equals(home.activityInfo.packageName);
    }

    @Override
    public void onInterrupt() {
    }
}
