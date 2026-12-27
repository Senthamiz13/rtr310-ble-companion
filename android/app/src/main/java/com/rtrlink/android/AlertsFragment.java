package com.rtrlink.android;

import android.graphics.Color;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.List;

/** Which alerts are on, the speed limit, and what was raised recently. */
public final class AlertsFragment extends ScreenFragment {
    private TextView onBike;

    @Override String title() { return "Alerts"; }

    @Override void build(LinearLayout page) {
        ui.section(page, "SPEED");
        LinearLayout speed = ui.card(page);
        ui.toggle(speed, "Overspeed alert", "Warns you above the limit.",
                settings.on(AppSettings.ALERT_OVERSPEED), on -> { settings.set(AppSettings.ALERT_OVERSPEED, on); applyToBike(); });
        onBike = ui.field(speed, "Set on the bike", "—");
        ui.toggle(speed, "Use the limit set on the bike", "The alert follows the bike's own limit and switch. Turn this off to use the phone's limit below. The bike's limit can only be changed on the bike.",
                settings.on(AppSettings.OVERSPEED_FROM_BIKE), on -> { settings.set(AppSettings.OVERSPEED_FROM_BIKE, on); rebuild(); });
        if (!settings.on(AppSettings.OVERSPEED_FROM_BIKE)) buildPhoneLimit(speed);

        ui.section(page, "BIKE AND RIDE");
        LinearLayout bike = ui.card(page);
        toggle(bike, AppSettings.ALERT_BIKE, "Fuel, battery, engine and service", "Low fuel at 15, 10 and 5%. Battery at 11 V or less. Engine at 120 °C.");
        toggle(bike, AppSettings.ALERT_TPMS, "Tyre pressure", null);
        toggle(bike, AppSettings.ALERT_STAND, "Side stand down", "A seatbelt-style alarm loops while the stand is down and the kill switch is in run.");
        toggle(bike, AppSettings.ALERT_INDICATOR, "Blinker sound", "A car blinker loops while the indicator is on.");
        toggle(bike, AppSettings.ALERT_BREAK, "Break reminder", null);
        EditText mins = ui.input(bike, "Break reminder after (minutes)", Integer.toString(settings.number(AppSettings.BREAK_MINUTES, 90)));
        EditText km = ui.input(bike, "or after (km)", Integer.toString(settings.number(AppSettings.BREAK_KM, 100)));
        mins.setInputType(InputType.TYPE_CLASS_NUMBER);
        km.setInputType(InputType.TYPE_CLASS_NUMBER);
        ui.button(bike, "Save break interval", v -> {
            settings.set(AppSettings.BREAK_MINUTES, clampInt(mins, 20, 600, 90));
            settings.set(AppSettings.BREAK_KM, clampInt(km, 20, 1000, 100));
            toast("Break interval saved");
        });

        ui.section(page, "VOICE AND SOUND");
        LinearLayout voice = ui.card(page);
        ui.note(voice, "Spoken alerts and the welcome play over a Bluetooth helmet or headset if one is connected, otherwise the phone speaker.");
        toggle(voice, AppSettings.SPEAK_ALERTS, "Speak alerts aloud", "Says the alert, e.g. \"Side stand is down\".");
        toggle(voice, AppSettings.ALERT_BEEP, "Play a beep", "A tone with each alert.");
        toggle(voice, AppSettings.WELCOME_VOICE, "Welcome voice", "Greets you when the bike connects.");
        EditText welcome = ui.input(voice, "Welcome message", settings.text(AppSettings.WELCOME_TEXT, ""));
        ui.note(voice, "Leave blank for the default. Use {greeting}, {name} and {bike} and they are filled in.");
        ui.button(voice, "Save welcome message", v -> { settings.set(AppSettings.WELCOME_TEXT, welcome.getText().toString()); toast("Welcome message saved"); });
        ui.button(voice, "Test welcome voice", v -> { BikeBleService b = bike(); if (b != null) b.speakWelcomeNow(); else toast("Connecting… try again in a moment"); });

        ui.section(page, "LAST 30 DAYS");
        LinearLayout history = ui.card(page);
        List<AppDatabase.AlertEntry> entries = AppDatabase.get(requireContext()).recentAlerts(20);
        if (entries.isEmpty()) ui.note(history, "No alerts yet.");
        for (AppDatabase.AlertEntry e : entries) {
            history.addView(ui.text(e.title, 14, Color.WHITE, true));
            ui.note(history, Ui.dateTime(e.time) + " · " + e.detail);
        }
    }

    @Override void refresh() { onBike.setText(BikeFields.value(telemetry(), "bikeSpeedLimit")); }

    private void buildPhoneLimit(LinearLayout speed) {
        TextView limit = ui.text("Limit: " + settings.overspeedLimit() + " km/h", 15, Color.WHITE, true);
        speed.addView(limit);
        SeekBar bar = new SeekBar(requireContext());
        bar.setMax((AppSettings.OVERSPEED_MAX - AppSettings.OVERSPEED_MIN) / 5);
        bar.setProgress((settings.overspeedLimit() - AppSettings.OVERSPEED_MIN) / 5);
        bar.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                limit.setText("Limit: " + (AppSettings.OVERSPEED_MIN + progress * 5) + " km/h");
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) {
                settings.set(AppSettings.OVERSPEED_LIMIT, AppSettings.OVERSPEED_MIN + s.getProgress() * 5);
                applyToBike();
            }
        });
        speed.addView(bar);
    }

    private void toggle(LinearLayout card, String key, String label, String detail) {
        ui.toggle(card, label, detail, settings.on(key), on -> settings.set(key, on));
    }

    private static int clampInt(EditText field, int min, int max, int fallback) {
        try { return Math.max(min, Math.min(max, Integer.parseInt(field.getText().toString().trim()))); }
        catch (NumberFormatException e) { return fallback; }
    }

    private void applyToBike() { BikeBleService b = bike(); if (b != null) b.phoneStatusChanged(); }
}
