package com.rtrlink.android;

import android.Manifest;
import android.content.Intent;
import android.net.Uri;
import android.widget.LinearLayout;

/** Where the ignition was last switched off. */
public final class ParkedFragment extends ScreenFragment {
    @Override String title() { return "Last parked"; }

    @Override void build(LinearLayout page) {
        LinearLayout card = ui.card(page);
        String lat = settings.text(LocationLink.PARKED_LAT, ""), lon = settings.text(LocationLink.PARKED_LON, "");
        if (lat.isEmpty()) ui.note(card, "No location saved yet. It is saved when you switch the ignition off, or when the bike disconnects.");
        else {
            String place = settings.text(LocationLink.PARKED_PLACE, "");
            ui.field(card, "Near", place.isEmpty() ? "—" : place);
            ui.field(card, "Saved", Ui.dateTime(settings.longNumber(LocationLink.PARKED_AT, 0)));
            ui.button(card, "Walk there", v -> open(new Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + lat + "," + lon + "&mode=w"))));
            ui.button(card, "Show on map", v -> open(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:" + lat + "," + lon + "?q=" + lat + "," + lon + "(My bike)"))));
        }
        if (!LocationLink.allowed(requireContext())) {
            ui.note(card, "Location is not allowed for RTR Link, so new spots cannot be saved.");
            ui.button(card, "Allow location", v -> main().askFor(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION));
        }
        ui.note(page, "The location stays on this phone.");
    }
}
