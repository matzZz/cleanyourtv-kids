package com.gathin.tvhome;

import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.net.Uri;
import android.view.KeyEvent;

/**
 * Kids mode (config.xml kids_apps): Home shows only those apps, its top bar only the parents' button, and the
 * remote's app, Settings, Inputs and voice keys do nothing. tvhome://kids turns it on, tvhome://normal or the
 * PIN (kids_pin) turns it off; the mode survives a reboot. With kids_apps empty nothing here ever runs.
 */
final class Kids {

    static final String SCHEME = "tvhome";
    static final String PREFS = "kids";
    private static final String ON = "on";
    private static final String PIN = "pin";
    /** A PIN changed on the TV that Home Assistant hasn't heard of yet (HomeKeyService.postTimeStatus sends it). */
    private static final String PIN_REPORT = "pin_report";

    private Kids() {
    }

    static boolean on(Context ctx) {
        try {
            return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ON, false);
        } catch (IllegalStateException locked) {
            return false;   // credential-protected storage before the first unlock (HomeKeyService at boot)
        }
    }

    static void set(Context ctx, boolean on) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(ON, on).commit();
    }

    /** The PIN Home Assistant set (tvhome://time?pin=1234), or null to keep config.xml's kids_pin. */
    static String storedPin(Context ctx) {
        try {
            return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(PIN, null);
        } catch (IllegalStateException locked) {
            return null;
        }
    }

    /** tvhome://time?pin=…: 4 to 8 digits replace kids_pin; true when it was one. */
    static boolean applyPin(Context ctx, Uri link) {
        String pin = link == null ? null : link.getQueryParameter(PIN);
        if (pin == null || !pin.matches("[0-9]{4,8}")) return false;
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(PIN, pin).remove(PIN_REPORT).commit();
        return true;
    }

    /** The parents changed the PIN on the TV: it replaces kids_pin and goes to Home Assistant with the next status. */
    static void setPinOnTv(Context ctx, String pin) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(PIN, pin).putBoolean(PIN_REPORT, true).commit();
    }

    /** The PIN Home Assistant still has to hear of, or null. */
    static String pinToReport(Context ctx) {
        try {
            android.content.SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            return p.getBoolean(PIN_REPORT, false) ? p.getString(PIN, null) : null;
        } catch (IllegalStateException locked) {
            return null;
        }
    }

    /** Home Assistant took the reported PIN; a newer change on the TV stays to be sent. */
    static void pinReported(Context ctx, String pin) {
        android.content.SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (pin.equals(p.getString(PIN, null))) p.edit().remove(PIN_REPORT).apply();
    }

    /** Kids mode starts (or the TV comes on in it): the media volume goes to kids_volume, never above kids_volume_max. */
    static void startVolume(Context ctx, Config cfg) {
        int start = cfg.kidsVolumeMax >= 0 && cfg.kidsVolume > cfg.kidsVolumeMax ? cfg.kidsVolumeMax : cfg.kidsVolume;
        if (start < 0) return;
        AudioManager audio = ctx.getSystemService(AudioManager.class);
        if (audio == null) return;
        try {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.min(start, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)), 0);
        } catch (SecurityException doNotDisturb) {
            // the volume stays as it was
        }
    }

    /** tvhome://kids or tvhome://normal: switches the mode. True only when it changed. */
    static boolean handle(Context ctx, Intent intent) {
        Boolean want = wanted(intent == null ? null : intent.getData());
        if (want == null || want == on(ctx)) return false;
        set(ctx, want);
        return true;
    }

    /** The mode a tvhome:// link asks for, or null for any other link. */
    static Boolean wanted(Uri data) {
        if (data == null || !SCHEME.equals(data.getScheme())) return null;
        if ("kids".equals(data.getHost())) return true;
        if ("normal".equals(data.getHost())) return false;
        return null;
    }

    /** Keys that lead out of the kids' apps whatever the config maps them to: Settings, Inputs, voice search. */
    static boolean blocksKey(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_SETTINGS:
            case KeyEvent.KEYCODE_TV_INPUT:
            case KeyEvent.KEYCODE_TV_INPUT_HDMI_1:
            case KeyEvent.KEYCODE_TV_INPUT_HDMI_2:
            case KeyEvent.KEYCODE_TV_INPUT_HDMI_3:
            case KeyEvent.KEYCODE_TV_INPUT_HDMI_4:
            case KeyEvent.KEYCODE_SEARCH:
            case KeyEvent.KEYCODE_ASSIST:
            case KeyEvent.KEYCODE_VOICE_ASSIST:
            case KeyEvent.KEYCODE_GUIDE:
            case KeyEvent.KEYCODE_DVR:
            case KeyEvent.KEYCODE_TV:
                return true;
            default:
                return false;
        }
    }
}
