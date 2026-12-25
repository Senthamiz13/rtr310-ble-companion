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

public class ServiceReminderFragment extends Fragment {

    private static final int PANEL = 0xFF0E1012;
    private static final int BORDER = 0xFF282B2E;
    private static final int ORANGE = 0xFFE95937;
    private static final int LIME = 0xFFC8F169;

    private BikeBleService bike;
    private Handler uiHandler = new Handler(Looper.getMainLooper());
    private Runnable refreshRunnable;

    private TextView typeText;
    private TextView dueKmText;
    private TextView dueDaysText;
    private TextView lastKmText;
    private TextView lastDateText;
    private TextView descText;
    private Button ackBtn;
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
        title.setText("SERVICE REMINDER");
        title.setTextSize(20);
        title.setTextColor(ORANGE);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setPadding(0, 0, 0, dp(20));
        root.addView(title);

        // Info card
        LinearLayout infoCard = card();
        infoCard.addView(text("Service Details", 13, LIME, true));

        typeText = text("Type: —", 13, Color.WHITE, false);
        dueKmText = text("Due: — km", 13, Color.WHITE, false);
        dueDaysText = text("Due: — days", 13, Color.WHITE, false);
        lastKmText = text("Last Service: — km", 13, Color.WHITE, false);
        lastDateText = text("Last Service: —", 13, Color.WHITE, false);
        descText = text("Description: —", 13, Color.CYAN, false);

        infoCard.addView(typeText);
        infoCard.addView(dueKmText);
        infoCard.addView(dueDaysText);
        infoCard.addView(lastKmText);
        infoCard.addView(lastDateText);
        infoCard.addView(descText);

        root.addView(infoCard);
        addGap(root, 20);

        // Buttons
        LinearLayout btnRow = row();
        ackBtn = button("Acknowledge");
        ackBtn.setOnClickListener(v -> acknowledgeService());
        refreshBtn = button("Refresh");
        refreshBtn.setOnClickListener(v -> requestServiceReminder());
        btnRow.addView(ackBtn, new LinearLayout.LayoutParams(0, dp(50), 1));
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
        requestServiceReminder();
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
        BikeProtocol.ServiceReminder svc = bike.getServiceReminder();
        if (svc == null) return;

        typeText.setText("Type: " + serviceTypeName(svc.serviceType));
        dueKmText.setText("Due: " + (svc.dueKm > 0 ? svc.dueKm + " km" : "—"));
        dueDaysText.setText("Due: " + (svc.dueDays > 0 ? svc.dueDays + " days" : "—"));
        lastKmText.setText("Last Service: " + (svc.lastServiceKm > 0 ? svc.lastServiceKm + " km" : "—"));
        lastDateText.setText("Last Service: " + (svc.lastServiceDate > 0 ? formatTimestamp(svc.lastServiceDate) : "—"));
        descText.setText("Description: " + (svc.description != null ? svc.description : "—"));
    }

    private void acknowledgeService() {
        if (bike == null) {
            showToast("Not connected to bike");
            return;
        }
        BikeProtocol.ServiceReminder svc = bike.getServiceReminder();
        if (svc != null) {
            bike.acknowledgeServiceReminder(svc.serviceType);
            showToast("Service reminder acknowledged");
        }
    }

    private void requestServiceReminder() {
        if (bike != null) {
            // This would request service reminder from cluster
            showToast("Requesting service reminder...");
        }
    }

    private String serviceTypeName(int type) {
        switch (type) {
            case 0: return "Oil Change";
            case 1: return "General Service";
            case 2: return "Brake Service";
            case 3: return "Chain Service";
            case 4: return "Tire Service";
            case 5: return "Battery Service";
            default: return "Service " + type;
        }
    }

    private String formatTimestamp(long epochMs) {
        java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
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