package com.rtrlink.android;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.CallLog;
import android.provider.ContactsContract;
import android.provider.Telephony;
import android.telecom.TelecomManager;
import android.telephony.SignalStrength;
import android.telephony.SmsManager;
import android.telephony.SmsMessage;
import android.telephony.TelephonyManager;

import java.util.HashMap;
import java.util.Map;

/**
 * Calls, SMS, missed calls and signal for the cluster. Works like TVS Connect: the caller name is repeated every
 * half second while the phone rings, and the bike reports accept (1) or reject (2) from the handlebar.
 */
final class PhoneIntegration {
    interface Host {
        void sendToBike(byte[] frame, String label);
        void phoneStatusChanged();
        boolean isBikeConnected();
        boolean isRiding();
        void logPhone(String event);
    }

    private static final long CALLER_REPEAT_MS = 500;
    private static final long CALLER_MAX_MS = 60_000;
    private static final long REPLY_GAP_MS = 10 * 60_000L;

    private final Context context;
    private final AppSettings settings;
    private final Host host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final TelephonyManager telephony;
    private final Map<String, Long> repliedAt = new HashMap<>();

    private boolean started;
    private String phoneState = TelephonyManager.EXTRA_STATE_IDLE;
    private String incomingNumber = "";
    private boolean answered;
    private boolean rejectedByDnd;
    private long ringingSince;
    private int lastHandlebarCode;
    private volatile int callState = BikeProtocol.CALL_IDLE;
    private volatile int missedCalls;

