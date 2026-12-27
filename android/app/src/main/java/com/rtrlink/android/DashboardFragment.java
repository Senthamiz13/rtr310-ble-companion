package com.rtrlink.android;

import android.app.AlertDialog;
import android.widget.LinearLayout;

/** Choose what the custom dashboard shows. */
public final class DashboardFragment extends ScreenFragment {
    @Override String title() { return "Customise dashboard"; }

    @Override void build(LinearLayout page) {
        ui.section(page, "READINGS");
        for (int i = 0; i < WidgetCustomiser.SLOTS.length; i++) {
            final int slot = i;
            ui.link(page, WidgetCustomiser.SLOT_NAMES[i], WidgetCustomiser.metric(WidgetCustomiser.chosen(settings, i))[1], v -> pick(slot));
        }
        ui.button(page, "Reset to default", v -> { WidgetCustomiser.reset(settings); rebuild(); });
    }

    private void pick(int slot) {
        String[] labels = new String[WidgetCustomiser.METRICS.length];
        for (int i = 0; i < labels.length; i++) labels[i] = WidgetCustomiser.METRICS[i][1];
        new AlertDialog.Builder(requireContext()).setTitle(WidgetCustomiser.SLOT_NAMES[slot])
                .setItems(labels, (d, which) -> { WidgetCustomiser.choose(settings, slot, WidgetCustomiser.METRICS[which][0]); rebuild(); })
                .show();
    }
}
