package com.rtrlink.android;

import android.widget.EditText;
import android.widget.LinearLayout;

/** Bike identity. The chassis number comes from the bike; the rest is typed in once by the rider. */
public final class VehicleInfoFragment extends ScreenFragment {
    private static final String[][] FIELDS = {{"vehicle_registration", "Registration number"}, {"vehicle_engine_number", "Engine number"},
            {"vehicle_colour", "Colour"}, {"vehicle_insurance", "Insurance policy and expiry"}};

    @Override String title() { return "Vehicle information"; }

    @Override void build(LinearLayout page) {
        ui.section(page, "FROM THE BIKE");
        LinearLayout bike = ui.card(page);
        String vin = settings.text("vehicle_vin", "");
        ui.field(bike, "Chassis number", vin.isEmpty() ? "Connect the bike" : vin);
        String software = telemetry().get("softwareVersion");
        ui.field(bike, "Display software", software == null ? "—" : software);
        BikeBleService b = bike();
        ui.field(bike, "Bluetooth name", b == null || b.getPreferredName().isEmpty() ? "—" : b.getPreferredName());

        ui.section(page, "ADDED BY YOU");
        LinearLayout own = ui.card(page);
        EditText[] inputs = new EditText[FIELDS.length];
        for (int i = 0; i < FIELDS.length; i++) inputs[i] = ui.input(own, FIELDS[i][1], settings.text(FIELDS[i][0], ""));
        ui.button(own, "Save", v -> {
            for (int i = 0; i < FIELDS.length; i++) settings.set(FIELDS[i][0], inputs[i].getText().toString().trim());
            toast("Saved on this phone");
        });
    }
}
