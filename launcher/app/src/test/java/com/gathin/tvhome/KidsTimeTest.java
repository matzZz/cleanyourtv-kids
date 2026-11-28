package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Kids mode's screen time: 50 minutes on weekdays, 60 at weekends, a 30-minute break after 26, 10:00 to 19:30. */
public class KidsTimeTest {

    private static final long MIN = 60_000L;
    /** A Monday and a Saturday, as day keys; the millis only need to move forward consistently. */
    private static final int MONDAY = 20261026, SATURDAY = 20261024;

    private static KidsTime.Moment at(int day, boolean weekend, int hour, int minute, long millis) {
        return new KidsTime.Moment(millis, day, hour * 60 + minute, weekend);
    }

    /** Watches from hour:minute for so many minutes in ticks; returns the last moment. */
    private static KidsTime.Moment watch(KidsTime t, int day, boolean weekend, int hour, int minute, long startMillis, int minutes) {
        KidsTime.Moment m = null;
        for (long ms = 0; ms <= minutes * MIN; ms += KidsTime.TICK_MS) {
            int total = hour * 60 + minute + (int) (ms / MIN);
            m = new KidsTime.Moment(startMillis + ms, day, total, weekend);
            t.tick(m, true);
        }
        return m;
    }

    @Test
    public void breakComesAfterTwentySixMinutesInARow() {
        KidsTime t = new KidsTime();
        KidsTime.Moment m = watch(t, MONDAY, false, 15, 0, 1_000_000L, 26);
        assertEquals(KidsTime.Block.PAUSE, t.block(m));
        assertEquals(26 * MIN, t.usedMs);
        // 30 minutes later the break is over and 24 minutes of the 50 are left.
        KidsTime.Moment later = at(MONDAY, false, 15, 56, m.millis + 30 * MIN);
        t.tick(later, false);
        assertEquals(KidsTime.Block.NONE, t.block(later));
        assertEquals(24 * MIN, t.dayLeftMs(later));
    }

    @Test
    public void thiefsStarsLengthenTheSittingEvenAfterALongGap() {
        KidsTime t = new KidsTime();
        // watched in the morning, then Home sits for an hour: the sitting is long over
        KidsTime.Moment m = watch(t, MONDAY, false, 10, 0, 1_000_000L, 5);
        KidsTime.Moment home = at(MONDAY, false, 11, 5, m.millis + 60 * MIN);
        t.tick(home, false);
        assertEquals(26 * MIN, t.leftMs(home));
        assertEquals(2, t.grantSorry(home, 2));
        // ticks on Home keep the two minutes for this sitting and the day
        KidsTime.Moment next = at(MONDAY, false, 11, 6, home.millis + KidsTime.TICK_MS);
        t.tick(next, false);
        assertEquals(28 * MIN, t.leftMs(next));
        // gone with the sitting once a whole break has passed since
        KidsTime.Moment later = at(MONDAY, false, 11, 40, home.millis + 31 * MIN);
        t.tick(later, false);
        assertEquals(26 * MIN, t.sessionLeftMs(later));
        // at most six a day
        assertEquals(4, t.grantSorry(later, 9));
        assertEquals(0, t.grantSorry(later, 1));
    }

    @Test
    public void weekdayAllowanceRunsOutAfterFiftyMinutes() {
        KidsTime t = new KidsTime();
        KidsTime.Moment m = watch(t, MONDAY, false, 11, 0, 1_000_000L, 26);
        KidsTime.Moment back = at(MONDAY, false, 12, 0, m.millis + 34 * MIN);
        t.tick(back, false);
        m = watch(t, MONDAY, false, 12, 0, back.millis, 24);
        assertEquals(KidsTime.Block.DAY_USED, t.block(m));
        assertEquals(50 * MIN, t.usedMs);
    }

    @Test
    public void weekendAllowsSixtyMinutes() {
        KidsTime t = new KidsTime();
        KidsTime.Moment m = at(SATURDAY, true, 11, 0, 1_000_000L);
        t.tick(m, false);
        assertEquals(60 * MIN, t.dayLeftMs(m));
    }

    @Test
    public void onlyBetweenTenAndHalfPastSeven() {
        KidsTime t = new KidsTime();
        assertEquals(KidsTime.Block.OUTSIDE, t.block(at(MONDAY, false, 9, 59, 1L)));
        assertEquals(KidsTime.Block.NONE, t.block(at(MONDAY, false, 10, 0, 2L)));
        assertEquals(KidsTime.Block.NONE, t.block(at(MONDAY, false, 19, 29, 3L)));
        assertEquals(KidsTime.Block.OUTSIDE, t.block(at(MONDAY, false, 19, 30, 4L)));
    }

