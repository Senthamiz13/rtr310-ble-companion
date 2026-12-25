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
import android.content.Context;
import android.content.Intent;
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

public final class BikeBleService extends Service {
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
    private boolean phoneSessionStarted;
    private boolean transferActive;
    private long lastStatusWriteAt;
    private int notificationCount;
    private int latestAckFrame;
    private int latestAckStatus;
    private int transferProgress;
    private int negotiatedMtu = 23;
    private boolean serviceDiscoveryStarted;
    private String transferMessage = "";
    private int lastTransferNotificationProgress = -1;
    private CountDownLatch writeLatch;
    private int lastWriteStatus = BluetoothGatt.GATT_FAILURE;
    private FileWriter sessionWriter;
    private String sessionLogPath = "";
    private int lastMusicCommand = -1;
    private long lastMusicCommandAt;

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
            if (!manualScanning && !connected && gatt == null && (preferredAddress.isEmpty() || preferredAddress.equals(address))) {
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
                connected = false;
                phoneSessionStarted = false;
                writeCharacteristic = null;
                connectionMessage = status == BluetoothGatt.GATT_SUCCESS ? "Bike disconnected" : "BLE disconnected (" + status + ")";
                log("gatt_disconnected", mapOf("status", status, "new_state", newState));
                mainHandler.post(BikeBleService.this::startOngoingNotification);
                notifyBikeUpdated();
                closeGatt(callbackGatt);

                // Clear navigation listener's service reference
                if (navListener != null) {
                    navListener.setBleService(null);
                }

                if (wantsConnection) mainHandler.postDelayed(this::restartScan, 1800);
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
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        startOngoingNotification();
        wantsConnection = true;
        manualScanning = false;
        if (hasBluetoothPermissions()) startScan();
        else connectionMessage = "Allow Nearby devices permission to connect";
        return START_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return binder; }

