package edu.ustc.classroom.android;

import static org.junit.Assert.assertEquals;
import org.junit.Test;

public class VisionSummaryTest {
    @Test public void zeroIsAnObservationAndMissingIsNotZero() {
        assertEquals("0.0%", VisionSummary.percentage(0));
        assertEquals("无有效数据", VisionSummary.percentage(null));
        assertEquals("无有效数据", VisionSummary.percentage("0.5"));
    }
    @Test public void rejectsCorruptRatesAndPreservesValidBoundaries() {
        for (double value : new double[]{-1, 1.1, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertEquals("无有效数据", VisionSummary.percentage(value));
        }
        assertEquals("100.0%", VisionSummary.percentage(1));
        assertEquals("75.0%", VisionSummary.percentage(.75));
    }
}
