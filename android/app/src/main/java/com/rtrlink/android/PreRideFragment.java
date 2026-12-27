package com.rtrlink.android;

import android.graphics.Color;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Map;

/** A quick look at the bike before setting off. */
public final class PreRideFragment extends ScreenFragment {
    private static final String[] KEYS = {"fuelPercent", "cruisingRangeKm", "engineTemperatureC", "batteryVoltage", "sideStandStatus", "engineStopSwitch", "frontTyrePsi", "rearTyrePsi", "rideModeCode"};
    private final TextView[] values = new TextView[KEYS.length];
    private TextView headline, problems;

    @Override String title() { return "Ready to roll?"; }

    @Override void build(LinearLayout page) {
        LinearLayout top = ui.card(page);
        headline = ui.text("", 20, Color.WHITE, true);
        top.addView(headline);
        problems = ui.note(top, "");
        ui.section(page, "YOUR BIKE");
        LinearLayout card = ui.card(page);
        for (int i = 0; i < KEYS.length; i++) values[i] = ui.field(card, WidgetCustomiser.metric(KEYS[i])[1], "—");
        ui.section(page, "BEFORE YOU GO");
        ui.note(ui.card(page), "Helmet on and strapped. Gloves and jacket. Mirrors, lights, brakes and tyres checked. Phone put away.");
        ui.button(page, "Start riding", v -> main().goBack());
    }

    @Override void refresh() {
        Map<String, String> data = telemetry();
        for (int i = 0; i < KEYS.length; i++) values[i].setText(WidgetCustomiser.withUnit(data, KEYS[i]));
        BikeBleService b = bike();
        if (b == null || !b.isConnected()) { headline.setText("Bike not connected"); problems.setText("Turn the ignition on and keep the phone near the bike."); return; }
        StringBuilder text = new StringBuilder();
        int fuel = AlertsEngine.number(data, "fuelPercent", 100);
        if (fuel <= 15) text.append("Fuel is low (").append(fuel).append("%).\n");
        if ("true".equals(data.get("fuelSensorFault"))) text.append("The bike may have a fuel sensor fault. Do not rely on the fuel level.\n");
        if ("true".equals(data.get("engineStopSwitch"))) text.append("The engine stop switch is on. Set it to run before you start.\n");
        for (AlertsEngine.Alert a : b.alerts().active()) if (a.kind != AlertsEngine.Kind.FUEL) text.append(a.title).append(". ").append(a.detail).append(".\n");
        headline.setText(text.length() == 0 ? "All good, " + b.getRiderName() : "Check before you ride");
        problems.setText(text.length() == 0 ? "The bike reports no problems." : text.toString().trim());
    }
}
