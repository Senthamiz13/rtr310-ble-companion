package com.rtrlink.android;

import android.widget.LinearLayout;

/** One-tap calls. These open the dialler, so nothing is called by accident. */
public final class SosFragment extends ScreenFragment {
    // Both numbers are the ones inside TVS Connect 8.14.3.
    static final String ROADSIDE = "18002587111", TVS_CARE = "18005721818";

    @Override String title() { return "SOS and help"; }

    @Override void build(LinearLayout page) {
        ui.section(page, "EMERGENCY");
        LinearLayout sos = ui.card(page);
        ui.button(sos, "Call 112 (emergency, India)", v -> dial("112"));
        ui.button(sos, "Call 108 (ambulance)", v -> dial("108"));
        ui.button(sos, "Find a hospital nearby", v -> searchMap("hospital"));

        ui.section(page, "MY CONTACTS");
        LinearLayout mine = ui.card(page);
        for (String[] c : CrashGuard.contacts(settings)) ui.button(mine, "Call " + (c[0].isEmpty() ? c[1] : c[0]), v -> dial(c[1]));
        ui.button(mine, "Edit contacts and crash detection", v -> main().showScreen(new CrashAlertConfigFragment()));

        ui.section(page, "ROADSIDE AND SUPPORT");
        LinearLayout tvs = ui.card(page);
        ui.note(tvs, "These are the numbers in TVS Connect 8.14.3. TVS may change them.");
        ui.button(tvs, "Roadside assistance 1800 258 7111", v -> dial(ROADSIDE));
        ui.button(tvs, "TVS customer care 1800 572 1818", v -> dial(TVS_CARE));
    }
}
