package com.rtrlink.android;

import android.content.Context;
import android.content.Intent;

/** Voice Assist trigger handler for Apache RTR 310.
 *  Checks the isVoiceAssistInvoke flag from 0x10 byte-11 decoding
 *  and can fire an appropriate intent (e.g., launch voice assistant).
 */
public class VoiceAssistHandler {

    public static final int FLAG_VOICE_ASSIST_INVOKE = 0x05;

    /** Returns true if the most recent telemetry indicates a voice assist invoke. */
    public static boolean checkVoiceAssistInvoke(java.util.Map<String, String> telemetry) {
        String flagStr = telemetry.get("isVoiceAssistInvoke");
        if (flagStr != null) {
            return Boolean.parseBoolean(flagStr);
        }
        // Fallback: check raw byte if available
        return false;
    }

    /** Fire an intent corresponding to the voice assist command. */
    public static void triggerVoiceAssist(Context context) {
        Intent intent = new Intent(Intent.ACTION_ASSIST);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }
}