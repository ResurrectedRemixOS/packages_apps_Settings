// SPDX-License-Identifier: Apache-2.0
package com.resurrection.settings.chargereport;

import android.content.Context;
import android.os.BatteryManager;
import android.os.BatteryStats.HistoryItem;
import android.os.BatteryStatsManager;
import android.os.BatteryUsageStats;
import android.os.BatteryUsageStatsQuery;
import android.util.Log;

import java.io.IOException;
import java.util.TreeMap;

/** One system history snapshot per dashboard visit. No background recorder. */
final class DashboardHistory {
    record Sample(int level, boolean charging, float celsius) {}
    final TreeMap<Long, Sample> records = new TreeMap<>();

    void load(Context app, long start, long end) {
        try (BatteryUsageStats stats = app.getSystemService(BatteryStatsManager.class)
                .getBatteryUsageStats(new BatteryUsageStatsQuery.Builder()
                        .includeBatteryHistory()
                        .setPreferredHistoryDurationMs(TemperatureTrace.DAY).build());
                var iterator = stats.iterateBatteryStatsHistory()) {
            long offset = Long.MIN_VALUE;
            HistoryItem item;
            while ((item = iterator.next()) != null) {
                if (item.cmd == HistoryItem.CMD_START || item.cmd == HistoryItem.CMD_SHUTDOWN) {
                    offset = Long.MIN_VALUE;
                }
                if (item.currentTime > 0) {
                    offset = item.currentTime - item.time;
                }
                if (offset == Long.MIN_VALUE || !item.isDeltaData()) continue;
                long wall = offset + item.time;
                if (wall < start || wall > end || item.batteryLevel < 0
                        || item.batteryLevel > 100) continue;
                // BatteryStats repeats the last reading for unrelated events.
                var last = records.lastEntry();
                boolean charging = item.batteryStatus == BatteryManager.BATTERY_STATUS_CHARGING;
                float temp = item.batteryTemperature / 10f;
                if (last != null && last.getValue().level() == item.batteryLevel
                        && last.getValue().charging() == charging
                        && last.getValue().celsius() == temp
                        && wall - last.getKey() < 60000) continue;
                records.put(wall, new Sample(item.batteryLevel, charging, temp));
            }
        } catch (IOException | RuntimeException unavailable) {
            Log.w("BatteryStage", "System battery history unavailable", unavailable);
        }
    }
}
