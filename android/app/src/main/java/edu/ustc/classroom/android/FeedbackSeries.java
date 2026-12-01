package edu.ustc.classroom.android;

import java.util.List;

final class FeedbackSeries {
    static final String[] CODES = {"ENGAGED", "CONFUSED", "BORED", "NEED_HELP"};
    record Event(long timeMillis, String code) { }
    record Bucket(long timeMillis, String code, int count) { }
    final long startMinute;
    private final int[][] counts = new int[4][60];
    private FeedbackSeries(long startMinute) { this.startMinute = startMinute; }
    static FeedbackSeries from(List<Event> events, long nowMillis) {
        long endMinute = events.stream().mapToLong(Event::timeMillis).max().orElse(nowMillis) / 60000;
        var series = new FeedbackSeries(endMinute - 59);
        for (var event : events) {
            long minute = event.timeMillis() / 60000 - series.startMinute;
            if (minute < 0 || minute >= 60) { continue; }
            for (int i = 0; i < CODES.length; i++) {
                if (CODES[i].equals(event.code())) { series.counts[i][(int) minute]++; }
            }
        }
        return series;
    }
    int count(int category, int minute) { return counts[category][minute]; }
    static FeedbackSeries fromBuckets(List<Bucket> buckets, long nowMillis) {
        long endMinute = buckets.stream().mapToLong(Bucket::timeMillis).max().orElse(nowMillis) / 60000;
        var series = new FeedbackSeries(endMinute - 59);
        for (var bucket : buckets) {
            long minute = bucket.timeMillis() / 60000 - series.startMinute;
            if (minute < 0 || minute >= 60 || bucket.count() < 0) { continue; }
            for (int i = 0; i < CODES.length; i++) {
                if (CODES[i].equals(bucket.code())) { series.counts[i][(int) minute] += bucket.count(); }
            }
        }
        return series;
    }
    int total(int category) { return java.util.Arrays.stream(counts[category]).sum(); }
    int maximum() {
        return java.util.Arrays.stream(counts).flatMapToInt(java.util.Arrays::stream).max().orElse(1);
    }
}
