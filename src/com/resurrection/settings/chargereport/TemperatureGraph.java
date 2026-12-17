// SPDX-License-Identifier: Apache-2.0
package com.resurrection.settings.chargereport;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.view.View;

import com.android.settings.R;

import java.text.NumberFormat;

final class TemperatureGraph extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path line = new Path();
    private final NumberFormat numbers = NumberFormat.getIntegerInstance();
    private int accent;
    private Shader fill;
    private long now, window;
    private boolean battery;
    private TemperatureTrace trace;

    TemperatureGraph(Context context) {
        super(context);
        paint.setTextSize(dp(11));
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    private float dp(float n) { return ChargeUi.dp(getContext(), n); }

    void show(TemperatureTrace data, long time, int color, int range, boolean level) {
        window = TemperatureTrace.RANGES[range];
        battery = level;
        trace = data;
        now = time;
        if (color != accent) fill = null;
        accent = color;
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        fill = null;
    }

    @Override protected void onDraw(Canvas canvas) {
        if (trace == null || trace.empty()) return;
        long start = now - window;
        float min = trace.current(), max = min;
        for (TemperatureTrace.Point p : trace.samples()) {
            if (p.time() < start) continue;
            min = Math.min(p.value(), min);
            max = Math.max(p.value(), max);
        }
        min = (float) Math.floor(min - 1);
        max = min + 2 * (float) Math.ceil((max + 1 - min) / 2);
        if (battery) {
            min = 0;
            max = 100;
        }
        float left = dp(40), right = getWidth() - dp(6);
        float bottom = getHeight() - dp(23), height = bottom - dp(9);
        if (right <= left || height <= 0) return;
        paint.setTextAlign(Paint.Align.RIGHT);
        paint.setStyle(Paint.Style.FILL);
        paint.setStrokeWidth(dp(1));
        for (int i = 0; i <= 4; i++) {
            float y = bottom - height * i / 4;
            paint.setColor(0x33FFFFFF);
            canvas.drawLine(left, y, right, y, paint);
            if (i % 2 == 0) {
                paint.setColor(0xCCFFFFFF);
                canvas.drawText(numbers.format(min + (max - min) * i / 4) + (battery ? "%" : "°"),
                        left - dp(6), y + dp(4), paint);
            }
        }
        canvas.drawText(getContext().getString(R.string.rr_dash_now), right, getHeight() - dp(4), paint);
        paint.setTextAlign(Paint.Align.LEFT);
        String label = window == 60000 ? getContext().getString(R.string.rr_dash_start)
                : getContext().getString(R.string.rr_dash_hours, window / 3600000);
        canvas.drawText(label, left, getHeight() - dp(4), paint);
        if (fill == null) {
            fill = new LinearGradient(0, 0, 0, bottom, ChargeUi.alpha(accent, .36f),
                    ChargeUi.alpha(accent, 0), Shader.TileMode.CLAMP);
        }
        if (battery) {
            line.rewind();
            boolean firstLevel = true;
            float endX = left;
            for (TemperatureTrace.Point point : trace.samples()) {
                if (point.time() < start) continue;
                float px = left + (right - left) * (point.time() - start) / window;
                endX = px;
                if (firstLevel) line.moveTo(px, bottom);
                line.lineTo(px, bottom - point.value() * height / 100);
                firstLevel = false;
            }
            if (!firstLevel) {
                line.lineTo(endX, bottom);
                line.close();
                paint.setShader(fill);
                canvas.drawPath(line, paint);
                paint.setShader(null);
            }
        }
        TemperatureTrace.Point last = null;
        float first = left, x = left, y = bottom;
        for (TemperatureTrace.Point point : trace.samples()) {
            if (point.time() < start) continue;
            boolean gap = last == null || (!battery && trace.startsRun(point));
            float prevX = x, prevY = y;
            x = left + (right - left) * (point.time() - start) / window;
            y = bottom - (point.value() - min) * height / (max - min);
            if (battery) {
                if (last != null) {
                    paint.setStrokeWidth(dp(2));
                    boolean charging = last.session() == 1 && point.value() >= last.value();
                    paint.setColor(charging ? 0xFF60E7A3 : accent);
                    canvas.drawLine(prevX, prevY, x, y, paint);
                }
                last = point;
                continue;
            }
            if (gap && last != null) {
                drawRun(canvas, first, prevX, prevY, bottom);
                String message = getContext().getString(R.string.rr_dash_gap);
                if (x - prevX > paint.measureText(message) + dp(16)) {
                    paint.setColor(0xCCFFFFFF);
                    canvas.drawText(message, (x + prevX - paint.measureText(message)) / 2,
                            bottom - height / 2, paint);
                }
            }
            if (gap) {
                first = x;
                line.rewind();
                line.moveTo(x, y);
            } else {
                line.lineTo(x, y);
            }
            last = point;
        }
        if (last != null) {
            if (!battery) drawRun(canvas, first, x, y, bottom);
            paint.setColor(0xFFFFFFFF);
            canvas.drawCircle(x, y, dp(2), paint);
        }
    }

    private void drawRun(Canvas canvas, float first, float x, float y, float bottom) {
        paint.setColor(accent);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(dp(2));
        canvas.drawPath(line, paint);
        line.lineTo(x, bottom);
        line.lineTo(first, bottom);
        line.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(fill);
        canvas.drawPath(line, paint);
        paint.setShader(null);
        canvas.drawCircle(x, y, dp(3), paint);
    }
}
