package com.rtrlink.android;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.graphics.Color;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/** Service status from the bike plus the rider's own service log, warranty date and mileage calculator. */
public final class ServiceReminderFragment extends ScreenFragment {
    private static final String INTERVAL_KM = "service_interval_km", INTERVAL_MONTHS = "service_interval_months", WARRANTY_END = "warranty_end";

    @Override String title() { return "Service"; }

    @Override void build(LinearLayout page) {
        List<AppDatabase.ServiceEntry> log = AppDatabase.get(requireContext()).serviceHistory();
        int odometer = AlertsEngine.number(telemetry(), "odometerKm", settings.number("last_odometer", 0));

        ui.section(page, "STATUS");
        LinearLayout status = ui.card(page);
        String due = telemetry().get("serviceDue");
        ui.field(status, "Bike's service light", due == null ? "Connect the bike" : "true".equals(due) ? "Service due" : "Off");
        ui.field(status, "Odometer", odometer > 0 ? odometer + " km" : "—");
        int everyKm = settings.number(INTERVAL_KM, 0), everyMonths = settings.number(INTERVAL_MONTHS, 0);
        if (!log.isEmpty() && (everyKm > 0 || everyMonths > 0)) {
            AppDatabase.ServiceEntry last = log.get(0);
            if (everyKm > 0) {
                int left = last.km + everyKm - odometer;
                ui.field(status, "Next by distance", (last.km + everyKm) + " km" + (odometer > 0 ? left >= 0 ? " (" + left + " left)" : " (overdue)" : ""));
            }
            if (everyMonths > 0) {
                Calendar next = Calendar.getInstance();
                next.setTimeInMillis(last.time);
                next.add(Calendar.MONTH, everyMonths);
                ui.field(status, "Next by date", Ui.date(next.getTimeInMillis()) + (next.getTimeInMillis() < System.currentTimeMillis() ? " (overdue)" : ""));
            }
        } else ui.note(status, "Enter your interval from the owner's manual and log one service to see the next due date.");
        EditText km = number(status, "Service interval in km", everyKm);
        EditText months = number(status, "Service interval in months", everyMonths);
        ui.button(status, "Save interval", v -> {
            settings.set(INTERVAL_KM, parse(km));
            settings.set(INTERVAL_MONTHS, parse(months));
            rebuild();
        });

        ui.section(page, "BOOK OR FIND");
        LinearLayout book = ui.card(page);
        ui.note(book, "Online booking needs a TVS account, so RTR Link opens the map or the phone instead.");
        ui.button(book, "Find a TVS service centre", v -> searchMap("TVS motorcycle service centre"));
        ui.button(book, "Call TVS to book", v -> dial(SosFragment.TVS_CARE));

        ui.section(page, "SERVICE HISTORY");
        LinearLayout history = ui.card(page);
        for (AppDatabase.ServiceEntry e : log) {
            history.addView(ui.text(Ui.date(e.time) + " · " + e.km + " km", 14, Color.WHITE, true));
            ui.note(history, (e.note.isEmpty() ? "Service" : e.note) + "  (hold to delete)");
            history.getChildAt(history.getChildCount() - 1).setOnLongClickListener(v -> { confirmDelete(e); return true; });
        }
        if (log.isEmpty()) ui.note(history, "Nothing logged yet.");
        ui.button(history, "Log a service", v -> logService(odometer));

        ui.section(page, "WARRANTY");
        LinearLayout warranty = ui.card(page);
        long end = settings.longNumber(WARRANTY_END, 0);
        long daysLeft = (end - System.currentTimeMillis()) / 86_400_000L;
        ui.field(warranty, "Ends", end == 0 ? "Not set" : Ui.date(end) + (daysLeft >= 0 ? " (" + daysLeft + " days)" : " (ended)"));
        ui.button(warranty, "Set end date from your invoice", v -> pickDate(end, time -> { settings.set(WARRANTY_END, time); rebuild(); }));

        ui.section(page, "MILEAGE CALCULATOR");
        LinearLayout mileage = ui.card(page);
        EditText distance = decimal(mileage, "Distance since last full tank (km)");
        EditText litres = decimal(mileage, "Fuel to fill the tank (litres)");
        EditText price = decimal(mileage, "Price per litre (optional)");
        ui.button(mileage, "Calculate", v -> {
            double d = real(distance), l = real(litres), p = real(price);
            if (d <= 0 || l <= 0) { toast("Enter the distance and the fuel"); return; }
            String text = String.format(Locale.US, "%.1f km/l", d / l) + (p > 0 ? String.format(Locale.US, "\n%.2f per km", l * p / d) : "");
            new AlertDialog.Builder(requireContext()).setTitle("Mileage").setMessage(text).setPositiveButton("OK", null).show();
        });
    }

    private interface OnDate { void picked(long time); }

    private void pickDate(long start, OnDate done) {
        Calendar c = Calendar.getInstance();
        if (start > 0) c.setTimeInMillis(start);
        new DatePickerDialog(requireContext(), (view, y, m, d) -> {
            Calendar out = Calendar.getInstance();
            out.set(y, m, d, 12, 0, 0);
            done.picked(out.getTimeInMillis());
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show();
    }

    private void logService(int odometer) {
        pickDate(0, time -> {
            LinearLayout form = new LinearLayout(requireContext());
            form.setOrientation(LinearLayout.VERTICAL);
            form.setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0);
            EditText km = number(form, "Odometer (km)", odometer);
            EditText note = ui.input(form, "What was done", "");
            new AlertDialog.Builder(requireContext()).setTitle(Ui.date(time)).setView(form).setNegativeButton("Cancel", null)
                    .setPositiveButton("Save", (d, w) -> {
                        AppDatabase.get(requireContext()).addService(time, parse(km), note.getText().toString().trim());
                        rebuild();
                    }).show();
        });
    }

    private void confirmDelete(AppDatabase.ServiceEntry e) {
        new AlertDialog.Builder(requireContext()).setTitle("Delete this entry?").setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (d, w) -> { AppDatabase.get(requireContext()).deleteService(e.id); rebuild(); }).show();
    }

    private EditText number(LinearLayout parent, String hint, int value) {
        EditText input = ui.input(parent, hint, value > 0 ? Integer.toString(value) : "");
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        return input;
    }

    private EditText decimal(LinearLayout parent, String hint) {
        EditText input = ui.input(parent, hint, "");
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        return input;
    }

    private static int parse(EditText input) { return (int) real(input); }
    private static double real(EditText input) {
        try { return Double.parseDouble(input.getText().toString().trim()); } catch (NumberFormatException e) { return 0; }
    }
}
