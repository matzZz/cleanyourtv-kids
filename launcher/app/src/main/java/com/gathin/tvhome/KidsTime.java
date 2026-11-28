package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import java.util.Calendar;

/**
 * Kids mode's screen time (config.xml kids_time_*): a daily allowance (weekdays and weekends apart), a forced break
 * after so many minutes in a row, and the hours it is allowed in. Time counts while a kids' app or the console
 * (kids_inputs) is on screen in kids mode; Home and its notices don't count (HomeKeyService decides). Parents add time, end a break or lift the limit for today behind the PIN or from Home
 * Assistant (tvhome://time links). The logic works on plain values so the JVM tests can drive it; load and save
 * keep it in SharedPreferences, shared by Home and HomeKeyService.
 */
final class KidsTime {

    static final String PREFS = "kids_time";
    /** When HomeKeyService puts the TV to standby (wall clock), for Home's countdown; 0 or past: none pending. */
    static final String SLEEP_AT = "sleep_at";
    /** How long the out-of-time notice stays before the TV goes to standby (its countdown ring runs over this). */
    static final long STANDBY_MS = 90_000L;
    /** HomeKeyService counts in steps of this; a longer gap (the TV was off) is not counted. */
    static final long TICK_MS = 30_000L;
    private static final long MINUTE = 60_000L;

    enum Block { NONE, LOCKED, PAUSE, DAY_USED, OUTSIDE }

    /** The limits, in minutes; from and until are minutes since midnight. */
    int weekday = 50, weekend = 60, session = 26, pause = 30, from = 10 * 60, until = 19 * 60 + 30, warn = 5;
    /** Minutes on the kids' Home without an app before the TV goes to standby (HomeKeyService); 0: never. */
    int idleOff = 5;
    /** The TV comes on in the parents' mode between these (minutes since midnight, may wrap past midnight); equal: never. */
    int parentsFrom, parentsUntil;

    /** Today's count: the day it is for (yyyymmdd), the time used, the time in this sitting, and the extras. */
    int day;
    long usedMs, sessionMs, bonusMs;
    /** Wall-clock times: break ends; parents' extra time may run past "until" up to here; the last tick; the last tick watched. */
    long pauseUntil, extraUntil, lastTick, lastWatch;
    /** A break the parents asked for (?pause_in=60): when it starts (wall clock, 0: none) and how long it lasts. */
    long pauseAt;
    int pauseFor;
    /** The break running now is one the parents asked for: it holds on an unlimited day too. */
    boolean pauseForced;
    /** Bonus minutes the tile thief gave today (KidsSurprise's apology stars), at most SORRY_MAX. */
    int sorryToday;
    /** The thief's minutes count for this sitting too, not only for the day; gone with the sitting. */
    long sittingBonusMs, sittingBonusAt;
    static final int SORRY_MAX = 6;
    boolean unlimited;
    /** Parents locked the TV: no screen time at all until they unlock it, across days. */
    boolean locked;

    /** One moment as the rules see it: the day, the minute of the day and whether it is a weekend. */
    static final class Moment {
        final long millis;
        final int day, minuteOfDay;
        final boolean weekend;

        Moment(long millis, int day, int minuteOfDay, boolean weekend) {
            this.millis = millis;
            this.day = day;
            this.minuteOfDay = minuteOfDay;
            this.weekend = weekend;
        }

