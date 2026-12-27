package com.rtrlink.android;

import android.Manifest;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.util.List;

/** Emergency contacts and phone-based crash detection. */
public final class CrashAlertConfigFragment extends ScreenFragment {
    private static final int MAX = 3;

    @Override String title() { return "Crash detection"; }

    @Override void build(LinearLayout page) {
        LinearLayout warning = ui.card(page);
        warning.addView(ui.text("Read this first", 15, Ui.ORANGE, true));
        ui.note(warning, "Crash detection is a helper, not a safety system. It can miss a crash or raise a false alarm, and it needs a charged phone with signal. Do not rely on it.");

        ui.section(page, "EMERGENCY CONTACTS");
        LinearLayout card = ui.card(page);
        List<String[]> saved = CrashGuard.contacts(settings);
        EditText[] names = new EditText[MAX], numbers = new EditText[MAX];
        for (int i = 0; i < MAX; i++) {
            names[i] = ui.input(card, "Name " + (i + 1), i < saved.size() ? saved.get(i)[0] : "");
            numbers[i] = ui.input(card, "Phone number " + (i + 1), i < saved.size() ? saved.get(i)[1] : "");
            numbers[i].setInputType(InputType.TYPE_CLASS_PHONE);
        }
        ui.button(card, "Save contacts", v -> {
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < MAX; i++) {
                String name = names[i].getText().toString().replaceAll("[|\\n]", " ").trim();
                String number = numbers[i].getText().toString().replaceAll("[^0-9+]", "");
                if (number.isEmpty()) continue;
                if (number.length() < 10) { toast("Check phone number " + (i + 1)); return; }
                out.append(name).append('|').append(number).append('\n');
            }
            settings.set(CrashGuard.CONTACTS, out.toString());
            if (out.length() == 0) settings.set(AppSettings.CRASH_DETECTION, false);
            toast("Contacts saved");
            rebuild();
        });

        ui.section(page, "DETECTION");
        LinearLayout detection = ui.card(page);
        ui.toggle(detection, "Detect a crash", "After a hard impact above 20 km/h, if the bike stops or goes silent, a "
                + CrashGuard.COUNTDOWN_SECONDS + "-second countdown starts. If you do not cancel, your contacts get a text with your location.",
                settings.on(AppSettings.CRASH_DETECTION), this::setDetection);
        ui.button(detection, "Test the countdown (sends nothing)", v -> {
            CrashGuard guard = CrashGuard.current();
            if (guard == null) toast("Open the app's home page and try again");
            else guard.startCountdown(true);
        });
    }

    private void setDetection(boolean on) {
        if (on && CrashGuard.contacts(settings).isEmpty()) {
            toast("Save at least one contact first");
            rebuild();
            return;
        }
        settings.set(AppSettings.CRASH_DETECTION, on);
        if (on) main().askFor(Manifest.permission.SEND_SMS, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION);
        BikeBleService b = bike();
        if (b != null) b.crash().refresh(b.isConnected());
    }
}
