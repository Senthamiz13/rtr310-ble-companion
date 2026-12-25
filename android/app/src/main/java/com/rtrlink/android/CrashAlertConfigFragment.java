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
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

public class CrashAlertConfigFragment extends Fragment {

    private static final int PANEL = 0xFF0E1012;
    private static final int BORDER = 0xFF282B2E;
    private static final int ORANGE = 0xFFE95937;
    private static final int LIME = 0xFFC8F169;

    private BikeBleService bike;
    private Handler uiHandler = new Handler(Looper.getMainLooper());
    private Runnable refreshRunnable;

    private CheckBox enabledCheck;
    private Spinner sensitivitySpinner;
    private EditText emergencyContact1;
    private EditText emergencyContact2;
    private EditText emergencyContact3;
    private CheckBox smsEnabledCheck;
    private CheckBox callEnabledCheck;
    private Button saveBtn;
    private Button testBtn;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        LinearLayout root = new LinearLayout(requireContext());
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(16));
        root.setBackgroundColor(PANEL);

        // Title
        TextView title = new TextView(requireContext());
        title.setText("CRASH ALERT CONFIGURATION");
        title.setTextSize(20);
        title.setTextColor(ORANGE);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setPadding(0, 0, 0, dp(20));
        root.addView(title);

        // Enabled
        LinearLayout enabledCard = card();
        enabledCard.addView(text("Crash Alert Settings", 13, LIME, true));
        enabledCheck = new CheckBox(requireContext());
        enabledCheck.setText("Enable Crash Alert Detection");
        enabledCheck.setTextColor(Color.WHITE);
        enabledCheck.setTextSize(14);
        enabledCard.addView(enabledCheck);
        root.addView(enabledCard);
        addGap(root, 12);

        // Sensitivity
        LinearLayout sensCard = card();
        sensCard.addView(text("Sensitivity", 13, LIME, true));
        sensitivitySpinner = new Spinner(requireContext());
        String[] sensOptions = {"Low (1)", "Medium (2)", "High (3)", "Very High (4)", "Maximum (5)"};
        ArrayAdapter<String> sensAdapter = new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_item, sensOptions);
        sensAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sensitivitySpinner.setAdapter(sensAdapter);
        sensitivitySpinner.setBackground(roundDrawable(PANEL, 10));
        sensCard.addView(sensitivitySpinner);
        root.addView(sensCard);
        addGap(root, 12);

        // Emergency contacts
        LinearLayout contactsCard = card();
        contactsCard.addView(text("Emergency Contacts", 13, LIME, true));
        
        emergencyContact1 = new EditText(requireContext());
        emergencyContact1.setHint("Contact 1: Name - Phone");
        emergencyContact1.setTextColor(Color.WHITE);
        emergencyContact1.setHintTextColor(Color.GRAY);
        styleInput(emergencyContact1);
        contactsCard.addView(emergencyContact1);
        
        emergencyContact2 = new EditText(requireContext());
        emergencyContact2.setHint("Contact 2: Name - Phone");
        emergencyContact2.setTextColor(Color.WHITE);
        emergencyContact2.setHintTextColor(Color.GRAY);
        styleInput(emergencyContact2);
        contactsCard.addView(emergencyContact2);
        
        emergencyContact3 = new EditText(requireContext());
        emergencyContact3.setHint("Contact 3: Name - Phone");
        emergencyContact3.setTextColor(Color.WHITE);
        emergencyContact3.setHintTextColor(Color.GRAY);
        styleInput(emergencyContact3);
        contactsCard.addView(emergencyContact3);
        
        root.addView(contactsCard);
        addGap(root, 12);

        // Notification options
        LinearLayout notifyCard = card();
        notifyCard.addView(text("Notification Options", 13, LIME, true));
        
        smsEnabledCheck = new CheckBox(requireContext());
        smsEnabledCheck.setText("Send SMS on Crash");
        smsEnabledCheck.setTextColor(Color.WHITE);
        smsEnabledCheck.setTextSize(14);
        notifyCard.addView(smsEnabledCheck);
        
        callEnabledCheck = new CheckBox(requireContext());
        callEnabledCheck.setText("Initiate Call on Crash");
        callEnabledCheck.setTextColor(Color.WHITE);
        callEnabledCheck.setTextSize(14);
        notifyCard.addView(callEnabledCheck);
        
        root.addView(notifyCard);
        addGap(root, 20);

        // Buttons
        LinearLayout btnRow = row();
        saveBtn = button("Save Configuration");
        saveBtn.setOnClickListener(v -> saveConfig());
        testBtn = button("Test Alert");
        testBtn.setOnClickListener(v -> testAlert());
        btnRow.addView(saveBtn, new LinearLayout.LayoutParams(0, dp(50), 1));
        btnRow.addView(testBtn, new LinearLayout.LayoutParams(0, dp(50), 1));
        root.addView(btnRow);

        return root;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (getActivity() instanceof MainActivity) {
            bike = ((MainActivity) getActivity()).getBikeService();
        }
        loadConfig();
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
                loadConfig();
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

    private void loadConfig() {
        if (bike == null) return;
        BikeProtocol.CrashAlertData cad = bike.getCrashAlertData();
        if (cad != null) {
            // Update UI from data
            sensitivitySpinner.setSelection(Math.max(0, cad.severity - 1));
        }
    }

    private void saveConfig() {
        if (bike == null) {
            showToast("Not connected to bike");
            return;
        }
        
        int sensitivity = sensitivitySpinner.getSelectedItemPosition() + 1;
        String contact1 = emergencyContact1.getText().toString().trim();
        String contact2 = emergencyContact2.getText().toString().trim();
        String contact3 = emergencyContact3.getText().toString().trim();
        boolean smsEnabled = smsEnabledCheck.isChecked();
        boolean callEnabled = callEnabledCheck.isChecked();

        // Send emergency contact configs
        if (!contact1.isEmpty()) {
            String[] parts = contact1.split("[-:]");
            if (parts.length >= 2) {
                bike.setEmergencyContact(parts[0].trim(), parts[1].trim(), 1);
            }
        }
        if (!contact2.isEmpty()) {
            String[] parts = contact2.split("[-:]");
            if (parts.length >= 2) {
                bike.setEmergencyContact(parts[0].trim(), parts[1].trim(), 2);
            }
        }
        if (!contact3.isEmpty()) {
            String[] parts = contact3.split("[-:]");
            if (parts.length >= 2) {
                bike.setEmergencyContact(parts[0].trim(), parts[1].trim(), 3);
            }
        }

        showToast("Configuration saved");
    }

    private void testAlert() {
        if (bike == null) {
            showToast("Not connected to bike");
            return;
        }
        // This would send a test crash alert frame - for now just toast
        showToast("Test alert feature not yet implemented");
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

    private int dp(int val) {
        float density = requireContext().getResources().getDisplayMetrics().density;
        return Math.round(val * density);
    }
}