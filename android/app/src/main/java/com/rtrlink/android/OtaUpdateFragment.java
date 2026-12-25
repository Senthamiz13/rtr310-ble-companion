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
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import java.util.Locale;

public class OtaUpdateFragment extends Fragment {

    private static final int PANEL = 0xFF0E1012;
    private static final int BORDER = 0xFF282B2E;
    private static final int ORANGE = 0xFFE95937;
    private static final int LIME = 0xFFC8F169;

    private BikeBleService bike;
    private Handler uiHandler = new Handler(Looper.getMainLooper());
    private Runnable refreshRunnable;

    private TextView statusText;
    private TextView progressText;
    private ProgressBar progressBar;
    private TextView currentVersionText;
    private TextView targetVersionText;
    private TextView fileSizeText;
    private TextView downloadedText;
    private TextView releaseNotesText;
    private Button checkUpdateBtn;
    private Button startUpdateBtn;
    private Button cancelBtn;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        LinearLayout root = new LinearLayout(getContext());
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(16));
        root.setBackgroundColor(PANEL);

        // Title
        TextView title = new TextView(getContext());
        title.setText("OTA FIRMWARE UPDATE");
        title.setTextSize(20);
        title.setTextColor(ORANGE);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setPadding(0, 0, 0, dp(20));
        root.addView(title);

        // Status card
        LinearLayout statusCard = card();
        statusCard.addView(text("Update Status", 13, LIME, true));
        statusText = text("Checking...", 14, Color.WHITE, true);
        statusCard.addView(statusText);
        root.addView(statusCard);
        addGap(root, 12);

        // Progress
        LinearLayout progressCard = card();
        progressCard.addView(text("Progress", 13, LIME, true));
        progressBar = new ProgressBar(getContext(), null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgress(0);
        progressBar.setProgressTintList(android.content.res.ColorStateList.valueOf(ORANGE));
        progressBar.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(20)));
        progressCard.addView(progressBar);
        progressText = text("0%", 13, Color.WHITE, true);
        progressText.setGravity(android.view.Gravity.CENTER);
        progressCard.addView(progressText);
        root.addView(progressCard);
        addGap(root, 12);

        // Version info
        LinearLayout versionCard = card();
        versionCard.addView(text("Version Info", 13, LIME, true));
        currentVersionText = text("Current: —", 12, Color.LTGRAY, false);
        targetVersionText = text("Target: —", 12, Color.LTGRAY, false);
        versionCard.addView(currentVersionText);
        versionCard.addView(targetVersionText);
        root.addView(versionCard);
        addGap(root, 12);

        // File info
        LinearLayout fileCard = card();
        fileCard.addView(text("File Info", 13, LIME, true));
        fileSizeText = text("Size: —", 12, Color.LTGRAY, false);
        downloadedText = text("Downloaded: —", 12, Color.LTGRAY, false);
        fileCard.addView(fileSizeText);
        fileCard.addView(downloadedText);
        root.addView(fileCard);
        addGap(root, 12);

        // Release notes
        LinearLayout notesCard = card();
        notesCard.addView(text("Release Notes", 13, LIME, true));
        releaseNotesText = text("No release notes available", 11, Color.GRAY, false);
        releaseNotesText.setMaxLines(5);
        notesCard.addView(releaseNotesText);
        root.addView(notesCard);
        addGap(root, 20);

        // Buttons
        LinearLayout btnRow = row();
        checkUpdateBtn = button("Check Update");
        checkUpdateBtn.setOnClickListener(v -> requestUpdateCheck());
        startUpdateBtn = button("Start Update");
        startUpdateBtn.setEnabled(false);
        startUpdateBtn.setOnClickListener(v -> startUpdate());
        cancelBtn = button("Cancel");
        cancelBtn.setEnabled(false);
        cancelBtn.setTextColor(Color.RED);
        cancelBtn.setOnClickListener(v -> cancelUpdate());
        btnRow.addView(checkUpdateBtn, new LinearLayout.LayoutParams(0, dp(50), 1));
        btnRow.addView(startUpdateBtn, new LinearLayout.LayoutParams(0, dp(50), 1));
        btnRow.addView(cancelBtn, new LinearLayout.LayoutParams(0, dp(50), 1));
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
        requestUpdateCheck();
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
        BikeProtocol.OtaUpdateInfo ota = bike.getOtaUpdateInfo();
        if (ota == null) return;

        // Status
        String[] statusNames = {"Idle", "Checking", "Downloading", "Installing", "Complete", "Failed"};
        String status = ota.status < statusNames.length ? statusNames[ota.status] : "Unknown";
        statusText.setText(status);
        int statusColor = Color.WHITE;
        if (ota.status == 3) statusColor = ORANGE; // Installing
        else if (ota.status == 4) statusColor = Color.GREEN; // Complete
        else if (ota.status == 5) statusColor = Color.RED; // Failed
        else if (ota.status == 2) statusColor = Color.CYAN; // Downloading
        statusText.setTextColor(statusColor);

        // Progress
        progressBar.setProgress(ota.progressPercent);
        progressText.setText(ota.progressPercent + "%");

        // Versions
        currentVersionText.setText("Current: " + (ota.currentVersion != null ? ota.currentVersion : "—"));
        targetVersionText.setText("Target: " + (ota.targetVersion != null ? ota.targetVersion : "—"));

        // File info
        if (ota.fileSize > 0) {
            fileSizeText.setText("Size: " + formatBytes(ota.fileSize));
        }
        if (ota.downloadedBytes > 0) {
            downloadedText.setText("Downloaded: " + formatBytes(ota.downloadedBytes) + " / " + formatBytes(ota.fileSize));
        }

        // Release notes
        if (ota.releaseNotes != null && !ota.releaseNotes.isEmpty()) {
            releaseNotesText.setText(ota.releaseNotes);
        }

        // Button states
        boolean updating = ota.status == 2 || ota.status == 3;
        startUpdateBtn.setEnabled(ota.status == 1 && ota.targetVersion != null);
        cancelBtn.setEnabled(updating);
    }

    private void requestUpdateCheck() {
        if (bike != null) {
            bike.requestOtaCheck(0);
            showToast("Checking for updates...");
        }
    }

    private void startUpdate() {
        if (bike != null) {
            bike.otaControl(0, 0); // action 0 = start
            showToast("Starting update...");
        }
    }

    private void cancelUpdate() {
        if (bike != null) {
            bike.otaControl(0, 3); // action 3 = cancel
            showToast("Update cancelled");
        }
    }

    private String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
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