    @Override public void onDestroy() {
        wantsConnection = false;
        stopScan();
        if (gatt != null) closeGatt(gatt);
        instance = null;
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

    // Get parsed U399LoggedData (frames 0x12/0x14)
    BikeProtocol.U399LoggedData getLoggedData() {
        String speedStr = telemetry.get("speed");
        if (speedStr == null) return null;
        BikeProtocol.U399LoggedData data = new BikeProtocol.U399LoggedData();
        data.speed = Float.parseFloat(speedStr);
        data.avgSpeed = parseFloat(telemetry.get("avgSpeed"), 0f);
        data.batteryVoltage = parseFloat(telemetry.get("batteryVoltage"), 0f);
        data.engineRPM = parseInt(telemetry.get("engineRPM"), 0);
        data.engineTemperature = parseInt(telemetry.get("engineTemperature"), 0);
        data.intakeAirTemperature = parseInt(telemetry.get("intakeAirTemperature"), 0);
        data.mileage = parseFloat(telemetry.get("mileage"), 0f);
        data.odometer = parseLong(telemetry.get("odometer"), 0L);
        data.throttlePosition = parseInt(telemetry.get("throttlePosition"), 0);
        data.fuelLevel = parseFloat(telemetry.get("fuelLevel"), 0f);
        data.leanAngle = parseFloat(telemetry.get("leanAngle"), 0f);
        data.wheelAngleOffset = parseInt(telemetry.get("wheelAngleOffset"), 0);
        data.checksum = parseInt(telemetry.get("checksum"), 0);
        data.dataId = parseInt(telemetry.get("dataId"), 0);
        data.gearPosition = parseInt(telemetry.get("gearPosition"), 0);
        data.tripMeter = parseFloat(telemetry.get("tripMeter"), 0f);
        data.isValid = true;
        return data;
    }

    // Get parsed PerformanceMetrics (frame 0x5F)
    BikeProtocol.PerformanceMetrics getPerformanceMetrics() {
        String z60Str = telemetry.get("zeroToSixtySeconds");
        if (z60Str == null) return null;
        BikeProtocol.PerformanceMetrics pm = new BikeProtocol.PerformanceMetrics();
        pm.zeroToSixtySeconds = parseFloat(z60Str, 0f);
        pm.zeroToHundredSeconds = parseFloat(telemetry.get("zeroToHundredSeconds"), 0f);
        pm.maxGForceLateral = parseFloat(telemetry.get("maxGForceLateral"), 0f);
        pm.maxGForceLongitudinal = parseFloat(telemetry.get("maxGForceLongitudinal"), 0f);
        pm.maxAcceleration = parseFloat(telemetry.get("maxAcceleration"), 0f);
        pm.maxDeceleration = parseFloat(telemetry.get("maxDeceleration"), 0f);
        pm.maxLeanAngle = parseFloat(telemetry.get("maxLeanAngle"), 0f);
        pm.maxWheelieAngle = parseFloat(telemetry.get("maxWheelieAngle"), 0f);
        pm.lapCount = parseInt(telemetry.get("lapCount"), 0);
        pm.bestLapTimeMs = parseLong(telemetry.get("bestLapTimeMs"), 0L);
        pm.isValid = true;
        return pm;
    }

    // Get parsed TPMS data
    BikeProtocol.TPMSData getFrontTPMS() {
        String pressureStr = telemetry.get("frontPressureKpa");
        if (pressureStr == null) return null;
        BikeProtocol.TPMSData data = new BikeProtocol.TPMSData();
        data.pressureKpa = parseFloat(pressureStr, 0f);
        data.temperatureC = parseFloat(telemetry.get("frontTemperatureC"), 0f);
        data.batteryPercent = parseInt(telemetry.get("frontBatteryPercent"), 0);
        data.sensorMac = telemetry.get("frontSensorMac");
        data.sensorStatus = parseInt(telemetry.get("frontSensorStatus"), 0);
        data.timestamp = parseLong(telemetry.get("frontTimestamp"), 0L);
        data.isValid = true;
        return data;
    }

    BikeProtocol.TPMSData getRearTPMS() {
        String pressureStr = telemetry.get("rearPressureKpa");
        if (pressureStr == null) return null;
        BikeProtocol.TPMSData data = new BikeProtocol.TPMSData();
        data.pressureKpa = parseFloat(pressureStr, 0f);
        data.temperatureC = parseFloat(telemetry.get("rearTemperatureC"), 0f);
        data.batteryPercent = parseInt(telemetry.get("rearBatteryPercent"), 0);
        data.sensorMac = telemetry.get("rearSensorMac");
        data.sensorStatus = parseInt(telemetry.get("rearSensorStatus"), 0);
        data.timestamp = parseLong(telemetry.get("rearTimestamp"), 0L);
        data.isValid = true;
        return data;
    }

    // Get parsed Voice Assist status
    BikeProtocol.VoiceAssistStatus getVoiceAssistStatus() {
        String activeStr = telemetry.get("isActive");
        if (activeStr == null) return null;
        BikeProtocol.VoiceAssistStatus vas = new BikeProtocol.VoiceAssistStatus();
        vas.isActive = Boolean.parseBoolean(activeStr);
        vas.isListening = Boolean.parseBoolean(telemetry.getOrDefault("isListening", "false"));
        vas.wakeWordDetected = parseInt(telemetry.get("wakeWordDetected"), 0);
        vas.commandId = parseInt(telemetry.get("commandId"), 0);
        vas.confidence = parseFloat(telemetry.get("confidence"), 0f);
        return vas;
    }

    // Get parsed Crash Alert data
    BikeProtocol.CrashAlertData getCrashAlertData() {
        String alertTypeStr = telemetry.get("alertType");
        if (alertTypeStr == null) return null;
        BikeProtocol.CrashAlertData cad = new BikeProtocol.CrashAlertData();
        cad.alertType = parseInt(alertTypeStr, 0);
        cad.severity = parseInt(telemetry.get("severity"), 0);
        cad.timestamp = parseLong(telemetry.get("timestamp"), 0L);
        cad.gForceX = parseFloat(telemetry.get("gForceX"), 0f);
        cad.gForceY = parseFloat(telemetry.get("gForceY"), 0f);
        cad.gForceZ = parseFloat(telemetry.get("gForceZ"), 0f);
        cad.leanAngle = parseFloat(telemetry.get("leanAngle"), 0f);
        cad.speedKph = parseFloat(telemetry.get("speedKph"), 0f);
        cad.smsSent = Boolean.parseBoolean(telemetry.getOrDefault("smsSent", "false"));
        cad.callInitiated = Boolean.parseBoolean(telemetry.getOrDefault("callInitiated", "false"));
        cad.emergencyContact = telemetry.get("emergencyContact");
        cad.isValid = true;
        return cad;
    }

    // Get parsed DigiDoc data
    BikeProtocol.DigiDocData getDigiDocData() {
        String docTypeStr = telemetry.get("docType");
        if (docTypeStr == null) return null;
        BikeProtocol.DigiDocData dd = new BikeProtocol.DigiDocData();
        dd.docType = parseInt(docTypeStr, 0);
        dd.status = parseInt(telemetry.get("status"), 0);
        dd.docNumber = telemetry.get("docNumber");
        dd.issueDate = parseLong(telemetry.get("issueDate"), 0L);
        dd.expiryDate = parseLong(telemetry.get("expiryDate"), 0L);
        dd.issuingAuthority = telemetry.get("issuingAuthority");
        dd.isValid = true;
        return dd;
    }

    // Get parsed Vehicle Info
    BikeProtocol.VehicleInfo getVehicleInfo() {
        String vinStr = telemetry.get("vin");
        if (vinStr == null || vinStr.isEmpty()) return null;
        BikeProtocol.VehicleInfo vi = new BikeProtocol.VehicleInfo();
        vi.vin = vinStr;
        vi.modelName = telemetry.get("modelName");
        vi.year = parseInt(telemetry.get("year"), 0);
        vi.firmwareVersion = telemetry.get("firmwareVersion");
        vi.hardwareVersion = telemetry.get("hardwareVersion");
        vi.engineType = parseInt(telemetry.get("engineType"), 0);
        vi.displacementCc = parseInt(telemetry.get("displacementCc"), 0);
        vi.maxPowerPs = parseInt(telemetry.get("maxPowerPs"), 0);
        vi.maxTorqueNm = parseInt(telemetry.get("maxTorqueNm"), 0);
        vi.absType = telemetry.get("absType");
        vi.variant = telemetry.get("variant");
        vi.color = telemetry.get("color");
        vi.manufactureDate = parseLong(telemetry.get("manufactureDate"), 0L);
        return vi;
    }

    // Get parsed OTA Update Info
    BikeProtocol.OtaUpdateInfo getOtaUpdateInfo() {
        String updateTypeStr = telemetry.get("updateType");
        if (updateTypeStr == null) return null;
        BikeProtocol.OtaUpdateInfo ota = new BikeProtocol.OtaUpdateInfo();
        ota.updateType = parseInt(updateTypeStr, 0);
        ota.status = parseInt(telemetry.get("status"), 0);
        ota.progressPercent = parseInt(telemetry.get("progressPercent"), 0);
        ota.currentVersion = telemetry.get("currentVersion");
        ota.targetVersion = telemetry.get("targetVersion");
        ota.fileSize = parseLong(telemetry.get("fileSize"), 0L);
        ota.downloadedBytes = parseLong(telemetry.get("downloadedBytes"), 0L);
        ota.releaseNotes = telemetry.get("releaseNotes");
        ota.mandatory = Boolean.parseBoolean(telemetry.getOrDefault("mandatory", "false"));
        ota.errorCode = parseInt(telemetry.get("errorCode"), 0);
        ota.isValid = true;
        return ota;
    }

    // Get parsed Navigation Data
    BikeProtocol.NavigationData getNavigationDataParsed() {
        String maneuverStr = telemetry.get("maneuverType");
        if (maneuverStr == null) return null;
        BikeProtocol.NavigationData nav = new BikeProtocol.NavigationData();
        nav.maneuverType = parseInt(maneuverStr, 0);
        nav.distanceMeters = parseInt(telemetry.get("distanceMeters"), 0);
        nav.timeSeconds = parseInt(telemetry.get("timeSeconds"), 0);
        nav.nextRoadName = telemetry.get("nextRoadName");
        nav.currentRoadName = telemetry.get("currentRoadName");
        nav.nextLat = parseFloat(telemetry.get("nextLat"), 0f);
        nav.nextLon = parseFloat(telemetry.get("nextLon"), 0f);
        nav.totalDistanceM = parseInt(telemetry.get("totalDistanceKm"), 0) * 1000;
        nav.totalTimeS = parseInt(telemetry.get("totalTimeMin"), 0) * 60;
        nav.destinationName = telemetry.get("destinationName");
        return nav;
    }

    // Get parsed Service Reminder
    BikeProtocol.ServiceReminder getServiceReminder() {
        String serviceTypeStr = telemetry.get("serviceType");
        if (serviceTypeStr == null) return null;
        BikeProtocol.ServiceReminder svc = new BikeProtocol.ServiceReminder();
        svc.serviceType = parseInt(serviceTypeStr, 0);
        svc.dueKm = parseInt(telemetry.get("dueKm"), 0);
        svc.dueDays = parseInt(telemetry.get("dueDays"), 0);
        svc.lastServiceKm = parseInt(telemetry.get("lastServiceKm"), 0);
        svc.lastServiceDate = parseLong(telemetry.get("lastServiceDate"), 0L);
        svc.description = telemetry.get("description");
        return svc;
    }

    // Get parsed Trip Summary
    BikeProtocol.TripSummary getTripSummary() {
        String distanceStr = telemetry.get("distanceKm");
        if (distanceStr == null) return null;
        BikeProtocol.TripSummary trip = new BikeProtocol.TripSummary();
        trip.distanceKm = parseFloat(distanceStr, 0f);
        trip.durationSeconds = parseInt(telemetry.get("durationMin"), 0) * 60;
        trip.avgSpeedKph = parseFloat(telemetry.get("avgSpeedKph"), 0f);
        trip.maxSpeedKph = parseFloat(telemetry.get("maxSpeedKph"), 0f);
        trip.avgMileageKmpl = parseFloat(telemetry.get("avgMileageKmpl"), 0f);
        trip.fuelUsedL = parseFloat(telemetry.get("fuelUsedL"), 0f);
        trip.rideMode = parseInt(telemetry.get("rideMode"), 0);
        trip.avgLeanAngle = parseFloat(telemetry.get("avgLeanAngle"), 0f);
        trip.maxLeanAngle = parseFloat(telemetry.get("maxLeanAngle"), 0f);
        trip.hardBrakingEvents = parseInt(telemetry.get("hardBrakingEvents"), 0);
        trip.hardAccelEvents = parseInt(telemetry.get("hardAccelEvents"), 0);
        return trip;
    }

    // Get parsed Helmet Data
    BikeProtocol.HelmetData getHelmetData() {
        String helmetTypeStr = telemetry.get("helmetType");
        if (helmetTypeStr == null) return null;
        BikeProtocol.HelmetData helmet = new BikeProtocol.HelmetData();
        helmet.helmetType = parseInt(helmetTypeStr, 0);
        helmet.batteryPercent = parseInt(telemetry.get("batteryPercent"), 0);
        helmet.connected = Boolean.parseBoolean(telemetry.getOrDefault("connected", "false"));
        helmet.signalStrength = parseInt(telemetry.get("signalStrength"), 0);
        helmet.firmwareVersion = telemetry.get("firmwareVersion");
        helmet.micActive = Boolean.parseBoolean(telemetry.getOrDefault("micActive", "false"));
        helmet.speakerActive = Boolean.parseBoolean(telemetry.getOrDefault("speakerActive", "false"));
        helmet.volumeLevel = parseInt(telemetry.get("volumeLevel"), 0);
        return helmet;
    }

    private static float parseFloat(String s, float def) {
        try { return s != null ? Float.parseFloat(s) : def; } catch (NumberFormatException e) { return def; }
    }
    private static int parseInt(String s, int def) {
        try { return s != null ? Integer.parseInt(s) : def; } catch (NumberFormatException e) { return def; }
    }
    private static long parseLong(String s, long def) {
        try { return s != null ? Long.parseLong(s) : def; } catch (NumberFormatException e) { return def; }
    }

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
        wantsConnection = true;
        manualScanning = false;
        if (gatt != null) closeGatt(gatt);
        startScan();
    }

