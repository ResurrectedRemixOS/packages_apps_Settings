// SPDX-License-Identifier: Apache-2.0
package com.android.settings.fuelgauge;

import android.content.Context;
import android.text.TextUtils;
import android.util.AttributeSet;

import androidx.preference.PreferenceViewHolder;

import com.android.settings.R;
import com.android.settingslib.widget.UsageProgressBarPreference;
import com.resurrection.settings.chargereport.BatteryStage;

/** Keep both battery header controllers and the existing charge/estimate formatters. */
public final class BatteryDashboardPreference extends UsageProgressBarPreference {
    private CharSequence level;
    private CharSequence capacity;
    private CharSequence estimate;
    private CharSequence description;

    public BatteryDashboardPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        setLayoutResource(R.layout.rr_battery_dashboard);
        setSelectable(false);
    }

    @Override public void setUsageSummary(CharSequence value) {
        if (TextUtils.equals(level, value)) return;
        level = value;
        notifyChanged();
    }

    @Override public void setTotalSummary(CharSequence value) {
        if (TextUtils.equals(capacity, value)) return;
        capacity = value;
        notifyChanged();
    }

    void setEstimate(CharSequence text, CharSequence accessibility) {
        estimate = text;
        description = accessibility;
        notifyChanged();
    }

    @Override public void onBindViewHolder(PreferenceViewHolder holder) {
        // The superclass binds progress-bar IDs which are absent from this layout.
        holder.setDividerAllowedAbove(false);
        holder.setDividerAllowedBelow(false);
        BatteryStage card = holder.itemView.findViewById(R.id.rr_battery_stage);
        card.bind(level, capacity, estimate, description);
    }
}
