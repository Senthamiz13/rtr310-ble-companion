package com.rtrlink.android;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.Map;

/** Tyre pressure, temperature, sensor battery and history. */
public final class TyreFragment extends ScreenFragment {
    private static final String[][] ROWS = {{"TyrePsi", "Pressure", " psi"}, {"TyreTempC", "Temperature", " °C"}, {"TyreBatteryV", "Sensor battery", " V"}};
    private final TextView[][] values = new TextView[2][ROWS.length];
    private int days = 7;

    @Override String title() { return "Tyre pressure"; }

    @Override void build(LinearLayout page) {
        String[] sides = {"FRONT", "REAR"};
        for (int s = 0; s < 2; s++) {
            ui.section(page, sides[s]);
            LinearLayout card = ui.card(page);
            for (int r = 0; r < ROWS.length; r++) values[s][r] = ui.field(card, ROWS[r][1], "—");
        }
        ui.note(page, "Values appear only when the bike has tyre pressure sensors fitted and they have sent a reading.");

        ui.section(page, "ALERT LIMITS (PSI)");
        LinearLayout limits = ui.card(page);
        ui.note(limits, "TVS Connect warns at 18 psi or less and above 40 psi. Use the pressure on your bike's tyre label as the target.");
        EditText low = ui.input(limits, "Low", Integer.toString(settings.number(AppSettings.TPMS_LOW, 18)));
        EditText high = ui.input(limits, "High", Integer.toString(settings.number(AppSettings.TPMS_HIGH, 40)));
        low.setInputType(InputType.TYPE_CLASS_NUMBER);
        high.setInputType(InputType.TYPE_CLASS_NUMBER);
        ui.button(limits, "Save limits", v -> {
            try {
                int l = Integer.parseInt(low.getText().toString().trim()), h = Integer.parseInt(high.getText().toString().trim());
                if (l < 10 || h > 60 || l >= h) { toast("Use a low limit from 10 and a high limit up to 60"); return; }
                settings.set(AppSettings.TPMS_LOW, l);
                settings.set(AppSettings.TPMS_HIGH, h);
                toast("Limits saved");
            } catch (NumberFormatException e) { toast("Enter whole numbers"); }
        });

        ui.section(page, "HISTORY");
        LinearLayout history = ui.card(page);
        LinearLayout choices = ui.row();
        for (int d : new int[] {5, 7, 15, 30}) {
            TextView t = ui.text(d + " days", 13, d == days ? Ui.ORANGE : Color.LTGRAY, true);
            t.setPadding(0, ui.dp(8), ui.dp(16), ui.dp(8));
            t.setOnClickListener(v -> { days = d; rebuild(); });
            choices.addView(t);
        }
        history.addView(choices);
        List<AppDatabase.TyreReading> readings = AppDatabase.get(requireContext()).tyreHistory(days);
        if (readings.isEmpty()) ui.note(history, "No readings in this period.");
        else {
            history.addView(new Chart(requireContext(), ui, readings, days), new LinearLayout.LayoutParams(-1, ui.dp(200)));
            ui.note(history, "Orange is front, green is rear. The bike is saved at most once every 10 minutes per tyre.");
        }
    }

    @Override void refresh() {
        Map<String, String> data = telemetry();
        String[] sides = {"front", "rear"};
        for (int s = 0; s < 2; s++) for (int r = 0; r < ROWS.length; r++) {
            String value = data.get(sides[s] + ROWS[r][0]);
            values[s][r].setText(value == null ? "—" : value + ROWS[r][2]);
        }
    }

    private static final class Chart extends View {
        private static final float MIN = 10, MAX = 50;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final List<AppDatabase.TyreReading> readings;
        private final long from, to;
        private final Ui ui;

        Chart(Context context, Ui ui, List<AppDatabase.TyreReading> readings, int days) {
            super(context);
            this.ui = ui;
            this.readings = readings;
            to = System.currentTimeMillis();
            from = to - days * 24L * 60 * 60 * 1000;
            setContentDescription("Tyre pressure history, " + readings.size() + " readings");
        }

        private float y(double psi, float height) { return (float) (height - (Math.max(MIN, Math.min(MAX, psi)) - MIN) / (MAX - MIN) * height); }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float left = ui.dp(28), right = getWidth() - ui.dp(6), height = getHeight() - ui.dp(12);
            paint.setTextSize(ui.dp(10));
            for (int psi = 10; psi <= 50; psi += 10) {
                float y = y(psi, height) + ui.dp(6);
                paint.setColor(Ui.BORDER);
                canvas.drawLine(left, y, right, y, paint);
                paint.setColor(Color.GRAY);
                canvas.drawText(Integer.toString(psi), 0, y + ui.dp(4), paint);
            }
            float[] lastX = {-1, -1}, lastY = {0, 0};
            paint.setStrokeWidth(ui.dp(2));
            for (AppDatabase.TyreReading r : readings) {
                int side = r.rear ? 1 : 0;
                float x = left + (r.time - from) / (float) (to - from) * (right - left), y = y(r.psi, height) + ui.dp(6);
                paint.setColor(r.rear ? Ui.LIME : Ui.ORANGE);
                if (lastX[side] >= 0) canvas.drawLine(lastX[side], lastY[side], x, y, paint);
                canvas.drawCircle(x, y, ui.dp(3), paint);
                lastX[side] = x;
                lastY[side] = y;
            }
        }
    }
}