    // ========== NEW OUTGOING FRAMES (App -> Cluster) ==========

    // Set Ride Mode (Rain/Urban/Sport/Track)
    // Frame ID: 0x3C (inferred from APK analysis)
    void setRideMode(int mode) {
        if (!connected || writeCharacteristic == null) return;
        byte[] frame = BikeProtocol.setRideModeFrame(mode);
        sendFrameDirect(frame, "set_ride_mode_" + mode);
        log("ride_mode_change_requested", mapOf("mode", mode));
    }

    // Send Caller Name to Cluster
    // Frame prefix: [C (0x5B 0x43)
    void sendCallerName(String callerName) {
        if (!connected || writeCharacteristic == null) return;
        byte[] frame = BikeProtocol.callerNameFrame(callerName);
        sendFrameDirect(frame, "caller_name");
        log("caller_name_sent", mapOf("name", callerName != null ? callerName : ""));
    }

    // Send SMS to Cluster
    // Frame prefix: [S (0x5B 0x53)
    void sendSMS(String sender, String body) {
        if (!connected || writeCharacteristic == null) return;
        byte[] frame = BikeProtocol.smsFrame(sender, body);
        sendFrameDirect(frame, "sms");
        log("sms_sent", mapOf("sender", sender != null ? sender : "", "body_length", body != null ? body.length() : 0));
    }

