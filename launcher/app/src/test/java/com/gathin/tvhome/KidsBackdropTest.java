package com.gathin.tvhome;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Kids mode's backdrop: the night scene from 17:00 until 6:00, the day scene in between. */
public class KidsBackdropTest {

    @Test
    public void nightRunsFromFiveInTheEveningToSixInTheMorning() {
        assertTrue(KidsBackdrop.isNight(17));
        assertTrue(KidsBackdrop.isNight(18));
        assertTrue(KidsBackdrop.isNight(23));
        assertTrue(KidsBackdrop.isNight(0));
        assertTrue(KidsBackdrop.isNight(5));
    }

    @Test
    public void dayRunsFromSixToFive() {
        assertFalse(KidsBackdrop.isNight(6));
        assertFalse(KidsBackdrop.isNight(12));
        assertFalse(KidsBackdrop.isNight(16));
    }
}