    @Test
    public void parentsExtraTimeEndsTheBreakAndRunsPastTheEvening() {
        KidsTime t = new KidsTime();
        KidsTime.Moment m = watch(t, MONDAY, false, 15, 0, 1_000_000L, 26);
        t.add(m, 15);
        assertEquals(KidsTime.Block.NONE, t.block(m));
        KidsTime.Moment evening = at(MONDAY, false, 19, 40, m.millis + 5 * MIN);
        assertEquals(KidsTime.Block.NONE, t.block(evening));
        KidsTime.Moment tooLate = at(MONDAY, false, 19, 55, m.millis + 20 * MIN);
        assertEquals(KidsTime.Block.OUTSIDE, t.block(tooLate));
    }

    @Test
    public void takingMinutesUndoesAddedOnes() {
        KidsTime t = new KidsTime();
        KidsTime.Moment m = at(MONDAY, false, 19, 25, 1_000_000L);
        t.add(m, 15);
        t.take(m, 5);
        assertEquals(60 * MIN, t.dayLeftMs(m));
        // +15 at 19:25 runs to 19:40; taking 5 back ends it at 19:35.
        assertEquals(KidsTime.Block.NONE, t.block(at(MONDAY, false, 19, 34, m.millis + 9 * MIN)));
        assertEquals(KidsTime.Block.OUTSIDE, t.block(at(MONDAY, false, 19, 36, m.millis + 11 * MIN)));
        t.take(m, 100);
        assertEquals(0, t.dayLeftMs(m));
    }

    @Test
    public void aNewDayStartsFromNothing() {
        KidsTime t = new KidsTime();
        KidsTime.Moment m = watch(t, MONDAY, false, 15, 0, 1_000_000L, 26);
        t.unlimitedToday(m);
        KidsTime.Moment tomorrow = at(MONDAY + 1, false, 11, 0, m.millis + 20 * 60 * MIN);
        t.tick(tomorrow, false);
        assertEquals(0, t.usedMs);
        assertEquals(50 * MIN, t.dayLeftMs(tomorrow));
        assertEquals(KidsTime.Block.NONE, t.block(tomorrow));
    }

    @Test
    public void timeWithTheTvOffIsNotCounted() {
        KidsTime t = new KidsTime();
        KidsTime.Moment m = watch(t, MONDAY, false, 15, 0, 1_000_000L, 10);
        // Off for an hour: the first tick after the gap counts nothing, and the sitting starts again.
        KidsTime.Moment back = at(MONDAY, false, 16, 10, m.millis + 60 * MIN);
        t.tick(back, true);
        assertEquals(10 * MIN, t.usedMs);
        assertEquals(0, t.sessionMs);
    }

    @Test
    public void unlimitedTodayLeavesNothingToStop() {
        KidsTime t = new KidsTime();
        KidsTime.Moment m = at(MONDAY, false, 21, 0, 1_000_000L);
        t.unlimitedToday(m);
        assertEquals(KidsTime.Block.NONE, t.block(m));
        assertEquals(Long.MAX_VALUE, t.leftMs(m));
    }

    @Test
    public void aLockStopsEverythingUntilLifted() {
        KidsTime t = new KidsTime();
        KidsTime.Moment m = at(MONDAY, false, 15, 0, 1_000_000L);
        t.unlimitedToday(m);
        t.locked = true;
        assertEquals(KidsTime.Block.LOCKED, t.block(m));
        assertEquals(0, t.leftMs(m));
        // Still locked the next day; nothing counts meanwhile.
        KidsTime.Moment tomorrow = at(MONDAY + 1, false, 11, 0, m.millis + 20 * 60 * MIN);
        t.tick(tomorrow, true);
        assertEquals(KidsTime.Block.LOCKED, t.block(tomorrow));
        assertEquals(0, t.usedMs);
        t.locked = false;
        assertEquals(KidsTime.Block.NONE, t.block(tomorrow));
    }

    @Test
    public void clockTextRoundTrips() {
        assertEquals(19 * 60 + 30, KidsTime.clock("19:30", 0));
        assertEquals("10:00", KidsTime.clock(10 * 60));
        assertTrue(KidsTime.clock("abc", 7) == 7);
    }
}
