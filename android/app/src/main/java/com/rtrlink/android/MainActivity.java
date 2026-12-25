package com.rtrlink.android;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentTransaction;

public final class MainActivity extends androidx.appcompat.app.AppCompatActivity implements BikeBleService.Listener {
    private static final int REQUEST_PERMISSIONS = 20;
    private static final int REQUEST_IMAGE = 21;
    private static final int ORANGE = Color.rgb(233, 89, 55);
    private static final int LIME = Color.rgb(200, 241, 105);
    private static final int PANEL = Color.rgb(14, 16, 18);
    private static final int BORDER = Color.rgb(40, 43, 46);
    private static final String DOCS_PREFS = "rtr_link_documents";
    private static final String DOCS_KEY = "saved_documents";

    private BikeBleService bike;
    private boolean bound;
    private boolean binding;
    private boolean showPickerWhenDiscovered;
    private boolean showingDocs;
    private boolean showingSettings;
    private EditText riderNameInput;
    private LinearLayout settingsDevices;
    private LinearLayout content;
    private TextView connectionText;
    private TextView connectionTitle;
    private TextView notificationText;
    private Button connectionAction;
    private TextView docsMessage;
    private TextView docsCount;
    private TextView navStatusText;
    private ProgressBar transferProgress;
    private Spinner slotSpinner;
    private final Map<Integer, String> musicActionDrafts = new HashMap<>();
    private EditText markerInput;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private LinearLayout documentsContainer;
    private final Map<String, TextView> metricValues = new HashMap<>();
    private final Map<String, TextView> rawDataValues = new HashMap<>();
    private final List<SavedDocument> documents = new ArrayList<>();
    private android.widget.FrameLayout fragmentContainer;
    private Fragment currentFragment;
    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder service) {
            bike = ((BikeBleService.LocalBinder) service).getService();
            bound = true;
            binding = false;
            bike.addListener(MainActivity.this);
            refreshAll();
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            if (bike != null) bike.removeListener(MainActivity.this);
            bike = null;
            bound = false;
            binding = false;
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);
        loadDocuments();
        buildScreen();
        requestPermissionsAndStart();
    }

    @Override protected void onStart() {
        super.onStart();
        if (hasPermissions()) startConnectionService();
    }

    @Override protected void onStop() {
        if (bound || binding) {
            if (bike != null) bike.removeListener(this);
            unbindService(serviceConnection);
            bound = false;
            binding = false;
        }
        super.onStop();
    }

    @Override protected void onDestroy() {
        if (markerInput != null) markerInput.clearFocus();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (fragmentContainer != null && fragmentContainer.getVisibility() == View.VISIBLE) {
            hideFragment();
        } else if (showingDocs || showingSettings) {
            showingDocs = false;
            showingSettings = false;
            buildScreen();
            return;
        } else {
            super.onBackPressed();
        }
    }

    private void requestPermissionsAndStart() {
        List<String> required = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) required.add(Manifest.permission.BLUETOOTH_SCAN);
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) required.add(Manifest.permission.BLUETOOTH_CONNECT);
        } else if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            required.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            required.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (required.isEmpty()) startConnectionService();
        else requestPermissions(required.toArray(new String[0]), REQUEST_PERMISSIONS);
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQUEST_PERMISSIONS) {
            if (hasPermissions()) startConnectionService();
            else showToast("Nearby devices permission is needed to connect to the bike.");
        }
    }

    private boolean hasPermissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            return checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
                    && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
        }
        return Build.VERSION.SDK_INT < 23 || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void startConnectionService() {
        if (!hasPermissions()) return;
        Intent intent = new Intent(this, BikeBleService.class);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent); else startService(intent);
        if (!bound && !binding) {
            binding = true;
            bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE);
        }
    }

    private void buildScreen() {
        metricValues.clear();
        rawDataValues.clear();
        musicActionDrafts.clear();
        docsMessage = null;
        settingsDevices = null;
        transferProgress = null;
        documentsContainer = null;
        slotSpinner = null;
        docsCount = null;

        // Root layout with fragment container
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);

        // Fragment container (hidden by default)
        fragmentContainer = new android.widget.FrameLayout(this);
        fragmentContainer.setId(android.view.View.generateViewId());
        fragmentContainer.setVisibility(View.GONE);
        android.widget.LinearLayout.LayoutParams fcParams = new android.widget.LinearLayout.LayoutParams(-1, -1);
        root.addView(fragmentContainer, fcParams);

        // Main content scroll view
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Color.BLACK);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(12), dp(16), dp(28));
        scroll.addView(content);
        android.widget.LinearLayout.LayoutParams scrollParams = new android.widget.LinearLayout.LayoutParams(-1, -1);
        root.addView(scroll, scrollParams);

        setContentView(root);

        if (showingDocs) buildDocsPage();
        else if (showingSettings) buildSettingsPage();
        else buildHomePage();
        refreshAll();
    }

    // Fragment navigation
    private void showFragment(Fragment fragment) {
        if (fragmentContainer == null) return;
        currentFragment = fragment;
        FragmentTransaction ft = getSupportFragmentManager().beginTransaction();
        ft.replace(fragmentContainer.getId(), fragment);
        ft.commit();
        fragmentContainer.setVisibility(View.VISIBLE);
        content.setVisibility(View.GONE);
    }

    private void hideFragment() {
        if (fragmentContainer == null) return;
        FragmentTransaction ft = getSupportFragmentManager().beginTransaction();
        if (currentFragment != null) {
            ft.remove(currentFragment);
            currentFragment = null;
        }
        ft.commit();
        fragmentContainer.setVisibility(View.GONE);
        content.setVisibility(View.VISIBLE);
    }

    // Fragment navigation helpers
    private void openOtaUpdateFragment() {
        showFragment(new OtaUpdateFragment());
    }

    private void openCrashAlertConfigFragment() {
        showFragment(new CrashAlertConfigFragment());
    }

    private void openVehicleInfoFragment() {
        showFragment(new VehicleInfoFragment());
    }

    private void openServiceReminderFragment() {
        showFragment(new ServiceReminderFragment());
    }

    private void openTripSummaryFragment() {
        showFragment(new TripSummaryFragment());
    }

    private void openHelmetControlFragment() {
        showFragment(new HelmetControlFragment());
    }

    private void openNavigationTbtFragment() {
        showFragment(new NavigationTbtFragment());
    }

    private void openRideModeSelectorFragment() {
        showFragment(new RideModeSelectorFragment());
    }

    private void buildHomePage() {
        LinearLayout top = row();
        TextView settings = text("⚙  Settings", 14, ORANGE, true);
        settings.setGravity(Gravity.CENTER_VERTICAL);
        settings.setOnClickListener(v -> openSettings());
        top.addView(settings, new LinearLayout.LayoutParams(-2, dp(44)));
        content.addView(top);
        addBrandCard();
        addConnectionCard();
        addTelemetryGrid();

        addTpmsPanel();
        addPerformancePanel();
        addVoiceAssistPanel();
        addCrashAlertPanel();
        addOtaPanel();
        addRideModePanel();
        addVehicleInfoPanel();
        addServiceReminderPanel();
        addTripSummaryPanel();
        addHelmetPanel();
        addAdditionalTelemetry();
          addNavigationPanel();
        addDigiDocsLink();
  }

    private void buildDocsPage() {
        LinearLayout top = row();
        Button back = button("‹  Home");
        back.setOnClickListener(v -> { showingDocs = false; buildScreen(); });
        top.addView(back);
        TextView title = text("Digi Docs", 18, Color.WHITE, true);
        title.setGravity(Gravity.CENTER);
        top.addView(title, new LinearLayout.LayoutParams(0, dp(48), 1));
        View spacer = new View(this);
        top.addView(spacer, new LinearLayout.LayoutParams(dp(80), 1));
        content.addView(top);
        buildDocumentsSection();
    }

    private void buildSettingsPage() {
        LinearLayout top = row();
        TextView back = text("‹  Back", 14, ORANGE, true);
        back.setGravity(Gravity.CENTER_VERTICAL);
        back.setOnClickListener(v -> { showingSettings = false; buildScreen(); });
        top.addView(back, new LinearLayout.LayoutParams(dp(80), dp(48)));
        TextView title = text("Settings", 18, Color.WHITE, true);
        title.setGravity(Gravity.CENTER);
        top.addView(title, new LinearLayout.LayoutParams(0, dp(48), 1));
        TextView save = text("Save", 14, ORANGE, true);
        save.setGravity(Gravity.CENTER | Gravity.RIGHT);
        save.setOnClickListener(v -> {
            if (bike != null) {
                if (riderNameInput != null) bike.setRiderName(riderNameInput.getText().toString());
                for (Map.Entry<Integer, String> entry : musicActionDrafts.entrySet()) {
                    bike.setMusicAction(entry.getKey(), entry.getValue());
                }
            }
            showingSettings = false;
            buildScreen();
        });
        top.addView(save, new LinearLayout.LayoutParams(dp(60), dp(48)));
        content.addView(top);

        addSectionLabel("BIKE");
        LinearLayout bikeCard = card();
        bikeCard.addView(text(bike == null || bike.getPreferredName().isEmpty() ? "No bike selected" : bike.getPreferredName(), 15, Color.WHITE, true));
        bikeCard.addView(text(bike == null ? "The app will connect to a TVS bike it discovers." : bike.getConnectionMessage(), 12, Color.LTGRAY, false));
        Button scan = button("Scan for bikes");
        scan.setOnClickListener(v -> {
            if (bike != null) bike.scanNow();
            else requestPermissionsAndStart();
        });
        bikeCard.addView(scan);
        settingsDevices = new LinearLayout(this);
        settingsDevices.setOrientation(LinearLayout.VERTICAL);
        bikeCard.addView(settingsDevices);
        if (bike != null && !bike.getPreferredAddress().isEmpty()) {
            TextView forget = text("Forget configured bike", 13, ORANGE, true);
            forget.setPadding(0, dp(10), 0, dp(4));
            forget.setOnClickListener(v -> {
                bike.forgetPreferredBike();
                buildScreen();
            });
            bikeCard.addView(forget);
        }
        content.addView(bikeCard);

        addSectionLabel("RIDER");
        LinearLayout riderCard = card();
        riderNameInput = new EditText(this);
        riderNameInput.setSingleLine(true);
        riderNameInput.setHint("Rider name");
        riderNameInput.setHintTextColor(Color.GRAY);
        riderNameInput.setTextColor(Color.WHITE);
        riderNameInput.setText(bike == null ? "" : bike.getRiderName());
        riderNameInput.setTextSize(15);
        styleInput(riderNameInput);
        riderCard.addView(riderNameInput, new LinearLayout.LayoutParams(-1, dp(50)));
        riderCard.addView(text("Used for the bike’s rider-name frame and welcome message. The bike name updates at the next connection. Display text supports up to 15 characters.", 12, Color.LTGRAY, false));
        content.addView(riderCard);

        addSectionLabel("D-PAD + VOLUME MAPPING");
        LinearLayout musicCard = card();
        musicCard.addView(text("Tap a detected switch to choose its double-press phone action.", 13, Color.LTGRAY, false));
        LinearLayout dpad = new LinearLayout(this);
        dpad.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams dpadParams = new LinearLayout.LayoutParams(-1, -2);
        dpadParams.topMargin = dp(12);
        dpadParams.bottomMargin = dp(12);
        musicCard.addView(dpad, dpadParams);
        addDpadRow(dpad, emptyDpadCell(), unavailableDpadTile("↑"), emptyDpadCell());
        addDpadRow(dpad, musicActionTile(4, "BACK", "↶", "previous"), emptyDpadCell(), musicActionTile(3, "ENT", "ENT", "next"));
        addDpadRow(dpad, emptyDpadCell(), musicActionTile(2, "DOWN", "↓", "pause"), emptyDpadCell());
        TextView musicNote = text("Only Enter, Back, and Down events are mapped from current captures. Android can change media volume; iOS does not allow apps to change system volume programmatically. Duplicate BLE notifications are combined.", 12, Color.LTGRAY, false);
        LinearLayout.LayoutParams musicNoteParams = new LinearLayout.LayoutParams(-1, -2);
        musicCard.addView(musicNote, musicNoteParams);
        content.addView(musicCard);

        addSectionLabel("TURN-BY-TURN NAVIGATION");
        LinearLayout navCard = card();
        TextView navDesc = text("Read Google Maps navigation notifications and send turn instructions to the bike display via BLE. Requires \"Notification access\" permission.", 13, Color.LTGRAY, false);
        navCard.addView(navDesc);

        // Notification access status
        navStatusText = text("Checking notification access...", 13, ORANGE, false);
        navCard.addView(navStatusText);
        updateNavPermissionStatus();

        // Toggle switch
        android.widget.Switch navSwitch = new android.widget.Switch(this);
        navSwitch.setText("Enable navigation to bike");
        navSwitch.setTextColor(Color.WHITE);
        navSwitch.setTextSize(15);
        SharedPreferences prefs = getSharedPreferences("rtr_link_settings", MODE_PRIVATE);
        boolean navEnabled = prefs.getBoolean("pref_nav_enabled", false);
        navSwitch.setChecked(navEnabled);
        navSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.edit().putBoolean("pref_nav_enabled", isChecked).apply();
            if (isChecked) openNotificationAccessSettings();
            else Toast.makeText(this, "Navigation disabled", Toast.LENGTH_SHORT).show();
            updateNavPermissionStatus();
        });
        LinearLayout.LayoutParams switchParams = new LinearLayout.LayoutParams(-1, -2);
        switchParams.topMargin = dp(12);
        switchParams.bottomMargin = dp(8);
        navCard.addView(navSwitch, switchParams);

        Button checkPerm = button("Open Notification Access Settings");
        checkPerm.setOnClickListener(v -> openNotificationAccessSettings());
        navCard.addView(checkPerm);

        // Debug: Force check listener status
        Button debugListenerBtn = button("Debug: Check Listener Status");
        debugListenerBtn.setOnClickListener(v -> debugNavListener());
        navCard.addView(debugListenerBtn);

        TextView navNote = text("When enabled, start navigation in Google Maps. Turn instructions (distance, direction) will appear on the bike cluster. The bike must be connected via BLE.", 12, Color.LTGRAY, false);
        navCard.addView(navNote);

        // ========== PICTOGRAM MAPPING TEST PANEL (Frame 0x4E) ==========
        // Core Frame 0x4E navigation codes from TVS Connect APK (getPictogramForU725)
        // 0=OFF, 1=STRAIGHT, 2=SLIGHT_RIGHT, 3=TURN_RIGHT, 4=SHARP_RIGHT,
        // 5=SLIGHT_LEFT, 6=TURN_LEFT, 7=SHARP_LEFT, 8=U_TURN, 9=U_TURN_LEFT,
        // 10=ROUNDABOUT, 11=ROUNDABOUT_LEFT, 12=KEEP_RIGHT, 13=KEEP_LEFT, 14=ARRIVED

        addSectionLabel("TEST: PICTOGRAM CODES (Frame 0x4E) — Core Navigation");

        // Distance inputs row (shared for all test buttons)
        LinearLayout distRow = row();
        distRow.setPadding(dp(8), dp(4), dp(8), dp(4));
        final EditText distManeuverInput = new EditText(this);
        distManeuverInput.setHint("Dist to Turn (m)");
        distManeuverInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        distManeuverInput.setText("150");
        styleInput(distManeuverInput);
        distRow.addView(distManeuverInput, new LinearLayout.LayoutParams(0, dp(48), 1));

        final EditText remDistInput = new EditText(this);
        remDistInput.setHint("Rem Distance (m)");
        remDistInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        remDistInput.setText("5000");
        styleInput(remDistInput);
        distRow.addView(remDistInput, new LinearLayout.LayoutParams(0, dp(48), 1));

        final EditText remTimeInput = new EditText(this);
        remTimeInput.setHint("Rem Time (min)");
        remTimeInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        remTimeInput.setText("30");
        styleInput(remTimeInput);
        distRow.addView(remTimeInput, new LinearLayout.LayoutParams(0, dp(48), 1));
        navCard.addView(distRow);

        // Button row: SEND DEST, CLEAR, SHOW SAVED
        LinearLayout btnRow = row();
        btnRow.setPadding(dp(8), dp(4), dp(8), dp(4));

        Button destBtn = button("Send Destination (0x5C)");
        destBtn.setOnClickListener(v -> {
            if (bike == null || !bike.isConnected()) { showToast("Bike not connected"); return; }
            byte[] frame = BikeProtocol.navigationDestinationFrame("Test Dest");
            bike.sendFrameDirect(frame, "test_dest_0x5C");
            showToast("Sent destination frame (0x5C)");
        });
        btnRow.addView(destBtn, new LinearLayout.LayoutParams(0, dp(44), 1));

        Button clearBtn = button("Send Clear (OFF)");
        clearBtn.setOnClickListener(v -> {
            if (bike == null || !bike.isConnected()) { showToast("Bike not connected"); return; }
            byte[] frame = BikeProtocol.buildNavigationFrame(false, 0, 0, 0, 0);
            bike.sendFrameDirect(frame, "test_clear_OFF");
            showToast("Sent CLEAR frame (pictogram=0)");
        });
        btnRow.addView(clearBtn, new LinearLayout.LayoutParams(0, dp(44), 1));

        Button showBtn = button("SHOW SAVED");
        showBtn.setOnClickListener(v -> showSavedMappings());
        btnRow.addView(showBtn, new LinearLayout.LayoutParams(0, dp(44), 1));
        navCard.addView(btnRow);

        // Note about known cluster behavior
        TextView noteText = text("* Cluster quirks: Code 7→STRAIGHT, Codes 2↔5 swapped (2=LEFT, 5=RIGHT), Code 1=hook↙, Code 4=hook↘", 10, LIME, false);
        noteText.setPadding(dp(8), 0, dp(8), dp(8));
        navCard.addView(noteText);

        // ========== CORE PICTOGRAM CODES (0-14) AS VERTICAL BUTTONS ==========
        // Frame 0x4E standard navigation pictogram codes from APK
        final int[] corePictogramCodes = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14};

        final String[] coreCodeDescriptions = {
            "0   — OFF / Clear Navigation",
            "1   — STRAIGHT (hook ↙ sharp left) *",
            "2   — SLIGHT_RIGHT (spec) → shows LEFT on cluster *",
            "3   — TURN_RIGHT (↘)",
            "4   — SHARP_RIGHT (hook ↘)",
            "5   — SLIGHT_LEFT (spec) → shows RIGHT on cluster *",
            "6   — TURN_LEFT (↙)",
            "7   — SHARP_LEFT → displays as STRAIGHT *",
            "8   — U_TURN",
            "9   — U_TURN_LEFT",
            "10  — ROUNDABOUT",
            "11  — ROUNDABOUT_LEFT",
            "12  — KEEP_RIGHT",
            "13  — KEEP_LEFT",
            "14  — ARRIVED / Destination"
        };

        addSectionLabel("CORE PICTOGRAM CODES (0–14) — Tap to test on cluster");
        ScrollView pictoScroll = new ScrollView(this);
        pictoScroll.setFillViewport(true);
        LinearLayout pictoContainer = new LinearLayout(this);
        pictoContainer.setOrientation(LinearLayout.VERTICAL);
        pictoContainer.setPadding(dp(8), dp(8), dp(8), dp(8));
        pictoScroll.addView(pictoContainer);

        for (int i = 0; i < corePictogramCodes.length; i++) {
            final int code = corePictogramCodes[i];
            final String desc = coreCodeDescriptions[i];
            Button b = button("Code " + code + "  —  " + desc);
            b.setTextSize(11);
            b.setMinHeight(dp(36));
            b.setMinimumHeight(dp(36));
            b.setPadding(dp(8), dp(4), dp(8), dp(4));
            b.setOnClickListener(v -> {
                if (bike == null || !bike.isConnected()) {
                    showToast("Bike not connected");
                    return;
                }
                try {
                    int distManeuver = Integer.parseInt(distManeuverInput.getText().toString().trim());
                    int remainingDist = Integer.parseInt(remDistInput.getText().toString().trim());
                    int remainingTimeMin = Integer.parseInt(remTimeInput.getText().toString().trim());
                    int remainingTimeSec = remainingTimeMin * 60;

                    // Send Frame 0x4E with this pictogram code
                    byte[] frame = BikeProtocol.buildNavigationFrame(true, code, distManeuver, remainingDist, remainingTimeSec / 60);
                    bike.sendFrameDirect(frame, "test_0x4E_code" + code);

                    // Also send destination frame
                    byte[] destFrame = BikeProtocol.navigationDestinationFrame("Test " + code);
                    bike.sendFrameDirect(destFrame, "test_dest_0x5C");

                    showToast("Sent 0x4E code=" + code + " (" + desc.split("—")[1].trim() + ")");
                    Log.i("RTR Link Test", "TEST_PICTOGRAM: code=" + code + " desc=" + desc);
                } catch (NumberFormatException e) {
                    showToast("Invalid number input");
                }
            });
            pictoContainer.addView(b);
        }

        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(-1, dp(400));
        scrollParams.bottomMargin = dp(12);
        navCard.addView(pictoScroll, scrollParams);

        // Destination frame button
        LinearLayout destRow = row();
        Button quickDest = button("Send Destination Frame (0x5C)");
        quickDest.setOnClickListener(v -> {
            if (bike != null && bike.isConnected()) {
                byte[] frame = BikeProtocol.navigationDestinationFrame("Test Dest");
                bike.sendFrameDirect(frame, "test_dest_0x5C");
                showToast("Sent destination frame (0x5C)");
            } else { showToast("Bike not connected"); }
        });
        destRow.addView(quickDest, new LinearLayout.LayoutParams(0, dp(44), 1));
        navCard.addView(destRow);

        content.addView(navCard);

        if (bike != null) {
            addSectionLabel("SESSION LOG");
            LinearLayout logCard = card();
            logCard.addView(text(bike.getSessionLogPath(), 11, Color.LTGRAY, false));
            content.addView(logCard);
        }
        renderSettingsDevices();
    }

    private View emptyDpadCell() {
        View spacer = new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(0, dp(78), 1));
        return spacer;
    }

    private View unavailableDpadTile(String icon) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER);
        tile.setPadding(dp(4), dp(4), dp(4), dp(4));
        tile.setBackground(roundDrawable(Color.rgb(8, 9, 10), 20));
        tile.setAlpha(0.65f);
        TextView symbol = text(icon, 20, Color.GRAY, true);
        TextView hint = text("Not mapped", 9, Color.GRAY, false);
        symbol.setGravity(Gravity.CENTER);
        hint.setGravity(Gravity.CENTER);
        tile.addView(symbol);
        tile.addView(hint);
        return tile;
    }

    private View musicActionTile(int command, String title, String icon, String defaultAction) {
        String action = bike == null ? defaultAction : bike.getMusicAction(command);
        musicActionDrafts.put(command, action);
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER);
        tile.setPadding(dp(4), dp(4), dp(4), dp(4));
        GradientDrawable background = new GradientDrawable();
        background.setColor(PANEL);
        background.setCornerRadius(dp(20));
        background.setStroke(dp(2), ORANGE);
        tile.setBackground(background);
        TextView keyLabel = text(icon, icon.equals("ENT") ? 16 : 20, Color.WHITE, true);
        TextView actionLabel = text(musicActionLabel(action), 9, Color.LTGRAY, false);
        keyLabel.setGravity(Gravity.CENTER);
        actionLabel.setGravity(Gravity.CENTER);
        actionLabel.setSingleLine(true);
        tile.addView(keyLabel);
        tile.addView(actionLabel);
        tile.setOnClickListener(v -> {
            String[] labels = {"No action", "Next track", "Previous track", "Play", "Pause", "Play / pause", "Volume up", "Volume down"};
            String[] values = {"none", "next", "previous", "play", "pause", "toggle", "volumeUp", "volumeDown"};
            new AlertDialog.Builder(this)
                    .setTitle(title + " action")
                    .setItems(labels, (dialog, which) -> {
                        String selected = values[which];
                        musicActionDrafts.put(command, selected);
                        if (bike != null) bike.setMusicAction(command, selected);
                        actionLabel.setText(musicActionLabel(selected));
                    })
                    .show();
        });
        return tile;
    }

    private void addDpadRow(LinearLayout parent, View first, View second, View third) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        View[] cells = {first, second, third};
        for (int i = 0; i < cells.length; i++) {
            View cell = cells[i];
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(78), 1);
            if (i > 0) params.leftMargin = dp(6);
            row.addView(cell, params);
        }
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
        if (parent.getChildCount() > 0) rowParams.topMargin = dp(8);
        parent.addView(row, rowParams);
    }

    private String musicActionLabel(String value) {
        switch (value) {
            case "next": return "Next track";
            case "previous": return "Previous track";
            case "play": return "Play";
            case "pause": return "Pause";
            case "toggle": return "Play / pause";
            case "volumeUp": return "Volume up";
            case "volumeDown": return "Volume down";
            default: return "No action";
        }
    }

    private void renderSettingsDevices() {
        if (settingsDevices == null || bike == null) return;
        settingsDevices.removeAllViews();
        List<BikeBleService.DeviceInfo> nearby = bike.getDevices();
        if (nearby.isEmpty()) {
            settingsDevices.addView(text("Keep the bike nearby with ignition on while scanning.", 11, Color.GRAY, false));
            return;
        }
        for (BikeBleService.DeviceInfo device : nearby) {
            TextView entry = text(device.name + "\n" + device.rssi + " dBm", 13, Color.WHITE, false);
            entry.setPadding(dp(8), dp(10), dp(8), dp(10));
            entry.setOnClickListener(v -> bike.selectBike(device));
            settingsDevices.addView(entry);
        }
    }

    private void addBrandCard() {
        LinearLayout brand = row();
        brand.setPadding(dp(14), dp(16), dp(14), dp(16));
        ImageView bikeImage = new ImageView(this);
        bikeImage.setImageResource(R.drawable.apache_rtr_310);
        bikeImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        brand.addView(bikeImage, new LinearLayout.LayoutParams(dp(132), dp(90)));
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        TextView name = text("RTR Link", 17, Color.WHITE, true);
        TextView description = text("Independent Bluetooth companion", 12, Color.LTGRAY, false);
        TextView fan = text("Fan-made · Open source", 11, LIME, true);
        TextView disclaimer = text("Does not replace TVS app · Use at your own risk", 11, Color.GRAY, false);
        disclaimer.setLineSpacing(dp(2), 1.0f);
        labels.addView(name); addGap(labels, 6); labels.addView(description); addGap(labels, 6); labels.addView(fan); addGap(labels, 6); labels.addView(disclaimer);
        brand.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        styleCard(brand, 22);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(160));
        params.bottomMargin = dp(18);
        content.addView(brand, params);
    }

    private void addConnectionCard() {
        LinearLayout statusCard = card();
        LinearLayout titleRow = row();
        TextView icon = text("◉", 18, LIME, true);
        titleRow.addView(icon);
        connectionTitle = text("Not connected", 16, Color.WHITE, true);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, dp(32), 1);
        titleParams.leftMargin = dp(8);
        titleRow.addView(connectionTitle, titleParams);
        connectionAction = button("Disconnect");
        connectionAction.setVisibility(View.GONE);
        connectionAction.setOnClickListener(v -> { if (bike != null) bike.disconnect(); });
        titleRow.addView(connectionAction);
        statusCard.addView(titleRow);
        connectionText = text("Keep the bike nearby with ignition on.", 13, Color.LTGRAY, false);
        addGap(statusCard, 4);
        statusCard.addView(connectionText);
        notificationText = text("No telemetry yet", 11, Color.GRAY, false);
        LinearLayout.LayoutParams noteParams = new LinearLayout.LayoutParams(-1, -2);
        noteParams.topMargin = dp(6);
        statusCard.addView(notificationText, noteParams);
        content.addView(statusCard);
    }

    private void addTelemetryGrid() {
        addSectionLabel("RIDE OVERVIEW");
        String[][] tiles = {
                {"speedKph", "Speed", "km/h", "speedometer"}, {"engineRPM", "Engine", "rpm", "engine"},
                {"odometerKm", "Odometer", "km", "road"}, {"fuelPercent", "Fuel", "%", "fuel"},
                {"gear", "Gear", "", "gear"}, {"rideModeCode", "Riding mode", "", "mode"},
                {"turnSignalCode", "Indicators", "", "signal"}, {"throttlePercent", "Throttle", "%", "bolt"},
                {"averageSpeedKph", "Average speed", "km/h", "chart"}, {"zeroTo60Seconds", "0–60", "s", "timer"},
                {"topSpeedKph", "Top speed", "km/h", "gauge"}, {"sideStandStatus", "Side stand", "", "stand"}
        };
        for (int i = 0; i < tiles.length; i += 2) {
            LinearLayout tileRow = row();
            addTelemetryTile(tileRow, tiles[i]);
            if (i + 1 < tiles.length) addTelemetryTile(tileRow, tiles[i + 1]);
            else tileRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.bottomMargin = dp(12);
            content.addView(tileRow, params);
        }
    }

    private void addTelemetryTile(LinearLayout parent, String[] spec) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setPadding(dp(14), dp(12), dp(14), dp(12));
        TextView label = text(telemetrySymbol(spec[3]) + "  " + spec[1], 12, Color.LTGRAY, false);
        TextView value = text("—", 22, Color.WHITE, true);
        value.setSingleLine(true);
        value.setGravity(Gravity.CENTER_VERTICAL);
        value.setTag("");
        metricValues.put(spec[0], value);
        tile.addView(label);
        LinearLayout valueLine = row();
        valueLine.addView(value, new LinearLayout.LayoutParams(0, dp(36), 1));
        TextView unit = text(spec[2].isEmpty() ? "" : spec[2], 11, Color.GRAY, false);
        valueLine.addView(unit);
        tile.addView(valueLine);
        styleCard(tile, 14);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(92), 1);
        if (parent.getChildCount() > 0) params.leftMargin = dp(10);
        parent.addView(tile, params);
    }

    private void addActionMarkerCard(LinearLayout parent) {
        TextView heading = text("MARK AN ACTION", 14, Color.WHITE, true);
        LinearLayout.LayoutParams headingParams = new LinearLayout.LayoutParams(-1, -2);
        headingParams.topMargin = dp(16);
        headingParams.bottomMargin = dp(6);
        parent.addView(heading, headingParams);
        LinearLayout markerCard = card();
        markerCard.addView(text("Add a timestamped note to the BLE log just before or after you act on the bike.", 12, Color.LTGRAY, false));
        LinearLayout inputRow = row();
        markerInput = new EditText(this);
        markerInput.setSingleLine(true);
        markerInput.setHint("e.g. Pressed D-pad right");
        markerInput.setHintTextColor(Color.GRAY);
        markerInput.setTextColor(Color.WHITE);
        styleInput(markerInput);
        inputRow.addView(markerInput, new LinearLayout.LayoutParams(0, dp(48), 1));
        Button mark = button("Log");
        mark.setOnClickListener(v -> {
            String action = markerInput.getText().toString().trim();
            if (action.isEmpty()) return;
            if (bike != null) bike.markAction(action);
            markerInput.setText("");
            showToast("Action saved to BLE session log");
        });
        inputRow.addView(mark);
        markerCard.addView(inputRow);
        parent.addView(markerCard);
    }

    private void addAdditionalTelemetry() {
        // Combined additional bike data tiles from frames 0x10/0x11/0x12
        // (only unique fields not in RIDE OVERVIEW to avoid duplicates)
        // Fields: batteryVoltage, vehicleDirection, leanAngle, cruisingRange, tripMeter, acceleration,
        //         engineTemperature, mileage, torque, serviceReminder, intakeAirTemp, wheelAngleOffset,
        //         plus all remaining protocol fields from 0x10/0x11/0x12/0x16/0x18/0x5F
        String[][] additionalTelemetry = {
                {"batteryVoltage", "Battery voltage", "V", "battery"}, {"vehicleDirection", "Vehicle dir", "", "navigation"},
                {"leanAngle", "Lean angle", "\u00b0", "lean"}, {"cruisingRange", "Range", "km", "route"},
                {"tripMeter", "Trip meter", "km", "road"}, {"acceleration", "Acceleration", "m/s\u00b2", "bolt"},
                {"engineTemperature", "Engine temp", "\u00b0C", "engine"}, {"mileage", "Mileage", "km/l", "fuel"},
                {"torque", "Torque", "Nm", "bolt"}, {"serviceReminder", "Service reminder", "", "service"},
                {"intakeAirTemp", "Intake air temp", "\u00b0C", "engine"}, {"wheelAngleOffset", "Wheel angle", "\u00b0", "lean"},
                // Additional from 0x10 primary telemetry (not in Ride Overview)
                {"highBeam", "High beam", "", "light"}, {"lowBeam", "Low beam", "", "light"},
                // Additional from 0x11 vehicle state
                {"engineTemperatureC", "Engine temp (raw)", "\u00b0C", "engine"}, {"intakeAirTemperature", "Intake air", "\u00b0C", "engine"},
                {"ignitionOn", "Ignition on", "", "status"}, {"fuelPumpActive", "Fuel pump", "", "engine"}, {"fanRunning", "Fan running", "", "engine"},
                {"absActive", "ABS active", "", "safety"},
                // Additional from 0x12 lean/range/trip
                {"tripFMeterKm", "Trip f. meter", "km", "road"}, {"cruisingRangeRaw", "Range raw", "km", "route"},
                {"wheelAngleOffsetRaw", "Wheel offset", "\u00b0", "lean"}, {"accelerationRaw", "Accel raw", "m/s\u00b2", "bolt"},
                {"torqueRaw", "Torque raw", "Nm", "bolt"}, {"rideDistanceRaw", "Ride dist", "km", "odometer"},
                {"rideTimeHoursRaw", "Ride hrs", "hrs", "time"}, {"rideTimeMinutesRaw", "Ride min", "min", "time"},
                // Additional from 0x16 lap timer
                {"lapTime", "Lap time", "mm:ss", "lap"}, {"lapNumber", "Lap number", "", "lap"},
                {"bestLapTime", "Best lap", "mm:ss", "lap"}, {"bestLapNumber", "Best lap #", "", "lap"},
                {"lapTrigger", "Lap trigger", "", "lap"},
                // Additional from 0x18 extended engine telemetry
                {"engineLoad", "Engine load", "%", "engine"}, {"barometricPressure", "Barom pressure", "kPa", "engine"},
                {"manifoldAirPressure", "MAP", "kPa", "engine"}, {"fuelInjectionTime", "Fuel inj", "ms", "engine"},
                // TPMS from 0x5F (key tyre pressure/temperature fields)
                {"tpFrontPressure", "Front tyre", "psi", "tpmm"}, {"tpRearPressure", "Rear tyre", "psi", "tpmm"},
                {"tpFrontTemp", "Front temp", "\u00b0C", "tpmm"}, {"tpRearTemp", "Rear temp", "\u00b0C", "tpmm"},
                // Switch/status from 0x11
                {"clutchSwitchStatus", "Clutch switch", "", "status"}, {"breakSwitchStatus", "Brake switch", "", "status"},
                {"electricStartSwitchStatus", "Start switch", "", "status"}, {"killSwitchStatus", "Kill switch", "", "status"},
                {"sideStandSensorStatus", "Side stand sensor", "", "status"},
                // MIL/telltales
                {"telltaleMIL", "MIL", "", "diagnostics"}, {"telltaleABS", "ABS telltale", "", "diagnostics"},
                {"telltaleTC", "TC telltale", "", "diagnostics"}, {"telltaleLowFuel", "Low fuel telltale", "", "fuel"},
                {"telltaleHighBeam", "High beam telltale", "", "light"}, {"telltaleTurnSignal", "Turn signal telltale", "", "indicators"},
                {"telltaleNeutral", "Neutral telltale", "", "status"}
        };
        for (int i = 0; i < additionalTelemetry.length; i += 2) {
            LinearLayout tileRow = row();
            addTelemetryTile(tileRow, additionalTelemetry[i]);
            if (i + 1 < additionalTelemetry.length) addTelemetryTile(tileRow, additionalTelemetry[i + 1]);
            else tileRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.bottomMargin = dp(12);
            content.addView(tileRow, params);
        }
    }

    private void addNavigationPanel() {
        if (bike == null) return;

        // Get navigation data from BikeBleService (which gets it from NavNotificationListener)
        Map<String, String> navData = bike.getNavigationData();
        if (navData == null || navData.isEmpty()) return;

        LinearLayout navCard = card();
        navCard.setPadding(dp(16), dp(16), dp(16), dp(16));

        // Title row with status indicator
        LinearLayout titleRow = row();
        TextView navIcon = text("🧭", 20, ORANGE, true);
        titleRow.addView(navIcon, new LinearLayout.LayoutParams(dp(36), -2));
        TextView navTitle = text("NAVIGATION DATA (Google Maps → Bike)", 14, Color.WHITE, true);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, -2, 1);
        titleParams.leftMargin = dp(10);
        titleRow.addView(navTitle, titleParams);
        navCard.addView(titleRow);
        addGap(navCard, 8);

        // Raw notification text
        String rawText = navData.get("rawNotificationText");
        if (rawText != null && !rawText.isEmpty()) {
            TextView rawLabel = text("Raw Notification:", 11, LIME, true);
            navCard.addView(rawLabel);
            TextView rawValue = text(rawText, 11, Color.LTGRAY, false);
            rawValue.setMaxLines(2);
            rawValue.setEllipsize(android.text.TextUtils.TruncateAt.END);
            navCard.addView(rawValue);
            addGap(navCard, 6);
        }

        // Parsed data grid - 2 columns
        LinearLayout gridRow1 = row();
        LinearLayout gridRow2 = row();
        LinearLayout gridRow3 = row();

        // Row 1: Maneuver Type, Pictogram Code
        addNavDataItem(gridRow1, "Maneuver", navData.get("maneuverType"), LIME);
        addNavDataItem(gridRow1, "Pictogram", navData.get("pictogramCode"), ORANGE);

        // Row 2: Distance to Maneuver, Remaining Distance
        addNavDataItem(gridRow2, "Dist to Turn", navData.get("distanceToManeuver"), Color.WHITE);
        addNavDataItem(gridRow2, "Remaining Dist", navData.get("remainingDistance"), Color.WHITE);

        // Row 3: Remaining Time, Destination
        addNavDataItem(gridRow3, "Remaining Time", navData.get("remainingTime"), Color.WHITE);
        addNavDataItem(gridRow3, "Destination", navData.get("destination"), Color.CYAN);

        navCard.addView(gridRow1);
        navCard.addView(gridRow2);
        navCard.addView(gridRow3);
        addGap(navCard, 8);

        // Frame preview
        String frameHex = navData.get("lastFrameHex");
        if (frameHex != null && !frameHex.isEmpty()) {
            TextView frameLabel = text("Frame 0x4E (XOR 0xEA) to be sent:", 11, LIME, true);
            navCard.addView(frameLabel);
            TextView frameValue = text(frameHex, 10, Color.GRAY, false);
            frameValue.setTypeface(android.graphics.Typeface.MONOSPACE);
            navCard.addView(frameValue);
            addGap(navCard, 6);
        }

        // Status
        String status = navData.get("navigationStatus");
        if (status != null) {
            TextView statusLabel = text("Status: " + status, 11, status.contains("Active") ? Color.GREEN : ORANGE, true);
            navCard.addView(statusLabel);
        }

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(12);
        content.addView(navCard, params);
        Button detailBtn = button("TBT Control");
        detailBtn.setOnClickListener(v -> openNavigationTbtFragment());
        content.addView(detailBtn);
        addGap(content, 12);
    }

    private void addNavDataItem(LinearLayout parent, String label, String value, int valueColor) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setPadding(dp(4), dp(2), dp(4), dp(2));
        TextView labelView = text(label, 10, Color.GRAY, true);
        TextView valueView = text(value != null && !value.isEmpty() ? value : "—", 13, valueColor, true);
        valueView.setGravity(Gravity.CENTER_HORIZONTAL);
        item.addView(labelView);
        item.addView(valueView);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        parent.addView(item, params);
    }

    // ========== TPMS PANEL (Frame 0x50-0x57) ==========
    private void addTpmsPanel() {
        if (bike == null) return;

        BikeProtocol.TPMSData front = bike.getFrontTPMS();
        BikeProtocol.TPMSData rear = bike.getRearTPMS();
        if (front == null && rear == null) return;

        addSectionLabel("TIRE PRESSURE (TPMS)");
        LinearLayout card = card();

        if (front != null) {
            LinearLayout frontCard = card();
            frontCard.addView(text("Front TPMS", 14, Color.WHITE, true));
            addGridRow(frontCard, new String[][]{
                {"Pressure", formatTpmsPressure(front) + " kPa", "WHITE"},
                {"Temperature", front.temperatureC + " °C", "LTGRAY"},
                {"Battery", front.batteryPercent + "%", "LTGRAY"},
                {"Status", tpmsStatusName(front.sensorStatus), "GRAY"},
            });
            card.addView(frontCard);
            addGap(card, 8);
        }
        if (rear != null) {
            LinearLayout rearCard = card();
            rearCard.addView(text("Rear TPMS", 14, Color.WHITE, true));
            addGridRow(rearCard, new String[][]{
                {"Pressure", formatTpmsPressure(rear) + " kPa", "WHITE"},
                {"Temperature", rear.temperatureC + " °C", "LTGRAY"},
                {"Battery", rear.batteryPercent + "%", "LTGRAY"},
                {"Status", tpmsStatusName(rear.sensorStatus), "GRAY"},
            });
            card.addView(rearCard);
        }

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(12);
        content.addView(card, params);
    }

    private String formatTpmsPressure(BikeProtocol.TPMSData tpms) {
        if (tpms.pressureKpa >= 0) return String.format(Locale.US, "%.1f", tpms.pressureKpa);
        return "—";
    }

    private String tpmsStatusName(int status) {
        switch (status) {
            case 0: return "Normal";
            case 1: return "Low Pressure";
            case 2: return "High Pressure";
            case 3: return "Sensor Fault";
            case 4: return "Init";
            default: return "Unknown";
        }
    }

    // ========== PERFORMANCE PANEL (Frame 0x5F) ==========
    private void addPerformancePanel() {
        if (bike == null) return;
        BikeProtocol.PerformanceMetrics pm = bike.getPerformanceMetrics();
        if (pm == null) return;

        addSectionLabel("PERFORMANCE METRICS");
        LinearLayout card = card();
        addGridRow(card, new String[][]{
            {"0–60 km/h", pm.zeroToSixtySeconds > 0 ? String.format(Locale.US, "%.1f s", pm.zeroToSixtySeconds) : "—", "WHITE"},
            {"0–100 km/h", pm.zeroToHundredSeconds > 0 ? String.format(Locale.US, "%.1f s", pm.zeroToHundredSeconds) : "—", "WHITE"},
            {"Max G Lateral", String.format(Locale.US, "%.2f G", pm.maxGForceLateral), "LTGRAY"},
            {"Max G Long.", String.format(Locale.US, "%.2f G", pm.maxGForceLongitudinal), "LTGRAY"},
            {"Max Lean", String.format(Locale.US, "%.1f°", pm.maxLeanAngle), "LTGRAY"},
            {"Max Wheelie", String.format(Locale.US, "%.1f°", pm.maxWheelieAngle), "LTGRAY"},
            {"Lap Count", String.valueOf(pm.lapCount), "CYAN"},
            {"Best Lap", pm.bestLapTimeMs > 0 ? String.format(Locale.US, "%.1f s", pm.bestLapTimeMs / 1000f) : "—", "CYAN"},
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(12);
        content.addView(card, params);
    }

    // ========== VOICE ASSIST PANEL (Frame 0x58) ==========
    private void addVoiceAssistPanel() {
        if (bike == null) return;
        BikeProtocol.VoiceAssistStatus vas = bike.getVoiceAssistStatus();
        if (vas == null) return;

        addSectionLabel("VOICE ASSIST");
        LinearLayout card = card();
        addGridRow(card, new String[][]{
            {"Active", vas.isActive ? "Yes" : "No", vas.isActive ? "GREEN" : "WHITE"},
            {"Listening", vas.isListening ? "Yes" : "No", vas.isListening ? "YELLOW" : "LTGRAY"},
            {"Wake Word", String.valueOf(vas.wakeWordDetected), "LTGRAY"},
            {"Command ID", String.valueOf(vas.commandId), "LTGRAY"},
            {"Confidence", String.format(Locale.US, "%.0f%%", vas.confidence * 100f), "CYAN"},
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(12);
        content.addView(card, params);
    }

    // ========== CRASH ALERT PANEL (Frame 0x59) ==========
    private void addCrashAlertPanel() {
        if (bike == null) return;
        BikeProtocol.CrashAlertData cad = bike.getCrashAlertData();
        if (cad == null) return;

        addSectionLabel("CRASH ALERT (Frame 0x59)");
        LinearLayout card = card();
        card.addView(text("Alert Type: " + crashTypeName(cad.alertType), 13, cad.alertType > 0 ? Color.RED : Color.WHITE, true));
        addGridRow(card, new String[][]{
            {"Severity", String.valueOf(cad.severity) + " / 5", cad.severity >= 4 ? "RED" : "LTGRAY"},
            {"G-force X", String.format(Locale.US, "%.1f G", cad.gForceX), "LTGRAY"},
            {"G-force Y", String.format(Locale.US, "%.1f G", cad.gForceY), "LTGRAY"},
            {"G-force Z", String.format(Locale.US, "%.1f G", cad.gForceZ), "LTGRAY"},
            {"Lean Angle", String.format(Locale.US, "%.1f°", cad.leanAngle), "LTGRAY"},
            {"Speed", String.format(Locale.US, "%.1f km/h", cad.speedKph), "WHITE"},
        });
        if (cad.timestamp > 0) {
            card.addView(text("Time: " + formatTimestamp(cad.timestamp), 11, Color.GRAY, false));
        }
        card.addView(text("SMS Sent: " + cad.smsSent + " · Call Initiated: " + cad.callInitiated, 11, Color.LTGRAY, false));
        Button ackBtn = button("Acknowledge Crash Alert");
        ackBtn.setOnClickListener(v -> {
            if (bike != null) {
                bike.acknowledgeCrashAlert(cad.alertType); // alertId = alertType
                showToast("Crash alert ACK sent");
            }
        });
        card.addView(ackBtn);
        Button configBtn = button("Configure Crash Alert");
        configBtn.setOnClickListener(v -> openCrashAlertConfigFragment());
        card.addView(configBtn);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(12);
        content.addView(card, params);
    }

    // ========== OTA UPDATE PANEL (Frame 0x46/0x47) ==========
    private void addOtaPanel() {
        if (bike == null) return;
        BikeProtocol.OtaUpdateInfo ota = bike.getOtaUpdateInfo();
        if (ota == null) return;

        addSectionLabel("OTA UPDATE (Frame 0x46/0x47)");
        LinearLayout card = card();

        String[] statusNames = {"Idle", "Checking", "Downloading", "Installing", "Complete", "Failed"};
        String status = ota.status < statusNames.length ? statusNames[ota.status] : "Unknown";
        int statusColor = Color.WHITE;
        if (ota.status == 3) statusColor = ORANGE;
        else if (ota.status == 4) statusColor = Color.GREEN;
        else if (ota.status == 5) statusColor = Color.RED;
        else if (ota.status == 2) statusColor = Color.CYAN;

        card.addView(text("Status: " + status, 13, statusColor, true));
        addGridRow(card, new String[][]{
            {"Progress", ota.progressPercent + "%", "CYAN"},
            {"Current Ver", ota.currentVersion != null ? ota.currentVersion : "—", "LTGRAY"},
            {"Target Ver", ota.targetVersion != null ? ota.targetVersion : "—", "LTGRAY"},
        });
        if (ota.fileSize > 0) {
            card.addView(text("File Size: " + formatBytes(ota.fileSize), 12, Color.LTGRAY, false));
        }
        if (ota.downloadedBytes > 0) {
            card.addView(text("Downloaded: " + formatBytes(ota.downloadedBytes), 12, Color.LTGRAY, false));
        }
        if (ota.releaseNotes != null && !ota.releaseNotes.isEmpty()) {
            card.addView(text("Notes: " + ota.releaseNotes, 11, Color.GRAY, false));
        }

        Button checkBtn = button("Check Update");
        checkBtn.setOnClickListener(v -> {
            if (bike != null) {
                bike.requestOtaCheck(0);
                showToast("Checking for updates...");
            }
        });
        card.addView(checkBtn);

        Button startBtn = button("Start Update");
        startBtn.setEnabled(ota.status == 1 && ota.targetVersion != null);
        startBtn.setOnClickListener(v -> {
            if (bike != null) {
                bike.otaControl(0, 0);
                showToast("Starting update...");
            }
        });
        card.addView(startBtn);

        Button detailBtn = button("Detail");
        detailBtn.setOnClickListener(v -> openOtaUpdateFragment());
        card.addView(detailBtn);

        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.bottomMargin = dp(12);
        content.addView(card, p);
    }

    private String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    // ========== RIDE MODE PANEL (Frame 0x41) ==========
    private void addRideModePanel() {
        if (bike == null) return;

        addSectionLabel("RIDE MODE (Frame 0x41)");
        LinearLayout card = card();

        // We can't easily get current ride mode from bike service without a getter
        // For now, show a selector button
        card.addView(text("Current mode shown in fragment", 12, Color.LTGRAY, false));
        addGap(card, 8);

        Button selectBtn = button("Select Ride Mode");
        selectBtn.setOnClickListener(v -> openRideModeSelectorFragment());
        card.addView(selectBtn);

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(12);
        content.addView(card, params);
    }

    private String crashTypeName(int type) {
        switch (type) {
            case 0: return "Normal";
            case 1: return "Fall Detected";
            case 2: return "Impact Detected";
            default: return "Unknown (" + type + ")";
        }
    }

    // ========== VEHICLE INFO PANEL (Frame 0x63) ==========
    private void addVehicleInfoPanel() {
        if (bike == null) return;
        BikeProtocol.VehicleInfo vi = bike.getVehicleInfo();
        if (vi == null) return;

        addSectionLabel("VEHICLE INFO (Frame 0x63)");
        LinearLayout card = card();
        addStaticRow(card, "VIN", vi.vin);
        addStaticRow(card, "Model", vi.modelName == null ? "—" : vi.modelName);
        addStaticRow(card, "Year", vi.year > 0 ? String.valueOf(vi.year) : "—");
        addStaticRow(card, "Firmware", vi.firmwareVersion == null ? "—" : vi.firmwareVersion);
        addStaticRow(card, "Engine Type", engineTypeName(vi.engineType));
        if (vi.displacementCc > 0) addStaticRow(card, "Displacement", vi.displacementCc + " cc");
        if (vi.maxPowerPs > 0) addStaticRow(card, "Max Power", vi.maxPowerPs + " PS");
        if (vi.maxTorqueNm > 0) addStaticRow(card, "Max Torque", vi.maxTorqueNm + " Nm");
        addStaticRow(card, "Variant", vi.variant == null ? "—" : vi.variant);
        addStaticRow(card, "Color", vi.color == null ? "—" : vi.color);

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(12);
        content.addView(card, params);
        Button detailBtn = button("Detail");
        detailBtn.setOnClickListener(v -> openVehicleInfoFragment());
        content.addView(detailBtn);
        addGap(content, 12);
    }

    private String engineTypeName(int type) {
        switch (type) {
            case 0: return "ICE";
            case 1: return "EV";
            case 2: return "Hybrid";
            default: return "Unknown";
        }
    }

    private void addStaticRow(LinearLayout parent, String label, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView left = text(label, 13, Color.LTGRAY, false);
        TextView right = text(value, 12, Color.WHITE, true);
        right.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        row.addView(left, new LinearLayout.LayoutParams(0, dp(34), 1));
        row.addView(right, new LinearLayout.LayoutParams(dp(220), dp(34)));
        parent.addView(row);
    }

    // ========== SERVICE REMINDER PANEL (Frame 0x60) ==========
    private void addServiceReminderPanel() {
        if (bike == null) return;
        BikeProtocol.ServiceReminder svc = bike.getServiceReminder();
        if (svc == null) return;

        addSectionLabel("SERVICE REMINDER (Frame 0x60)");
        LinearLayout card = card();
        card.addView(text("Type: " + serviceTypeName(svc.serviceType), 13, Color.WHITE, true));
        addGridRow(card, new String[][]{
            {"Due KM", svc.dueKm > 0 ? String.valueOf(svc.dueKm) + " km" : "—", "WHITE"},
            {"Due Days", svc.dueDays > 0 ? String.valueOf(svc.dueDays) + " days" : "—", "LTGRAY"},
            {"Last Service KM", svc.lastServiceKm > 0 ? String.valueOf(svc.lastServiceKm) + " km" : "—", "LTGRAY"},
            {"Last Service Date", svc.lastServiceDate > 0 ? formatTimestamp(svc.lastServiceDate) : "—", "LTGRAY"},
            {"Description", svc.description == null ? "—" : svc.description, "CYAN"},
        });
        Button ackBtn = button("Acknowledge Service Reminder");
        ackBtn.setOnClickListener(v -> {
            if (bike != null) {
                bike.acknowledgeServiceReminder(svc.serviceType);
                showToast("Service reminder ACK sent");
            }
        });
        card.addView(ackBtn);
        Button detailBtn = button("Detail");
        detailBtn.setOnClickListener(v -> openServiceReminderFragment());
        card.addView(detailBtn);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(12);
        content.addView(card, params);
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

    // ========== TRIP SUMMARY PANEL (Frame 0x61) ==========
    private void addTripSummaryPanel() {
        if (bike == null) return;
        BikeProtocol.TripSummary trip = bike.getTripSummary();
        if (trip == null) return;

        addSectionLabel("TRIP SUMMARY (Frame 0x61)");
        LinearLayout card = card();
        addGridRow(card, new String[][]{
            {"Distance", String.format(Locale.US, "%.2f km", trip.distanceKm), "WHITE"},
            {"Duration", formatDuration(trip.durationSeconds), "WHITE"},
            {"Avg Speed", String.format(Locale.US, "%.1f km/h", trip.avgSpeedKph), "LTGRAY"},
            {"Max Speed", String.format(Locale.US, "%.1f km/h", trip.maxSpeedKph), "LTGRAY"},
            {"Avg Mileage", String.format(Locale.US, "%.1f km/L", trip.avgMileageKmpl), "LTGRAY"},
            {"Fuel Used", String.format(Locale.US, "%.2f L", trip.fuelUsedL), "LTGRAY"},
            {"Ride Mode", rideModeName(trip.rideMode), "CYAN"},
            {"Hard Braking", String.valueOf(trip.hardBrakingEvents), "RED"},
            {"Hard Accel", String.valueOf(trip.hardAccelEvents), "RED"},
        });
        card.addView(text("Avg Lean: " + String.format(Locale.US, "%.1f°", trip.avgLeanAngle) + " · Max Lean: " + String.format(Locale.US, "%.1f°", trip.maxLeanAngle), 11, Color.LTGRAY, false));
        Button detailBtn = button("Detail");
        detailBtn.setOnClickListener(v -> openTripSummaryFragment());
        card.addView(detailBtn);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(12);
        content.addView(card, params);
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

    // ========== HELMET PANEL (Frame 0x62) ==========
    private void addHelmetPanel() {
        if (bike == null) return;
        BikeProtocol.HelmetData helmet = bike.getHelmetData();
        if (helmet == null) return;

        addSectionLabel("HELMET / ACCESSORY (Frame 0x62)");
        LinearLayout card = card();
        card.addView(text("Type: " + helmetTypeName(helmet.helmetType), 13, Color.WHITE, true));
        addGridRow(card, new String[][]{
            {"Battery", helmet.batteryPercent + "%", "WHITE"},
            {"Connected", helmet.connected ? "Yes" : "No", helmet.connected ? "GREEN" : "RED"},
            {"Signal", String.valueOf(helmet.signalStrength) + " RSSI", "LTGRAY"},
            {"Mic", helmet.micActive ? "Active" : "Off", "LTGRAY"},
            {"Speaker", helmet.speakerActive ? "Active" : "Off", "LTGRAY"},
            {"Volume", String.valueOf(helmet.volumeLevel), "CYAN"},
        });
        if (helmet.firmwareVersion != null && !helmet.firmwareVersion.isEmpty()) {
            card.addView(text("Firmware: " + helmet.firmwareVersion, 11, Color.GRAY, false));
        }
        Button detailBtn = button("Control");
        detailBtn.setOnClickListener(v -> openHelmetControlFragment());
        card.addView(detailBtn);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(12);
        content.addView(card, params);
    }

    private String helmetTypeName(int type) {
        switch (type) {
            case 0: return "None";
            case 1: return "SmartXonnect";
            case 2: return "Generic";
            default: return "Unknown";
        }
    }

    // ========== GRID ROW HELPER ==========
    private void addGridRow(LinearLayout parent, String[][] items) {
        for (int i = 0; i < items.length; i += 2) {
            LinearLayout row = row();
            addGridItem(row, items[i][0], items[i][1], parseColor(items[i][2]));
            if (i + 1 < items.length) addGridItem(row, items[i + 1][0], items[i + 1][1], parseColor(items[i + 1][2]));
            else row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
            parent.addView(row);
        }
    }

    private void addGridItem(LinearLayout parent, String label, String value, int color) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setPadding(dp(4), dp(2), dp(4), dp(2));
        TextView labelView = text(label, 10, Color.GRAY, true);
        TextView valueView = text(value, 13, color, true);
        valueView.setGravity(Gravity.CENTER_HORIZONTAL);
        item.addView(labelView);
        item.addView(valueView);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        parent.addView(item, params);
    }

    private int parseColor(String colorName) {
        switch (colorName) {
            case "WHITE": return Color.WHITE;
            case "LTGRAY": return Color.LTGRAY;
            case "GRAY": return Color.GRAY;
            case "CYAN": return Color.CYAN;
            case "GREEN": return Color.GREEN;
            case "RED": return Color.RED;
            case "YELLOW": return Color.YELLOW;
            default: return Color.WHITE;
        }
    }

    private String formatTimestamp(long epochMs) {
        java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("HH:mm:ss", Locale.US);
        sdf.setTimeZone(java.util.TimeZone.getDefault());
        return sdf.format(new java.util.Date(epochMs));
    }

    // ========== RIDER ACTION CARDS ==========
    private void addRiderActionCards() {
        if (bike == null) return;

        addSectionLabel("RIDER ACTIONS");
        LinearLayout actionsCard = card();

        // Ride mode selector
        LinearLayout rideModeRow = row();
        rideModeRow.addView(text("Ride Mode:", 13, Color.LTGRAY, false));
        String[] modes = {"Rain", "Urban", "Sport", "Track"};
        int[] modeValues = {0, 1, 2, 3};
        Spinner modeSpinner = new Spinner(this);
        ArrayAdapter<String> modeAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, modes);
        modeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        modeSpinner.setAdapter(modeAdapter);
        modeSpinner.setPadding(dp(8), 0, dp(8), 0);
        rideModeRow.addView(modeSpinner, new LinearLayout.LayoutParams(0, dp(44), 1));
        Button setModeBtn = button("Set Mode");
        setModeBtn.setOnClickListener(v -> {
            int mode = modeValues[modeSpinner.getSelectedItemPosition()];
            bike.setRideMode(mode);
            showToast("Set ride mode: " + modes[modeSpinner.getSelectedItemPosition()]);
        });
        rideModeRow.addView(setModeBtn);
        actionsCard.addView(rideModeRow);
        addGap(actionsCard, 8);

        // Speedo mode selector
        LinearLayout speedoRow = row();
        speedoRow.addView(text("Speedo Mode:", 13, Color.LTGRAY, false));
        String[] speedoModes = {"Default", "Sport", "Eco", "Custom"};
        Spinner speedoSpinner = new Spinner(this);
        ArrayAdapter<String> speedoAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, speedoModes);
        speedoAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        speedoSpinner.setAdapter(speedoAdapter);
        speedoSpinner.setPadding(dp(8), 0, dp(8), 0);
        speedoRow.addView(speedoSpinner, new LinearLayout.LayoutParams(0, dp(44), 1));
        Button setSpeedoBtn = button("Set Speedo");
        setSpeedoBtn.setOnClickListener(v -> {
            int mode = speedoSpinner.getSelectedItemPosition();
            bike.sendSpeedoModeChange(mode);
            showToast("Set speedo mode: " + speedoModes[mode]);
        });
        speedoRow.addView(setSpeedoBtn);
        actionsCard.addView(speedoRow);
        addGap(actionsCard, 8);

        // Illumination control
        LinearLayout illumRow = row();
        illumRow.addView(text("Illumination:", 13, Color.LTGRAY, false));
        String[] illumLevels = {"Off", "Low", "Mid", "High", "Auto"};
        Spinner illumSpinner = new Spinner(this);
        ArrayAdapter<String> illumAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, illumLevels);
        illumAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        illumSpinner.setAdapter(illumAdapter);
        illumSpinner.setPadding(dp(8), 0, dp(8), 0);
        illumRow.addView(illumSpinner, new LinearLayout.LayoutParams(0, dp(44), 1));
        Button setIllumBtn = button("Set Light");
        setIllumBtn.setOnClickListener(v -> {
            int level = illumSpinner.getSelectedItemPosition();
            bike.sendIllumination(level);
            showToast("Set illumination: " + illumLevels[level]);
        });
        illumRow.addView(setIllumBtn);
        actionsCard.addView(illumRow);
        addGap(actionsCard, 8);

        // Unit system toggle
        LinearLayout unitRow = row();
        unitRow.addView(text("Unit System:", 13, Color.LTGRAY, false));
        Button metricBtn = button("Metric");
        metricBtn.setOnClickListener(v -> { bike.setUnits(true); showToast("Metric units"); });
        Button imperialBtn = button("Imperial");
        imperialBtn.setOnClickListener(v -> { bike.setUnits(false); showToast("Imperial units"); });
        unitRow.addView(metricBtn, new LinearLayout.LayoutParams(0, dp(70), 1));
        unitRow.addView(imperialBtn, new LinearLayout.LayoutParams(0, dp(70), 1));
        actionsCard.addView(unitRow);
        addGap(actionsCard, 8);

        // Time/Date sync
        LinearLayout timeRow = row();
        timeRow.addView(text("Sync Time/Date:", 13, Color.LTGRAY, false));
        Button syncTimeBtn = button("Now");
        syncTimeBtn.setOnClickListener(v -> {
            bike.setTimeDate(System.currentTimeMillis());
            showToast("Time synced to cluster");
        });
        timeRow.addView(syncTimeBtn);
        actionsCard.addView(timeRow);
        addGap(actionsCard, 8);

        // Disconnect cluster
        LinearLayout discRow = row();
        Button discBtn = button("Disconnect Cluster");
        discBtn.setTextColor(Color.RED);
        discBtn.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.RED));
        discBtn.setOnClickListener(v -> {
            if (bike != null) {
                bike.sendDisconnectCluster();
                showToast("Disconnect command sent to cluster");
            }
        });
        discRow.addView(discBtn);
        actionsCard.addView(discRow);

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(12);
        content.addView(actionsCard, params);
    }

    private void addDigiDocsLink() {
        LinearLayout link = row();
        link.setGravity(Gravity.CENTER_VERTICAL);
        TextView icon = text("▣", 25, ORANGE, true);
        icon.setGravity(Gravity.CENTER);
        link.addView(icon, new LinearLayout.LayoutParams(dp(42), dp(42)));
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.addView(text("Digi Docs", 15, Color.WHITE, true));
        docsCount = text(documents.size() + " saved on this phone", 12, Color.LTGRAY, false);
        labels.addView(docsCount);
        LinearLayout.LayoutParams labelsParams = new LinearLayout.LayoutParams(0, -2, 1);
        labelsParams.leftMargin = dp(10);
        link.addView(labels, labelsParams);
        link.addView(text("›", 22, Color.GRAY, false));
        styleCard(link, 16);
        link.setOnClickListener(v -> { showingDocs = true; buildScreen(); });
        content.addView(link);
    }

    private void buildDocumentsSection() {
        addSectionLabel("DOCUMENT");
        LinearLayout documentCard = card();
        TextView explainer = text("Choose a photo for the bike display. It is resized to the 5:3 transfer canvas.", 12, Color.LTGRAY, false);
        documentCard.addView(explainer);
        Button add = button("Choose document image");
        add.setOnClickListener(v -> chooseImage());
        documentCard.addView(add);
        content.addView(documentCard);

        addSectionLabel("BIKE TRANSFER");
        LinearLayout transferCard = card();
        transferCard.addView(text("Connect to the bike before uploading.", 12, Color.LTGRAY, false));
        slotSpinner = new Spinner(this);
        ArrayAdapter<String> slots = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item,
                Arrays.asList("Slot 1", "Slot 2", "Slot 3"));
        slots.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        slotSpinner.setAdapter(slots);
        slotSpinner.setBackground(roundDrawable(PANEL, 10));
        slotSpinner.setPadding(dp(10), 0, dp(10), 0);
        transferCard.addView(slotSpinner);
        transferProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        transferProgress.setMax(100);
        transferProgress.setVisibility(View.GONE);
        transferCard.addView(transferProgress, new LinearLayout.LayoutParams(-1, dp(6)));
        docsMessage = text("", 12, Color.LTGRAY, false);
        transferCard.addView(docsMessage);
        content.addView(transferCard);

        addSectionLabel("SAVED DOCUMENTS");
        LinearLayout savedCard = card();
        documentsContainer = new LinearLayout(this);
        documentsContainer.setOrientation(LinearLayout.VERTICAL);
        savedCard.addView(documentsContainer);
        content.addView(savedCard);
        refreshDocuments();
    }

    private void addMetric(String key, String label, String unit) {
        LinearLayout row = card();
        TextView name = text(label, 13, Color.LTGRAY, false);
        TextView value = text("—", 14, Color.WHITE, true);
        value.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        row.addView(name, new LinearLayout.LayoutParams(0, dp(34), 1));
        row.addView(value, new LinearLayout.LayoutParams(dp(220), dp(34)));
        if (!unit.isEmpty()) value.setTag(unit);
        metricValues.put(key, value);
        content.addView(row);
    }

    private void addStaticRow(String label, String value) {
        LinearLayout row = card();
        TextView left = text(label, 13, Color.LTGRAY, false);
        TextView right = text(value, 12, Color.GRAY, false);
        right.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        row.addView(left, new LinearLayout.LayoutParams(0, dp(34), 1));
        row.addView(right, new LinearLayout.LayoutParams(dp(220), dp(34)));
        content.addView(row);
    }

    private void openSettings() {
        showingSettings = true;
        buildScreen();
    }

    private void openNotificationAccessSettings() {
        try {
            Intent intent = new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS");
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "Could not open Notification access settings", Toast.LENGTH_SHORT).show();
        }
    }

    private void updateNavPermissionStatus() {
        if (navStatusText == null) return;
        String enabledListener = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        boolean hasAccess = enabledListener != null && enabledListener.contains("com.rtrlink.android.NavNotificationListener");
        if (hasAccess) {
            navStatusText.setText("✓ Notification access GRANTED");
            navStatusText.setTextColor(Color.GREEN);
        } else {
            navStatusText.setText("✗ Notification access NOT GRANTED — tap button below to enable");
            navStatusText.setTextColor(ORANGE);
        }
    }

    private void debugNavListener() {
        String enabledListener = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        StringBuilder msg = new StringBuilder();
        msg.append("Enabled listeners: ").append(enabledListener).append("\n\n");

        boolean hasAccess = enabledListener != null && enabledListener.contains("com.rtrlink.android.NavNotificationListener");
        msg.append("Has access: ").append(hasAccess).append("\n\n");

        // Check if BikeBleService has a reference to the listener
        if (bike != null) {
            // We can't directly access the static field, but we can check via reflection or just log
            msg.append("BikeBleService connected: ").append(bike.isConnected()).append("\n");
        } else {
            msg.append("BikeBleService not bound\n");
        }

        // Check if our package matches
        msg.append("Our package: ").append(getPackageName()).append("\n");
        msg.append("Expected service: com.rtrlink.android.NavNotificationListener\n");

        // Also log to logcat
        Log.i("RTR Link Debug", "=== NAV LISTENER DEBUG ===");
        Log.i("RTR Link Debug", "Enabled listeners: " + enabledListener);
        Log.i("RTR Link Debug", "Has access: " + hasAccess);
        Log.i("RTR Link Debug", "Package: " + getPackageName());

        new AlertDialog.Builder(this)
                .setTitle("Nav Listener Debug")
                .setMessage(msg.toString())
                .setPositiveButton("OK", null)
                .show();
    }

    private void showBikePicker() {
        if (bike == null) return;
        List<BikeBleService.DeviceInfo> nearby = bike.getDevices();
        if (nearby.isEmpty()) {
            showPickerWhenDiscovered = true;
            bike.scanNow();
            showToast("Scanning for TVS bikes…");
            return;
        }
        String[] names = new String[nearby.size()];
        for (int i = 0; i < nearby.size(); i++) names[i] = nearby.get(i).name + "  ·  " + nearby.get(i).rssi + " dBm";
        new AlertDialog.Builder(this).setTitle("Choose bike")
                .setItems(names, (dialog, which) -> bike.selectBike(nearby.get(which)))
                .setNegativeButton("Close", null).show();
    }

    private void chooseImage() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        startActivityForResult(intent, REQUEST_IMAGE);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_IMAGE || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try {
            Bitmap bitmap = decodeImage(uri);
            if (bitmap == null) throw new IllegalArgumentException("Image could not be decoded");
            String suggested = queryDisplayName(uri);
            String dotName = suggested.lastIndexOf('.') > 0 ? suggested.substring(0, suggested.lastIndexOf('.')) : suggested;
            EditText name = new EditText(this);
            name.setText(dotName);
            name.setSingleLine(true);
            CropImageView crop = new CropImageView(bitmap);
            LinearLayout form = new LinearLayout(this);
            form.setOrientation(LinearLayout.VERTICAL);
            form.setPadding(dp(20), dp(4), dp(20), dp(12));
            form.addView(text("Fit the document inside the 5:3 frame. Pinch to zoom and drag to position it.", 12, Color.LTGRAY, false));
            LinearLayout.LayoutParams cropParams = new LinearLayout.LayoutParams(-1, -2);
            cropParams.topMargin = dp(12);
            cropParams.bottomMargin = dp(12);
            form.addView(crop, cropParams);
            form.addView(name, new LinearLayout.LayoutParams(-1, dp(50)));
            AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Crop bike document")
                    .setView(form).setNegativeButton("Cancel", (d, w) -> bitmap.recycle())
                    .setPositiveButton("Save cropped document", null).create();
            dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                try {
                    Bitmap cropped = crop.createCroppedBitmap();
                    if (!bitmap.isRecycled()) bitmap.recycle();
                    saveDocument(cropped, name.getText().toString());
                    dialog.dismiss();
                } catch (Exception e) { showToast("Could not crop image: " + e.getMessage()); }
            }));
            dialog.show();
        } catch (Exception e) { showToast("Could not open image: " + e.getMessage()); }
    }

    private Bitmap decodeImage(Uri uri) throws Exception {
        ContentResolver resolver = getContentResolver();
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream input = resolver.openInputStream(uri)) { BitmapFactory.decodeStream(input, null, bounds); }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = 1;
        while (bounds.outWidth / opts.inSampleSize > 2400 || bounds.outHeight / opts.inSampleSize > 2400) opts.inSampleSize *= 2;
        Bitmap bitmap;
        try (InputStream input = resolver.openInputStream(uri)) { bitmap = BitmapFactory.decodeStream(input, null, opts); }
        if (bitmap == null) return null;
        try (InputStream input = resolver.openInputStream(uri)) {
            android.media.ExifInterface exif = new android.media.ExifInterface(input);
            int orientation = exif.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL);
            android.graphics.Matrix transform = new android.graphics.Matrix();
            switch (orientation) {
                case android.media.ExifInterface.ORIENTATION_ROTATE_90: transform.setRotate(90); break;
                case android.media.ExifInterface.ORIENTATION_ROTATE_180: transform.setRotate(180); break;
                case android.media.ExifInterface.ORIENTATION_ROTATE_270: transform.setRotate(270); break;
                case android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL: transform.setScale(-1, 1); break;
                case android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL: transform.setScale(1, -1); break;
                default: return bitmap;
            }
            Bitmap oriented = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), transform, true);
            if (oriented != bitmap) bitmap.recycle();
            return oriented;
        } catch (Exception ignored) { return bitmap; }
    }

    private String queryDisplayName(Uri uri) {
        try (android.database.Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) return cursor.getString(index);
            }
        } catch (Exception ignored) { }
        return "Bike document";
    }

    private void saveDocument(Bitmap bitmap, String name) {
        try {
            File folder = new File(getFilesDir(), "digi_docs");
            if (!folder.exists() && !folder.mkdirs()) throw new IllegalStateException("Could not create document folder");
            String fileName = java.util.UUID.randomUUID() + ".jpg";
            File file = new File(folder, fileName);
            try (FileOutputStream output = new FileOutputStream(file)) { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, output); }
            String cleanName = name == null || name.trim().isEmpty() ? "Document " + (documents.size() + 1) : name.trim();
            documents.add(0, new SavedDocument(cleanName.replace('|', ' '), fileName));
            persistDocuments();
            refreshDocuments();
            showToast("Document saved on this phone");
        } catch (Exception e) { showToast("Could not save document: " + e.getMessage()); }
        finally { bitmap.recycle(); }
    }

    private void loadDocuments() {
        Set<String> saved = getSharedPreferences(DOCS_PREFS, MODE_PRIVATE).getStringSet(DOCS_KEY, new HashSet<>());
        for (String record : saved) {
            String[] fields = record.split("\\|", 2);
            if (fields.length == 2 && new File(new File(getFilesDir(), "digi_docs"), fields[1]).isFile()) documents.add(new SavedDocument(fields[0], fields[1]));
        }
    }

    private void persistDocuments() {
        Set<String> saved = new HashSet<>();
        for (SavedDocument doc : documents) saved.add(doc.name.replace('|', ' ') + "|" + doc.fileName);
        getSharedPreferences(DOCS_PREFS, MODE_PRIVATE).edit().putStringSet(DOCS_KEY, saved).apply();
    }

    private void refreshDocuments() {
        if (docsCount != null) docsCount.setText(documents.size() + " saved on this phone");
        if (documentsContainer == null) return;
        documentsContainer.removeAllViews();
        if (documents.isEmpty()) {
            documentsContainer.addView(text("No saved documents", 12, Color.GRAY, false));
            return;
        }
        for (SavedDocument doc : new ArrayList<>(documents)) {
            LinearLayout row = row();
            ImageView thumbnail = new ImageView(this);
            Bitmap thumb = decodeDocumentThumbnail(doc);
            if (thumb != null) thumbnail.setImageBitmap(thumb);
            else thumbnail.setImageResource(android.R.drawable.ic_menu_gallery);
            thumbnail.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumbnail.setBackground(roundDrawable(PANEL, 8));
            row.addView(thumbnail, new LinearLayout.LayoutParams(dp(58), dp(70)));
            thumbnail.setOnClickListener(v -> previewSavedDocument(doc));
            TextView label = text(doc.name, 13, Color.WHITE, true);
            LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(0, dp(70), 1);
            labelParams.leftMargin = dp(10);
            row.addView(label, labelParams);
            label.setGravity(Gravity.CENTER_VERTICAL);
            label.setOnClickListener(v -> previewSavedDocument(doc));
            Button send = button("Send");
            send.setOnClickListener(v -> sendSavedDocument(doc));
            row.addView(send);
            Button delete = button("Delete");
            delete.setTextColor(ORANGE);
            delete.setOnClickListener(v -> deleteDocument(doc));
            row.addView(delete);
            documentsContainer.addView(row);
        }
    }

    private Bitmap decodeDocumentThumbnail(SavedDocument doc) {
        File file = new File(new File(getFilesDir(), "digi_docs"), doc.fileName);
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 4;
        return BitmapFactory.decodeFile(file.getAbsolutePath(), options);
    }

    private void previewSavedDocument(SavedDocument doc) {
        File file = new File(new File(getFilesDir(), "digi_docs"), doc.fileName);
        Bitmap image = BitmapFactory.decodeFile(file.getAbsolutePath());
        if (image == null) { showToast("Saved document image could not be opened"); return; }
        ImageView preview = new ImageView(this);
        preview.setImageBitmap(image);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setBackgroundColor(Color.BLACK);
        new AlertDialog.Builder(this).setTitle(doc.name).setView(preview).setPositiveButton("Done", null)
                .setOnDismissListener(dialog -> image.recycle()).show();
    }

    private void sendSavedDocument(SavedDocument doc) {
        if (bike == null || !bike.isConnected()) { showToast("Connect to the bike first"); return; }
        try {
            Bitmap bitmap = BitmapFactory.decodeFile(new File(new File(getFilesDir(), "digi_docs"), doc.fileName).getAbsolutePath());
            if (bitmap == null) throw new IllegalArgumentException("Saved image is unreadable");
            bike.sendDocument(bitmap, doc.name, slotSpinner.getSelectedItemPosition() + 1);
        } catch (Exception e) { showToast("Could not send document: " + e.getMessage()); }
    }

    private void deleteDocument(SavedDocument doc) {
        new AlertDialog.Builder(this).setTitle("Delete document?").setMessage("Remove “" + doc.name + "” from this phone?")
                .setNegativeButton("Cancel", null).setPositiveButton("Delete", (d, w) -> {
                    documents.remove(doc);
                    new File(new File(getFilesDir(), "digi_docs"), doc.fileName).delete();
                    persistDocuments();
                    refreshDocuments();
                }).show();
    }

    private void refreshAll() {
        if (bike == null) return;
        if (connectionTitle != null) {
            connectionTitle.setText(bike.isConnected() ? "Connected" : "Not connected");
            connectionTitle.setTextColor(bike.isConnected() ? LIME : Color.WHITE);
            connectionText.setText(bike.getConnectionMessage());
            notificationText.setText(bike.getNotificationCount() + " notifications received · Last frame updates continuously");
            if (connectionAction != null) connectionAction.setVisibility(bike.isConnected() ? View.VISIBLE : View.GONE);
        }
        Map<String, String> values = bike.getTelemetry();
        for (Map.Entry<String, TextView> item : metricValues.entrySet()) {
            String key = item.getKey();
            String value = values.get(key);
            String unit = (String) item.getValue().getTag();
            if (key.equals("confirmedTripDistance")) {
                value = values.get("rideDistanceRaw");
                try { if (value != null) value = String.format(Locale.US, "%.1f", Integer.parseInt(value) / 10.0); }
                catch (NumberFormatException ignored) { }
            } else if (key.equals("confirmedTripTime")) {
                String hours = values.get("rideTimeHoursRaw");
                String minutes = values.get("rideTimeMinutesRaw");
                value = hours == null || minutes == null ? null : hours + " h " + minutes + " min";
            } else if (key.equals("confirmedOverspeed")) {
                value = values.get("overspeedThresholdRaw");
            }
            if (value == null) value = "—";
            if (key.equals("rideModeCode") && values.containsKey(key)) value = modeName(value);
            if (key.equals("turnSignalCode") && values.containsKey(key)) value = signalName(value);
            if (key.equals("sideStandStatus")) {
                if (values.containsKey(key)) value = Boolean.parseBoolean(value) ? "Down" : "Up";
            } else if (key.equals("sideStandSensorStatus")) {
                if (values.containsKey(key)) value = Boolean.parseBoolean(value) ? "Active" : "Inactive";
            }
            if (unit != null && !unit.isEmpty() && !value.equals("—")) value += " " + unit;
                        // Additional telemetry key mappings (additionalTelemetry UI keys → BikeProtocol keys)
            if (key.equals("leanAngle") && values.containsKey(key)) value = values.get("leanAngleRaw");
            else if (key.equals("cruisingRange") && values.containsKey(key)) value = values.get("cruisingRangeRaw");
            else if (key.equals("acceleration") && values.containsKey(key)) value = values.get("accelerationRaw");
            else if (key.equals("torque") && values.containsKey(key)) value = values.get("torqueRaw");
            else if (key.equals("engineTemperature") && values.containsKey(key)) value = values.get("engineTemperatureC");
            else if (key.equals("mileage") && values.containsKey(key)) value = values.get("mileage");
            else if (key.equals("serviceReminder") && values.containsKey(key)) value = values.get("serviceReminderKm");
            else if (key.equals("tripMeter") && values.containsKey(key)) value = values.get("tripFMeterKm");
            else if (key.equals("intakeAirTemperature") && values.containsKey(key)) value = values.get("intakeAirTemperature");
            else if (key.equals("wheelAngleOffset") && values.containsKey(key)) value = values.get("wheelAngleOffsetRaw");
            else if (key.equals("highBeam") && values.containsKey(key)) value = values.get("highBeam");
            else if (key.equals("lowBeam") && values.containsKey(key)) value = values.get("lowBeam");
            else if (key.equals("switchStatusRaw") && values.containsKey(key)) value = values.get("switchStatusRaw");
            else if (key.equals("vehicleDirection") && values.containsKey(key)) value = values.get("vehicleDirectionRaw");
            else if (key.equals("engineTemperatureC") && values.containsKey(key)) value = values.get("engineTemperatureC");
            else if (key.equals("intakeAirTemperature") && values.containsKey(key)) value = values.get("intakeAirTemperature");
            else if (key.equals("serviceReminderKm") && values.containsKey(key)) value = values.get("serviceReminderKm");
            else if (key.equals("gear") && values.containsKey(key)) value = values.get("gear");
            else if (key.equals("engineRunning") && values.containsKey(key)) value = values.get("engineRunning");
            else if (key.equals("ignitionOn") && values.containsKey(key)) value = values.get("ignitionOn");
            else if (key.equals("fuelPumpActive") && values.containsKey(key)) value = values.get("fuelPumpActive");
            else if (key.equals("fanRunning") && values.containsKey(key)) value = values.get("fanRunning");
            else if (key.equals("absActive") && values.containsKey(key)) value = values.get("absActive");
            else if (key.equals("tripFMeterKm") && values.containsKey(key)) value = values.get("tripFMeterKm");
            else if (key.equals("cruisingRangeRaw") && values.containsKey(key)) value = values.get("cruisingRangeRaw");
            else if (key.equals("wheelAngleOffsetRaw") && values.containsKey(key)) value = values.get("wheelAngleOffsetRaw");
            else if (key.equals("accelerationRaw") && values.containsKey(key)) value = values.get("accelerationRaw");
            else if (key.equals("torqueRaw") && values.containsKey(key)) value = values.get("torqueRaw");
            else if (key.equals("rideDistanceRaw") && values.containsKey(key)) value = values.get("rideDistanceRaw");
            else if (key.equals("rideTimeHoursRaw") && values.containsKey(key)) value = values.get("rideTimeHoursRaw");
            else if (key.equals("rideTimeMinutesRaw") && values.containsKey(key)) value = values.get("rideTimeMinutesRaw");
            else if (key.equals("lapTime") && values.containsKey(key)) value = values.get("lapTime");
            else if (key.equals("lapNumber") && values.containsKey(key)) value = values.get("lapNumber");
            else if (key.equals("bestLapTime") && values.containsKey(key)) value = values.get("bestLapTime");
            else if (key.equals("bestLapNumber") && values.containsKey(key)) value = values.get("bestLapNumber");
            else if (key.equals("lapTrigger") && values.containsKey(key)) value = values.get("lapTrigger");
            else if (key.equals("engineLoad") && values.containsKey(key)) value = values.get("engineLoad");
            else if (key.equals("barometricPressure") && values.containsKey(key)) value = values.get("barometricPressure");
            else if (key.equals("manifoldAirPressure") && values.containsKey(key)) value = values.get("manifoldAirPressure");
            else if (key.equals("fuelInjectionTime") && values.containsKey(key)) value = values.get("fuelInjectionTime");
            else if (key.equals("tpFrontPressure") && values.containsKey(key)) value = values.get("tpFrontPressure");
            else if (key.equals("tpRearPressure") && values.containsKey(key)) value = values.get("tpRearPressure");
            else if (key.equals("tpFrontTemp") && values.containsKey(key)) value = values.get("tpFrontTemp");
            else if (key.equals("tpRearTemp") && values.containsKey(key)) value = values.get("tpRearTemp");
            else if (key.equals("clutchSwitchStatus") && values.containsKey(key)) value = values.get("clutchSwitchStatus");
            else if (key.equals("breakSwitchStatus") && values.containsKey(key)) value = values.get("breakSwitchStatus");
            else if (key.equals("electricStartSwitchStatus") && values.containsKey(key)) value = values.get("electricStartSwitchStatus");
            else if (key.equals("killSwitchStatus") && values.containsKey(key)) value = values.get("killSwitchStatus");
            else if (key.equals("sideStandSensorStatus") && values.containsKey(key)) value = values.get("sideStandSensorStatus");
            else if (key.equals("telltaleMIL") && values.containsKey(key)) value = values.get("telltaleMIL");
            else if (key.equals("telltaleABS") && values.containsKey(key)) value = values.get("telltaleABS");
            else if (key.equals("telltaleTC") && values.containsKey(key)) value = values.get("telltaleTC");
            else if (key.equals("telltaleLowFuel") && values.containsKey(key)) value = values.get("telltaleLowFuel");
            else if (key.equals("telltaleHighBeam") && values.containsKey(key)) value = values.get("telltaleHighBeam");
            else if (key.equals("telltaleTurnSignal") && values.containsKey(key)) value = values.get("telltaleTurnSignal");
            else if (key.equals("telltaleNeutral") && values.containsKey(key)) value = values.get("telltaleNeutral");
            else if (key.equals("batteryVoltage") && values.containsKey(key)) value = values.get("batteryVoltage");
            else if (key.equals("instantMileage") && values.containsKey(key)) value = values.get("instantMileageKmpl");
            else if (key.equals("topSpeedKph") && values.containsKey(key)) value = values.get("topSpeedKph");
            else if (key.equals("averageSpeedKph") && values.containsKey(key)) value = values.get("averageSpeedKph");
            else if (key.equals("fuelPercent") && values.containsKey(key)) value = values.get("fuelPercent");
            else if (key.equals("odometerKm") && values.containsKey(key)) value = values.get("odometerKm");
            else if (key.equals("topSpeedKph") && values.containsKey(key)) value = values.get("topSpeedKph");item.getValue().setText(value);
        }
        for (Map.Entry<String, TextView> item : rawDataValues.entrySet()) {
            String key = item.getKey();
            String value = values.get(key);
            if (value == null) continue;
            if (key.equals("switchStatusRaw") || key.equals("vehicleDirectionRaw") || key.equals("vehicleState1Raw")
                    || key.equals("serviceReminderRaw") || key.equals("vehicleState2Raw")
                    || key.equals("softwareVersionRaw") || key.equals("milBlinkCodeRaw")
                    || key.equals("vehicleModelRaw") || key.equals("vehicleDiagnosticsRaw")
                    || key.equals("reserve3Raw") || key.equals("engineTemperatureRaw")
                    || key.equals("screenMatrixRaw") || key.equals("vehicleState3Raw")
                    || key.equals("absMilBlinkCodeRaw") || key.equals("vehicleModeRaw")) {
                try { value = String.format(Locale.US, "0x%02X", Integer.parseInt(value)); }
                catch (NumberFormatException ignored) { }
            } else if (key.equals("sideStandSensorStatus")) {
                value = Boolean.parseBoolean(value) ? "Set" : "Clear";
            }
            item.getValue().setText(value);
        }
        refreshDocumentsMessage();
    }

    private void refreshDocumentsMessage() {
        if (docsMessage == null || bike == null) return;
        docsMessage.setText(bike.getTransferMessage());
        if (transferProgress != null) {
            transferProgress.setVisibility(bike.isTransferActive() ? View.VISIBLE : View.GONE);
            transferProgress.setProgress(bike.getTransferProgress());
        }
    }

    private static String modeName(String raw) {
        try {
            int code = Integer.parseInt(raw);
            switch (code) {
                case 0: case 9: return "Urban";
                case 1: case 10: return "Rain";
                case 2: case 11: return "Tour";
                case 3: case 12: return "Rally";
                case 4: return "Supermoto";
                default: return "Mode " + code;
            }
        } catch (NumberFormatException e) { return raw; }
    }

    private static String signalName(String raw) {
        try {
            switch (Integer.parseInt(raw)) {
                case 0: return "Off";
                case 1: return "Right";
                case 2: return "Left";
                case 3: return "Hazard";
                default: return "Unknown";
            }
        } catch (NumberFormatException e) { return raw; }
    }

    @Override public void onBikeUpdated() { refreshAll(); }
    @Override public void onDevicesUpdated() {
        renderSettingsDevices();
        if (showPickerWhenDiscovered && bike != null && !bike.getDevices().isEmpty()) {
            showPickerWhenDiscovered = false;
            showBikePicker();
        }
    }
    @Override public void onTransferUpdated() { refreshDocumentsMessage(); }

    // Helper for quick pictogram test buttons
    private void sendQuickPictogram(int code, String label, EditText distInput, EditText remDistInput, EditText remTimeInput) {
        if (bike == null || !bike.isConnected()) {
            showToast("Bike not connected");
            return;
        }
        try {
            int distManeuver = Integer.parseInt(distInput.getText().toString().trim());
            int remainingDist = Integer.parseInt(remDistInput.getText().toString().trim());
            int remainingTimeMin = Integer.parseInt(remTimeInput.getText().toString().trim());
            int remainingTimeSec = remainingTimeMin * 60;

            byte[] frame = BikeProtocol.navigationInstructionFrame(code, distManeuver, remainingDist, remainingTimeSec);
            bike.sendFrameDirect(frame, "test_apache_0x4E_code" + code);

            byte[] destFrame = BikeProtocol.navigationDestinationFrame("Test Dest");
            bike.sendFrameDirect(destFrame, "test_dest_0x5C");

            showToast("Sent 0x4E code=" + code + " (" + label + ") d=" + distManeuver + "m");
        } catch (NumberFormatException e) {
            showToast("Invalid number input");
        }
    }

    private void addSectionLabel(String value) {
        TextView label = text(value, 12, LIME, true);
        label.setLetterSpacing(0.12f);
        label.setPadding(dp(2), dp(22), dp(2), dp(10));
        content.addView(label);
    }

    private LinearLayout card() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        view.setPadding(dp(16), dp(16), dp(16), dp(16));
        styleCard(view, 16);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(10);
        view.setLayoutParams(params);
        return view;
    }

    private LinearLayout row() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private Button button(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextColor(Color.WHITE);
        button.setAllCaps(false);
        button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(ORANGE));
        button.setMinHeight(dp(40));
        button.setMinimumHeight(dp(40));
        button.setElevation(0);
        return button;
    }

    private void styleCard(View view, int radiusDp) {
        GradientDrawable shape;
        if (radiusDp >= 20) shape = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[] {PANEL, Color.BLACK});
        else shape = new GradientDrawable();
        if (radiusDp < 20) shape.setColor(PANEL);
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
        input.setBackground(roundDrawable(PANEL, 10));
    }

    
    private String telemetrySymbol(String kind) {
        switch (kind) {
            case "speedometer": return "◉";
            case "engine": return "⚙";
            case "road": return "▤";
            case "fuel": return "◌";
            case "gear": return "⚙";
            case "mode": return "◈";
            case "signal": return "↔";
            case "bolt": return "ϟ";
            case "chart": return "⌁";
            case "timer": return "◷";
            case "gauge": return "◉";
            case "stand": return "↧";
            default: return "•";
        }
    }

    private TextView text(String value, int sp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(color);
        if (bold) view.setTypeface(null, android.graphics.Typeface.BOLD);
        return view;
    }

    private void addGap(LinearLayout parent, int dp) {
        View gap = new View(this);
        parent.addView(gap, new LinearLayout.LayoutParams(1, dp(dp)));
    }

    private int dp(float value) { return Math.round(getResources().getDisplayMetrics().density * value); }
    private void showToast(String value) { Toast.makeText(this, value, Toast.LENGTH_SHORT).show(); }

    private final class CropImageView extends View {
        private final Bitmap source;
        private final Paint imagePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint framePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final ScaleGestureDetector scaleDetector;
        private float zoom = 1f;
        private float offsetX;
        private float offsetY;
        private float lastX;
        private float lastY;

        CropImageView(Bitmap source) {
            super(MainActivity.this);
            this.source = source;
            setBackgroundColor(Color.BLACK);
            framePaint.setColor(Color.WHITE);
            framePaint.setStyle(Paint.Style.STROKE);
            framePaint.setStrokeWidth(dp(2));
            scaleDetector = new ScaleGestureDetector(MainActivity.this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector detector) {
                    zoom = Math.max(1f, Math.min(4f, zoom * detector.getScaleFactor()));
                    clampOffsets();
                    invalidate();
                    return true;
                }
            });
            setContentDescription("Drag and pinch to crop this image to the bike display frame");
        }

        @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int width = MeasureSpec.getSize(widthMeasureSpec);
            if (width == 0) width = getResources().getDisplayMetrics().widthPixels - dp(40);
            setMeasuredDimension(width, Math.round(width * 3f / 5f));
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float base = Math.max(getWidth() / (float) source.getWidth(), getHeight() / (float) source.getHeight());
            float drawnWidth = source.getWidth() * base * zoom;
            float drawnHeight = source.getHeight() * base * zoom;
            float left = (getWidth() - drawnWidth) / 2f + offsetX;
            float top = (getHeight() - drawnHeight) / 2f + offsetY;
            canvas.save();
            canvas.clipRect(0, 0, getWidth(), getHeight());
            canvas.drawBitmap(source, null, new RectF(left, top, left + drawnWidth, top + drawnHeight), imagePaint);
            canvas.restore();
            canvas.drawRect(1, 1, getWidth() - 1, getHeight() - 1, framePaint);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            scaleDetector.onTouchEvent(event);
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    lastX = event.getX(); lastY = event.getY();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (event.getPointerCount() == 1 && !scaleDetector.isInProgress()) {
                        offsetX += event.getX() - lastX;
                        offsetY += event.getY() - lastY;
                        clampOffsets();
                        invalidate();
                    }
                    lastX = event.getX(); lastY = event.getY();
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    performClick();
                    return true;
                default: return true;
            }
        }

        @Override public boolean performClick() { super.performClick(); return true; }

        private void clampOffsets() {
            float base = Math.max(getWidth() / (float) source.getWidth(), getHeight() / (float) source.getHeight());
            float drawnWidth = source.getWidth() * base * zoom;
            float drawnHeight = source.getHeight() * base * zoom;
            offsetX = Math.max(-Math.max(0, (drawnWidth - getWidth()) / 2f), Math.min(Math.max(0, (drawnWidth - getWidth()) / 2f), offsetX));
            offsetY = Math.max(-Math.max(0, (drawnHeight - getHeight()) / 2f), Math.min(Math.max(0, (drawnHeight - getHeight()) / 2f), offsetY));
        }

        Bitmap createCroppedBitmap() {
            Bitmap output = Bitmap.createBitmap(800, 480, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(output);
            canvas.drawColor(Color.BLACK);
            float base = Math.max(getWidth() / (float) source.getWidth(), getHeight() / (float) source.getHeight());
            float scale = base * zoom;
            float outScale = 800f / getWidth();
            float left = ((getWidth() - source.getWidth() * scale) / 2f + offsetX) * outScale;
            float top = ((getHeight() - source.getHeight() * scale) / 2f + offsetY) * outScale;
            float width = source.getWidth() * scale * outScale;
            float height = source.getHeight() * scale * outScale;
            canvas.drawBitmap(source, null, new RectF(left, top, left + width, top + height), imagePaint);
            return output;
        }
    }

    private void showSavedMappings() {
        SharedPreferences prefs = getSharedPreferences("rtr_link_nav_mapping", MODE_PRIVATE);
        Map<String, ?> all = prefs.getAll();
        if (all.isEmpty()) {
            showToast("No mappings saved yet");
            return;
        }
        StringBuilder sb = new StringBuilder("SAVED MAPPINGS:\n\n");
        String[] dirOptions = {
            "Straight / Continue / Towards",
            "Turn Left",
            "Turn Right",
            "Slight Left",
            "Slight Right",
            "Sharp Left",
            "Sharp Right",
            "U-Turn / U-Turn Left",
            "Roundabout / Roundabout Left",
            "Keep Left",
            "Keep Right",
            "Exit / Ramp Right",
            "Merge",
            "Fork Left",
            "Fork Right",
            "Arrived / Destination Reached",
            "Clear / End Navigation (OFF)"
        };
        String[] pictoOptions = {
            "0  —  OFF", "1  —  STRAIGHT", "2  —  SLIGHT_RIGHT", "3  —  TURN_RIGHT",
            "4  —  SHARP_RIGHT", "5  —  SLIGHT_LEFT", "6  —  TURN_LEFT", "7  —  SHARP_LEFT",
            "8  —  U_TURN", "9  —  U_TURN_LEFT", "10 —  ROUNDABOUT", "11 —  ROUNDABOUT_LEFT",
            "12 —  KEEP_RIGHT", "13 —  KEEP_LEFT", "14 —  ARRIVED"
        };
        for (int i = 0; i < dirOptions.length; i++) {
            String key = "map_" + i;
            if (all.containsKey(key)) {
                int code = (Integer) all.get(key);
                sb.append(dirOptions[i].split(" / ")[0])
                  .append(" → code ")
                  .append(code)
                  .append(" (")
                  .append(pictoOptions[code].split("—")[1].trim())
                  .append(")\n");
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("Saved Direction → Pictogram Mappings")
                .setMessage(sb.toString())
                .setPositiveButton("OK", null)
                .show();
    }

    private static final class SavedDocument {
        final String name;
        final String fileName;
        SavedDocument(String name, String fileName) { this.name = name; this.fileName = fileName; }
    }

    // Fragment access
    public BikeBleService getBikeService() {
        return bike;
    }
}