    // Send Location Tag
    // Frame prefix: [\ (0x5B 0x5C)
    void sendLocationTag(String location) {
        if (!connected || writeCharacteristic == null) return;
        byte[] frame = BikeProtocol.locationTagFrame(location);
        sendFrameDirect(frame, "location_tag");
        log("location_tag_sent", mapOf("location", location != null ? location : ""));
    }

    // Send Custom Message with Feedback ID
    // Frame prefix: [L (0x5B 0x4C)
    void sendCustomMessage(int feedbackId, String message) {
        if (!connected || writeCharacteristic == null) return;
        byte[] frame = BikeProtocol.customMessageFrame(feedbackId, message);
        sendFrameDirect(frame, "custom_message_fb" + feedbackId);
        log("custom_message_sent", mapOf("feedback_id", feedbackId, "message", message != null ? message : ""));
    }

    // Send Climate Frame
    // Frame prefix: [] (0x5B 0x5D)
    void sendClimateFrame(int temp, int fanSpeed, int mode) {
        if (!connected || writeCharacteristic == null) return;
        byte[] frame = BikeProtocol.climateFrame(temp, fanSpeed, mode);
        sendFrameDirect(frame, "climate");
        log("climate_sent", mapOf("temp", temp, "fan", fanSpeed, "mode", mode));
    }

    // Send Speedo Mode Change
    // Frame ID: 0x3D (inferred)
    void sendSpeedoModeChange(int mode) {
        if (!connected || writeCharacteristic == null) return;
        byte[] frame = BikeProtocol.speedoModeChangeFrame(mode);
        sendFrameDirect(frame, "speedo_mode_change_" + mode);
        log("speedo_mode_change_requested", mapOf("mode", mode));
    }

    // Send Reset Speedo Mode Change
    // Frame ID: 0x3E (inferred)
    void sendResetSpeedoModeChange() {
        if (!connected || writeCharacteristic == null) return;
        byte[] frame = BikeProtocol.resetSpeedoModeChangeFrame();
        sendFrameDirect(frame, "reset_speedo_mode");
        log("speedo_mode_reset_requested", mapOf());
    }

    // Send Illumination Control
    // Frame ID: 0x3F (inferred)
    void sendIllumination(int level) {
        if (!connected || writeCharacteristic == null) return;
        byte[] frame = BikeProtocol.illuminationFrame(level);
        sendFrameDirect(frame, "illumination_" + level);
        log("illumination_requested", mapOf("level", level));
    }

    // Send Disconnect Command to Cluster
    // Frame ID: 0x40 (inferred)
    void sendDisconnectCluster() {
        if (!connected || writeCharacteristic == null) return;
        byte[] frame = BikeProtocol.disconnectClusterFrame();
        sendFrameDirect(frame, "disconnect_cluster");
        log("disconnect_cluster_requested", mapOf());
    }

    // Send Clear Call Notification
    // Frame ID: 0x41 (inferred)
    void sendClearCall() {
        if (!connected || writeCharacteristic == null) return;
        byte[] frame = BikeProtocol.clearCallFrame();
        sendFrameDirect(frame, "clear_call");
        log("clear_call_requested", mapOf());
    }

    // Send Reject/Disconnect Call
    // Frame ID 0x42 collides with identifier frame (per protocol audit).
    // The RTR 310 cluster does not accept a standalone call-reject command.
    void sendRejectCall() {
        if (!connected || writeCharacteristic == null) return;
        // No BLE command sent; call reject is handled by the phone OS.
        log("reject_call_requested", mapOf());
    }

    // Send Vehicle Data (Initial Sync)
    // Frame ID: 0x43 (inferred)
    void sendVehicleData(String vin, String model, int year, String firmware) {
        if (!connected || writeCharacteristic == null) return;
        byte[] frame = BikeProtocol.vehicleDataFrame(vin, model, year, firmware);
        sendFrameDirect(frame, "vehicle_data");
        log("vehicle_data_sent", mapOf("vin", vin != null ? vin : "", "model", model != null ? model : ""));
    }

