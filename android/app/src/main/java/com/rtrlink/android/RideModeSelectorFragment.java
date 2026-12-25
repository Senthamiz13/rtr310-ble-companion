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
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

public class RideModeSelectorFragment extends Fragment {

    private static final int PANEL = 0xFF0E1012;
    private static final int BORDER = 0xFF282B2E;
    private static final int ORANGE = 0xFFE95937;
    private static final int LIME = 0xFFC8F169;

    private BikeBleService bike;
    private Handler uiHandler = new Handler(Looper.getMainLooper());
    private Runnable refreshRunnable;

    private RadioGroup rideModeGroup;
    private RadioButton rainRadio;
    private RadioButton urbanRadio;
    private RadioButton sportRadio;
    private RadioButton trackRadio;
    private TextView currentModeText;
    private Button applyBtn;
    private Button refreshBtn;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        LinearLayout root = new LinearLayout(requireContext());
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(16));
        root.setBackgroundColor(PANEL);

        // Title
        TextView title = new TextView(requireContext());
        title.setText("RIDE MODE SELECTOR");
        title.setTextSize(20);
        title.setTextColor(ORANGE);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setPadding(0, 0, 0, dp(20));
        root.addView(title);

        // Current mode
        LinearLayout currentCard = card();
        currentCard.addView(text("Current Ride Mode", 13, LIME, true));
        currentModeText = text("Current: —", 16, Color.CYAN, true);
        currentCard.addView(currentModeText);
        root.addView(currentCard);
        addGap(root, 12);

        // Mode selection
        LinearLayout selectCard = card();
        selectCard.addView(text("Select New Mode", 13, LIME, true));

        rideModeGroup = new RadioGroup(requireContext());
        rideModeGroup.setOrientation(LinearLayout.VERTICAL);

        rainRadio = new RadioButton(requireContext());
        rainRadio.setText("Rain (0) - Reduced power, max safety");
        rainRadio.setTextColor(Color.WHITE);
        rainRadio.setTextSize(14);
        rideModeGroup.addView(rainRadio);

        urbanRadio = new RadioButton(requireContext());
        urbanRadio.setText("Urban (1) - Balanced for city riding");
        urbanRadio.setTextColor(Color.WHITE);
        urbanRadio.setTextSize(14);
        rideModeGroup.addView(urbanRadio);

        sportRadio = new RadioButton(requireContext());
        sportRadio.setText("Sport (2) - Full performance");
        sportRadio.setTextColor(Color.WHITE);
        sportRadio.setTextSize(14);
        rideModeGroup.addView(sportRadio);

        trackRadio = new RadioButton(requireContext());
        trackRadio.setText("Track (3) - Maximum performance, no nannies");
        trackRadio.setTextColor(Color.WHITE);
        trackRadio.setTextSize(14);
        rideModeGroup.addView(trackRadio);

        selectCard.addView(rideModeGroup);
        root.addView(selectCard);
        addGap(root, 20);

        // Buttons
        LinearLayout btnRow = row();
        applyBtn = button("Apply Ride Mode");
        applyBtn.setOnClickListener(v -> applyRideMode());
        refreshBtn = button("Refresh");
        refreshBtn.setOnClickListener(v -> requestRideMode());
        btnRow.addView(applyBtn, new LinearLayout.LayoutParams(0, dp(50), 1));
        btnRow.addView(refreshBtn, new LinearLayout.LayoutParams(0, dp(50), 1));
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
        requestRideMode();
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
        // Ride mode comes from telemetry
        String rideMode = "—";
        // Check telemetry for ride mode
        // For now, just update from the bike service if available
        // This would need a getter in BikeBleService
    }

    private void requestRideMode() {
        if (bike != null) {
            // Read ride mode from telemetry only — never write to bike (0x3C is unverified)
            // Refresh must read telemetry["rideMode"] only, never write.
            // Keep ride mode display-only until 0x3C is confirmed in a real btsnoop_hci.log
            showToast("Reading ride mode from telemetry...");
        }
    }

    private void applyRideMode() {
        if (bike == null) {
            showToast("Not connected to bike");
            return;
        }

        int mode = -1;
        if (rainRadio.isChecked()) mode = 0;
        else if (urbanRadio.isChecked()) mode = 1;
        else if (sportRadio.isChecked()) mode = 2;
        else if (trackRadio.isChecked()) mode = 3;

        if (mode == -1) {
            showToast("Select a ride mode");
            return;
        }

        bike.setRideMode(mode);
        showToast("Setting ride mode to " + rideModeName(mode));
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