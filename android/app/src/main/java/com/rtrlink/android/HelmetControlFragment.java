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
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

public class HelmetControlFragment extends Fragment {

    private static final int PANEL = 0xFF0E1012;
    private static final int BORDER = 0xFF282B2E;
    private static final int ORANGE = 0xFFE95937;
    private static final int LIME = 0xFFC8F169;

    private BikeBleService bike;
    private Handler uiHandler = new Handler(Looper.getMainLooper());
    private Runnable refreshRunnable;

    private CheckBox connectedCheck;
    private TextView batteryText;
    private TextView rssiText;
    private SeekBar volumeSeek;
    private TextView volumeText;
    private CheckBox ancCheck;
    private CheckBox voiceCheck;
    private CheckBox callCheck;
    private CheckBox musicCheck;
    private Button refreshBtn;
    private Button pairBtn;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        LinearLayout root = new LinearLayout(requireContext());
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(16));
        root.setBackgroundColor(PANEL);

        // Title
        TextView title = new TextView(requireContext());
        title.setText("HELMET CONTROL");
        title.setTextSize(20);
        title.setTextColor(ORANGE);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setPadding(0, 0, 0, dp(20));
        root.addView(title);

        // Connection status
        LinearLayout connCard = card();
        connCard.addView(text("Connection Status", 13, LIME, true));
        connectedCheck = new CheckBox(requireContext());
        connectedCheck.setText("Helmet Connected");
        connectedCheck.setTextColor(Color.WHITE);
        connectedCheck.setTextSize(14);
        connectedCheck.setEnabled(false);
        connCard.addView(connectedCheck);
        root.addView(connCard);
        addGap(root, 12);

        // Battery & RSSI
        LinearLayout statsCard = card();
        statsCard.addView(text("Battery & Signal", 13, LIME, true));
        batteryText = text("Battery: —%", 13, Color.WHITE, false);
        rssiText = text("Signal: — dBm", 13, Color.WHITE, false);
        statsCard.addView(batteryText);
        statsCard.addView(rssiText);
        root.addView(statsCard);
        addGap(root, 12);

        // Volume control
        LinearLayout volCard = card();
        volCard.addView(text("Volume", 13, LIME, true));
        volumeText = text("Volume: 50%", 13, Color.CYAN, true);
        volCard.addView(volumeText);
        volumeSeek = new SeekBar(requireContext());
        volumeSeek.setMax(100);
        volumeSeek.setProgress(50);
        volumeSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                volumeText.setText("Volume: " + progress + "%");
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                if (bike != null) {
                    bike.helmetControl(2, seekBar.getProgress()); // action 2 = volume
                }
            }
        });
        volCard.addView(volumeSeek);
        root.addView(volCard);
        addGap(root, 12);

        // Features
        LinearLayout featCard = card();
        featCard.addView(text("Features", 13, LIME, true));
        ancCheck = new CheckBox(requireContext());
        ancCheck.setText("Active Noise Cancellation (ANC)");
        ancCheck.setTextColor(Color.WHITE);
        ancCheck.setTextSize(14);
        featCard.addView(ancCheck);

        voiceCheck = new CheckBox(requireContext());
        voiceCheck.setText("Voice Assistant");
        voiceCheck.setTextColor(Color.WHITE);
        voiceCheck.setTextSize(14);
        featCard.addView(voiceCheck);

        callCheck = new CheckBox(requireContext());
        callCheck.setText("Call Audio");
        callCheck.setTextColor(Color.WHITE);
        callCheck.setTextSize(14);
        featCard.addView(callCheck);

        musicCheck = new CheckBox(requireContext());
        musicCheck.setText("Music Audio");
        musicCheck.setTextColor(Color.WHITE);
        musicCheck.setTextSize(14);
        featCard.addView(musicCheck);
        root.addView(featCard);
        addGap(root, 20);

        // Buttons
        LinearLayout btnRow = row();
        refreshBtn = button("Refresh");
        refreshBtn.setOnClickListener(v -> requestHelmetStatus());
        pairBtn = button("Pair Helmet");
        pairBtn.setOnClickListener(v -> pairHelmet());
        btnRow.addView(refreshBtn, new LinearLayout.LayoutParams(0, dp(50), 1));
        btnRow.addView(pairBtn, new LinearLayout.LayoutParams(0, dp(50), 1));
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
        requestHelmetStatus();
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
        BikeProtocol.HelmetData helmet = bike.getHelmetData();
        if (helmet == null) return;

        connectedCheck.setChecked(helmet.connected);
        batteryText.setText("Battery: " + helmet.batteryPercent + "%");
        rssiText.setText("Signal: " + helmet.signalStrength + " dBm");
        volumeSeek.setProgress(helmet.volumeLevel);
        volumeText.setText("Volume: " + helmet.volumeLevel + "%");
        // ANC, voice, call, music not available in current data model
        ancCheck.setChecked(false);
        voiceCheck.setChecked(helmet.micActive);
        callCheck.setChecked(helmet.speakerActive);
        musicCheck.setChecked(helmet.speakerActive);
    }

    private void requestHelmetStatus() {
        if (bike != null) {
            // Helmet status comes from notifications, no active request
            refreshUI();
            showToast("Helmet status refreshed");
        }
    }

    private void pairHelmet() {
        if (bike != null) {
            bike.helmetControl(0, 0); // action 0 = connect
            showToast("Starting helmet pairing...");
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