    // Send Accessory Data (Helmet, etc.)
    // Frame ID: 0x44 (inferred)
    void sendAccessoryData(int accessoryType, byte[] data) {
        if (!connected || writeCharacteristic == null) return;
        byte[] frame = BikeProtocol.accessoryDataFrame(accessoryType, data);
        sendFrameDirect(frame, "accessory_data_" + accessoryType);
        log("accessory_data_sent", mapOf("type", accessoryType, "data_length", data != null ? data.length : 0));
    }

    // Request OTA Update Check
    void requestOtaCheck(int updateType) {
        if (!connected || writeCharacteristic == null) return;
        byte[] frame = BikeProtocol.requestOtaCheckFrame(updateType);
        sendFrameDirect(frame, "ota_check_" + updateType);
        log("ota_check_requested", mapOf("update_type", updateType));
    }

    // OTA Update Control (start/pause/resume/cancel)
    void otaControl(int updateType, int action) {
        if (!connected || writeCharacteristic == null) return;
        byte[] frame = BikeProtocol.otaControlFrame(updateType, action);
        sendFrameDirect(frame, "ota_control_t" + updateType + "_a" + action);
        log("ota_control_requested", mapOf("update_type", updateType, "action", action));
    }

    // Navigation Start
    void startNavigation(String destination, float destLat, float destLon) {
        if (!connected || writeCharacteristic == null) return;
        byte[] frame = BikeProtocol.navigationStartFrame(destination, destLat, destLon);
        sendFrameDirect(frame, "nav_start");
        log("navigation_start_requested", mapOf("destination", destination != null ? destination : ""));
    }

    // Navigation Cancel
    void cancelNavigation() {
        if (!connected || writeCharacteristic == null) return;
        byte[] frame = BikeProtocol.navigationCancelFrame();
        sendFrameDirect(frame, "nav_cancel");
        log("navigation_cancel_requested", mapOf());
    }

    // Service Reminder Acknowledge
    void acknowledgeServiceReminder(int serviceType) {
        if (!connected || writeCharacteristic == null) return;
        byte[] frame = BikeProtocol.serviceReminderAckFrame(serviceType);
        sendFrameDirect(frame, "service_ack_" + serviceType);
        log("service_reminder_acknowledged", mapOf("service_type", serviceType));
    }

    // Set Units (Metric/Imperial)
    /** Units changes are now reflected in the status frame (mobileStatusFrame). */
    void setUnits(boolean metric) {
        if (!connected || writeCharacteristic == null) return;
        // No standalone unit‑system BLE command; the cluster ignores it.
        // Units preference is stored locally and reflected in mobileStatusFrame.
        log("units_changed", mapOf("metric", metric));
    }

    // Set Time/Date
    void setTimeDate(long epochMs) {
        if (!connected || writeCharacteristic == null) return;
        byte[] frame = BikeProtocol.setTimeDateFrame(epochMs);
        sendFrameDirect(frame, "set_time_date");
        log("time_date_set", mapOf("epoch_ms", epochMs));
    }

    // Request Vehicle Info
    /** Vehicle info is read from cluster telemetry (0x5A 0x11 / 0x5A 0x7D). */
    void requestVehicleInfo() {
        if (!connected || writeCharacteristic == null) return;
        // No dedicated BLE response; read-only info available via telemetry.
        log("vehicle_info_requested", mapOf());
    }

    // Request Trip Summary
    void requestTripSummary(int tripId) {
        if (!connected || writeCharacteristic == null) return;
        byte[] frame = BikeProtocol.requestTripSummaryFrame(tripId);
        sendFrameDirect(frame, "request_trip_" + tripId);
        log("trip_summary_requested", mapOf("trip_id", tripId));
    }

    // Helmet Control
    /** Not part of RTR 310 cluster protocol; TVS Connect uses third‑party BluArmor SDK. */
    void helmetControl(int action, int param) {
        if (!connected || writeCharacteristic == null) return;
        // No BLE command sent; helmet functions are outside cluster scope.
        log("helmet_control_requested", mapOf("action", action, "param", param));
    }

    // Music Control
    void musicControl(int action, int volume) {
        if (!connected || writeCharacteristic == null) return;
        byte[] frame = BikeProtocol.musicControlFrame(action, volume);
        sendFrameDirect(frame, "music_ctrl_a" + action + "_v" + volume);
        log("music_control_requested", mapOf("action", action, "volume", volume));
    }

    // Crash Alert Acknowledge
    void acknowledgeCrashAlert(int alertId) {
        if (!connected || writeCharacteristic == null) return;
        byte[] frame = BikeProtocol.crashAlertAckFrame(alertId);
        sendFrameDirect(frame, "crash_ack_" + alertId);
        log("crash_alert_acknowledged", mapOf("alert_id", alertId));
    }

    // Emergency Contact Config
    void setEmergencyContact(String name, String phone, int priority) {
        if (!connected || writeCharacteristic == null) return;
        byte[] frame = BikeProtocol.emergencyContactFrame(name, phone, priority);
        sendFrameDirect(frame, "emergency_contact_p" + priority);
        log("emergency_contact_set", mapOf("name", name != null ? name : "", "phone", phone != null ? phone : "", "priority", priority));
    }

    // DigiDoc Request
    void requestDigiDoc(int docType) {
        if (!connected || writeCharacteristic == null) return;
        byte[] frame = BikeProtocol.digiDocRequestFrame(docType);
        sendFrameDirect(frame, "digidoc_req_" + docType);
        log("digidoc_requested", mapOf("doc_type", docType));
    }

    // Send Mobile Data Short
    void sendMobileDataShort(String data) {
        if (!connected || writeCharacteristic == null) return;
        byte[] frame = BikeProtocol.mobileDataShortFrame(data);
        sendFrameDirect(frame, "mobile_short");
        log("mobile_data_short_sent", mapOf("data", data != null ? data : ""));
    }

