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

public class VehicleInfoFragment extends Fragment {

    private static final int PANEL = 0xFF0E1012;
    private static final int BORDER = 0xFF282B2E;
    private static final int ORANGE = 0xFFE95937;
    private static final int LIME = 0xFFC8F169;

    private BikeBleService bike;
    private Handler uiHandler = new Handler(Looper.getMainLooper());
    private Runnable refreshRunnable;

    private TextView vinText;
    private TextView modelText;
    private TextView yearText;
    private TextView firmwareText;
    private TextView hardwareText;
    private TextView engineText;
    private TextView displacementText;
    private TextView powerText;
    private TextView torqueText;
    private TextView absText;
    private TextView variantText;
    private TextView colorText;
    private TextView mfgDateText;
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
        title.setText("VEHICLE INFORMATION");
        title.setTextSize(20);
        title.setTextColor(ORANGE);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setPadding(0, 0, 0, dp(20));
        root.addView(title);

        // Info card
        LinearLayout infoCard = card();
        infoCard.addView(text("Vehicle Details", 13, LIME, true));

        vinText = text("VIN: —", 13, Color.WHITE, false);
        modelText = text("Model: —", 13, Color.WHITE, false);
        yearText = text("Year: —", 13, Color.WHITE, false);
        firmwareText = text("Firmware: —", 13, Color.WHITE, false);
        hardwareText = text("Hardware: —", 13, Color.WHITE, false);
        engineText = text("Engine: —", 13, Color.WHITE, false);
        displacementText = text("Displacement: —", 13, Color.WHITE, false);
        powerText = text("Max Power: —", 13, Color.WHITE, false);
        torqueText = text("Max Torque: —", 13, Color.WHITE, false);
        absText = text("ABS Type: —", 13, Color.WHITE, false);
        variantText = text("Variant: —", 13, Color.WHITE, false);
        colorText = text("Color: —", 13, Color.WHITE, false);
        mfgDateText = text("Mfg Date: —", 13, Color.WHITE, false);

        infoCard.addView(vinText);
        infoCard.addView(modelText);
        infoCard.addView(yearText);
        infoCard.addView(firmwareText);
        infoCard.addView(hardwareText);
        infoCard.addView(engineText);
        infoCard.addView(displacementText);
        infoCard.addView(powerText);
        infoCard.addView(torqueText);
        infoCard.addView(absText);
        infoCard.addView(variantText);
        infoCard.addView(colorText);
        infoCard.addView(mfgDateText);

        root.addView(infoCard);
        addGap(root, 20);

        // Buttons
        LinearLayout btnRow = row();
        refreshBtn = button("Refresh Info");
        refreshBtn.setOnClickListener(v -> requestVehicleInfo());
        btnRow.addView(refreshBtn, new LinearLayout.LayoutParams(-1, dp(50)));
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
        requestVehicleInfo();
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
        BikeProtocol.VehicleInfo vi = bike.getVehicleInfo();
        if (vi == null) return;

        vinText.setText("VIN: " + (vi.vin != null ? vi.vin : "—"));
        modelText.setText("Model: " + (vi.modelName != null ? vi.modelName : "—"));
        yearText.setText("Year: " + (vi.year > 0 ? String.valueOf(vi.year) : "—"));
        firmwareText.setText("Firmware: " + (vi.firmwareVersion != null ? vi.firmwareVersion : "—"));
        hardwareText.setText("Hardware: " + (vi.hardwareVersion != null ? vi.hardwareVersion : "—"));
        engineText.setText("Engine: " + engineTypeName(vi.engineType));
        if (vi.displacementCc > 0) displacementText.setText("Displacement: " + vi.displacementCc + " cc");
        if (vi.maxPowerPs > 0) powerText.setText("Max Power: " + vi.maxPowerPs + " PS");
        if (vi.maxTorqueNm > 0) torqueText.setText("Max Torque: " + vi.maxTorqueNm + " Nm");
        absText.setText("ABS Type: " + (vi.absType != null ? vi.absType : "—"));
        variantText.setText("Variant: " + (vi.variant != null ? vi.variant : "—"));
        colorText.setText("Color: " + (vi.color != null ? vi.color : "—"));
        if (vi.manufactureDate > 0) {
            mfgDateText.setText("Mfg Date: " + formatDate(vi.manufactureDate));
        }
    }

    private void requestVehicleInfo() {
        if (bike != null) {
            bike.requestVehicleInfo();
            showToast("Requesting vehicle info...");
        }
    }

    private String engineTypeName(int type) {
        switch (type) {
            case 0: return "ICE";
            case 1: return "EV";
            case 2: return "Hybrid";
            default: return "Unknown";
        }
    }

    private String formatDate(long epochMs) {
        java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US);
        sdf.setTimeZone(java.util.TimeZone.getDefault());
        return sdf.format(new java.util.Date(epochMs));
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