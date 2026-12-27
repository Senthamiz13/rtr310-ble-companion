package com.rtrlink.android;

import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.widget.LinearLayout;

/** Tutorial, manual and riding tips. */
public final class HelpFragment extends ScreenFragment {
    private static final String MANUAL = "manual_uri";
    static final int PICK_MANUAL = 32;

    private static final String[][] TIPS = {
            {"Look where you want to go", "The bike follows your eyes, most of all in a corner."},
            {"Brake before the corner", "Slow down while upright. Use both brakes and squeeze them smoothly."},
            {"Leave space", "Keep at least three seconds behind the vehicle ahead, and more in rain."},
            {"Ride gently at first", "Cold tyres and a cold engine need a few kilometres."},
            {"In the rain", "Use Rain mode. Avoid painted lines, metal covers and sudden throttle."},
            {"On long rides", "Stop at least every 90 minutes. Drink water and stretch."}};
    private static final String[][] BIKE = {
            {"Riding modes", "Urban, Rain, Sport, Track and SuperMoto. Change them on the bike. RTR Link only shows the mode."},
            {"Handlebar music buttons", "Double-press Enter, Back or Down. Choose what each does in Settings."},
            {"Calls", "Accept or reject from the handlebar once phone access is allowed in Settings."},
            {"Digi Docs", "Keep licence and registration images on the bike's display. Always carry what the law requires."}};

    @Override String title() { return "Help"; }

    @Override void build(LinearLayout page) {
        ui.section(page, "APP");
        ui.link(page, "Replay tutorial", "A short tour of RTR Link", v -> main().showTutorial());

        ui.section(page, "OWNER'S MANUAL");
        LinearLayout manual = ui.card(page);
        String uri = settings.text(MANUAL, "");
        ui.note(manual, "Download the manual PDF from TVS once, then choose it here to keep it one tap away, even offline.");
        if (!uri.isEmpty()) ui.button(manual, "Open manual", v -> open(new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(uri), "application/pdf").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)));
        ui.button(manual, uri.isEmpty() ? "Choose manual PDF" : "Choose another PDF", v -> {
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/pdf");
            try { main().startActivityForResult(pick, PICK_MANUAL); } catch (RuntimeException e) { toast("No file picker on this phone"); }
        });

        ui.section(page, "KNOW YOUR BIKE");
        list(page, BIKE);
        ui.section(page, "RIDING TIPS");
        list(page, TIPS);
    }

    void onManualPicked(Uri uri) {
        try { requireContext().getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
        catch (SecurityException ignored) { /* some file apps do not allow lasting access */ }
        settings.set(MANUAL, uri.toString());
        rebuild();
    }

    private void list(LinearLayout page, String[][] items) {
        LinearLayout card = ui.card(page);
        for (String[] item : items) {
            card.addView(ui.text(item[0], 14, Color.WHITE, true));
            ui.note(card, item[1]);
        }
    }
}
