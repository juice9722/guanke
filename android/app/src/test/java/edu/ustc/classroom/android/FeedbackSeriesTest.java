package edu.ustc.classroom.android;

import java.util.List;
import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class FeedbackSeriesTest {
    @Test public void aggregatedBucketsRetainCountsWithoutExpandingEvents() {
        var series = FeedbackSeries.fromBuckets(List.of(
                new FeedbackSeries.Bucket(60000, "BORED", 4),
                new FeedbackSeries.Bucket(3660000, "CONFUSED", 25),
                new FeedbackSeries.Bucket(3660000, "CONFUSED", 5),
                new FeedbackSeries.Bucket(3660000, "ENGAGED", -1)), 0);
        assertEquals(30, series.count(1, 59));
        assertEquals(0, series.total(2));
        assertEquals(0, series.total(0));
    }
    @Test public void countsMinuteBoundariesAndExcludesOlderRecords() {
        var series = FeedbackSeries.from(List.of(
                new FeedbackSeries.Event(60000, "ENGAGED"),
                new FeedbackSeries.Event(120000, "CONFUSED"),
                new FeedbackSeries.Event(3719999, "NEED_HELP"),
                new FeedbackSeries.Event(3710000, "CONFUSED")), 999999999);
        assertEquals(2, series.startMinute);
        assertEquals(0, series.total(0));
        assertEquals(1, series.count(1, 0));
        assertEquals(1, series.count(1, 59));
        assertEquals(1, series.count(3, 59));
    }
    @Test public void emptyFeedbackHasNoInventedCounts() {
        var series = FeedbackSeries.from(List.of(), 6000000);
        assertEquals(41, series.startMinute);
        for (int i = 0; i < 4; i++) { assertEquals(0, series.total(i)); }
    }
}
