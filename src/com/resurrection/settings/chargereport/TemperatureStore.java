// SPDX-License-Identifier: Apache-2.0
package com.resurrection.settings.chargereport;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.database.sqlite.SQLiteStatement;
import android.util.Log;

import com.android.settings.fuelgauge.batteryusage.DatabaseUtils;

import com.android.settings.fuelgauge.batteryusage.BatteryEvent;
import com.android.settings.fuelgauge.batteryusage.BatteryEventType;

import java.io.File;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.TreeMap;
import java.util.Map;

/** Per-user, excluded from backup. Called only on the dashboard's serial I/O queue. */
final class TemperatureStore extends SQLiteOpenHelper {
    static final String PACK = "rr_dash_battery:";
    private final DashboardHistory history = new DashboardHistory();
    private boolean historyLoaded;
    static final String LEVEL = "level";
    static final String CHARGING = "charging";
    private record Level(float value, boolean charging) {}
    private record Frame(long time, long visit, Map<String, Float> values) {}
    private final ArrayList<Frame> pending = new ArrayList<>();
    private final TemperatureTrace levels = new TemperatureTrace();
    private long lastCleanup;
    private long lastSample;
    private long cleanedFull;
    private long lastFull;
    private long checked;
    private String loaded;
    private long loadedWindow;
    private TemperatureTrace trace;

    TemperatureStore(Context app) {
        super(app, new File(app.getNoBackupFilesDir(), "rr-temperatures.db").getPath(), null, 1);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE samples (sensor TEXT, stamp INTEGER, visit INTEGER, "
                + "value REAL, PRIMARY KEY(sensor, stamp)) WITHOUT ROWID");
        db.execSQL("CREATE INDEX by_time ON samples(stamp)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        db.execSQL("DROP TABLE IF EXISTS samples");
        onCreate(db);
    }

    private void checkCharge(Context app, long now) {
        if (checked != 0 && now >= checked && now - checked < 30000) return;
        checked = now;
        try {
            long full = DatabaseUtils.getLastFullChargeTime(app);
            if (full > 0 && full <= now) lastFull = full;
        } catch (RuntimeException e) {
            Log.w("BatteryStage", "Full charge timestamp unavailable", e);
        }
    }

    void flush() {
        if (pending.isEmpty()) return;
        try {
            SQLiteDatabase db = getWritableDatabase();
            db.beginTransaction();
            try (SQLiteStatement row = db.compileStatement(
                    "INSERT OR REPLACE INTO samples VALUES (?,?,?,?)")) {
                for (Frame frame : pending) {
                    row.bindLong(2, frame.time());
                    row.bindLong(3, frame.visit());
                    for (var entry : frame.values().entrySet()) {
                        row.bindString(1, entry.getKey());
                        row.bindDouble(4, entry.getValue());
                        row.execute();
                    }
                }
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
            if (android.util.Log.isLoggable("RRGraphTest", android.util.Log.DEBUG)) {
                android.util.Log.i("RRGraphTest", "flush count=" + pending.size());
            }
            pending.clear();
        } catch (RuntimeException e) {
            Log.w("BatteryStage", "Cannot persist readings", e);
            // Bound memory if storage remains unavailable.
            if (pending.size() >= 100) pending.subList(0, 10).clear();
        }
    }

    @Override public synchronized void close() {
        flush();
        super.close();
    }

    private void loadLevels(Context app, long cutoff, long now) {
        TreeMap<Long, Level> merged = new TreeMap<>();
        try {
            for (BatteryEvent event : DatabaseUtils.getBatteryEvents(app, Calendar.getInstance(),
                    cutoff, List.of(BatteryEventType.FULL_CHARGED, BatteryEventType.EVEN_HOUR,
                            BatteryEventType.POWER_CONNECTED, BatteryEventType.POWER_DISCONNECTED))) {
                long time = event.getTimestamp();
                int value = event.getBatteryLevel();
                if (time >= cutoff && time <= now && value >= 0 && value <= 100) {
                    merged.put(time, new Level(value, event.getType() == BatteryEventType.POWER_CONNECTED));
                }
            }
        } catch (RuntimeException e) {
            Log.w("BatteryStage", "Battery checkpoints unavailable", e);
        }
        history.records.forEach((time, sample) ->
                merged.put(time, new Level(sample.level(), sample.charging())));
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT stamp, value, sensor FROM samples WHERE sensor IN (?,?) "
                + "AND stamp BETWEEN ? AND ? ORDER BY stamp",
                new String[]{LEVEL, CHARGING, Long.toString(cutoff), Long.toString(now)})) {
            while (c.moveToNext()) {
                merged.put(c.getLong(0), new Level(c.getFloat(1), CHARGING.equals(c.getString(2))));
            }
        } catch (RuntimeException e) {
            Log.w("BatteryStage", "Battery history unavailable", e);
        }
        merged.forEach((time, level) -> levels.add(time, level.value(), level.charging() ? 1 : 0));
    }

