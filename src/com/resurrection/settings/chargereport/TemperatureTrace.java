// SPDX-License-Identifier: Apache-2.0
package com.resurrection.settings.chargereport;

import java.util.ArrayDeque;

/** Only the selected sensor's window is held in memory. All timestamps are epoch ms. */
final class TemperatureTrace {
    static final long DAY = 86_400_000L;
    static final long[] RANGES = {60_000, 3_600_000, 7_200_000, 21_600_000, 43_200_000, DAY};
    record Point(long time, float value, long session) {}
    record Stats(float low, float mean, float high) {}
    private final ArrayDeque<Point> points = new ArrayDeque<>();

    static long cutoff(long now, long full) {
        return Math.max(now - DAY, full > 0 && full <= now ? full : 0);
    }

    void trim(long start) {
        while (!points.isEmpty() && points.peekFirst().time() < start) points.removeFirst();
    }

    void add(long now, float value, long session) {
        if (!Float.isFinite(value)) return;
        if (!points.isEmpty() && points.peekLast().time() > now) points.clear();
        if (!points.isEmpty() && points.peekLast().time() == now) points.removeLast();
        points.addLast(new Point(now, value, session));
    }

    // Only the pack broadcast and BatteryStats use the same temperature source.
    // Never splice pack history into another sensor, including a named HAL sensor.
    TemperatureTrace withBatteryHistory(java.util.SortedMap<Long, DashboardHistory.Sample> past) {
        TemperatureTrace result = new TemperatureTrace();
        var it = past.entrySet().iterator();
        var next = it.hasNext() ? it.next() : null;
        Point previous = null;
        for (Point live : points) {
            while (next != null && next.getKey() <= live.time()) {
                if (next.getKey() < live.time() && !connected(previous, live)) {
                    result.add(next.getKey(), next.getValue().celsius(), 0);
                }
                next = it.hasNext() ? it.next() : null;
            }
            result.points.add(live);
            previous = live;
        }
        return result;
    }

    static boolean connected(Point a, Point b) {
        if (a == null) return false;
        if (a.session() == 0 || b.session() == 0) return b.time() - a.time() <= 900000;
        return a.session() == b.session() && b.time() - a.time() <= 6000;
    }

    void dropAfter(long time) {
        while (!points.isEmpty() && points.peekLast().time() > time) points.removeLast();
    }

    // Select extrema in time order, keeping boundaries even within one pixel.
    // Keep original connectivity: reduced point spacing is not a sensor outage.
    private final java.util.Set<Long> breaks = new java.util.HashSet<>();

    boolean startsRun(Point point) { return !breaks.isEmpty() && breaks.contains(point.time()); }

    private void bucket(Point first, Point low, Point high, Point last) {
        points.addLast(first);
        Point early = low.time() <= high.time() ? low : high;
        Point late = early == low ? high : low;
        if (early != first && early != last) points.addLast(early);
        if (late != early && late != first && late != last) points.addLast(late);
        if (last != first) points.addLast(last);
    }

    TemperatureTrace plot(long now, long window, int width, boolean battery) {
        var out = new TemperatureTrace();
        long start = now - window;
        int columns = width > 0 ? width : 1024;
        long column = -1;
        Point first = null, low = null, high = null, last = null;
        for (Point p : points) {
            if (p.time() < start || p.time() > now) continue;
            long x = (p.time() - start) * columns / window;
            boolean boundary = last != null && (battery
                    ? last.session() != p.session() : !connected(last, p));
            if (first == null || x != column || boundary) {
                if (first != null) out.bucket(first, low, high, last);
                if (boundary && !battery) out.breaks.add(p.time());
                first = low = high = p;
                column = x;
            }
            if (p.value() < low.value()) low = p;
            if (p.value() > high.value()) high = p;
            last = p;
        }
        if (first != null) out.bucket(first, low, high, last);
        return out;
    }

    Iterable<Point> samples() { return points; }
    boolean empty() { return points.isEmpty(); }
    long lastTime() { return points.getLast().time(); }
    float current() { return points.getLast().value(); }

    Stats stats() {
        float low = current(), high = low;
        double sum = 0;
        for (Point p : points) {
            low = Math.min(low, p.value());
            high = Math.max(high, p.value());
            sum += p.value();
        }
        return new Stats(low, (float) (sum / points.size()), high);
    }
}
