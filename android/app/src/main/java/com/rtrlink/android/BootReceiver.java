package com.rtrlink.android;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Starts the bike connection after the phone restarts, only when the rider asked for that. */
public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        AppSettings settings = new AppSettings(context);
        if (!settings.on(AppSettings.START_ON_BOOT) || !settings.on(AppSettings.AUTO_CONNECT) || !BikeBleService.hasBluetoothPermissions(context)) return;
        context.startForegroundService(new Intent(context, BikeBleService.class));
    }
}
