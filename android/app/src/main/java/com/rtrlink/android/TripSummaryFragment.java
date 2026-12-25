package com.rtrlink.android;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import java.util.Locale;

public class TripSummaryFragment extends Fragment {

    private static final int PANEL = 0xFF0E1012;
    private static final int BORDER = 0xFF282B2E;
    private static final int ORANGE = 0xFFE95937;
    private static final int LIME = 0xFFC8F169;

    private BikeBleService bike;
    private Handler uiHandler = new Handler(Looper.getMainLooper());
    private Runnable refreshRunnable;

    private TextView distanceText;
    private TextView durationText;
    private TextView avgSpeedText;
    private TextView maxSpeedText;
    private TextView avgMileageText;
    private TextView fuelUsedText;
    private TextView rideModeText;
    private TextView avgLeanText;
    private TextView maxLeanText;
    private TextView hardBrakingText;
    private TextView hardAccelText;
    private Button refreshBtn;
    private Button requestTripBtn;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        LinearLayout root = new LinearLayout(requireContext());
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(16));
        root.setBackgroundColor(PANEL);

        // Title
        TextView title = new TextView(requireContext());
        title.setText("TRIP SUMMARY");
        title.setTextSize(20);
        title.setTextColor(ORANGE);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setPadding(0, 0, 0, dp(20));
        root.addView(title);

        // Trip info card
        LinearLayout tripCard = card();
        tripCard.addView(text("Last Trip Details", 13, LIME, true));

        distanceText = text("Distance: — km", 13, Color.WHITE, false);
        durationText = text("Duration: —", 13, Color.WHITE, false);
        avgSpeedText = text("Avg Speed: — km/h", 13, Color.WHITE, false);
        maxSpeedText = text("Max Speed: — km/h", 13, Color.WHITE, false);
        avgMileageText = text("Avg Mileage: — km/L", 13, Color.WHITE, false);
        fuelUsedText = text("Fuel Used: — L", 13, Color.WHITE, false);
        rideModeText = text("Ride Mode: —", 13, Color.CYAN, false);
        avgLeanText = text("Avg Lean: —°", 13, Color.WHITE, false);
        maxLeanText = text("Max Lean: —°", 13, Color.WHITE, false);
        hardBrakingText = text("Hard Braking Events: —", 13, Color.RED, false);
        hardAccelText = text("Hard Accel Events: —", 13, Color.RED, false);

        tripCard.addView(distanceText);
        tripCard.addView(durationText);
        tripCard.addView(avgSpeedText);
        tripCard.addView(maxSpeedText);
        tripCard.addView(avgMileageText);
        tripCard.addView(fuelUsedText);
        tripCard.addView(rideModeText);
        tripCard.addView(avgLeanText);
        tripCard.addView(maxLeanText);
        tripCard.addView(hardBrakingText);
        tripCard.addView(hardAccelText);

        root.addView(tripCard);
        addGap(root, 20);

        // Buttons
        LinearLayout btnRow = row();
        refreshBtn = button("Refresh");
        refreshBtn.setOnClickListener(v -> requestTripSummary(0));
        requestTripBtn = button("Request Trip 1");
        requestTripBtn.setOnClickListener(v -> requestTripSummary(1));
        btnRow.addView(refreshBtn, new LinearLayout.LayoutParams(0, dp(50), 1));
        btnRow.addView(requestTripBtn, new LinearLayout.LayoutParams(0, dp(50), 1));
        root.addView(btnRow);

        return root;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (getActivity() instanceof MainActivity) {
            bike = ((MainActivity) getActivity()).getBikeService();
        }
        startAutoRefresh();
        requestTripSummary(0);
    }

    @Override
    public void onPause() {
        super.onPause();
        stopAutoRefresh();
    }

    private void startAutoRefresh() {
        refreshRunnable = new Runnable() {
            @Override
            public void run() {
                refreshUI();
                uiHandler.postDelayed(this, 5000);
            }
        };
        uiHandler.post(refreshRunnable);
    }

    private void stopAutoRefresh() {
        if (refreshRunnable != null) {
            uiHandler.removeCallbacks(refreshRunnable);
        }
    }

    private void refreshUI() {
        if (bike == null) return;
        BikeProtocol.TripSummary trip = bike.getTripSummary();
        if (trip == null) return;

        distanceText.setText(String.format(Locale.US, "Distance: %.2f km", trip.distanceKm));
        durationText.setText("Duration: " + formatDuration(trip.durationSeconds));
        avgSpeedText.setText(String.format(Locale.US, "Avg Speed: %.1f km/h", trip.avgSpeedKph));
        maxSpeedText.setText(String.format(Locale.US, "Max Speed: %.1f km/h", trip.maxSpeedKph));
        avgMileageText.setText(String.format(Locale.US, "Avg Mileage: %.1f km/L", trip.avgMileageKmpl));
        fuelUsedText.setText(String.format(Locale.US, "Fuel Used: %.2f L", trip.fuelUsedL));
        rideModeText.setText("Ride Mode: " + rideModeName(trip.rideMode));
        avgLeanText.setText(String.format(Locale.US, "Avg Lean: %.1f°", trip.avgLeanAngle));
        maxLeanText.setText(String.format(Locale.US, "Max Lean: %.1f°", trip.maxLeanAngle));
        hardBrakingText.setText("Hard Braking Events: " + trip.hardBrakingEvents);
        hardAccelText.setText("Hard Accel Events: " + trip.hardAccelEvents);
    }

    private void requestTripSummary(int tripId) {
        if (bike != null) {
            bike.requestTripSummary(tripId);
            showToast("Requesting trip summary...");
        }
    }

    private String formatDuration(int seconds) {
        int h = seconds / 3600;
        int m = (seconds % 3600) / 60;
        int s = seconds % 60;
        if (h > 0) return String.format(Locale.US, "%d h %02d m %02d s", h, m, s);
        return String.format(Locale.US, "%02d m %02d s", m, s);
    }

    private String rideModeName(int code) {
        switch (code) {
            case 0: return "Rain";
            case 1: return "Urban";
            case 2: return "Sport";
            case 3: return "Track";
            default: return "Mode " + code;
        }
    }

    private void showToast(String msg) {
        if (getContext() != null) Toast.makeText(getContext(), msg, Toast.LENGTH_SHORT).show();
    }

    // UI helpers
    private LinearLayout card() {
        LinearLayout card = new LinearLayout(requireContext());
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(12), dp(12), dp(12));
        styleCard(card, 12);
        return card;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(requireContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        int gap = dp(8);
        row.setPadding(gap, 0, gap, 0);
        return row;
    }

    private TextView text(String txt, int size, int color, boolean bold) {
        TextView tv = new TextView(requireContext());
        tv.setText(txt);
        tv.setTextSize(size);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(null, android.graphics.Typeface.BOLD);
        return tv;
    }

    private Button button(String txt) {
        Button btn = new Button(requireContext());
        btn.setText(txt);
        btn.setTextSize(13);
        btn.setTextColor(Color.WHITE);
        btn.setAllCaps(false);
        btn.setBackgroundTintList(android.content.res.ColorStateList.valueOf(ORANGE));
        btn.setMinHeight(dp(40));
        btn.setPadding(dp(16), dp(8), dp(16), dp(8));
        return btn;
    }

    private void addGap(LinearLayout parent, int dpVal) {
        View gap = new View(requireContext());
        gap.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(dpVal)));
        parent.addView(gap);
    }

    private void styleCard(View view, int radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(PANEL);
        shape.setCornerRadius(dp(radiusDp));
        shape.setStroke(dp(1), BORDER);
        view.setBackground(shape);
    }

    private int dp(int val) {
        float density = requireContext().getResources().getDisplayMetrics().density;
        return Math.round(val * density);
    }
}