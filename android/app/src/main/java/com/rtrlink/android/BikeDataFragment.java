package com.rtrlink.android;

import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.LinkedHashMap;
import java.util.Map;

/** Every value the bike sends, live, including codes whose meaning is not known. */
public final class BikeDataFragment extends ScreenFragment {
    private final Map<String, TextView> rows = new LinkedHashMap<>();
    private TextView note;

    @Override String title() { return "All bike data"; }

    @Override void build(LinearLayout page) {
        rows.clear();
        note = ui.note(page, "");
        String section = "";
        LinearLayout card = null;
        for (String[] f : BikeFields.ALL) {
            if (!f[0].equals(section) || card == null) {
                section = f[0];
                ui.section(page, section);
                card = ui.card(page);
            }
            rows.put(f[1], ui.field(card, f[2], "—"));
        }
        ui.note(page, "Values marked \"raw\" are shown as sent. Please record and mark them in the Bike data log if you see one change.");
    }

    @Override void refresh() {
        BikeBleService b = bike();
        note.setText(b != null && b.isConnected() ? "Live. A dash means the bike has not sent it." : "Bike not connected. These are the last values received.");
        Map<String, String> data = telemetry();
        for (Map.Entry<String, TextView> row : rows.entrySet()) row.getValue().setText(BikeFields.value(data, row.getKey()));
    }
}
