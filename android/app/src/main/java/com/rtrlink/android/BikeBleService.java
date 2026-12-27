package com.rtrlink.android;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.media.AudioManager;
import android.view.KeyEvent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.os.BatteryManager;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelUuid;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class BikeBleService extends Service implements PhoneIntegration.Host, LocationLink.Listener, CrashGuard.Rider {
    public interface Listener {
        void onBikeUpdated();
        void onDevicesUpdated();
        void onTransferUpdated();
    }

    public static final class DeviceInfo {
        public final String name;
        public final String address;
        public final int rssi;
        DeviceInfo(String name, String address, int rssi) {
            this.name = name;
            this.address = address;
            this.rssi = rssi;
        }
    }

    public final class LocalBinder extends Binder {
        public BikeBleService getService() { return BikeBleService.this; }
    }

    private static final String TAG = "RTR Link BLE";
    private static final String PREFS = "rtr_link_settings";
    private static final String PREF_BIKE_ADDRESS = "preferred_bike_address";
    private static final String PREF_BIKE_NAME = "preferred_bike_name";
    private static final String PREF_RIDER_NAME = "rider_name";
    private static final String PREF_MUSIC_ENTER = "music_action_enter_double";
    private static final String PREF_MUSIC_BACK = "music_action_back_double";
    private static final String PREF_MUSIC_DOWN = "music_action_down_double";
    private static final int NOTIFICATION_ID = 310;

    private final IBinder binder = new LocalBinder();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private Runnable welcomeClearTask;
    private final ExecutorService writes = Executors.newSingleThreadExecutor();
    private final CopyOnWriteArraySet<Listener> listeners = new CopyOnWriteArraySet<>();
    private final List<DeviceInfo> devices = new ArrayList<>();
    private final java.util.concurrent.ConcurrentHashMap<String, String> telemetry = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<Integer, byte[]> lastLoggedPayloadByFrame = new HashMap<>();
    private final Object writeLock = new Object();
    private final Object ackLock = new Object();

    private BluetoothAdapter adapter;
    private BluetoothLeScanner scanner;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic writeCharacteristic;
    private String connectedName = "";
    private String connectedAddress = "";
    private String connectionMessage = "Starting Bluetooth…";
    private String riderName = "Rider";
    private String preferredAddress = "";
    private String preferredName = "";
    private boolean connected;
    private boolean scanning;
    private boolean manualScanning;
    private boolean wantsConnection = true;
    private boolean connectOnce; // the rider tapped Connect while auto-connect is off
    private boolean phoneSessionStarted;
    private boolean transferActive;
    private long lastStatusWriteAt;
    private int notificationCount;
    private int latestAckFrame;
    private int latestAckStatus;
    private int latestAckRequest;
    private int resendFrom;
    private int transferProgress;
    private int negotiatedMtu = 23;
    private boolean serviceDiscoveryStarted;
    private String transferMessage = "";
    private int lastTransferNotificationProgress = -1;
    private CountDownLatch writeLatch;
    private int lastWriteStatus = BluetoothGatt.GATT_FAILURE;
    private FileWriter sessionWriter;
    private FrameRecorder recorder;
    private long lastGpsFixTime;
    private String sessionLogPath = "";
    private int lastMusicCommand = -1;
    private long lastMusicCommandAt;

    private AppSettings settings;
    private AppDatabase database;
    private PhoneIntegration phone;
    private MusicLink music;
    private LocationLink location;
    private CrashGuard crash;
    private RideAlerts alerts;
    private Speaker speaker;
    private Focus focus;
    private final RideMetrics metrics = new RideMetrics();
    private final LinkHealthWatchdog watchdog = new LinkHealthWatchdog();
    private final Map<String, Long> tyreSavedAt = new HashMap<>();
    private boolean ignitionWasOff;
    private String sentPlace = "";

    // Static reference to the navigation listener (set by the listener on creation)
    private static NavNotificationListener navListener;
    // Static reference to the current service instance (for accessing connected state from static methods)
    private static BikeBleService instance;

    static void setNavListener(NavNotificationListener listener) {
        navListener = listener;
        // If bike is already connected, give the new listener the service reference immediately
        // This handles the case where NotificationListenerService gets disconnected/reconnected by the system
        if (listener != null && instance != null && instance.connected) {
            listener.setBleService(instance);
        }
    }

    static NavNotificationListener getNavListener() {
        return navListener;
    }

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override public void onScanResult(int callbackType, ScanResult result) {
            BluetoothDevice device = result.getDevice();
            String address = device.getAddress();
            String name;
            try { name = device.getName(); } catch (SecurityException e) { name = null; }
            if (name == null || name.trim().isEmpty()) name = "TVS bike";
            rememberDevice(new DeviceInfo(name, address, result.getRssi()));
            log("device_discovered", mapOf("name", name, "rssi_dbm", result.getRssi()));
            if (!manualScanning && (connectOnce || settings.on(AppSettings.AUTO_CONNECT)) && !connected && gatt == null && (preferredAddress.isEmpty() || preferredAddress.equals(address))) {
                preferredAddress = address;
                preferredName = name;
                getPrefs().edit().putString(PREF_BIKE_ADDRESS, address).putString(PREF_BIKE_NAME, name).apply();
                connect(device, name);
            }
        }

        @Override public void onScanFailed(int errorCode) {
            scanning = false;
            connectionMessage = "BLE scan failed (" + errorCode + "). Tap Scan to retry.";
            log("scan_failed", mapOf("error_code", errorCode));
            notifyBikeUpdated();
        }
    };

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt callbackGatt, int status, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                connected = true;
                connectionMessage = "Connected. Discovering bike service…";
                log("gatt_connected", mapOf("name", connectedName, "status", status));
                mainHandler.post(BikeBleService.this::startOngoingNotification);
                notifyBikeUpdated();

                // Give NavNotificationListener the BLE service reference so it can detect bike model
                // and send navigation frames in the correct format (0x6D for Apache)
                if (navListener != null) {
                    navListener.setBleService(BikeBleService.this);
                }

                negotiatedMtu = 23;
                serviceDiscoveryStarted = false;
                boolean mtuRequestStarted = false;
                try { mtuRequestStarted = callbackGatt.requestMtu(185); }
                catch (SecurityException e) { log("mtu_request_denied", mapOf("error", e.getMessage())); }
                log("mtu_request", mapOf("requested", 185, "started", mtuRequestStarted));
                if (!mtuRequestStarted) discoverBikeServices(callbackGatt);
            } else {
                boolean wasConnected = connected;
                connected = false;
                phoneSessionStarted = false;
                writeCharacteristic = null;
                connectionMessage = status == BluetoothGatt.GATT_SUCCESS ? "Bike disconnected" : "BLE disconnected (" + status + ")";
                log("gatt_disconnected", mapOf("status", status, "new_state", newState));
                mainHandler.post(BikeBleService.this::startOngoingNotification);
                if (wasConnected) mainHandler.post(BikeBleService.this::onBikeDisconnected);
                notifyBikeUpdated();
                closeGatt(callbackGatt);

                // Clear navigation listener's service reference
                if (navListener != null) {
                    navListener.setBleService(null);
                }

                if (wantsConnection && settings.on(AppSettings.AUTO_CONNECT)) mainHandler.postDelayed(this::restartScan, 1800);
            }
        }

        @Override public void onMtuChanged(BluetoothGatt callbackGatt, int mtu, int status) {
            if (status == BluetoothGatt.GATT_SUCCESS) negotiatedMtu = mtu;
            log("mtu_negotiated", mapOf("mtu", mtu, "status", status, "write_payload_limit", Math.max(0, negotiatedMtu - 3)));
            discoverBikeServices(callbackGatt);
        }

        private void discoverBikeServices(BluetoothGatt callbackGatt) {
            if (serviceDiscoveryStarted) return;
            serviceDiscoveryStarted = true;
            try {
                if (!callbackGatt.discoverServices()) {
                    connectionMessage = "Could not start bike service discovery";
                    notifyBikeUpdated();
                }
            } catch (SecurityException e) {
                log("service_discovery_denied", mapOf("error", e.getMessage()));
            }
        }

        @Override public void onServicesDiscovered(BluetoothGatt callbackGatt, int status) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                connectionMessage = "Could not discover bike services";
                notifyBikeUpdated();
                return;
            }
            BluetoothGattService service = callbackGatt.getService(java.util.UUID.fromString(BikeProtocol.SERVICE_UUID));
            BluetoothGattCharacteristic notifyCharacteristic = service == null ? null
                    : service.getCharacteristic(java.util.UUID.fromString(BikeProtocol.NOTIFY_UUID));
            writeCharacteristic = service == null ? null
                    : service.getCharacteristic(java.util.UUID.fromString(BikeProtocol.WRITE_UUID));
            if (notifyCharacteristic == null || writeCharacteristic == null) {
                connectionMessage = "Bike BLE characteristics were not found";
                log("characteristics_missing", mapOf("service_found", service != null));
                notifyBikeUpdated();
                return;
            }
            try {
                callbackGatt.setCharacteristicNotification(notifyCharacteristic, true);
                BluetoothGattDescriptor cccd = notifyCharacteristic.getDescriptor(java.util.UUID.fromString(BikeProtocol.CCCD_UUID));
                if (cccd == null) {
                    connectionMessage = "Notification descriptor missing";
                    notifyBikeUpdated();
                    return;
                }
                cccd.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                callbackGatt.writeDescriptor(cccd);
                connectionMessage = "Subscribing to bike telemetry…";
                log("notification_subscription_requested", mapOf("characteristic", BikeProtocol.NOTIFY_UUID));
            } catch (SecurityException e) {
                connectionMessage = "Bluetooth permission was denied";
                log("notification_setup_failed", mapOf("error", e.getMessage()));
                notifyBikeUpdated();
            }
        }

        @Override public void onDescriptorWrite(BluetoothGatt callbackGatt, BluetoothGattDescriptor descriptor, int status) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                connectionMessage = "Connected · listening for telemetry";
                log("notification_subscription_active", mapOf("status", status));
                notifyBikeUpdated();
                beginPhoneSession();

                // Give the navigation listener a reference to this service for sending frames
                if (navListener != null) {
                    navListener.setBleService(BikeBleService.this);
                }
            } else {
                connectionMessage = "Could not subscribe to telemetry (" + status + ")";
                log("notification_subscription_failed", mapOf("status", status));
                notifyBikeUpdated();
            }
        }

        @Override public void onCharacteristicChanged(BluetoothGatt callbackGatt, BluetoothGattCharacteristic characteristic) {
            byte[] value = characteristic.getValue();
            if (value != null) handleNotification(value.clone());
        }

        @Override public void onCharacteristicChanged(BluetoothGatt callbackGatt, BluetoothGattCharacteristic characteristic, byte[] value) {
            if (value != null) handleNotification(value.clone());
        }

        @Override public void onCharacteristicWrite(BluetoothGatt callbackGatt, BluetoothGattCharacteristic characteristic, int status) {
            synchronized (writeLock) {
                lastWriteStatus = status;
                if (writeLatch != null) writeLatch.countDown();
            }
            log("write_complete", mapOf("status", status));
        }

        private void restartScan() { BikeBleService.this.startScan(); }
    };

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        BluetoothManager manager = (BluetoothManager) getSystemService(BLUETOOTH_SERVICE);
        adapter = manager == null ? null : manager.getAdapter();
        SharedPreferences prefs = getPrefs();
        preferredAddress = prefs.getString(PREF_BIKE_ADDRESS, "");
        preferredName = prefs.getString(PREF_BIKE_NAME, "");
        riderName = prefs.getString(PREF_RIDER_NAME, "Rider");
        startSessionLog();
        createNotificationChannel();
        settings = new AppSettings(this);
        recorder = new FrameRecorder(new File(getExternalFilesDir(null), "bike_frames"));
        database = AppDatabase.get(this);
        focus = new Focus(this);
        Log.i(TAG, "RTRLinkBuild v12 caller-0x43-nameonly status-0x4A-verified nav-apache-layout music-state-apache-full");
        speaker = new Speaker(this, focus);
        alerts = new RideAlerts(this, settings, speaker, focus);
        phone = new PhoneIntegration(this, settings, this);
        music = new MusicLink(this, settings, this);
        focus.setOnResume(() -> { if (music != null) music.refresh(); });   // re-show the song once an alert ends and music resumes
        location = new LocationLink(this, settings, this);
        crash = new CrashGuard(this, settings, this);
        phone.start();
        registerReceiver(bluetoothReceiver, new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED));
        mainHandler.postDelayed(linkCheck, 5000);
    }

    /** Reconnects when Bluetooth is switched back on. */
    private final BroadcastReceiver bluetoothReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1);
            if (state == BluetoothAdapter.STATE_ON && settings.on(AppSettings.AUTO_CONNECT)) startScan();
            else if (state == BluetoothAdapter.STATE_OFF) scanning = false;
        }
    };

    private final Runnable linkCheck = new Runnable() {
        @Override public void run() {
            if (connected) {
                if (!watchdog.isLinkHealthy()) notifyBikeUpdated();
                phone.refreshMissedCalls();
            }
            mainHandler.postDelayed(this, 5000);
        }
    };

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        startOngoingNotification();
        wantsConnection = true;
        manualScanning = false;
        if (!hasBluetoothPermissions()) connectionMessage = "Allow Nearby devices permission to connect";
        else if (settings.on(AppSettings.AUTO_CONNECT)) startScan();
        else if (!connected) connectionMessage = "Tap Connect to look for your bike";
        return START_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return binder; }

    @Override public void onDestroy() {
        wantsConnection = false;
        mainHandler.removeCallbacksAndMessages(null);
        stopScan();
        if (gatt != null) closeGatt(gatt);
        phone.stop();
        music.stop();
        location.shutdown();
        crash.stop();
        if (speaker != null) speaker.shutdown();
        if (alerts != null) alerts.shutdown();
        if (focus != null) focus.reset();
        try { unregisterReceiver(bluetoothReceiver); } catch (IllegalArgumentException ignored) { }
        instance = null;
        recorder.stop();
        try { if (sessionWriter != null) sessionWriter.close(); } catch (IOException ignored) { }
        writes.shutdownNow();
        super.onDestroy();
    }

    void addListener(Listener listener) { listeners.add(listener); }
    void removeListener(Listener listener) { listeners.remove(listener); }
    String getConnectionMessage() { return connectionMessage; }
    boolean isConnected() { return connected; }
    String getConnectedName() { return connectedName; }
    String getRiderName() { return riderName; }
    String getPreferredAddress() { return preferredAddress; }
    String getPreferredName() { return preferredName; }
    int getNotificationCount() { return notificationCount; }
    Map<String, String> getTelemetry() { return telemetry; }
    String getTelemetryValue(String key) { return telemetry.get(key); }

    // Get navigation data from NavNotificationListener for display in MainActivity
    Map<String, String> getNavigationData() {
        if (navListener != null) {
            return navListener.getNavigationDataForDisplay();
        }
        return new HashMap<>();
    }

    List<DeviceInfo> getDevices() { synchronized (devices) { return new ArrayList<>(devices); } }
    String getTransferMessage() { return transferMessage; }
    int getTransferProgress() { return transferProgress; }
    boolean isTransferActive() { return transferActive; }
    String getSessionLogPath() { return sessionLogPath; }

    void setRiderName(String name) {
        riderName = name == null ? "" : name.trim();
        getPrefs().edit().putString(PREF_RIDER_NAME, riderName).apply();
        log("rider_name_updated", mapOf("length", riderName.length()));
    }

    String getMusicAction(int command) {
        SharedPreferences prefs = getPrefs();
        if (command == 3) return prefs.getString(PREF_MUSIC_ENTER, "next");
        if (command == 4) return prefs.getString(PREF_MUSIC_BACK, "previous");
        if (command == 2) return prefs.getString(PREF_MUSIC_DOWN, "pause");
        return "none";
    }

    void setMusicAction(int command, String action) {
        String key = command == 3 ? PREF_MUSIC_ENTER : command == 4 ? PREF_MUSIC_BACK : command == 2 ? PREF_MUSIC_DOWN : null;
        if (key == null) return;
        getPrefs().edit().putString(key, action).apply();
        log("music_action_mapping_updated", mapOf("bike_command", command, "action", action));
    }

    void forgetPreferredBike() {
        preferredAddress = "";
        preferredName = "";
        getPrefs().edit().remove(PREF_BIKE_ADDRESS).remove(PREF_BIKE_NAME).apply();
        log("preferred_bike_forgotten", mapOf());
        notifyBikeUpdated();
    }

    void selectBike(DeviceInfo device) {
        preferredAddress = device.address;
        preferredName = device.name;
        getPrefs().edit().putString(PREF_BIKE_ADDRESS, preferredAddress).putString(PREF_BIKE_NAME, preferredName).apply();
        log("preferred_bike_selected", mapOf("name", preferredName));
        connectOnce = true;
        manualScanning = false;
        if (connected && !connectedAddress.equals(preferredAddress)) {
            wantsConnection = true;
            try { gatt.disconnect(); } catch (Exception ignored) { }
        }
        else if (!connected) startScan();
    }

    void scanNow() {
        manualScanning = true;
        if (scanner != null && scanning) {
            try { scanner.stopScan(scanCallback); } catch (Exception ignored) { }
            scanning = false;
        }
        synchronized (devices) { devices.clear(); }
        notifyDevicesUpdated();
        startScan();
    }

    void disconnect() {
        wantsConnection = false;
        manualScanning = false;
        stopScan();
        if (gatt != null) {
            connectionMessage = "Disconnecting…";
            try { gatt.disconnect(); } catch (SecurityException ignored) { }
        }
        notifyBikeUpdated();
    }

    void reconnect() {
        connectOnce = true;
        wantsConnection = true;
        manualScanning = false;
        if (gatt != null) closeGatt(gatt);
        startScan();
        notifyBikeUpdated();
    }

    // ---------------------------------------------------------------- features

    AppSettings settings() { return settings; }
    void speak(String text) { if (speaker != null) speaker.speak(text, true); }
    RideMetrics metrics() { return metrics; }
    RideAlerts alerts() { return alerts; }
    CrashGuard crash() { return crash; }
    FrameRecorder recorder() { return recorder; }

    /** Recording starts with the next frame when it is switched on. */
    void refreshRecorder() {
        recorder.stop();
        recorder.clearProblem();
    }
    LocationLink location() { return location; }

    /** Applies permission and setting changes. The app calls this while it is on screen. */
    void refreshFeatures() {
        startOngoingNotification();
        if (connected) startLinks();
        else crash.refresh(false);
        phoneStatusChanged();
    }

    private void startLinks() {
        // Continuous GPS only runs when a feature needs it; parked location uses the last known fix,
        // so leaving everything off keeps location quiet and saves battery.
        if (needsContinuousLocation()) location.start(); else location.stop();
        music.start();
        crash.refresh(true);
        phone.refreshMissedCalls();
    }

    private boolean needsContinuousLocation() {
        return settings.on(AppSettings.SHOW_PLACE) || settings.on(AppSettings.WEATHER) || settings.on(AppSettings.CRASH_DETECTION);
    }

    private void speakWelcome() {
        if (settings.on(AppSettings.WELCOME_VOICE)) speakWelcomeNow();
    }

    /** Builds the welcome from the rider's editable template and speaks it. Used on connect and for the test button. */
    void speakWelcomeNow() {
        if (speaker == null) return;
        String name = riderName == null ? "" : riderName.trim();
        String bike = connectedName == null || connectedName.isEmpty() ? "your bike" : connectedName;
        String template = settings.text(AppSettings.WELCOME_TEXT, "");
        if (template.trim().isEmpty()) template = "{greeting}, {name}. Connected to {bike}.";
        String msg = template.replace("{greeting}", Speaker.greeting()).replace("{name}", name).replace("{bike}", bike);
        msg = msg.replace(" ,", ",").replace(", .", ".").replace("  ", " ").trim();
        speaker.speak(msg, false);
    }

    private void onBikeDisconnected() {
        recorder.stop();
        recorder.clearProblem();
        if (!ignitionWasOff) location.saveParked();
        ignitionWasOff = false;
        int odometer = AlertsEngine.number(telemetry, "odometerKm", 0);
        if (odometer > 0) settings.set("last_odometer", odometer); // for the service page while away from the bike
        sentPlace = "";
        location.stop();
        music.stop();
        crash.refresh(false);
        alerts.onDisconnected();
    }

    @Override public void sendToBike(byte[] frame, String label) { if (connected && !transferActive) sendFrameDirect(frame, label); }
    @Override public boolean isBikeConnected() { return connected; }
    @Override public boolean isRiding() { return AlertsEngine.number(telemetry, "speedKph", 0) > 5 && !watchdog.isStale(); }
    @Override public void logPhone(String event) { log(event, mapOf()); }
    @Override public int speedKph() { return AlertsEngine.number(telemetry, "speedKph", 0); }
    @Override public long millisSinceTelemetry() { return watchdog.getLastFrameAgeMs(); }
    @Override public android.location.Location lastLocation() { return location.recent(); }
    boolean isLinkStale() { return connected && watchdog.isStale(); }

    @Override public void phoneStatusChanged() {
        if (!connected || !phoneSessionStarted || transferActive) return;
        lastStatusWriteAt = System.currentTimeMillis();
        sendFrameDirect(statusFrame(), "mobile_status_0x4A_change");
    }

    private byte[] statusFrame() {
        BikeProtocol.PhoneStatus status = new BikeProtocol.PhoneStatus();
        status.batteryPercent = readBatteryPercent();
        status.signalLevel = phone.signalLevel();
        status.networkType = phone.networkCode();
        status.missedCalls = phone.missedCalls();
        status.callState = phone.callState() == BikeProtocol.CALL_ACTIVE ? 1 : 0; // TVS: active=1, else 0
        status.overspeedLimitKph = settings.overspeedForBike();
        return BikeProtocol.mobileStatusFrame(status, java.util.Calendar.getInstance());
    }

    @Override public void onPlace(String place) {
        onExtra("placeName", place);
        sendPlace();
    }

    @Override public void onExtra(String key, String value) {
        telemetry.put(key, value);
        notifyBikeUpdated();
    }

    /** The street name of an active route uses the same line on the cluster, so it has priority. */
    void sendPlace() {
        String place = location.place();
        if (place.isEmpty() || place.equals(sentPlace) || !connected || !settings.on(AppSettings.SHOW_PLACE)) return;
        if (navListener != null && navListener.isNavigating()) return;
        sentPlace = place;
        sendToBike(BikeProtocol.placeNameFrame(place), "place_name_0x5C");
    }

    /** Notification access was just granted, so song details can start. */
    void onNotificationAccess() { if (connected) music.start(); }

    void resendPlace() { sentPlace = ""; sendPlace(); }

    /** Queues one frame for the bike. */
    void sendFrameDirect(byte[] frame, String label) {
        if (!connected || writeCharacteristic == null) {
            Log.w(TAG, "sendFrameDirect: not connected or no write characteristic");
            return;
        }
        if (transferActive) return; // a document transfer needs the link to itself
        if (frame.length > negotiatedMtu - 3) {
            Log.w(TAG, "sendFrameDirect: frame too large for MTU " + frame.length + " > " + (negotiatedMtu - 3));
            return;
        }
        // Labels only: these frames can hold caller names.
        Log.i(TAG, "TX " + label + " [" + frame.length + " bytes]");
        writes.execute(() -> {
            try {
                sendAndWait(frame, label);
            } catch (Exception e) {
                Log.w(TAG, "sendFrameDirect failed: " + label, e);
            }
        });
    }

    void markAction(String action) {
        String value = action == null ? "" : action.trim();
        if (!value.isEmpty()) log("user_action_marker", mapOf("action", value));
    }

    /** Returns why a document cannot be sent now, or null. */
    String documentBlocker() {
        if (!connected || writeCharacteristic == null) return "Connect to the bike first.";
        if (telemetry.get("softwareVersion") == null) return "Waiting for the bike's display details. Try again in a few seconds.";
        if ("true".equals(telemetry.get("ignitionOff"))) return "Turn the ignition on first.";
        if (AlertsEngine.number(telemetry, "speedKph", 0) > 0) return "Stop the bike first.";
        if (transferActive) return "Another transfer is running.";
        return null;
    }

    private void checkTransferAllowed(String vin) throws IOException {
        if (!connected) throw new IOException("the bike disconnected");
        if ("true".equals(telemetry.get("ignitionOff"))) throw new IOException("the ignition was turned off");
        String now = telemetry.get("vin");
        if (vin != null && now != null && !vin.equals(now)) throw new IOException("a different bike is connected");
    }

    void sendDocument(Bitmap bitmap, String name, int picture) {
        String blocker = documentBlocker();
        if (blocker != null) {
            transferMessage = blocker;
            notifyTransferUpdated();
            return;
        }
        transferActive = true;
        transferProgress = 0;
        transferMessage = "Preparing image…";
        notifyTransferUpdated();
        final String vin = telemetry.get("vin");
        writes.execute(() -> {
            try {
                // Image payload: PNG, exactly like TVS getTotalByteArray.
                byte[] payload = BikeProtocol.documentPixels(bitmap);
                final int chunkSize = 128;
                final int total = (payload.length + chunkSize - 1) / chunkSize;
                if (total > 6000) throw new IOException("Image exceeds the bike transfer limit");
                clearAck();
                log("document_transfer_started", mapOf("picture_number", picture, "frames", total, "payload_bytes", payload.length));
                transferMessage = "Starting transfer…";
                notifyTransferUpdated();
                // Init (frame number 0, status START) — then the cluster drives the transfer.
                sendAndWait(BikeProtocol.documentInit(picture, total, 0, BikeProtocol.DOC_START, name), "document_init");

                boolean confirmed = false;
                int windows = 0;
                long deadline = System.currentTimeMillis() + 180_000; // overall safety cap
                // Cluster-driven window loop, matching TVS observeDocTransferFromCluster -> handleImageTransfer.
                // The cluster replies with frame 0x54: status (byte 7), next frame index (bytes 5-6, 0-based),
                // and a flag (byte 8). We send the 20-frame window it asks for until it reports COMPLETE.
                while (System.currentTimeMillis() < deadline) {
                    int status, frameIndex, flag;
                    synchronized (ackLock) {
                        long waitEnd = System.currentTimeMillis() + 12_000;
                        while (latestAckStatus == 0 && System.currentTimeMillis() < waitEnd) ackLock.wait(200);
                        status = latestAckStatus;
                        frameIndex = latestAckFrame;
                        flag = latestAckRequest;
                        latestAckStatus = 0; // consume; wait for the cluster's next request
                    }
                    if (status == 0) break;                                   // cluster went silent
                    if (status == BikeProtocol.DOC_COMPLETE) { confirmed = true; break; }
                    if (status == BikeProtocol.DOC_SLOT_FULL)
                        throw new IOException("this slot is full on the bike. Delete it or choose another slot");
                    // Otherwise the cluster is requesting the next window (20 frames) from frameIndex (0-based).
                    int from = frameIndex;
                    if (status == BikeProtocol.DOC_START && flag == BikeProtocol.DOC_RESEND_REQUEST && from > 0) from--; // re-transmit
                    int end = Math.min(from + 20, total);
                    for (int idx = from; idx < end; idx++) {
                        checkTransferAllowed(vin);
                        int seq = idx + 1; // chunk sequence is 1-based
                        int start = idx * chunkSize;
                        byte[] chunk = java.util.Arrays.copyOfRange(payload, start, Math.min(start + chunkSize, payload.length));
                        sendAndWait(BikeProtocol.documentChunk(seq, chunk), "document_chunk_" + seq);
                        Thread.sleep(50); // TVS inter-frame delay (0x32 ms)
                    }
                    transferProgress = Math.min(100, (end * 100) / total);
                    transferMessage = "Sending… " + transferProgress + "%";
                    notifyTransferUpdated();
                    windows++;
                }
                if (confirmed) {
                    transferProgress = 100;
                    transferMessage = "Bike confirmed the document.";
                    log("document_transfer_completed", mapOf("windows", windows, "status", latestAckStatus));
                    sendDocumentDisplayMessage(name);
                } else {
                    transferMessage = "Sent the image data; the bike did not confirm. Check its display.";
                    log("document_transfer_unconfirmed", mapOf("windows", windows, "frames", total));
                }
            } catch (Exception e) {
                transferMessage = "Transfer failed: " + e.getMessage();
                log("document_transfer_failed", mapOf("error", e.toString()));
            } finally {
                if (!bitmap.isRecycled()) bitmap.recycle();
                transferActive = false;
                notifyTransferUpdated();
            }
        });
    }

    /** Asks the bike to delete the document in a slot. */
    void deleteFromBike(int picture, String name) {
        String blocker = documentBlocker();
        if (blocker != null) { transferMessage = blocker; notifyTransferUpdated(); return; }
        transferActive = true;
        transferMessage = "Asking the bike to delete slot " + picture + "…";
        notifyTransferUpdated();
        writes.execute(() -> {
            try {
                clearAck();
                sendAndWait(BikeProtocol.documentDelete(picture, name), "document_delete");
                boolean answered;
                synchronized (ackLock) {
                    if (latestAckStatus == 0) ackLock.wait(5000);
                    answered = latestAckStatus != 0;
                }
                transferMessage = answered ? "The bike answered the delete request. Check slot " + picture + " on its display."
                        : "Delete request sent. The bike did not answer, so check slot " + picture + " on its display.";
                log("document_delete_requested", mapOf("picture_number", picture, "answered", answered, "status", latestAckStatus));
            } catch (Exception e) {
                transferMessage = "Could not delete from the bike: " + e.getMessage();
            } finally {
                transferActive = false;
                notifyTransferUpdated();
            }
        });
    }

    private void countResend(int count, int fromFrame) throws IOException {
        log("document_resend", mapOf("from_frame", fromFrame, "count", count));
        if (count > 50) throw new IOException("the bike asked for too many repeats");
    }

    private void clearAck() { synchronized (ackLock) { latestAckFrame = 0; latestAckStatus = 0; resendFrom = 0; } }
    private int takeResendRequest() { synchronized (ackLock) { int from = resendFrom; resendFrom = 0; return from; } }

    private void sendDocumentDisplayMessage(String documentName) {
        if (welcomeClearTask != null) {
            mainHandler.removeCallbacks(welcomeClearTask);
            welcomeClearTask = null;
        }
        String shortName = new String(BikeProtocol.ascii(documentName, 10), java.nio.charset.StandardCharsets.US_ASCII);
        String displayText = shortName + " Done";
        try {
            // Marker 0x01 invokes the bike's personalized welcome line;
            // captured free-form text uses marker 0x41.
            sendAndWait(BikeProtocol.customTextFrame(displayText, 0x41), "document_uploaded_display_0x4C");
            String shownText = new String(BikeProtocol.ascii(displayText, 15), java.nio.charset.StandardCharsets.US_ASCII);
            log("document_upload_displayed", mapOf("text", shownText, "frame_id", "4C"));
            Thread.sleep(2000);
            // Match the captured clear frame: all-zero text body.
            sendAndWait(BikeProtocol.customTextFrame("", 0), "document_uploaded_display_clear_0x4C");
            log("document_upload_display_cleared", mapOf("frame_id", "4C"));
        } catch (Exception e) {
            log("document_upload_display_failed", mapOf("error", e.toString()));
        }
    }

    /** Waits until the bike has confirmed a frame. Returns early when it asks for frames again. */
    private boolean waitForAck(int frame, int status, int timeoutSeconds) throws InterruptedException, IOException {
        long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
        synchronized (ackLock) {
            while (System.currentTimeMillis() < deadline) {
                if (!connected) throw new IOException("the bike disconnected");
                if (latestAckStatus == BikeProtocol.DOC_SLOT_FULL) throw new IOException("this slot is full on the bike. Delete it or choose another slot");
                if (resendFrom > 0) return false;
                if (latestAckFrame >= frame && latestAckStatus == status) return true;
                ackLock.wait(100);
            }
        }
        if (status == BikeProtocol.DOC_COMPLETE) return false;
        throw new IOException("Timed out waiting for bike acknowledgement at chunk " + frame);
    }

    private void sendAndWait(byte[] data, String label) throws Exception {
        BluetoothGatt activeGatt = gatt;
        BluetoothGattCharacteristic characteristic = writeCharacteristic;
        if (!connected || activeGatt == null || characteristic == null) throw new IOException("Bike disconnected");
        if (data.length > negotiatedMtu - 3) {
            throw new IOException("BLE packet needs MTU " + (data.length + 3) + "; negotiated MTU is " + negotiatedMtu);
        }
        CountDownLatch latch = new CountDownLatch(1);
        synchronized (writeLock) {
            if (writeLatch != null) throw new IOException("Another GATT write is still pending");
            writeLatch = latch;
            lastWriteStatus = BluetoothGatt.GATT_FAILURE;
        }
        boolean started;
        try {
            characteristic.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            characteristic.setValue(data);
            started = activeGatt.writeCharacteristic(characteristic);
        } catch (SecurityException e) {
            started = false;
        }
        if (!started) {
            synchronized (writeLock) { writeLatch = null; }
            throw new IOException("BLE write could not start: " + label);
        }
        if (!label.startsWith("document_chunk")) recorder.sent(label, System.currentTimeMillis());
        if (!label.startsWith("nav_")) log("write_tx", mapOf("label", label, "length", data.length)); // turns repeat every 0.4 s
        boolean finished = latch.await(8, TimeUnit.SECONDS);
        synchronized (writeLock) { writeLatch = null; }
        if (!finished || lastWriteStatus != BluetoothGatt.GATT_SUCCESS) {
            throw new IOException("BLE write failed: " + label + " (status " + lastWriteStatus + ")");
        }
    }

    private void beginPhoneSession() {
        if (phoneSessionStarted) return;
        phoneSessionStarted = true;
        lastStatusWriteAt = System.currentTimeMillis();
        writes.execute(() -> {
            try {
                sendAndWait(BikeProtocol.textFrame(0x52, riderName, 17), "rider_name_0x52");
                if (!riderName.trim().isEmpty()) {
                    sendAndWait(BikeProtocol.welcomeFrame(riderName), "welcome_0x4C");
                    welcomeClearTask = () -> {
                        if (isConnected()) writes.execute(() -> {
                            try {
                                sendAndWait(BikeProtocol.customTextFrame("", 0), "welcome_display_clear_0x4C");
                                log("welcome_message_cleared", mapOf("frame_id", "4C", "after_seconds", 5));
                            } catch (Exception e) {
                                log("welcome_message_clear_failed", mapOf("error", e.toString()));
                            }
                        });
                        welcomeClearTask = null;
                    };
                    mainHandler.postDelayed(welcomeClearTask, 5000);
                }
                sendAndWait(statusFrame(), "mobile_status_0x4A_initial");
                log("phone_status_cycle_started", mapOf("interval_seconds", 2));
                mainHandler.post(() -> { startLinks(); resendPlace(); speakWelcome(); });
            } catch (Exception e) {
                log("phone_session_write_failed", mapOf("error", e.toString()));
            }
        });
    }

    private void handleNotification(byte[] raw) {
        notificationCount++;
        long receivedAt = System.currentTimeMillis();
        if (connected && settings.on(AppSettings.RECORD_FRAMES)) {
            if (!recorder.isRecording() && recorder.problem().isEmpty()) recorder.start("Android " + Build.VERSION.RELEASE, receivedAt);
            recorder.frame(raw, receivedAt);
            recordGpsSpeed(receivedAt);
        }
        int frameId = raw.length > 1 ? raw[1] & 0xFF : -1;
        logChangedNotification(raw, frameId);
        Map<String, String> fields = BikeProtocol.decodeNotification(raw);
        if (fields.containsKey("ackFrame")) {
            int request = Integer.parseInt(fields.get("ackRequest"));
            synchronized (ackLock) {
                latestAckFrame = Integer.parseInt(fields.get("ackFrame"));
                latestAckStatus = Integer.parseInt(fields.get("ackStatus"));
                latestAckRequest = request;
                ackLock.notifyAll();
            }
            log("document_ack_received", mapOf("frame", latestAckFrame, "status", latestAckStatus, "request", request));
            return;
        }
        watchdog.onFrameReceived();
        if (fields.containsKey("musicCommand")) handleMusicCommand(Integer.parseInt(fields.get("musicCommand")));
        hideNeverUsed(fields);
        if (!fields.isEmpty()) telemetry.putAll(fields);
        if (fields.containsKey("vin")) settings.set("vehicle_vin", fields.get("vin"));
        if (fields.containsKey("speedKph")) onSpeedFrame(fields);
        saveTyre(fields, "front");
        saveTyre(fields, "rear");
        if (!fields.isEmpty() && !transferActive) alerts.update(telemetry);
        long now = System.currentTimeMillis();
        if (phoneSessionStarted && !transferActive && now - lastStatusWriteAt >= 2000) {
            lastStatusWriteAt = now;
            sendFrameDirect(statusFrame(), "mobile_status_0x4A_periodic");
        }
        notifyBikeUpdated();
    }

    /** This bike sends 0 for some values it does not measure. They stay blank until a real reading arrives once. */
    private void hideNeverUsed(Map<String, String> fields) {
        for (String key : NEVER_SEEN) {
            String value = fields.get(key);
            if (value == null) continue;
            if (!value.equals("0") && !value.equals("false")) {
                if (!settings.on("seen_" + key)) settings.set("seen_" + key, true);
            } else if (!settings.on("seen_" + key)) fields.put(key, "");
        }
    }
    private static final String[] NEVER_SEEN = {"torqueNm", "leanAngleDeg", "wheelieAngleDeg", "clutchPulled"};

    private void recordGpsSpeed(long now) {
        android.location.Location l = location.recent();
        if (l == null || !l.hasSpeed() || l.getTime() == lastGpsFixTime || now - l.getTime() > 3000) return;
        lastGpsFixTime = l.getTime();
        recorder.gpsSpeed(l.getSpeed() * 3.6f, now);
    }

    private void onSpeedFrame(Map<String, String> fields) {
        int speed = Integer.parseInt(fields.get("speedKph"));
        crash.onSpeed(speed);
        metrics.feed(speed, android.os.SystemClock.elapsedRealtime());
        telemetry.put("accelerationG", String.format(Locale.US, "%.2f", metrics.accelerationG));
        telemetry.put("maxAccelerationG", String.format(Locale.US, "%.2f", metrics.maxAccelerationG));
        telemetry.put("maxDecelerationG", String.format(Locale.US, "%.2f", metrics.maxDecelerationG));
        telemetry.put("sessionZeroTo60", metrics.zeroTo60 < 0 ? "" : String.format(Locale.US, "%.1f", metrics.zeroTo60));
        telemetry.put("sessionZeroTo100", metrics.zeroTo100 < 0 ? "" : String.format(Locale.US, "%.1f", metrics.zeroTo100));
        phone.onHandlebarCode(Integer.parseInt(fields.get("handlebarCode")));
        boolean off = "true".equals(fields.get("ignitionOff"));
        if (off && !ignitionWasOff) location.saveParked();
        ignitionWasOff = off;
    }

    private void saveTyre(Map<String, String> fields, String side) {
        String psi = fields.get(side + "TyrePsi");
        if (psi == null || Double.parseDouble(psi) <= 0) return;
        long now = System.currentTimeMillis();
        Long last = tyreSavedAt.get(side);
        if (last != null && now - last < 10 * 60_000L) return;
        tyreSavedAt.put(side, now);
        database.addTyre(side.equals("rear"), Double.parseDouble(psi), Integer.parseInt(fields.get(side + "TyreTempC")));
    }

    private void logChangedNotification(byte[] raw, int frameId) {
        if (frameId < 0 || raw.length < 2) return;
        boolean sensitive = (raw[0] == 0x5A && (frameId == 0x7D || frameId == 0x29)) || // 0x29 is a Wi-Fi password on some TVS bikes
                 (raw[0] == 0x5B && frameId == 0x42);
        boolean plainMusic = raw[0] == 0x5A && frameId == 0x6B;
        boolean knownMasked = !plainMusic && !sensitive && raw.length >= 4
                && ((raw[0] == 0x5A && (frameId == 0x10 || frameId == 0x11 || frameId == 0x12 || frameId == 0x16 || frameId == 0x18 || frameId == 0x5F))
                || (raw[0] == 0x5A && frameId == 0x54));
        byte[] decoded = knownMasked ? BikeProtocol.unmask(raw) : raw.clone();
        byte[] signature = java.util.Arrays.copyOfRange(decoded, 2, Math.max(2, decoded.length - 1));
        byte[] previous;
        synchronized (lastLoggedPayloadByFrame) {
            previous = lastLoggedPayloadByFrame.get(frameId);
            if (java.util.Arrays.equals(previous, signature)) return;
            lastLoggedPayloadByFrame.put(frameId, signature);
        }

        ArrayList<Map<String, Object>> changedBytes = new ArrayList<>();
        for (int offset = 0; offset < signature.length; offset++) {
            if (previous != null && offset < previous.length && previous[offset] == signature[offset]) continue;
            int byteIndex = offset + 2;
            changedBytes.add(mapOf("byte_index", byteIndex,
                    "value", String.format(Locale.US, "%02X", signature[offset] & 0xFF),
                    "mapping", bikeByteMapping(frameId, byteIndex)));
        }

        Map<String, String> decodedFields = BikeProtocol.decodeNotification(raw);
        Map<String, Object> details = new HashMap<>();
        details.put("length", raw.length);
        details.put("frame_id", String.format(Locale.US, "0x%02X", frameId));
        details.put("wire_hex", sensitive ? "REDACTED_IDENTIFIER_FRAME" : BikeProtocol.hex(raw));
        details.put("decoded_hex", sensitive ? "REDACTED_IDENTIFIER_FRAME" : BikeProtocol.hex(decoded));
        details.put("changed_payload_bytes", sensitive ? new ArrayList<>() : changedBytes);
        details.put("mapped_values", sensitive ? new HashMap<>() : decodedFields);
        details.put("mapping_note", "Byte indexes are zero-based offsets in the decoded frame. Repeated identical payloads are suppressed; see per-byte mapping labels.");
        log("bike_data_changed", details);
    }

    private static final String[] BYTES_10 = {"speedKph", "odometer high", "odometer mid", "odometer low, tenths of km", "fuelPercent", "averageSpeedKph",
            "mileageKmpl (165 = none)", "topSpeedKph", "throttlePercent", "handlebar: 1 accept, 2 reject, 5 voice assist, 128 ignition off",
            "best 0-60 when still, stopwatch when moving, tenths", "averageMileageKmpl", "reserve trip high", "reserve trip low", "engineRPM high", "engineRPM low", "checksum"};
    private static final String[] BYTES_11 = {"0x10 = side-stand sensor", "0x01 clutch, 0x02 brake, 0x40 side stand down, 0x80 engine stop switch", "serviceReminder", "gear", "batteryVoltage, volts", "softwareVersion",
            "milBlinkCode", "vehicleModel", "0x20 = engine warning, normal with engine off", "reserved", "turnSignal: 0 off, 1 right, 2 left, 3 hazard",
            "engineTemperature + 25", "warm-up code", "vehicleState3", "absBlinkCode", "high nibble display brightness / 10, low nibble ride mode", "checksum"};
    private static final String[] BYTES_12 = {"leanAngle", "cruisingRange high", "cruisingRange low, km", "wheelie angle", "12 steady, 11 slowing down", "torque",
            "tripDistance high", "tripDistance low, tenths of km", "trip hours", "trip minutes", "tripMileage", "trip fuel counter high", "trip fuel counter low, 0.1 l steps",
            "overspeed limit", "overspeed on", "unmapped", "checksum"};

    private String bikeByteMapping(int frameId, int index) {
        String[] names = frameId == 0x10 ? BYTES_10 : frameId == 0x11 ? BYTES_11 : frameId == 0x12 ? BYTES_12 : null;
        if (names != null && index >= 2 && index - 2 < names.length) return names[index - 2];
        if (frameId == 0x71 && index == 2) return "start-up step, 1 to 5";
        if (frameId == 0x72 && index == 2) return "start-up finished";
        if (frameId == 0x6B && index == 2) return "music command: 2 Down, 3 Enter, 4 Back";
        return "not currently mapped by the app";
    }

    private void handleMusicCommand(int command) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (command == lastMusicCommand && now - lastMusicCommandAt <= 100) {
            log("music_command_duplicate_ignored", mapOf("bike_command", command));
            return;
        }
        lastMusicCommand = command;
        lastMusicCommandAt = now;
        String action = getMusicAction(command);
        if (action.equals("none")) {
            log("music_command_unmapped", mapOf("bike_command", command));
            return;
        }
        AudioManager audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (audio == null) {
            log("music_command_failed", mapOf("reason", "audio_service_unavailable"));
            return;
        }
        int keyCode;
        switch (action) {
            case "next": keyCode = KeyEvent.KEYCODE_MEDIA_NEXT; break;
            case "previous": keyCode = KeyEvent.KEYCODE_MEDIA_PREVIOUS; break;
            case "play": keyCode = KeyEvent.KEYCODE_MEDIA_PLAY; break;
            case "pause": keyCode = KeyEvent.KEYCODE_MEDIA_PAUSE; break;
            case "toggle": {
                // KEYCODE_MEDIA_PLAY_PAUSE is unreliable: players treat a lone press as a possible
                // long-press and often ignore it (next/previous act instantly, which is why those
                // worked). Decide the state and send an explicit PLAY or PAUSE, as TVS does with
                // isMusicPlaying(). Prefer the tracked media session; fall back to isMusicActive().
                Boolean playing = music != null ? music.playing() : null;
                boolean isPlaying = playing != null ? playing : audio.isMusicActive();
                keyCode = isPlaying ? KeyEvent.KEYCODE_MEDIA_PAUSE : KeyEvent.KEYCODE_MEDIA_PLAY;
                break;
            }
            case "volumeUp": adjustMediaVolume(AudioManager.ADJUST_RAISE, command, action); return;
            case "volumeDown": adjustMediaVolume(AudioManager.ADJUST_LOWER, command, action); return;
            default:
                log("music_command_invalid_mapping", mapOf("bike_command", command, "action", action));
                return;
        }
        // Single ACTION_DOWN, like TVS Connect (a down+up pair makes some players toggle twice).
        audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
        if (music != null) music.refresh();   // re-show the song on the cluster when the rider uses a control
        log("music_command_action", mapOf("bike_command", command, "action", action, "key_code", keyCode));
    }

    private void adjustMediaVolume(int direction, int command, String action) {
        AudioManager audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (audio == null) {
            log("music_command_failed", mapOf("reason", "audio_service_unavailable"));
            return;
        }
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI);
        log("music_command_action", mapOf("bike_command", command, "action", action));
    }

    private int readBatteryPercent() {
        try {
            BatteryManager batteryManager = (BatteryManager) getSystemService(BATTERY_SERVICE);
            int level = batteryManager == null ? -1 : batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            return level >= 0 ? level : 80;
        } catch (Exception e) { return 80; }
    }

    private void startScan() {
        if (!wantsConnection || !hasBluetoothPermissions()) return;
        if (adapter == null || !adapter.isEnabled()) {
            connectionMessage = "Turn on Bluetooth to connect to the bike";
            notifyBikeUpdated();
            return;
        }
        if ((connected || gatt != null) && !manualScanning) return;
        if (scanning) return;
        try {
            scanner = adapter.getBluetoothLeScanner();
            if (scanner == null) return;
            ScanFilter filter = new ScanFilter.Builder().setServiceUuid(ParcelUuid.fromString(BikeProtocol.SERVICE_UUID)).build();
            ScanSettings settings = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
            scanner.startScan(java.util.Collections.singletonList(filter), settings, scanCallback);
            scanning = true;
            connectionMessage = preferredAddress.isEmpty() ? "Scanning for your TVS bike…" : "Scanning for " + preferredName + "…";
            log("scan_started", mapOf("service_filter", BikeProtocol.SERVICE_UUID));
            notifyBikeUpdated();
        } catch (SecurityException e) {
            connectionMessage = "Allow Nearby devices permission to scan";
            notifyBikeUpdated();
        } catch (Exception e) {
            log("scan_start_failed", mapOf("error", e.toString()));
        }
    }

    private void stopScan() {
        if (scanner != null && scanning && hasBluetoothPermissions()) {
            try { scanner.stopScan(scanCallback); } catch (SecurityException ignored) { }
        }
        scanning = false;
    }

    private void connect(BluetoothDevice device, String name) {
        connectOnce = false;
        manualScanning = false;
        stopScan();
        if (!hasBluetoothPermissions()) return;
        connectedName = name;
        connectedAddress = device.getAddress();
        connectionMessage = "Connecting to " + name + "…";
        telemetry.clear();
        synchronized (lastLoggedPayloadByFrame) { lastLoggedPayloadByFrame.clear(); }
        notificationCount = 0;
        notifyBikeUpdated();
        log("connect_requested", mapOf("name", name));
        try {
            if (Build.VERSION.SDK_INT >= 23) gatt = device.connectGatt(this, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
            else gatt = device.connectGatt(this, false, gattCallback);
        } catch (SecurityException e) {
            connectionMessage = "Bluetooth permission was denied";
            notifyBikeUpdated();
        }
    }

    private void rememberDevice(DeviceInfo candidate) {
        synchronized (devices) {
            for (int i = 0; i < devices.size(); i++) {
                if (devices.get(i).address.equals(candidate.address)) { devices.set(i, candidate); notifyDevicesUpdated(); return; }
            }
            devices.add(candidate);
        }
        notifyDevicesUpdated();
    }

    private void closeGatt(BluetoothGatt oldGatt) {
        try {
            if (hasBluetoothPermissions()) {
                oldGatt.disconnect();
                oldGatt.close();
            }
        } catch (Exception ignored) { }
        if (gatt == oldGatt) gatt = null;
    }

    private boolean hasBluetoothPermissions() { return hasBluetoothPermissions(this); }

    static boolean hasBluetoothPermissions(Context context) {
        if (Build.VERSION.SDK_INT >= 31) {
            return context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
                    && context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
        }
        return Build.VERSION.SDK_INT < 23 || context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void startOngoingNotification() {
        Notification.Builder builder = new Notification.Builder(this, "bike_connection")
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentTitle("RTR Link")
                .setContentText(transferActive ? transferMessage : (connected ? "Connected to " + connectedName : "Connecting to your bike"))
                .setOngoing(true);
        if (transferActive) builder.setProgress(100, transferProgress, false);
        Notification notification = builder.build();
        try {
            if (Build.VERSION.SDK_INT < 29) { startForeground(NOTIFICATION_ID, notification); return; }
            if (LocationLink.allowed(this)) {
                try {
                    startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE | ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
                    return;
                } catch (RuntimeException e) { /* Android allows the location type only when started from the open app */ }
            }
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        } catch (Exception e) { log("foreground_start_failed", mapOf("error", e.toString())); }
    }

    private void updateTransferNotification() {
        if (Build.VERSION.SDK_INT < 26) return;
        String status = transferActive ? transferMessage
                : (!transferMessage.isEmpty() ? transferMessage
                : (connected ? "Connected to " + connectedName : "Connecting to your bike"));
        Notification.Builder builder = new Notification.Builder(this, "bike_connection")
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentTitle(transferActive ? "Sending document to bike" : "RTR Link")
                .setContentText(status)
                .setOngoing(transferActive);
        if (transferActive) builder.setProgress(100, transferProgress, false);
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) manager.notify(NOTIFICATION_ID, builder.build());
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel("bike_connection", "Bike connection", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(channel);
        }
    }

    private SharedPreferences getPrefs() { return getSharedPreferences(PREFS, MODE_PRIVATE); }

    private void startSessionLog() {
        try {
            File root = new File(getExternalFilesDir(null), "logs");
            if (!root.exists() && !root.mkdirs()) return;
            String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(new Date());
            File file = new File(root, "ble_session_" + stamp + ".jsonl");
            sessionWriter = new FileWriter(file, true);
            sessionLogPath = file.getAbsolutePath();
            log("session_started", mapOf("app", "RTR Link Android", "phone_to_bike_writes_enabled", true));
        } catch (IOException e) { Log.w(TAG, "Could not create session log", e); }
    }

    private void log(String event, Map<String, Object> details) {
        try {
            JSONObject record = new JSONObject();
            record.put("timestamp", new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US).format(new Date()));
            record.put("event", event);
            for (Map.Entry<String, Object> entry : details.entrySet()) record.put(entry.getKey(), entry.getValue());
            String json = record.toString();
            Log.i(TAG, json);
            synchronized (this) { if (sessionWriter != null) { sessionWriter.write(json); sessionWriter.write("\n"); sessionWriter.flush(); } }
        } catch (Exception e) { Log.w(TAG, "Could not write event", e); }
    }

    private static Map<String, Object> mapOf(Object... values) {
        java.util.HashMap<String, Object> map = new java.util.HashMap<>();
        for (int i = 0; i + 1 < values.length; i += 2) map.put(String.valueOf(values[i]), values[i + 1]);
        return map;
    }

    private void notifyBikeUpdated() { mainHandler.post(() -> listeners.forEach(Listener::onBikeUpdated)); }
    private void notifyDevicesUpdated() { mainHandler.post(() -> listeners.forEach(Listener::onDevicesUpdated)); }
    private void notifyTransferUpdated() {
        mainHandler.post(() -> {
            int progress = transferProgress;
            if (!transferActive || progress == 100 || lastTransferNotificationProgress < 0 || progress - lastTransferNotificationProgress >= 5) {
                updateTransferNotification();
                lastTransferNotificationProgress = progress;
            }
            listeners.forEach(Listener::onTransferUpdated);
        });
    }
}
