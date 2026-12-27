package com.rtrlink.android;

import android.Manifest;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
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
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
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

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import androidx.activity.OnBackPressedCallback;
import androidx.core.content.FileProvider;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentTransaction;

public final class MainActivity extends androidx.appcompat.app.AppCompatActivity implements BikeBleService.Listener {
    private static final int REQUEST_PERMISSIONS = 20;
    private static final int REQUEST_IMAGE = 21;
    private static final int REQUEST_FEATURE = 22;
    private static final int REQUEST_PHOTO = 23;
    private static final int ORANGE = Ui.ORANGE;
    private static final int ACCENT = Ui.ACCENT;
    private static final int LIME = Ui.LIME;
    private static final int DANGER = Ui.DANGER;
    private static final int PANEL = Ui.PANEL;
    private static final int PANEL2 = Ui.PANEL2;
    private static final int BORDER = Ui.BORDER;
    private static final int BG = Ui.BG;
    private static final int DIM = Ui.DIM;
    private static final int FAINT = Ui.FAINT;
    private static final String DOCS_PREFS = "rtr_link_documents";
    private static final String DOCS_KEY = "saved_documents";

    private BikeBleService bike;
    private AppSettings settings;
    private Ui ui;
    private boolean bound;
    private boolean binding;
    private boolean showPickerWhenDiscovered;
    private boolean showingDocs;
    private boolean preRideShown;
    private boolean settingsHadBike;
    private String lastBikeLimit;
    private ObdConnection obd;
    private boolean showEngineData; // set when a bike sends frame 0x18, which the RTR 310 captures do not contain
    private EditText riderNameInput;
    private EditText replyInput;
    private LinearLayout settingsDevices;
    private LinearLayout content;
    private LinearLayout alertsCard;
    private LinearLayout navCard;
    private String shownAlerts = "";
    private String shownNavigation = "";

    // Bottom-navigation tabs: Dashboard (live view), Advanced (OBD + detailed screens), Settings.
    private static final int TAB_DASHBOARD = 0, TAB_ADVANCED = 1, TAB_SETTINGS = 2;
    private int currentTab = TAB_DASHBOARD;
    private LinearLayout mainColumn;
    private LinearLayout navBar;
    private TextView connectionText;
    private TextView connectionTitle;
    private TextView notificationText;
    private Button connectionAction;
    private TextView docsMessage;
    private TextView docsCount;
    private ProgressBar transferProgress;
    private int selectedSlot = 1;
    private LinearLayout documentsContainer;
    private final List<Reading> readings = new ArrayList<>();
    private final List<SavedDocument> documents = new ArrayList<>();
    private android.widget.FrameLayout fragmentContainer;
    private Fragment currentFragment;

    /** A telemetry value on the current page. */
    private static final class Reading {
        final String key;
        final TextView view;
        Reading(String key, TextView view) { this.key = key; this.view = view; }
    }