    private final Runnable callerRepeat = new Runnable() {
        @Override public void run() {
            if (!isRinging() || System.currentTimeMillis() - ringingSince > CALLER_MAX_MS) return;
            if (host.isBikeConnected()) host.sendToBike(BikeProtocol.callerNameFrame(displayName(incomingNumber)), "caller_name_0x43");
            main.postDelayed(this, CALLER_REPEAT_MS);
        }
    };

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent intent) {
            if (TelephonyManager.ACTION_PHONE_STATE_CHANGED.equals(intent.getAction())) {
                onPhoneState(intent.getStringExtra(TelephonyManager.EXTRA_STATE), intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER));
            } else if (Telephony.Sms.Intents.SMS_RECEIVED_ACTION.equals(intent.getAction())) {
                onSms(intent);
            }
        }
    };

    PhoneIntegration(Context context, AppSettings settings, Host host) {
        this.context = context;
        this.settings = settings;
        this.host = host;
        telephony = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
    }

    void start() {
        if (started) return;
        started = true;
        register(new IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED), null);
        // Only the phone system may deliver SMS broadcasts.
        register(new IntentFilter(Telephony.Sms.Intents.SMS_RECEIVED_ACTION), Manifest.permission.BROADCAST_SMS);
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private void register(IntentFilter filter, String senderPermission) {
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter, senderPermission, null, Context.RECEIVER_EXPORTED);
        else context.registerReceiver(receiver, filter, senderPermission, null);
    }

    void stop() {
        if (!started) return;
        started = false;
        main.removeCallbacks(callerRepeat);
        try { context.unregisterReceiver(receiver); } catch (IllegalArgumentException ignored) { }
    }

    // ---------------------------------------------------------------- calls

    private boolean isRinging() { return TelephonyManager.EXTRA_STATE_RINGING.equals(phoneState); }

    private void onPhoneState(String state, String number) {
        if (state == null) return;
        // Android sends this broadcast twice when call-log access is granted; only one copy has the number.
        if (number != null && !number.isEmpty()) incomingNumber = number;
        boolean changed = !state.equals(phoneState);
        String before = phoneState;
        phoneState = state;

        if (TelephonyManager.EXTRA_STATE_RINGING.equals(state)) {
            if (changed) { ringingSince = System.currentTimeMillis(); answered = false; rejectedByDnd = false; }
            if (settings.on(AppSettings.DND) && host.isBikeConnected() && host.isRiding()) {
                if (!rejectedByDnd) {
                    // Wait briefly for the broadcast that carries the number, so auto-reply knows who called.
                    rejectedByDnd = true;
                    main.postDelayed(() -> { if (isRinging() && endCall()) host.logPhone("call_rejected_do_not_disturb"); }, 400);
                }
            } else if (changed && settings.on(AppSettings.SHOW_CALLS)) {
                main.removeCallbacks(callerRepeat);
                main.postDelayed(callerRepeat, 150);
            }
            return;
        }
        main.removeCallbacks(callerRepeat);
        if (!changed) return;
        if (TelephonyManager.EXTRA_STATE_OFFHOOK.equals(state)) {
            answered = true;
            setCallState(BikeProtocol.CALL_ACTIVE);
            if (host.isBikeConnected()) host.sendToBike(BikeProtocol.callerNameFrame(displayName(incomingNumber)), "caller_active_0x43");
        } else {
            boolean unanswered = TelephonyManager.EXTRA_STATE_RINGING.equals(before) && !answered;
            setCallState(BikeProtocol.CALL_ENDED);
            if (host.isBikeConnected()) host.sendToBike(BikeProtocol.callerNameFrame(""), "caller_end_0x43"); // empty name clears popup
            main.postDelayed(() -> { if (callState == BikeProtocol.CALL_ENDED) setCallState(BikeProtocol.CALL_IDLE); }, 1500);
            main.postDelayed(this::refreshMissedCalls, 2500);
            if (unanswered && settings.on(AppSettings.AUTO_REPLY) && host.isBikeConnected() && host.isRiding()) autoReply(incomingNumber);
            incomingNumber = "";
        }
    }

    private void setCallState(int state) { callState = state; host.phoneStatusChanged(); }
    int callState() { return callState; }

    /** Called for every 0x10 frame. Acts once each time the code changes. */
    void onHandlebarCode(int code) {
        int before = lastHandlebarCode;
        lastHandlebarCode = code;
        if (code == before || !settings.on(AppSettings.HANDLEBAR_CALLS)) return;
        main.post(() -> {
            if (code == BikeProtocol.HANDLEBAR_ACCEPT_CALL && isRinging()) {
                if (acceptCall()) host.logPhone("call_accepted_from_handlebar");
            } else if (code == BikeProtocol.HANDLEBAR_REJECT_CALL && !TelephonyManager.EXTRA_STATE_IDLE.equals(phoneState)) {
                if (endCall()) host.logPhone("call_ended_from_handlebar");
            }
        });
    }

    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    private boolean acceptCall() {
        TelecomManager telecom = (TelecomManager) context.getSystemService(Context.TELECOM_SERVICE);
        if (telecom == null || !has(context, Manifest.permission.ANSWER_PHONE_CALLS)) return false;
        try { telecom.acceptRingingCall(); return true; } catch (SecurityException e) { return false; }
    }

    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    private boolean endCall() {
        TelecomManager telecom = (TelecomManager) context.getSystemService(Context.TELECOM_SERVICE);
        if (Build.VERSION.SDK_INT < 28 || telecom == null || !has(context, Manifest.permission.ANSWER_PHONE_CALLS)) return false;
        try { return telecom.endCall(); } catch (SecurityException e) { return false; }
    }

    private void autoReply(String number) {
        String digits = number == null ? "" : number.replaceAll("[^0-9]", "");
        if (digits.length() < 10 || digits.startsWith("1800") || digits.startsWith("1860")) return; // hidden numbers and services
        Long last = repliedAt.get(digits);
        long now = System.currentTimeMillis();
        if (last != null && now - last < REPLY_GAP_MS) return;
        String text = settings.text(AppSettings.AUTO_REPLY_TEXT, AppSettings.DEFAULT_REPLY).trim();
        if (!text.isEmpty() && sendSms(context, number, text)) { repliedAt.put(digits, now); host.logPhone("auto_reply_sent"); }
    }

    @SuppressWarnings("deprecation")
    static boolean sendSms(Context context, String number, String text) {
        if (!has(context, Manifest.permission.SEND_SMS)) return false;
        try {
            SmsManager sms = Build.VERSION.SDK_INT >= 31 ? context.getSystemService(SmsManager.class) : SmsManager.getDefault();
            sms.sendMultipartTextMessage(number, null, sms.divideMessage(text), null, null);
            return true;
        } catch (RuntimeException e) { return false; }
    }

    // ---------------------------------------------------------------- SMS

    private void onSms(Intent intent) {
        if (!settings.on(AppSettings.SHOW_SMS) || !host.isBikeConnected()) return;
        SmsMessage[] messages = Telephony.Sms.Intents.getMessagesFromIntent(intent);
        if (messages == null || messages.length == 0 || messages[0] == null) return;
        byte[] frame = BikeProtocol.smsSenderFrame(displayName(messages[0].getDisplayOriginatingAddress()));
        for (int i = 0; i < 8; i++) host.sendToBike(frame, "sms_sender_0x53"); // TVS repeats this frame too
    }

    // ---------------------------------------------------------------- names, missed calls, signal

    private String displayName(String number) {
        if (number == null || number.isEmpty()) return "Incoming call";
        if (has(context, Manifest.permission.READ_CONTACTS)) {
            Uri uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number));
            try (Cursor c = context.getContentResolver().query(uri, new String[] {ContactsContract.PhoneLookup.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst() && BikeProtocol.isReadable(c.getString(0))) return c.getString(0);
            } catch (RuntimeException ignored) { }
        }
        return number.startsWith("+91") ? number.substring(3) : number;
    }

    void refreshMissedCalls() {
        int count = 0;
        if (has(context, Manifest.permission.READ_CALL_LOG)) {
            try (Cursor c = context.getContentResolver().query(CallLog.Calls.CONTENT_URI, new String[] {CallLog.Calls._ID},
                    CallLog.Calls.TYPE + "=? AND " + CallLog.Calls.IS_READ + "=?", new String[] {"" + CallLog.Calls.MISSED_TYPE, "0"}, null)) {
                if (c != null) count = Math.min(99, c.getCount());
            } catch (RuntimeException ignored) { }
        }
        if (count != missedCalls) { missedCalls = count; host.phoneStatusChanged(); }
    }

    int missedCalls() { return missedCalls; }

    int signalLevel() {
        if (telephony == null || Build.VERSION.SDK_INT < 28) return 0;
        try {
            SignalStrength strength = telephony.getSignalStrength();
            return strength == null ? 0 : strength.getLevel();
        } catch (RuntimeException e) { return 0; }
    }

    /** TVS network codes: 3 = 3G or older, 4 = 4G, 5 = 5G, 0 = unknown. */
    @SuppressLint("MissingPermission")
    int networkCode() {
        if (telephony == null || !has(context, Manifest.permission.READ_PHONE_STATE)) return 0;
        try {
            int type = telephony.getDataNetworkType();
            if (type == TelephonyManager.NETWORK_TYPE_LTE) return 4;
            if (type == 20) return 5; // NETWORK_TYPE_NR
            return type == TelephonyManager.NETWORK_TYPE_UNKNOWN || type == 18 /* Wi-Fi calling */ ? 0 : 3;
        } catch (RuntimeException e) { return 0; }
    }

    static boolean has(Context context, String permission) {
        return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }
}