    // ========== END NEW OUTGOING FRAMES ==========

    // Called from NavNotificationListener to send navigation frames directly
    void sendFrameDirect(byte[] frame, String label) {
        if (!connected || writeCharacteristic == null) {
            Log.w(TAG, "sendFrameDirect: not connected or no write characteristic");
            return;
        }
        if (frame.length > negotiatedMtu - 3) {
            Log.w(TAG, "sendFrameDirect: frame too large for MTU " + frame.length + " > " + (negotiatedMtu - 3));
            return;
        }
        // Log the actual frame bytes being sent (for debugging navigation)
        StringBuilder frameHex = new StringBuilder();
        for (int i = 0; i < frame.length; i++) {
            if (i > 0) frameHex.append(' ');
            frameHex.append(String.format(Locale.US, "%02X", frame[i] & 0xFF));
        }
        Log.i(TAG, "TX " + label + " [" + frame.length + " bytes]: " + frameHex.toString());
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

    void sendDocument(Bitmap bitmap, String name, int picture) {
        if (!connected || writeCharacteristic == null) {
            transferMessage = "Connect to the bike before sending a document.";
            notifyTransferUpdated();
            return;
        }
        if (transferActive) return;
        transferActive = true;
        transferProgress = 0;
        transferMessage = "Preparing 800 × 480 image…";
        notifyTransferUpdated();
        writes.execute(() -> {
            try {
                byte[] payload = BikeProtocol.documentPixels(bitmap);
                int chunkSize = 128;
                int total = (payload.length + chunkSize - 1) / chunkSize;
                if (total > 6000) throw new IOException("Image exceeds the bike transfer limit");
                latestAckFrame = 0;
                latestAckStatus = 0;
                log("document_transfer_started", mapOf("picture_number", picture, "frames", total, "payload_bytes", payload.length));
                sendAndWait(BikeProtocol.documentInit(picture, total, 1, 1, name), "document_init");
                Thread.sleep(150);
                for (int sequence = 1; sequence <= total; sequence++) {
                    int start = (sequence - 1) * chunkSize;
                    byte[] chunk = java.util.Arrays.copyOfRange(payload, start, Math.min(start + chunkSize, payload.length));
                    sendAndWait(BikeProtocol.documentChunk(sequence, chunk), "document_chunk_" + sequence);
                    final int percent = (sequence * 100) / total;
                    final int currentSequence = sequence;
                    mainHandler.post(() -> {
                        transferProgress = percent;
                        transferMessage = "Sending… " + currentSequence + " / " + total;
                        notifyTransferUpdated();
                    });
                    if (sequence % 20 == 0 && sequence < total) waitForAck(sequence, 1, 8);
                }
                sendAndWait(BikeProtocol.documentInit(picture, total, total, 3, name), "document_complete");
                if (waitForAck(total, 3, 8)) {
                    transferMessage = "Bike confirmed the document.";
                    log("document_transfer_completed", mapOf("acknowledged_frames", latestAckFrame, "status", latestAckStatus));
                    sendDocumentDisplayMessage(name);
                } else {
                    transferMessage = "Sent all image data; bike confirmation was not received.";
                    log("document_transfer_unconfirmed", mapOf("sent_frames", total));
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

    private boolean waitForAck(int frame, int status, int timeoutSeconds) throws InterruptedException, IOException {
        long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
        synchronized (ackLock) {
            while (System.currentTimeMillis() < deadline) {
                if (latestAckFrame >= frame) {
                    if (latestAckStatus != status) throw new IOException("Bike rejected transfer (status " + latestAckStatus + ")");
                    return true;
                }
                ackLock.wait(100);
            }
        }
        if (status == 3) return false;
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
        log("write_tx", mapOf("label", label, "length", data.length));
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
                sendAndWait(BikeProtocol.mobileStatusFrame(readBatteryPercent()), "mobile_status_0x4A_initial");
                log("phone_status_cycle_started", mapOf("interval_seconds", 2, "signal_level", 3, "signal_is_mock", true));
            } catch (Exception e) {
                log("phone_session_write_failed", mapOf("error", e.toString()));
            }
        });
    }

    private void handleNotification(byte[] raw) {
        notificationCount++;
        int frameId = raw.length > 1 ? raw[1] & 0xFF : -1;
        logChangedNotification(raw, frameId);
        Map<String, String> fields = BikeProtocol.decodeNotification(raw);
        if (fields.containsKey("ackFrame")) {
            latestAckFrame = Integer.parseInt(fields.get("ackFrame"));
            latestAckStatus = Integer.parseInt(fields.get("ackStatus"));
            synchronized (ackLock) { ackLock.notifyAll(); }
            log("document_ack_received", mapOf("frame", latestAckFrame, "status", latestAckStatus));
            notifyTransferUpdated();
            return;
        }
        if (!fields.isEmpty()) telemetry.putAll(fields);
        if (raw.length >= 3 && raw[0] == 0x5A && (raw[1] & 0xFF) == 0x6B) {
            handleMusicCommand(raw[2] & 0xFF);
        }
        long now = System.currentTimeMillis();
        if (phoneSessionStarted && !transferActive && now - lastStatusWriteAt >= 2000) {
            lastStatusWriteAt = now;
            writes.execute(() -> {
                try { sendAndWait(BikeProtocol.mobileStatusFrame(readBatteryPercent()), "mobile_status_0x4A_periodic"); }
                catch (Exception e) { log("mobile_status_write_failed", mapOf("error", e.toString())); }
            });
        }
        notifyBikeUpdated();
    }

    private void logChangedNotification(byte[] raw, int frameId) {
        if (frameId < 0 || raw.length < 2) return;
        boolean sensitive = (raw[0] == 0x5A && frameId == 0x7D) || (raw[0] == 0x5B && frameId == 0x42);
        boolean plainMusic = raw[0] == 0x5A && frameId == 0x6B;
        boolean knownMasked = !plainMusic && !sensitive && raw.length >= 4
                && ((raw[0] == 0x5A && (frameId == 0x10 || frameId == 0x11 || frameId == 0x12 || frameId == 0x5F))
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
        decodedFields.remove("frame");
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

    private String bikeByteMapping(int frameId, int index) {
        if (frameId == 0x10) {
            switch (index) {
                case 2: return "speedKph";
                case 3: case 4: case 5: return "odometerKm, tenths of km";
                case 6: return "fuelPercent";
                case 7: return "averageSpeedKph";
                case 8: return "mileageRaw, scale unconfirmed";
                case 9: return "topSpeedKph";
                case 10: return "throttlePercent";
                case 11: return "switchStatusRaw and locationTagRaw alias";
                case 12: return "zeroTo60Seconds, tenths";
                case 13: return "averageMileageRaw, scale unconfirmed";
                case 14: case 15: return "tripFMeterRaw";
                case 16: case 17: return "engineRPM";
            }
        } else if (frameId == 0x11) {
            switch (index) {
                case 2: return "vehicleDirectionRaw; bit 0x10 = sideStandSensorStatus";
                case 3: return "vehicleState1Raw; bit 0x40 = sideStandStatus (set Down, clear Up)";
                case 4: return "serviceReminderRaw";
                case 5: return "gear";
                case 6: return "vehicleState2Raw and batteryVoltageRaw alias";
                case 7: return "softwareVersionRaw";
                case 8: return "milBlinkCodeRaw";
                case 9: return "vehicleModelRaw";
                case 10: return "vehicleDiagnosticsRaw";
                case 11: return "reserved";
                case 12: return "turnSignalCode: 0 Off, 1 Right, 2 Left, 3 Hazard";
                case 13: return "engineTemperatureRaw, tellTaleStatusRaw and reserve alias";
                case 14: return "screenMatrixRaw";
                case 15: return "vehicleState3Raw";
                case 16: return "absMilBlinkCodeRaw";
                case 17: return "rideModeCode low nibble; whole byte vehicleModeRaw";
            }
        } else if (frameId == 0x12 || frameId == 0x14) {
            // U399LoggedData frame (0x12 = SPEEDO_METER_3, 0x14 = DATA_SPEED_LOGGED)
            // Payload bytes 2-18 (17 bytes) parsed by U399LoggedData.parse()
            switch (index) {
                case 2: case 3: return "speed (uint16, 0.1 km/h)";
                case 4: case 5: return "engineRPM (uint16)";
                case 6: return "gearPosition (uint8)";
                case 7: return "throttlePosition (uint8, %)";
                case 8: case 9: return "odometer (uint16, 0.1 km, low 16 bits)";
                case 10: case 11: return "tripMeter (uint16, 0.01 km)";
                case 12: return "fuelLevel (uint8, %)";
                case 13: return "batteryVoltage (uint8, 0.1V)";
                case 14: return "engineTemperature (int8, °C)";
                case 15: return "intakeAirTemperature (int8, °C)";
                case 16: return "leanAngle (int8, 0.5°)";
                case 17: return "wheelAngleOffset (int8, °)";
                case 18: return "dataId (uint8)";
                // Derived fields (not in raw frame): acceleration, avgSpeed, mileage, checksum
            }
        } else if (frameId == 0x5F) {
            // PerformanceMetrics frame
            // Payload bytes 2-18 (17 bytes) parsed by PerformanceMetrics.parse()
            switch (index) {
                case 2: case 3: return "zeroToSixtySeconds (uint16, 0.01s)";
                case 4: case 5: return "zeroToHundredSeconds (uint16, 0.01s)";
                case 6: case 7: return "maxGForceLateral (uint16, 0.01G)";
                case 8: case 9: return "maxGForceLongitudinal (uint16, 0.01G)";
                case 10: case 11: return "maxAcceleration (uint16, 0.01 m/s²)";
                case 12: case 13: return "maxDeceleration (uint16, 0.01 m/s²)";
                case 14: return "maxLeanAngle (uint8, 0.5°)";
                case 15: return "maxWheelieAngle (uint8, 0.5°)";
                case 16: return "lapCount (uint8)";
                case 17: case 18: return "bestLapTimeMs (uint16, seconds * 1000)";
            }
        } else if (frameId >= 0x50 && frameId <= 0x57) {
            // TPMS frames
            return "TPMS sensor data (front/rear pressure, temp, battery, MAC, status)";
        } else if (frameId == 0x58) {
            // Voice Assist status frame
            return "Voice Assist status (active, listening, wakeWord, commandId, confidence)";
        } else if (frameId == 0x6B && index == 2) {
            return "music command: 2 Down, 3 Enter, 4 Back";
        } else if (frameId == 0x59) {
            // Crash Alert frame
            switch (index) {
                case 2: return "alertType (0=normal, 1=fall, 2=impact)";
                case 3: return "severity (1-5)";
                case 4: case 5: case 6: case 7: case 8: case 9: case 10: case 11: return "timestamp (uint64, epoch ms/1000)";
                case 12: return "gForceX (int8, 0.1G)";
                case 13: return "gForceY (int8, 0.1G)";
                case 14: return "gForceZ (int8, 0.1G)";
                case 15: return "leanAngle (int8, 0.5°)";
                case 16: return "speedKph (uint8)";
            }
        } else if (frameId >= 0x5A && frameId <= 0x5D) {
            // OTA Update status frames
            switch (index) {
                case 2: return "updateType (0=cluster, 1=ECU, 2=TPMS, 3=BCM)";
                case 3: return "status (0=idle, 1=checking, 2=downloading, 3=installing, 4=complete, 5=failed)";
                case 4: return "progressPercent (0-100)";
                case 5: return "mandatory flag";
                case 6: return "errorCode";
            }
        } else if (frameId == 0x5E) {
            // Navigation TBT frame
            switch (index) {
                case 2: return "maneuverType (0=none, 1=left, 2=right, 3=straight, 4=uturn, 5=roundabout, 6=ramp)";
                case 3: case 4: return "distanceMeters (uint16)";
                case 5: case 6: return "timeSeconds (uint16)";
                case 7: return "instructionType";
            }
        } else if (frameId == 0x60) {
            // Service Reminder frame
            switch (index) {
                case 2: return "serviceType (0=oil, 1=general, 2=brake, 3=chain, 4=tire, 5=battery)";
                case 3: case 4: return "dueKm (uint16)";
                case 5: return "dueDays (uint8)";
                case 6: case 7: case 8: return "lastServiceKm (uint24)";
                case 9: case 10: case 11: case 12: case 13: case 14: return "lastServiceDate (uint48, epoch ms/1000)";
            }
        } else if (frameId == 0x61) {
            // Trip Summary frame
            switch (index) {
                case 2: case 3: return "distanceKm (uint16, 0.01 km)";
                case 4: case 5: case 6: return "durationSeconds (uint24)";
                case 7: return "avgSpeedKph (uint8, 0.1 km/h)";
                case 8: return "maxSpeedKph (uint8)";
                case 9: return "avgMileageKmpl (uint8, 0.1 km/L)";
                case 10: return "fuelUsedL (uint8, 0.01 L)";
                case 11: return "rideMode (low nibble)";
                case 12: return "avgLeanAngle (int8, 0.5°)";
                case 13: return "maxLeanAngle (int8, 0.5°)";
                case 14: return "hardBrakingEvents (uint8)";
                case 15: return "hardAccelEvents (uint8)";
            }
        } else if (frameId == 0x62) {
            // Helmet/Accessory status frame
            switch (index) {
                case 2: return "helmetType (0=none, 1=SmartXonnect, 2=Generic)";
                case 3: return "batteryPercent (0-100)";
                case 4: return "connected flag";
                case 5: return "signalStrength (int8 RSSI)";
                case 6: return "micActive flag";
                case 7: return "speakerActive flag";
                case 8: return "volumeLevel (0-100)";
            }
        } else if (frameId == 0x63) {
            // Vehicle Info frame
            switch (index) {
                case 2: case 3: case 4: case 5: case 6: case 7: case 8: case 9: return "VIN (8 chars ASCII)";
                case 10: case 11: case 12: case 13: return "modelName (4 chars ASCII)";
                case 14: return "year";
                case 15: return "engineType (0=ICE, 1=EV, 2=Hybrid)";
                case 16: case 17: return "displacementCc (uint16)";
            }
        } else if (frameId == 0x64) {
            // DigiDoc frame
            switch (index) {
                case 2: return "docType (0=RC, 1=Insurance, 2=PUC, 3=License)";
                case 3: return "status (0=none, 1=valid, 2=expired, 3=expiring)";
            }
        } else if (frameId >= 0x65 && frameId <= 0x6F) {
            // Command ACK frames
            switch (index) {
                case 7: return "ackForFrame (original frame ID)";
                case 8: return "ackStatus (0=success, 1=busy, 2=invalid, 3=error)";
            }
        }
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
        int keyCode;
        switch (action) {
            case "next": keyCode = KeyEvent.KEYCODE_MEDIA_NEXT; break;
            case "previous": keyCode = KeyEvent.KEYCODE_MEDIA_PREVIOUS; break;
            case "play": keyCode = KeyEvent.KEYCODE_MEDIA_PLAY; break;
            case "pause": keyCode = KeyEvent.KEYCODE_MEDIA_PAUSE; break;
            case "toggle": keyCode = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE; break;
            case "volumeUp": adjustMediaVolume(AudioManager.ADJUST_RAISE, command, action); return;
            case "volumeDown": adjustMediaVolume(AudioManager.ADJUST_LOWER, command, action); return;
            default:
                log("music_command_invalid_mapping", mapOf("bike_command", command, "action", action));
                return;
        }
        AudioManager audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (audio == null) {
            log("music_command_failed", mapOf("reason", "audio_service_unavailable"));
            return;
        }
        long eventTime = android.os.SystemClock.uptimeMillis();
        audio.dispatchMediaKeyEvent(new KeyEvent(eventTime, eventTime, KeyEvent.ACTION_DOWN, keyCode, 0));
        audio.dispatchMediaKeyEvent(new KeyEvent(android.os.SystemClock.uptimeMillis(), eventTime, KeyEvent.ACTION_UP, keyCode, 0));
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

    private boolean hasBluetoothPermissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            return checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
                    && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
        }
        return Build.VERSION.SDK_INT < 23 || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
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
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            else startForeground(NOTIFICATION_ID, notification);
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