        static Moment of(long millis) {
            Calendar c = Calendar.getInstance();
            c.setTimeInMillis(millis);
            int dow = c.get(Calendar.DAY_OF_WEEK);
            return new Moment(millis, c.get(Calendar.YEAR) * 10000 + (c.get(Calendar.MONTH) + 1) * 100 + c.get(Calendar.DAY_OF_MONTH),
                    c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE), dow == Calendar.SATURDAY || dow == Calendar.SUNDAY);
        }
    }

    int allowanceMinutes(Moment m) {
        return m.weekend ? weekend : weekday;
    }

    /** A new day starts with nothing used and no extras. */
    private void roll(Moment m) {
        if (day == m.day) return;
        day = m.day;
        usedMs = 0;
        sessionMs = 0;
        sittingBonusMs = 0;
        bonusMs = 0;
        unlimited = false;
        extraUntil = 0;
        pauseUntil = 0;
        pauseForced = false;
        sorryToday = 0;
    }

    /**
     * Counts the time since the last tick when the kids were watching and nothing blocks it. Reaching the sitting
     * limit starts the break; a gap as long as the break (TV off, kids mode off) ends the sitting by itself.
     */
    void tick(Moment m, boolean watching) {
        roll(m);
        startAskedPause(m);
        // As long a gap as the break, however it came about (TV off, nobody ticking meanwhile), ends the sitting.
        if (lastWatch != 0 && m.millis - lastWatch >= pause * MINUTE) {
            sessionMs = 0;
            // The thief's minutes, given on Home after a long gap, belong to the sitting that comes next: they only go
            // once a whole break has passed since they were given.
            if (pause > 0 && m.millis - sittingBonusAt >= pause * MINUTE) sittingBonusMs = 0;
        }
        long dt = lastTick == 0 ? 0 : m.millis - lastTick;
        if (dt < 0 || dt > 2 * TICK_MS) dt = 0;
        if (watching && block(m) == Block.NONE) {
            usedMs += dt;
            if (!unlimited) {
                sessionMs += dt;
                if (session > 0 && sessionMs >= session * MINUTE + sittingBonusMs) {
                    sessionMs = 0;
                    sittingBonusMs = 0;
                    pauseUntil = m.millis + pause * MINUTE;
                }
            }
        }
        if (watching) lastWatch = m.millis;
        lastTick = m.millis;
    }

    /** The parents' break is due: it starts now, for pauseFor minutes. */
    private void startAskedPause(Moment m) {
        if (pauseAt == 0 || m.millis < pauseAt) return;
        pauseUntil = pauseAt + pauseFor * MINUTE;
        pauseAt = 0;
        pauseForced = true;
        sessionMs = 0;
        sittingBonusMs = 0;
    }

    Block block(Moment m) {
        if (locked) return Block.LOCKED;
        startAskedPause(m);
        if (pauseForced && pauseUntil > m.millis) return Block.PAUSE;
        if (day == m.day && unlimited) return Block.NONE;
        if (pauseUntil > m.millis) return Block.PAUSE;
        long used = day == m.day ? usedMs : 0, bonus = day == m.day ? bonusMs : 0;
        if (used >= allowanceMinutes(m) * MINUTE + bonus) return Block.DAY_USED;
        if ((m.minuteOfDay < from || m.minuteOfDay >= until) && m.millis >= extraUntil) return Block.OUTSIDE;
        return Block.NONE;
    }

    /** Minutes left today, in this sitting and before "until" (Long.MAX_VALUE where that doesn't limit). */
    long dayLeftMs(Moment m) {
        if (day == m.day && unlimited) return Long.MAX_VALUE;
        long used = day == m.day ? usedMs : 0, bonus = day == m.day ? bonusMs : 0;
        return Math.max(0, allowanceMinutes(m) * MINUTE + bonus - used);
    }

    long sessionLeftMs(Moment m) {
        if ((day == m.day && unlimited) || session <= 0) return Long.MAX_VALUE;
        return Math.max(0, session * MINUTE + (day == m.day ? sittingBonusMs - sessionMs : 0));
    }

    long windowLeftMs(Moment m) {
        if (day == m.day && unlimited) return Long.MAX_VALUE;
        return Math.max(Math.max(0, (until - m.minuteOfDay) * MINUTE), extraUntil - m.millis);
    }

    /** Until the break the parents asked for, or Long.MAX_VALUE when none is coming. */
    long askedPauseLeftMs(Moment m) {
        return pauseAt == 0 ? Long.MAX_VALUE : Math.max(0, pauseAt - m.millis);
    }

    /** What is left before anything stops the kids, or 0 when something already does. */
    long leftMs(Moment m) {
        if (block(m) != Block.NONE) return 0;
        return Math.min(askedPauseLeftMs(m), Math.min(dayLeftMs(m), Math.min(sessionLeftMs(m), windowLeftMs(m))));
    }

    // ---- parents ---------------------------------------------------------------------------------

    /** More time today: it ends a break, and may run past "until" by as much. */
    void add(Moment m, int minutes) {
        roll(m);
        bonusMs += minutes * MINUTE;
        pauseUntil = 0;
        sessionMs = 0;
        sittingBonusMs = 0;
        extraUntil = Math.max(extraUntil, m.millis) + minutes * MINUTE;
    }

    /** Less time today (tvhome://time?add=-5, a mis-tap on "+5"): undoes added minutes, a break stays ended. */
    void take(Moment m, int minutes) {
        roll(m);
        bonusMs -= minutes * MINUTE;
        if (extraUntil > m.millis) extraUntil = Math.max(m.millis, extraUntil - minutes * MINUTE);
    }

    /** The thief's apology: up to wanted bonus minutes, at most SORRY_MAX a day; the minutes given. */
    int grantSorry(Moment m, int wanted) {
        roll(m);
        int n = Math.max(0, Math.min(wanted, SORRY_MAX - sorryToday));
        sorryToday += n;
        bonusMs += n * MINUTE;
        sittingBonusMs += n * MINUTE;
        sittingBonusAt = m.millis;
        if (n > 0) extraUntil = Math.max(extraUntil, m.millis) + n * MINUTE;
        return n;
    }

    void endPause(Moment m) {
        roll(m);
        pauseUntil = 0;
        pauseAt = 0;
        pauseForced = false;
        sessionMs = 0;
        sittingBonusMs = 0;
    }

    void unlimitedToday(Moment m) {
        roll(m);
        unlimited = true;
        pauseUntil = 0;
        sessionMs = 0;
        sittingBonusMs = 0;
    }

    /** Today as if it had just begun: nothing used, no break, no extras. */
    void resetToday(Moment m) {
        day = 0;
        pauseAt = 0;
        roll(m);
    }

    /**
     * tvhome://time?add=15 (or add=-5), ?pause=end, ?unlimited=today, ?reset=today, ?lock=on / ?lock=off, or new limits:
     * ?weekday=50&amp;weekend=60&amp;session=26&amp;break=30&amp;from=10:00&amp;until=19:30&amp;warn=5&amp;idle_off=5
     * &amp;parents_from=20:30&amp;parents_until=6:00. True when it was one.
     */
    boolean applyLink(Uri link, Moment m) {
        if (link == null || !Kids.SCHEME.equals(link.getScheme()) || !"time".equals(link.getHost())) return false;
        int add = number(link.getQueryParameter("add"), 0);
        if (add > 0) add(m, Math.min(add, 24 * 60));
        if (add < 0) take(m, Math.min(-add, 24 * 60));
        if ("end".equals(link.getQueryParameter("pause"))) endPause(m);
        // ?sorry=reset: the thief may give his 6 bonus minutes again today (the ones given stay).
        if ("reset".equals(link.getQueryParameter("sorry"))) {
            roll(m);
            sorryToday = 0;
        }
        // ?pause_in=60&pause_for=15: a break in 60 s, for 15 minutes (the usual break when pause_for is missing or 0).
        int in = number(link.getQueryParameter("pause_in"), -1);
        if (in >= 0) {
            roll(m);
            int minutes = number(link.getQueryParameter("pause_for"), 0);
            pauseFor = clamp(minutes > 0 ? minutes : pause > 0 ? pause : 15, 1, 24 * 60);
            pauseAt = m.millis + Math.min(in, 3600) * 1000L;
        }
        if ("today".equals(link.getQueryParameter("unlimited"))) unlimitedToday(m);
        if ("today".equals(link.getQueryParameter("reset"))) resetToday(m);
        if ("on".equals(link.getQueryParameter("lock"))) locked = true;
        if ("off".equals(link.getQueryParameter("lock"))) locked = false;
        weekday = clamp(number(link.getQueryParameter("weekday"), weekday), 0, 24 * 60);
        weekend = clamp(number(link.getQueryParameter("weekend"), weekend), 0, 24 * 60);
        session = clamp(number(link.getQueryParameter("session"), session), 0, 24 * 60);
        pause = clamp(number(link.getQueryParameter("break"), pause), 0, 24 * 60);
        warn = clamp(number(link.getQueryParameter("warn"), warn), 0, 60);
        idleOff = clamp(number(link.getQueryParameter("idle_off"), idleOff), 0, 60);
        from = clamp(clock(link.getQueryParameter("from"), from), 0, 24 * 60);
        until = clamp(clock(link.getQueryParameter("until"), until), 0, 24 * 60);
        parentsFrom = clamp(clock(link.getQueryParameter("parents_from"), parentsFrom), 0, 24 * 60);
        parentsUntil = clamp(clock(link.getQueryParameter("parents_until"), parentsUntil), 0, 24 * 60);
        return true;
    }

    /** Within parents_from–parents_until: the TV comes on in the parents' mode (HomeKeyService). */
    boolean parentsTime(Moment m) {
        int from = parentsFrom % (24 * 60), to = parentsUntil % (24 * 60), now = m.minuteOfDay;
        if (from == to) return false;
        return from < to ? now >= from && now < to : now >= from || now < to;
    }

    private static int number(String s, int fallback) {
        if (s == null) return fallback;
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** "10:00" or "10" to minutes since midnight. */
    static int clock(String s, int fallback) {
        if (s == null) return fallback;
        String[] p = s.trim().split(":");
        try {
            int h = Integer.parseInt(p[0]), min = p.length > 1 ? Integer.parseInt(p[1]) : 0;
            return h * 60 + min;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    static String clock(int minuteOfDay) {
        return String.format(java.util.Locale.ROOT, "%d:%02d", minuteOfDay / 60, minuteOfDay % 60);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    // ---- storage ---------------------------------------------------------------------------------

    /** The stored state, with the limits from config.xml until parents changed them. */
    static KidsTime load(Context ctx, Config cfg) {
        KidsTime t = new KidsTime();
        t.weekday = cfg.kidsTimeWeekday;
        t.weekend = cfg.kidsTimeWeekend;
        t.session = cfg.kidsTimeSession;
        t.pause = cfg.kidsTimeBreak;
        t.from = cfg.kidsTimeFrom;
        t.until = cfg.kidsTimeUntil;
        t.warn = cfg.kidsTimeWarn;
        t.idleOff = cfg.kidsIdleOff;
        SharedPreferences p;
        try {
            p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        } catch (IllegalStateException locked) {
            return t;
        }
        t.weekday = p.getInt("weekday", t.weekday);
        t.weekend = p.getInt("weekend", t.weekend);
        t.session = p.getInt("session", t.session);
        t.pause = p.getInt("break", t.pause);
        t.from = p.getInt("from", t.from);
        t.until = p.getInt("until", t.until);
        t.warn = p.getInt("warn", t.warn);
        t.idleOff = p.getInt("idle_off", t.idleOff);
        t.parentsFrom = p.getInt("parents_from", 0);
        t.parentsUntil = p.getInt("parents_until", 0);
        t.day = p.getInt("day", 0);
        t.usedMs = p.getLong("used", 0);
        t.sessionMs = p.getLong("sitting", 0);
        t.bonusMs = p.getLong("bonus", 0);
        t.pauseUntil = p.getLong("pause_until", 0);
        t.pauseAt = p.getLong("pause_at", 0);
        t.pauseFor = p.getInt("pause_for", 0);
        t.pauseForced = p.getBoolean("pause_forced", false);
        t.sorryToday = p.getInt("sorry_today", 0);
        t.sittingBonusMs = p.getLong("sitting_bonus", 0);
        t.sittingBonusAt = p.getLong("sitting_bonus_at", 0);
        t.extraUntil = p.getLong("extra_until", 0);
        t.lastTick = p.getLong("last_tick", 0);
        t.lastWatch = p.getLong("last_watch", 0);
        t.unlimited = p.getBoolean("unlimited", false);
        t.locked = p.getBoolean("locked", false);
        return t;
    }

    void save(Context ctx) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt("weekday", weekday).putInt("weekend", weekend).putInt("session", session)
                .putInt("break", pause).putInt("from", from).putInt("until", until).putInt("warn", warn).putInt("idle_off", idleOff)
                .putInt("parents_from", parentsFrom).putInt("parents_until", parentsUntil)
                .putInt("day", day).putLong("used", usedMs).putLong("sitting", sessionMs).putLong("bonus", bonusMs)
                .putLong("pause_until", pauseUntil).putLong("extra_until", extraUntil)
                .putLong("pause_at", pauseAt).putInt("pause_for", pauseFor).putBoolean("pause_forced", pauseForced).putInt("sorry_today", sorryToday).putLong("sitting_bonus", sittingBonusMs).putLong("sitting_bonus_at", sittingBonusAt)
                .putLong("last_tick", lastTick).putLong("last_watch", lastWatch).putBoolean("unlimited", unlimited).putBoolean("locked", locked)
                .apply();
    }
}