    private final OnBackPressedCallback backCallback = new OnBackPressedCallback(false) {
        @Override public void handleOnBackPressed() { goBack(); }
    };

    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder service) {
            bike = ((BikeBleService.LocalBinder) service).getService();
            bound = true;
            binding = false;
            bike.addListener(MainActivity.this);
            bike.refreshFeatures();
            if (currentTab == TAB_SETTINGS && currentFragment == null) buildScreen(); else refreshAll();
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            if (bike != null) bike.removeListener(MainActivity.this);
            bike = null;
            bound = false;
            binding = false;
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(null); // screens are built in code, so there is no saved view state to restore
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Color.rgb(12, 13, 16));
        settings = new AppSettings(this);
        ui = new Ui(this);
        getOnBackPressedDispatcher().addCallback(this, backCallback);
        loadDocuments();
        buildScreen();
        if (settings.on(AppSettings.TUTORIAL_SEEN)) requestPermissionsAndStart();
        else showTutorial();
    }

    @Override protected void onStart() {
        super.onStart();
        if (hasPermissions()) startConnectionService();
    }

    @Override protected void onStop() {
        if (currentTab == TAB_SETTINGS) saveSettings();
        if (bound || binding) {
            if (bike != null) bike.removeListener(this);
            unbindService(serviceConnection);
            bound = false;
            binding = false;
        }
        super.onStop();
    }

    @Override protected void onDestroy() {
        if (obd != null) obd.shutdown();
        super.onDestroy();
    }

    void goBack() {
        if (currentFragment != null) { hideFragment(); return; }
        if (showingDocs) { showingDocs = false; buildScreen(); return; }
        if (currentTab != TAB_DASHBOARD) { switchTab(TAB_DASHBOARD); return; }
        finish();
    }

    private void updateBack() { backCallback.setEnabled(currentFragment != null || showingDocs || currentTab != TAB_DASHBOARD); }

    /** Switches the visible bottom-navigation tab. */
    private void switchTab(int tab) {
        if (tab == currentTab && currentFragment == null && !showingDocs) return;
        if (currentTab == TAB_SETTINGS && tab != TAB_SETTINGS) saveSettings();
        currentTab = tab;
        showingDocs = false;
        buildScreen();
    }

    // ---------------------------------------------------------------- permissions

    private void requestPermissionsAndStart() {
        List<String> required = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) {
            required.add(Manifest.permission.BLUETOOTH_SCAN);
            required.add(Manifest.permission.BLUETOOTH_CONNECT);
        } else {
            required.add(Manifest.permission.ACCESS_FINE_LOCATION);
            required.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= 33) required.add(Manifest.permission.POST_NOTIFICATIONS);
        required.removeIf(p -> PhoneIntegration.has(this, p));
        if (required.isEmpty()) startConnectionService();
        else requestPermissions(required.toArray(new String[0]), REQUEST_PERMISSIONS);
    }

    /** Asks for what a feature needs. Everything else in the app keeps working if the rider says no. */
    void askFor(String... permissions) {
        List<String> missing = new ArrayList<>();
        for (String p : permissions) if (!PhoneIntegration.has(this, p)) missing.add(p);
        if (missing.isEmpty()) { if (bike != null) bike.refreshFeatures(); }
        else requestPermissions(missing.toArray(new String[0]), REQUEST_FEATURE);
    }

    /** Permissions still missing for the features that are switched on. */
    private String[] missingPermissions() {
        Set<String> needed = new java.util.LinkedHashSet<>();
        boolean calls = settings.on(AppSettings.SHOW_CALLS), reply = settings.on(AppSettings.AUTO_REPLY);
        boolean control = settings.on(AppSettings.HANDLEBAR_CALLS) || settings.on(AppSettings.DND);
        if (calls || reply || control) needed.addAll(Arrays.asList(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG));
        if (calls || settings.on(AppSettings.SHOW_SMS)) needed.add(Manifest.permission.READ_CONTACTS);
        if (control) needed.add(Manifest.permission.ANSWER_PHONE_CALLS);
        if (reply || settings.on(AppSettings.CRASH_DETECTION)) needed.add(Manifest.permission.SEND_SMS);
        if (settings.on(AppSettings.SHOW_SMS)) needed.add(Manifest.permission.RECEIVE_SMS);
        if (settings.on(AppSettings.SHOW_PLACE) || settings.on(AppSettings.WEATHER) || settings.on(AppSettings.CRASH_DETECTION))
            needed.addAll(Arrays.asList(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION));
        needed.removeIf(p -> PhoneIntegration.has(this, p));
        return needed.toArray(new String[0]);
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQUEST_PERMISSIONS) {
            if (hasPermissions()) startConnectionService();
            else showToast("Nearby devices permission is needed to connect to the bike.");
        } else if (requestCode == REQUEST_FEATURE) {
            boolean refused = false;
            for (int r : results) refused |= r != PackageManager.PERMISSION_GRANTED;
            if (refused) showToast("Some permissions were not allowed. You can change this in the phone's app settings.");
            if (bike != null) bike.refreshFeatures();
            if (currentFragment instanceof ScreenFragment) ((ScreenFragment) currentFragment).rebuild();
            else if (currentTab == TAB_SETTINGS) buildScreen();
        }
    }

    // ---------------------------------------------------------------- screens

    private void buildScreen() {
        readings.clear();
        docsMessage = null;
        settingsDevices = null;
        transferProgress = null;
        documentsContainer = null;
        docsCount = null;
        connectionTitle = null;
        riderNameInput = null;
        replyInput = null;
        alertsCard = null;
        navCard = null;
        shownAlerts = "";
        shownNavigation = "";
        if (currentFragment != null) hideFragment();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setFitsSystemWindows(true); // Android 15 and later draw behind the system bars

        fragmentContainer = new android.widget.FrameLayout(this);
        fragmentContainer.setId(View.generateViewId());
        fragmentContainer.setVisibility(View.GONE);
        root.addView(fragmentContainer, new LinearLayout.LayoutParams(-1, -1));

        // The tabbed area: a scrolling content pane above a fixed bottom-navigation bar.
        mainColumn = new LinearLayout(this);
        mainColumn.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(14), dp(10), dp(14), dp(18));
        scroll.addView(content);
        mainColumn.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        navBar = buildNavBar();
        mainColumn.addView(navBar, new LinearLayout.LayoutParams(-1, -2));
        root.addView(mainColumn, new LinearLayout.LayoutParams(-1, -1));
        setContentView(root);

        if (showingDocs) buildDocsPage();
        else switch (currentTab) {
            case TAB_ADVANCED: buildAdvancedTab(); break;
            case TAB_SETTINGS: buildSettingsPage(); break;
            default: buildDashboardTab();
        }
        updateBack();
        refreshAll();
    }

    /** The three-tab bottom navigation bar, styled like the layout mockup. */
    private LinearLayout buildNavBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(Color.rgb(12, 13, 16));
        bar.setPadding(0, dp(7), 0, dp(9));
        GradientDrawable topLine = new GradientDrawable();
        topLine.setColor(Color.rgb(12, 13, 16));
        topLine.setStroke(dp(1), BORDER);
        bar.setBackground(topLine);
        int[] icons = {R.drawable.ic_tab_dashboard, R.drawable.ic_tab_advanced, R.drawable.ic_tab_settings};
        String[] labels = {"Dashboard", "Advanced", "Settings"};
        for (int i = 0; i < labels.length; i++) {
            final int tab = i;
            boolean active = !showingDocs && currentTab == i;
            int tint = active ? LIME : FAINT;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setPadding(0, dp(4), 0, dp(2));
            ImageView icon = new ImageView(this);
            icon.setImageResource(icons[i]);
            icon.setColorFilter(tint);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(22), dp(22));
            ip.gravity = Gravity.CENTER;
            item.addView(icon, ip);
            TextView label = text(labels[i], 10, tint, active);
            label.setGravity(Gravity.CENTER);
            label.setPadding(0, dp(4), 0, 0);
            item.addView(label);
            item.setOnClickListener(v -> switchTab(tab));
            bar.addView(item, new LinearLayout.LayoutParams(0, -2, 1));
        }
        return bar;
    }

    void showScreen(Fragment fragment) {
        currentFragment = fragment;
        FragmentTransaction ft = getSupportFragmentManager().beginTransaction();
        ft.replace(fragmentContainer.getId(), fragment);
        ft.commitAllowingStateLoss();
        fragmentContainer.setVisibility(View.VISIBLE);
        mainColumn.setVisibility(View.GONE);
        updateBack();
    }

    private void hideFragment() {
        boolean wasDashboard = currentFragment instanceof DashboardFragment;
        FragmentTransaction ft = getSupportFragmentManager().beginTransaction();
        ft.remove(currentFragment);
        currentFragment = null;
        ft.commitAllowingStateLoss();
        fragmentContainer.setVisibility(View.GONE);
        mainColumn.setVisibility(View.VISIBLE);
        updateBack();
        if (wasDashboard) buildScreen();
    }

    // ---------------------------------------------------------------- tab: DASHBOARD (live view)

    private void buildDashboardTab() {
        LinearLayout top = row();
        TextView title = text("RTR Link", 20, Color.WHITE, true);
        top.addView(title, new LinearLayout.LayoutParams(0, dp(40), 1));
        TextView sos = text("SOS", 14, Color.WHITE, true);
        sos.setGravity(Gravity.CENTER);
        sos.setBackground(ui.fill(DANGER, 18));
        sos.setOnClickListener(v -> showScreen(new SosFragment()));
        top.addView(sos, new LinearLayout.LayoutParams(dp(68), dp(36)));
        LinearLayout.LayoutParams topParams = new LinearLayout.LayoutParams(-1, -2);
        topParams.bottomMargin = dp(6);
        content.addView(top, topParams);

        addHeroDashboard();

        alertsCard = card();
        alertsCard.setVisibility(View.GONE);
        content.addView(alertsCard);
        navCard = card();
        navCard.setVisibility(View.GONE);
        content.addView(navCard);

        addSectionLabel("QUICK ACTIONS");
        LinearLayout quick = row();
        Button pre = button("Pre-ride check");
        pre.setOnClickListener(v -> showScreen(new PreRideFragment()));
        Button parked = button("Last parked");
        parked.setOnClickListener(v -> showScreen(new ParkedFragment()));
        quick.addView(pre, new LinearLayout.LayoutParams(0, -2, 1));
        quick.addView(new View(this), new LinearLayout.LayoutParams(dp(8), 1));
        quick.addView(parked, new LinearLayout.LayoutParams(0, -2, 1));
        content.addView(quick);

        addTiles("RIDE OVERVIEW", "speedKph:speedometer", "engineRPM:engine", "odometerKm:road", "fuelPercent:fuel", "gear:gear", "rideModeCode:mode",
                "turnSignalCode:signal", "throttlePercent:bolt", "averageSpeedKph:chart", "zeroTo60Seconds:timer", "topSpeedKph:gauge", "sideStandStatus:stand");
        addTiles("TRIP A AND RANGE", "tripDistanceKm:road", "tripTime:timer", "tripMileageKmpl:fuel", "cruisingRangeKm:fuel", "mileageKmpl:fuel", "averageMileageKmpl:chart", "tripFuelL:fuel");
        addTiles("PERFORMANCE THIS RIDE", "leanAngleDeg:chart", "wheelieAngleDeg:chart", "torqueNm:bolt", "accelerationG:bolt", "maxAccelerationG:bolt", "maxDecelerationG:stand", "sessionZeroTo60:timer", "sessionZeroTo100:timer");
        Button reset = button("Reset performance");
        reset.setOnClickListener(v -> { if (bike != null) { bike.metrics().reset(); showToast("Performance figures reset"); } });
        content.addView(reset);
        addTiles("LAP TIMER", "lapNumber:timer", "lapTime:timer", "bestLapNumber:timer", "bestLapTime:timer");
        addTiles("BIKE HEALTH", "engineTemperatureC:engine", "batteryVoltage:bolt", "frontTyrePsi:gauge", "rearTyrePsi:gauge");
        addTiles("CONTROLS AND BIKE SETTINGS", "brakeOn:stand", "engineStopSwitch:engine", "displayBrightness:gauge", "bikeSpeedLimit:speedometer");
        addTiles("AROUND YOU", "placeName:road", "altitudeM:chart", "weatherText:gauge");
    }

    // ---------------------------------------------------------------- tab: ADVANCED (OBD + detailed)

    private void buildAdvancedTab() {
        addBikeInfoHeader();

        addSectionLabel("ENGINE AND DIAGNOSTICS");
        ui.link(content, "Engine OBD", "Live engine data and fault codes over an ELM327", v -> showScreen(new ObdFragment()));
        ui.link(content, "All bike data", "Every value the bike sends, live", v -> showScreen(new BikeDataFragment()));
        ui.link(content, "Bike data log", settings.on(AppSettings.RECORD_FRAMES) ? "Records while connected" : "Off", v -> showScreen(new BikeLogFragment()));

        addSectionLabel("BIKE");
        ui.link(content, "Tyre pressure", "Live values, limits and history", v -> showScreen(new TyreFragment()));
        ui.link(content, "Service", "Due date, history, warranty and mileage", v -> showScreen(new ServiceReminderFragment()));
        ui.link(content, "Vehicle information", "Chassis and registration numbers", v -> showScreen(new VehicleInfoFragment()));

        addSectionLabel("SAFETY");
        ui.link(content, "Alerts", "Overspeed, fuel, side stand, breaks and more", v -> showScreen(new AlertsFragment()));
        ui.link(content, "Crash detection", settings.on(AppSettings.CRASH_DETECTION) ? "On" : "Off", v -> showScreen(new CrashAlertConfigFragment()));

        addSectionLabel("DOCUMENTS AND HELP");
        addDigiDocsLink();
        addGap(content, 8);
        ui.link(content, "Help", "Tutorial, owner's manual and riding tips", v -> showScreen(new HelpFragment()));
    }

    /** One card combining the bike render, connection, and the customisable dashboard. */
    private void addHeroDashboard() {
        LinearLayout heroCard = card();

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(10), dp(9), dp(10), dp(4));
        GradientDrawable wrapBg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] {Color.rgb(34, 36, 42), PANEL});
        wrapBg.setCornerRadius(dp(13));
        wrap.setBackground(wrapBg);

        LinearLayout head = row();
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        String bikeName = bike == null || bike.getPreferredName().isEmpty() ? "Apache RTR 310" : bike.getPreferredName();
        labels.addView(text(bikeName, 16, Color.WHITE, true));
        connectionTitle = text("● Not connected", 12, LIME, true);
        labels.addView(connectionTitle);
        head.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        connectionAction = button("Connect");
        connectionAction.setMinHeight(dp(38));
        connectionAction.setMinimumHeight(dp(38));
        connectionAction.setOnClickListener(v -> {
            if (bike == null) requestPermissionsAndStart();
            else if (bike.isConnected()) bike.disconnect();
            else bike.reconnect();
        });
        head.addView(connectionAction);
        wrap.addView(head);

        ImageView bikeImage = new ImageView(this);
        bikeImage.setImageResource(R.drawable.apache_rtr_310);
        bikeImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams imgParams = new LinearLayout.LayoutParams(-1, dp(120));
        imgParams.topMargin = dp(2);
        wrap.addView(bikeImage, imgParams);
        heroCard.addView(wrap);

        connectionText = text("Keep the bike nearby with ignition on.", 12, DIM, false);
        addGap(heroCard, 8);
        heroCard.addView(connectionText);
        notificationText = text("No telemetry yet", 11, Color.GRAY, false);
        heroCard.addView(notificationText);

        heroCard.addView(divider());

        // Customisable dashboard values, inside the same card.
        addDashboardValue(heroCard, WidgetCustomiser.chosen(settings, 0), 46);
        addDashboardValue(heroCard, WidgetCustomiser.chosen(settings, 1), 24);
        heroCard.addView(divider());
        LinearLayout columns = row();
        columns.setGravity(Gravity.TOP);
        for (int i = 2; i < 5; i++) {
            LinearLayout column = new LinearLayout(this);
            column.setOrientation(LinearLayout.VERTICAL);
            addDashboardValue(column, WidgetCustomiser.chosen(settings, i), 18);
            columns.addView(column, new LinearLayout.LayoutParams(0, -2, 1));
        }
        heroCard.addView(columns);
        heroCard.addView(divider());
        TextView edit = text("✎  Customise", 13, ORANGE, true);
        edit.setGravity(Gravity.CENTER);
        edit.setMinHeight(dp(40));
        edit.setPadding(0, dp(6), 0, dp(2));
        edit.setOnClickListener(v -> showScreen(new DashboardFragment()));
        heroCard.addView(edit);

        content.addView(heroCard);
    }

    /** Compact bike render with identity shown at the top of the Bike tab. */
    private void addBikeInfoHeader() {
        LinearLayout headerCard = card();
        LinearLayout r = row();
        ImageView img = new ImageView(this);
        img.setImageResource(R.drawable.apache_rtr_310);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        r.addView(img, new LinearLayout.LayoutParams(dp(120), dp(78)));
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        String bikeName = bike == null || bike.getPreferredName().isEmpty() ? "Apache RTR 310" : bike.getPreferredName();
        labels.addView(text(bikeName, 14, Color.WHITE, true));
        String odo = bike == null ? "" : bike.getTelemetry().get("odometerKm");
        labels.addView(text(odo == null || odo.isEmpty() ? "Connect to read odometer" : odo + " km", 12, Color.LTGRAY, false));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.leftMargin = dp(10);
        r.addView(labels, lp);
        headerCard.addView(r);
        content.addView(headerCard);
    }

    private View divider() {
        View d = new View(this);
        d.setBackgroundColor(BORDER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(1));
        lp.topMargin = dp(8);
        lp.bottomMargin = dp(8);
        d.setLayoutParams(lp);
        return d;
    }

    private void addDashboardValue(LinearLayout parent, String key, int size) {
        String[] metric = WidgetCustomiser.metric(key);
        TextView value = text("—", size, Color.WHITE, true);
        value.setGravity(Gravity.CENTER);
        value.setSingleLine(true);
        bind(key, value);
        TextView label = text((metric[1] + (metric[2].isEmpty() ? "" : " · " + metric[2])).toUpperCase(java.util.Locale.ENGLISH), 9, FAINT, true);
        label.setGravity(Gravity.CENTER);
        label.setLetterSpacing(0.06f);
        label.setPadding(0, dp(2), 0, dp(2));
        parent.addView(value);
        parent.addView(label);
    }

    /** Each entry is "telemetry key:symbol", laid out three tiles to a row. */
    private void addTiles(String title, String... entries) {
        addSectionLabel(title);
        for (int i = 0; i < entries.length; i += 3) {
            LinearLayout tileRow = row();
            tileRow.setGravity(Gravity.TOP);
            for (int j = i; j < i + 3; j++) {
                boolean leftMargin = j > i;
                if (j >= entries.length) {
                    LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, 1, 1);
                    if (leftMargin) sp.leftMargin = dp(8);
                    tileRow.addView(new View(this), sp);
                    continue;
                }
                String[] entry = entries[j].split(":");
                String[] metric = WidgetCustomiser.metric(entry[0]);
                addTelemetryTile(tileRow, new String[] {metric[0], metric[1], metric[2], entry[1]}, leftMargin);
            }
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.bottomMargin = dp(8);
            content.addView(tileRow, params);
        }
    }

    private void bind(String key, TextView view) { readings.add(new Reading(key, view)); }

    // ---------------------------------------------------------------- live updates

    private void refreshAll() {
        if (bike == null) return;
        boolean connected = bike.isConnected();
        if (connectionTitle != null) {
            boolean stale = bike.isLinkStale();
            connectionTitle.setText("● " + (!connected ? "Not connected" : stale ? "Connected, no data" : "Connected"));
            connectionTitle.setTextColor(connected && !stale ? LIME : Color.GRAY);
            connectionText.setText(stale ? "The bike stopped sending data. If this stays, disconnect and connect again." : bike.getConnectionMessage());
            notificationText.setText(bike.getNotificationCount() + " notifications received");
            connectionAction.setText(connected ? "Disconnect" : "Connect");
        }
        Map<String, String> values = bike.getTelemetry();
        if (!showEngineData && values.containsKey("engineLoadPercent")) {
            showEngineData = true;
            if (currentFragment == null && !showingDocs && currentTab != TAB_SETTINGS) { buildScreen(); return; }
        }
        String limit = connected ? values.get("bikeSpeedLimit") : null;
        if (limit != null && lastBikeLimit != null && !limit.equals(lastBikeLimit)) showToast("Speed limit on the bike: " + BikeFields.value(values, "bikeSpeedLimit"));
        lastBikeLimit = limit;
        for (Reading r : readings) r.view.setText(WidgetCustomiser.format(values, r.key));
        refreshAlerts();
        refreshNavigation();
        refreshDocumentsMessage();
        if (!connected) preRideShown = false;
        else if (!preRideShown && currentFragment == null && !showingDocs && currentTab != TAB_SETTINGS) {
            preRideShown = true;
            if (settings.on(AppSettings.PRE_RIDE) && AlertsEngine.number(values, "speedKph", 0) == 0) showScreen(new PreRideFragment());
        }
    }

    private void refreshAlerts() {
        if (alertsCard == null) return;
        List<AlertsEngine.Alert> active = bike.isConnected() ? bike.alerts().active() : Collections.emptyList();
        StringBuilder key = new StringBuilder();
        for (AlertsEngine.Alert a : active) key.append(a.title).append(a.detail);
        if (shownAlerts.contentEquals(key)) return;
        shownAlerts = key.toString();
        alertsCard.removeAllViews();
        alertsCard.setVisibility(active.isEmpty() ? View.GONE : View.VISIBLE);
        for (AlertsEngine.Alert a : active) {
            alertsCard.addView(text("⚠  " + a.title, 16, a.urgent ? Color.rgb(255, 110, 90) : ORANGE, true));
            ui.note(alertsCard, a.detail);
        }
    }

    private void refreshNavigation() {
        if (navCard == null) return;
        Map<String, String> data = bike.getNavigationData();
        String key = data.toString();
        if (shownNavigation.equals(key)) return;
        shownNavigation = key;
        navCard.removeAllViews();
        navCard.setVisibility(data.isEmpty() ? View.GONE : View.VISIBLE);
        if (data.isEmpty()) return;
        navCard.addView(text(data.get("navTurn") + " in " + data.get("navDistance"), 18, Color.WHITE, true));
        String road = data.get("navRoad");
        if (road != null && !road.isEmpty()) navCard.addView(text(road, 14, LIME, true));
        ui.note(navCard, data.get("navState") + " · " + data.get("navRemaining") + " and " + data.get("navMinutes") + " min left");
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

    // ---------------------------------------------------------------- settings

    private void saveSettings() {
        if (replyInput != null) settings.set(AppSettings.AUTO_REPLY_TEXT, replyInput.getText().toString().trim());
        if (bike == null) return;
        // The field stays empty when the page was drawn before the service was ready, so it must not be saved then.
        if (riderNameInput != null && settingsHadBike) bike.setRiderName(riderNameInput.getText().toString());
        bike.refreshFeatures();
    }

    private void buildSettingsPage() {
        settingsHadBike = bike != null;
        LinearLayout top = row();
        TextView title = text("Settings", 20, Color.WHITE, true);
        top.addView(title, new LinearLayout.LayoutParams(0, dp(44), 1));
        content.addView(top);

        String[] missing = missingPermissions();
        if (missing.length > 0) {
            LinearLayout allow = card();
            allow.addView(text("Some features need permission", 15, ORANGE, true));
            ui.note(allow, "Calls, contacts, SMS and location are only used for the features you switch on below.");
            ui.button(allow, "Allow", v -> askFor(missing));
            content.addView(allow);
        }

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


        addSectionLabel("CONNECTION");
        LinearLayout link = card();
        toggle(link, AppSettings.AUTO_CONNECT, "Connect automatically", "When off, use the Connect button on the home page.");
        toggle(link, AppSettings.START_ON_BOOT, "Start after the phone restarts", null);
        toggle(link, AppSettings.PRE_RIDE, "Show pre-ride check on connect", null);
        content.addView(link);

        addSectionLabel("CALLS AND MESSAGES");
        LinearLayout phone = card();
        toggle(phone, AppSettings.SHOW_CALLS, "Caller name on the bike", null,
                Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS);
        toggle(phone, AppSettings.HANDLEBAR_CALLS, "Answer or reject from the handlebar", null,
                Manifest.permission.READ_PHONE_STATE, Manifest.permission.ANSWER_PHONE_CALLS);
        toggle(phone, AppSettings.DND, "Do not disturb", "Rejects calls while you ride.",
                Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.ANSWER_PHONE_CALLS);
        toggle(phone, AppSettings.AUTO_REPLY, "Auto-reply by SMS", "Sent to callers you miss or reject while riding, at most once every 10 minutes per number. Your operator may charge for SMS.",
                Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.SEND_SMS);
        replyInput = ui.input(phone, "Auto-reply message", settings.text(AppSettings.AUTO_REPLY_TEXT, AppSettings.DEFAULT_REPLY));
        toggle(phone, AppSettings.SHOW_SMS, "SMS sender on the bike", "Only the sender is shown, never the message.",
                Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_CONTACTS);
        content.addView(phone);

        addSectionLabel("BIKE DISPLAY");
        LinearLayout display = card();
        ui.toggle(display, "Song details", "Needs notification access.", settings.on(AppSettings.SHOW_MUSIC), on -> {
            settings.set(AppSettings.SHOW_MUSIC, on);
            if (on && !hasNotificationAccess()) openNotificationAccessSettings();
        });
        toggle(display, AppSettings.SHOW_PLACE, "Place name", "Shows the area you are in when no route is active.",
                Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION);
        toggle(display, AppSettings.WEATHER, "Weather on the home page", "Sends your position, rounded to about 1 km, to open-meteo.com.",
                Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION);
        content.addView(display);

        addSectionLabel("TURN-BY-TURN NAVIGATION");
        LinearLayout nav = card();
        boolean access = hasNotificationAccess();
        nav.addView(text(access ? "Notification access is on" : "Notification access is off", 13, access ? LIME : ORANGE, true));
        ui.toggle(nav, "Send Google Maps turns to the bike", "Works with Google Maps in English.", settings.on(AppSettings.NAV_ENABLED), on -> {
            settings.set(AppSettings.NAV_ENABLED, on);
            if (on && !hasNotificationAccess()) openNotificationAccessSettings();
        });
        ui.button(nav, "Open notification access", v -> openNotificationAccessSettings());
        ui.note(nav, "If Android says the setting is restricted, open the phone's app settings for RTR Link, tap the three dots and allow restricted settings.");
        ui.button(nav, "Navigation diagnostics", v -> showNavDiagnostics());
        ui.button(nav, "Test an arrow on the bike", v -> chooseArrowTest());
        content.addView(nav);

        if (bike != null) {
            addSectionLabel("SESSION LOG");
            LinearLayout logCard = card();
            logCard.addView(text(bike.getSessionLogPath(), 11, Color.LTGRAY, false));
            content.addView(logCard);
        }
        renderSettingsDevices();
    }

    private void toggle(LinearLayout parent, String key, String label, String detail, String... permissions) {
        ui.toggle(parent, label, detail, settings.on(key), on -> {
            settings.set(key, on);
            if (on && permissions.length > 0) askFor(permissions);
            else if (bike != null) bike.refreshFeatures();
        });
    }

    private boolean hasNotificationAccess() {
        String enabled = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        return enabled != null && enabled.contains(getPackageName() + "/");
    }

    /** Shows why Google Maps turns are or aren't reaching the bike. */
    private void showNavDiagnostics() {
        StringBuilder s = new StringBuilder();
        boolean access = hasNotificationAccess();
        s.append("Notification access: ").append(access ? "GRANTED" : "NOT GRANTED").append("\n");
        if (!access) s.append("\nAndroid has not given RTR Link permission to read notifications, so no Google Maps turn can be seen. Tap \"Open notification access\" and enable RTR Link.\n");
        NavNotificationListener nav = BikeBleService.getNavListener();
        s.append("Listener running: ").append(nav != null ? "yes" : "no").append("\n\n");
        if (nav != null) s.append(nav.debugSnapshot());
        else if (access) s.append("The notification listener has not started. Toggle notification access off and on, or restart the phone.");
        new AlertDialog.Builder(this).setTitle("Navigation diagnostics")
                .setMessage(s.toString())
                .setPositiveButton("Refresh", (d, w) -> showNavDiagnostics())
                .setNeutralButton("Copy", (d, w) -> {
                    android.content.ClipboardManager c = (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (c != null) c.setPrimaryClip(android.content.ClipData.newPlainText("RTR Link navigation", s.toString()));
                    showToast("Copied");
                })
                .setNegativeButton("Close", null).show();
    }

    /** Sends one arrow so the rider can compare it with the cluster. */
    private void chooseArrowTest() {
        BikeProtocol.Maneuver[] all = BikeProtocol.Maneuver.values();
        String[] labels = new String[all.length + 1];
        for (int i = 0; i < all.length; i++) labels[i] = all[i].label + "  (" + all[i].code + ")";
        labels[all.length] = "Clear the display";
        new AlertDialog.Builder(this).setTitle("Send which arrow?").setItems(labels, (d, which) -> {
            if (bike == null || !bike.isConnected()) { showToast("Connect to the bike first"); return; }
            byte[] frame = which == all.length ? BikeProtocol.navigationFrame(BikeProtocol.NavState.CLEAR, null, 0, 0, 0)
                    : BikeProtocol.navigationFrame(BikeProtocol.NavState.ACTIVE, all[which], 150, 5000, 30);
            bike.sendFrameDirect(frame, "arrow_test_0x4E");
            showToast("Sent: " + labels[which]);
            chooseArrowTest();
        }).setNegativeButton("Close", null).show();
    }

    // ---------------------------------------------------------------- tutorial

    private static final String[][] TUTORIAL = {
            {"Welcome to RTR Link", "This app connects to your RTR 310 by Bluetooth. Turn the ignition on and keep the phone near the bike.\n\nClose TVS Connect first. The bike talks to one app at a time."},
            {"On the bike's display", "RTR Link shows the caller, the song, the place you are in and Google Maps turns. Choose what you want in Settings."},
            {"On your phone", "The home page shows live data. Tap Customise to choose the five readings at the top. Tap Tools for tyres, service, parking and documents."},
            {"Stay safe", "Set everything up before you ride. Alerts and crash detection are helpers and can fail. Always trust the bike's own warnings."}};

    void showTutorial() { showTutorial(0); }

    private void showTutorial(int page) {
        boolean last = page == TUTORIAL.length - 1;
        new AlertDialog.Builder(this).setTitle(TUTORIAL[page][0]).setMessage(TUTORIAL[page][1]).setCancelable(false)
                .setNegativeButton(last ? null : "Skip", (d, w) -> endTutorial())
                .setPositiveButton(last ? "Start" : "Next", (d, w) -> { if (last) endTutorial(); else showTutorial(page + 1); })
                .show();
    }

    private void endTutorial() {
        settings.set(AppSettings.TUTORIAL_SEEN, true);
        promptRiderNameThenPermissions();
    }

    /** First run: ask the rider's name, save it, then request every permission the app can use. */
    private void promptRiderNameThenPermissions() {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("Your name");
        input.setHintTextColor(Color.GRAY);
        input.setTextColor(Color.WHITE);
        input.setTextSize(16);
        String current = getSharedPreferences(AppSettings.FILE, MODE_PRIVATE).getString("rider_name", "");
        if (!current.isEmpty() && !"Rider".equals(current)) input.setText(current);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setPadding(dp(24), dp(8), dp(24), dp(0));
        wrap.addView(input, new LinearLayout.LayoutParams(-1, -2));
        new AlertDialog.Builder(this)
                .setTitle("What's your name, rider?")
                .setMessage("It appears on the bike's display and in the welcome message. You can change it any time in Settings.")
                .setView(wrap)
                .setCancelable(false)
                .setPositiveButton("Continue", (d, w) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) name = "Rider";
                    getSharedPreferences(AppSettings.FILE, MODE_PRIVATE).edit().putString("rider_name", name).apply();
                    if (bike != null) bike.setRiderName(name);
                    requestAllPermissionsAndStart();
                })
                .show();
    }

    /** Requests the full set of permissions the app's features can use, in one prompt. */
    private void requestAllPermissionsAndStart() {
        List<String> all = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) {
            all.add(Manifest.permission.BLUETOOTH_SCAN);
            all.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        if (Build.VERSION.SDK_INT >= 33) all.add(Manifest.permission.POST_NOTIFICATIONS);
        all.add(Manifest.permission.ACCESS_FINE_LOCATION);
        all.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        all.add(Manifest.permission.READ_PHONE_STATE);
        all.add(Manifest.permission.READ_CALL_LOG);
        all.add(Manifest.permission.READ_CONTACTS);
        all.add(Manifest.permission.ANSWER_PHONE_CALLS);
        all.add(Manifest.permission.SEND_SMS);
        all.add(Manifest.permission.RECEIVE_SMS);
        all.removeIf(p -> PhoneIntegration.has(this, p));
        if (all.isEmpty()) startConnectionService();
        else requestPermissions(all.toArray(new String[0]), REQUEST_PERMISSIONS);
    }

    // ---------------------------------------------------------------- documents

    private void buildDocsPage() {
        LinearLayout top = row();
        TextView back = text("‹  Back", 14, ORANGE, true);
        back.setGravity(Gravity.CENTER_VERTICAL);
        back.setOnClickListener(v -> { showingDocs = false; buildScreen(); });
        top.addView(back, new LinearLayout.LayoutParams(dp(90), dp(44)));
        TextView title = text("Digi Docs", 18, Color.WHITE, true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(title, new LinearLayout.LayoutParams(0, dp(44), 1));
        content.addView(top);
        buildDocumentsSection();
    }

    private void buildDocumentsSection() {
        addSectionLabel("DOCUMENT");
        LinearLayout documentCard = card();
        TextView explainer = text("Choose a photo for the bike display. It is resized to the 5:3 transfer canvas.", 12, DIM, false);
        documentCard.addView(explainer);
        ui.button(documentCard, "Choose document image", v -> chooseImage());
        ui.button(documentCard, "Take a photo", v -> takePhoto());
        content.addView(documentCard);

        addSectionLabel("BIKE TRANSFER");
        LinearLayout transferCard = card();
        transferCard.addView(text("Connect the bike, turn the ignition on and stay still. Choose a slot, then tap Send on a saved document.", 12, Color.LTGRAY, false));
        transferCard.addView(text("SLOT", 10, FAINT, true));
        LinearLayout slotRow = row();
        final TextView[] pills = new TextView[3];
        for (int i = 0; i < 3; i++) {
            final int slot = i + 1;
            TextView pill = text("Slot " + slot, 13, Color.WHITE, true);
            pill.setGravity(Gravity.CENTER);
            pill.setMinHeight(dp(42));
            styleSlotPill(pill, slot == selectedSlot);
            pill.setOnClickListener(v -> {
                selectedSlot = slot;
                for (int j = 0; j < 3; j++) styleSlotPill(pills[j], (j + 1) == selectedSlot);
            });
            pills[i] = pill;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            if (i > 0) lp.leftMargin = dp(8);
            slotRow.addView(pill, lp);
        }
        LinearLayout.LayoutParams slotRowParams = new LinearLayout.LayoutParams(-1, -2);
        slotRowParams.topMargin = dp(6);
        slotRowParams.bottomMargin = dp(4);
        transferCard.addView(slotRow, slotRowParams);
        transferProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        transferProgress.setMax(100);
        transferProgress.setVisibility(View.GONE);
        transferCard.addView(transferProgress, new LinearLayout.LayoutParams(-1, dp(6)));
        docsMessage = text("", 12, DIM, false);
        transferCard.addView(docsMessage);
        ui.button(transferCard, "Delete this slot from the bike", v -> confirmDeleteFromBike());
        content.addView(transferCard);

        addSectionLabel("SAVED DOCUMENTS");
        LinearLayout savedCard = card();
        documentsContainer = new LinearLayout(this);
        documentsContainer.setOrientation(LinearLayout.VERTICAL);
        savedCard.addView(documentsContainer);
        content.addView(savedCard);
        refreshDocuments();
    }


    private File photoFile() { return new File(new File(getCacheDir(), "camera"), "document.jpg"); }
    private Uri photoUri() { return FileProvider.getUriForFile(this, getPackageName() + ".files", photoFile()); }

    private void takePhoto() {
        try {
            File folder = photoFile().getParentFile();
            if (folder != null && !folder.exists() && !folder.mkdirs()) throw new IllegalStateException("no space");
            Intent intent = new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE)
                    .putExtra(android.provider.MediaStore.EXTRA_OUTPUT, photoUri())
                    .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(intent, REQUEST_PHOTO);
        } catch (RuntimeException e) { showToast("Could not open the camera"); }
    }

    private void confirmDeleteFromBike() {
        if (bike == null) { showToast("Connect to the bike first"); return; }
        int slot = selectedSlot;
        new AlertDialog.Builder(this).setTitle("Delete slot " + slot + " from the bike?")
                .setMessage("The document is removed from the bike's display. Copies on this phone stay.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (d, w) -> { if (bike != null) bike.deleteFromBike(slot, "Document " + slot); }).show();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK) return;
        if (requestCode == REQUEST_PHOTO) { cropDocument(photoUri(), "Document"); return; }
        if (data == null || data.getData() == null) return;
        if (requestCode == REQUEST_IMAGE) cropDocument(data.getData(), queryDisplayName(data.getData()));
        else if (requestCode == HelpFragment.PICK_MANUAL && currentFragment instanceof HelpFragment) ((HelpFragment) currentFragment).onManualPicked(data.getData());
    }

    private void cropDocument(Uri uri, String suggested) {
        try {
            Bitmap bitmap = decodeImage(uri);
            if (bitmap == null) throw new IllegalArgumentException("Image could not be decoded");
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
        finally { photoFile().delete(); } // the full photo is not kept, only the cropped copy
    }

    // ---------------------------------------------------------------- helpers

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

    /** A compact, centred telemetry tile (value · unit · name), three to a row. */
    private void addTelemetryTile(LinearLayout parent, String[] spec, boolean leftMargin) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER_HORIZONTAL);
        tile.setPadding(dp(6), dp(11), dp(6), dp(11));
        tile.setBackground(roundDrawable(PANEL2, 12));

        LinearLayout valueLine = new LinearLayout(this);
        valueLine.setOrientation(LinearLayout.HORIZONTAL);
        valueLine.setGravity(Gravity.CENTER);
        TextView value = text("—", 17, Color.WHITE, true);
        value.setSingleLine(true);
        bind(spec[0], value);
        valueLine.addView(value);
        if (!spec[2].isEmpty()) {
            TextView unit = text(spec[2], 9, DIM, false);
            LinearLayout.LayoutParams up = new LinearLayout.LayoutParams(-2, -2);
            up.leftMargin = dp(2);
            unit.setPadding(0, dp(4), 0, 0);
            valueLine.addView(unit, up);
        }
        tile.addView(valueLine);

        TextView label = text(spec[1].toUpperCase(java.util.Locale.ENGLISH), 9, FAINT, true);
        label.setGravity(Gravity.CENTER);
        label.setLetterSpacing(0.04f);
        label.setPadding(0, dp(5), 0, 0);
        label.setSingleLine(true);
        tile.addView(label);

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        if (leftMargin) params.leftMargin = dp(8);
        parent.addView(tile, params);
    }

    private void addDigiDocsLink() {
        docsCount = ui.link(content, "Digi Docs", documents.size() + " saved on this phone", v -> { showingDocs = true; buildScreen(); });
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
            send.setMinHeight(dp(40));
            send.setMinimumHeight(dp(40));
            send.setOnClickListener(v -> sendSavedDocument(doc));
            LinearLayout.LayoutParams sendParams = new LinearLayout.LayoutParams(-2, -2);
            sendParams.leftMargin = dp(8);
            row.addView(send, sendParams);
            TextView delete = text("Delete", 13, ACCENT, true);
            delete.setGravity(Gravity.CENTER);
            delete.setPadding(dp(12), dp(10), dp(6), dp(10));
            delete.setOnClickListener(v -> deleteDocument(doc));
            row.addView(delete);
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
            rowParams.bottomMargin = dp(10);
            documentsContainer.addView(row, rowParams);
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
            bike.sendDocument(bitmap, doc.name, selectedSlot);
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

    private void refreshDocumentsMessage() {
        if (docsMessage == null || bike == null) return;
        docsMessage.setText(bike.getTransferMessage());
        if (transferProgress != null) {
            transferProgress.setVisibility(bike.isTransferActive() ? View.VISIBLE : View.GONE);
            transferProgress.setProgress(bike.getTransferProgress());
        }
    }

    private void openNotificationAccessSettings() {
        try {
            Intent intent = new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS");
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "Could not open Notification access settings", Toast.LENGTH_SHORT).show();
        }
    }

    private void addSectionLabel(String value) {
        TextView label = text(value.toUpperCase(java.util.Locale.ENGLISH), 11, FAINT, true);
        label.setLetterSpacing(0.14f);
        label.setPadding(dp(4), dp(18), dp(4), dp(8));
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
        button.setAllCaps(false);
        button.setTextColor(Color.WHITE);
        button.setTypeface(null, android.graphics.Typeface.BOLD);
        button.setTextSize(14);
        button.setBackground(ui.fill(ORANGE, 12));
        button.setStateListAnimator(null);
        button.setElevation(0);
        button.setMinHeight(dp(46));
        button.setMinimumHeight(dp(46));
        button.setPadding(dp(18), dp(10), dp(18), dp(10));
        return button;
    }

    private void styleCard(View view, int radiusDp) {
        view.setBackground(roundDrawable(PANEL, radiusDp));
    }

    private GradientDrawable roundDrawable(int color, int radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radiusDp));
        shape.setStroke(dp(1), BORDER);
        return shape;
    }

    /** A segmented-control pill: filled accent when selected, outlined panel when not. */
    private void styleSlotPill(TextView pill, boolean selected) {
        pill.setBackground(selected ? ui.fill(ACCENT, 11) : roundDrawable(PANEL2, 11));
        pill.setTextColor(selected ? Color.WHITE : DIM);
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


    private static final class SavedDocument {
        final String name;
        final String fileName;
        SavedDocument(String name, String fileName) { this.name = name; this.fileName = fileName; }
    }

    BikeBleService getBikeService() { return bike; }

    /** Shared OBD link, kept across screens within the activity. */
    ObdConnection obd() { if (obd == null) obd = new ObdConnection(); return obd; }
}
