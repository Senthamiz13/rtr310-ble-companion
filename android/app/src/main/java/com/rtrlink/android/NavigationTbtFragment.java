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
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import java.util.Locale;
import java.util.Map;

public class NavigationTbtFragment extends Fragment {

    private static final int PANEL = 0xFF0E1012;
    private static final int BORDER = 0xFF282B2E;
    private static final int ORANGE = 0xFFE95937;
    private static final int LIME = 0xFFC8F169;

    private BikeBleService bike;
    private Handler uiHandler = new Handler(Looper.getMainLooper());
    private Runnable refreshRunnable;

    private TextView statusText;
    private TextView distanceText;
    private TextView durationText;
    private TextView nextTurnText;
    private TextView nextDistText;
    private TextView nextStreetText;
    private TextView currentStreetText;
    private TextView etaText;
    private Spinner directionSpinner;
    private EditText destInput;
    private Button startNavBtn;
    private Button stopNavBtn;
    private Button sendTurnBtn;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        LinearLayout root = new LinearLayout(requireContext());
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(16));
        root.setBackgroundColor(PANEL);

        // Title
        TextView title = new TextView(requireContext());
        title.setText("NAVIGATION TBT");
        title.setTextSize(20);
        title.setTextColor(ORANGE);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setPadding(0, 0, 0, dp(20));
        root.addView(title);

        // Navigation status
        LinearLayout statusCard = card();
        statusCard.addView(text("Navigation Status", 13, LIME, true));
        statusText = text("Status: Idle", 13, Color.WHITE, false);
        statusCard.addView(statusText);
        root.addView(statusCard);
        addGap(root, 12);

        // Trip info
        LinearLayout tripCard = card();
        tripCard.addView(text("Trip Info", 13, LIME, true));
        distanceText = text("Distance: — km", 13, Color.WHITE, false);
        durationText = text("Duration: —", 13, Color.WHITE, false);
        etaText = text("ETA: —", 13, Color.WHITE, false);
        tripCard.addView(distanceText);
        tripCard.addView(durationText);
        tripCard.addView(etaText);
        root.addView(tripCard);
        addGap(root, 12);

        // Next turn
        LinearLayout turnCard = card();
        turnCard.addView(text("Next Turn", 13, LIME, true));
        nextTurnText = text("Direction: —", 13, Color.CYAN, true);
        nextTurnText.setTextSize(18);
        nextDistText = text("Distance: — m", 13, Color.WHITE, false);
        nextStreetText = text("Street: —", 13, Color.WHITE, false);
        turnCard.addView(nextTurnText);
        turnCard.addView(nextDistText);
        turnCard.addView(nextStreetText);
        root.addView(turnCard);
        addGap(root, 12);

        // Current street
        LinearLayout streetCard = card();
        streetCard.addView(text("Current Street", 13, LIME, true));
        currentStreetText = text("—", 13, Color.LTGRAY, false);
        streetCard.addView(currentStreetText);
        root.addView(streetCard);
        addGap(root, 12);

        // Manual turn input (for testing)
        LinearLayout manualCard = card();
        manualCard.addView(text("Manual Turn Input (Testing)", 13, LIME, true));
        directionSpinner = new Spinner(requireContext());
        String[] dirOptions = {
            "0 — OFF", "1 — STRAIGHT", "2 — SLIGHT_RIGHT", "3 — TURN_RIGHT",
            "4 — SHARP_RIGHT", "5 — SLIGHT_LEFT", "6 — TURN_LEFT", "7 — SHARP_LEFT",
            "8 — U_TURN", "9 — U_TURN_LEFT", "10 — ROUNDABOUT", "11 — ROUNDABOUT_LEFT",
            "12 — KEEP_RIGHT", "13 — KEEP_LEFT", "14 — ARRIVED"
        };
        ArrayAdapter<String> dirAdapter = new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_item, dirOptions);
        dirAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        directionSpinner.setAdapter(dirAdapter);
        styleInput(directionSpinner);
        manualCard.addView(directionSpinner);

        sendTurnBtn = button("Send Turn Direction");
        sendTurnBtn.setOnClickListener(v -> sendManualTurn());
        manualCard.addView(sendTurnBtn);
        root.addView(manualCard);
        addGap(root, 12);

        // Destination input
        LinearLayout destCard = card();
        destCard.addView(text("Start Navigation", 13, LIME, true));
        destInput = new EditText(requireContext());
        destInput.setHint("Destination name (e.g., \"Home\", \"Office\")");
        destInput.setTextColor(Color.WHITE);
        destInput.setHintTextColor(Color.GRAY);
        styleInput(destInput);
        destCard.addView(destInput);
        startNavBtn = button("Start Navigation");
        startNavBtn.setOnClickListener(v -> startNavigation());
        destCard.addView(startNavBtn);
        stopNavBtn = button("Stop Navigation");
        stopNavBtn.setOnClickListener(v -> stopNavigation());
        stopNavBtn.setEnabled(false);
        destCard.addView(stopNavBtn);
        root.addView(destCard);
        addGap(root, 20);

        return root;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (getActivity() instanceof MainActivity) {
            bike = ((MainActivity) getActivity()).getBikeService();
        }
        startAutoRefresh();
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
                uiHandler.postDelayed(this, 2000);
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
        Map<String, String> nav = bike.getNavigationData();
        if (nav == null || nav.isEmpty()) return;

        statusText.setText("Status: " + nav.getOrDefault("navigationStatus", "Inactive"));

        nextTurnText.setText("Maneuver: " + nav.getOrDefault("maneuverName", "—"));
        nextDistText.setText("Distance: " + nav.getOrDefault("distanceToManeuver", "—"));
        nextStreetText.setText("Destination: " + nav.getOrDefault("destination", "—"));

        startNavBtn.setEnabled(true);
        stopNavBtn.setEnabled(true);
    }

    private void startNavigation() {
        if (bike == null) {
            showToast("Not connected to bike");
            return;
        }
        String dest = destInput.getText().toString().trim();
        if (dest.isEmpty()) {
            showToast("Enter a destination");
            return;
        }
        bike.startNavigation(dest, 0, 0); // lat/lon = 0 for now
        showToast("Starting navigation to " + dest);
    }

    private void stopNavigation() {
        if (bike != null) {
            bike.cancelNavigation();
            showToast("Navigation stopped");
        }
    }

    private void sendManualTurn() {
        if (bike == null) {
            showToast("Not connected to bike");
            return;
        }
        // Navigation turn directions are sent via NavNotificationListener, not directly
        int dir = directionSpinner.getSelectedItemPosition();
        showToast("Turn direction " + dir + " - use NavNotificationListener to send");
    }

    private String formatDuration(int seconds) {
        int h = seconds / 3600;
        int m = (seconds % 3600) / 60;
        int s = seconds % 60;
        if (h > 0) return String.format(Locale.US, "%d h %02d m", h, m);
        return String.format(Locale.US, "%02d m %02d s", m, s);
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

    private GradientDrawable roundDrawable(int color, int radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radiusDp));
        shape.setStroke(dp(1), BORDER);
        return shape;
    }

    private void styleInput(EditText input) {
        input.setPadding(dp(12), dp(8), dp(12), dp(8));
        input.setBackground(roundDrawable(0xFF1A1C1E, 8));
    }

    private void styleInput(Spinner spinner) {
        spinner.setBackground(roundDrawable(0xFF1A1C1E, 8));
    }

    private int dp(int val) {
        float density = requireContext().getResources().getDisplayMetrics().density;
        return Math.round(val * density);
    }
}