package edu.ustc.classroom.android;

import static org.junit.Assert.*;
import org.junit.Test;

public class ThreeClassSummaryTest {
    @Test public void partialCoverageKeepsUnknownSeparateFromThreeClasses() {
        var result = ThreeClassSummary.read(2, 1, 1, 1, 5, 4, .8);
        assertNotNull(result);
        assertEquals(2, result.engaged());
        assertEquals(1, result.confused());
        assertEquals(1, result.bored());
        assertEquals(1, result.unknown());
        assertEquals(4, result.classified());
        assertEquals(5, result.total());
        assertEquals("80.0%", VisionSummary.percentage(result.coverage()));
    }

    @Test public void noTracksAndAllUnknownHaveDifferentCoverage() {
        var none = ThreeClassSummary.read(0, 0, 0, 0, 0, 0, null);
        assertNotNull(none);
        assertEquals("无有效数据", VisionSummary.percentage(none.coverage()));
        var unknown = ThreeClassSummary.read(0, 0, 0, 5, 5, 0, 0);
        assertNotNull(unknown);
        assertEquals("0.0%", VisionSummary.percentage(unknown.coverage()));
        assertNull(ThreeClassSummary.read(0, 0, 0, 0, 0, 0, 0));
        assertNull(ThreeClassSummary.read(0, 0, 0, 0, 0, 0, false));
    }

    @Test public void missingOrInvalidCountsCannotFabricateZeroEstimates() {
        for (Object invalid : new Object[]{null, "1", true, -1, 1.5, 361, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertNull(ThreeClassSummary.read(invalid, 0, 0, 0, 1, 1, 1));
        }
        assertNull(ThreeClassSummary.read(2, 0, 0, 1, 2, 2, 1));
        assertNull(ThreeClassSummary.read(1, 1, 1, 1, 4, 2, .5));
    }

    @Test public void coverageMustMatchClassifiedFraction() {
        for (Object invalid : new Object[]{null, "0.5", -.5, 1.1, Double.NaN, Double.POSITIVE_INFINITY, .8}) {
            assertNull(ThreeClassSummary.read(1, 0, 0, 1, 2, 1, invalid));
        }
        assertNotNull(ThreeClassSummary.read(360, 0, 0, 0, 360, 360, 1));
    }
}