    void append(Context app, long now, long visit, Map<String, Float> readings) {
        checkCharge(app, now);
        long cutoff = TemperatureTrace.cutoff(now, lastFull);
        if (now < lastSample) {
            loaded = null;
            history.records.tailMap(now, false).clear();
            levels.dropAfter(now);
        }
        pending.removeIf(frame -> frame.time() < cutoff || frame.time() > now);
        if (lastCleanup == 0 || now < lastSample || now - lastCleanup >= 3600000
                || cleanedFull != lastFull) {
            try {
                getWritableDatabase().delete("samples", "stamp < ? OR stamp > ?",
                        new String[]{Long.toString(cutoff), Long.toString(now)});
                lastCleanup = now;
                cleanedFull = lastFull;
            } catch (RuntimeException e) {
                Log.w("BatteryStage", "History cleanup failed", e);
            }
        }
        lastSample = now;
        if (!historyLoaded) {
            historyLoaded = true;
            history.load(app, cutoff, now);
            if (android.util.Log.isLoggable("RRGraphTest", android.util.Log.DEBUG)) {
                android.util.Log.i("RRGraphTest", "history records=" + history.records.size());
            }
            loadLevels(app, cutoff, now);
        }
        levels.trim(cutoff);
        boolean charging = readings.containsKey(CHARGING);
        Float level = readings.get(charging ? CHARGING : LEVEL);
        if (level != null) levels.add(now, level, charging ? 1 : 0);
        if (loaded != null && readings.containsKey(loaded)) {
            trace.add(now, readings.get(loaded), visit);
        }
        pending.add(new Frame(now, visit, readings));
        if (pending.size() >= 10 || now - pending.get(0).time() >= 30000) flush();
    }

    TemperatureTrace battery(long now, long window, int width) {
        return levels.plot(now, window, width, true);
    }

    TemperatureTrace read(String key, long now, long window, TemperatureTrace.Point cached) {
        long start = Math.max(now - window, TemperatureTrace.cutoff(now, lastFull));
        if (!key.equals(loaded) || loadedWindow != window) {
            loaded = key;
            loadedWindow = window;
            trace = new TemperatureTrace();
            try (Cursor c = getReadableDatabase().rawQuery(
                    "SELECT stamp,value,visit FROM samples WHERE sensor=? AND stamp>=? "
                            + "AND stamp<=? ORDER BY stamp",
                    new String[]{key, Long.toString(start), Long.toString(now)})) {
                while (c.moveToNext()) trace.add(c.getLong(0), c.getFloat(1), c.getLong(2));
            } catch (RuntimeException e) {
                Log.w("BatteryStage", "Unable to read temperature history", e);
            }
            // Switching ranges or sensors must also show uncommitted samples.
            for (Frame frame : pending) {
                Float value = frame.values().get(key);
                if (frame.time() >= start && value != null) {
                    trace.add(frame.time(), value, frame.visit());
                }
            }
            if (PACK.equals(key)) trace = trace.withBatteryHistory(history.records.tailMap(start));
        }
        // An unselected sensor may have only a discovery event. Keep its actual
        // timestamp when switching sensors instead of fabricating a new reading.
        if (cached != null && cached.time() >= start && cached.time() <= now
                && (trace.empty() || trace.lastTime() < cached.time())) {
            trace.add(cached.time(), cached.value(), cached.session());
        }
        trace.trim(start);
        return trace; // Confined to the serial queue. Only plot snapshots reach the UI.
    }
}
