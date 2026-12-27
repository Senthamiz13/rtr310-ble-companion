package com.rtrlink.android;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Full-screen countdown shown over the lock screen. */
public final class CrashAlertActivity extends Activity {
    static final String EXTRA_OK = "ok";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView headline, detail;
    private Button ok;

    static Intent intent(Context context) {
        return new Intent(context, CrashAlertActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            CrashGuard guard = CrashGuard.current();
            int left = guard == null ? -1 : guard.secondsLeft();
            if (left >= 0) {
                headline.setText(Integer.toString(left));
                detail.setText("Crash detected. Are you OK?\nYour emergency contacts get a text when this reaches 0.");
            } else {
                headline.setText("Crash alert");
                detail.setText(guard == null ? "" : guard.result());
                ok.setText("Close");
            }
            handler.postDelayed(this, 250);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (handleOk(getIntent())) return;
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true); }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Ui ui = new Ui(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(Color.BLACK);
        root.setPadding(ui.dp(24), ui.dp(24), ui.dp(24), ui.dp(24));
        headline = ui.text("", 56, Ui.ORANGE, true);
        headline.setGravity(Gravity.CENTER);
        detail = ui.text("", 18, Color.WHITE, false);
        detail.setGravity(Gravity.CENTER);
        detail.setPadding(0, ui.dp(12), 0, ui.dp(28));
        root.addView(headline);
        root.addView(detail);
        ok = ui.button(null, "I'm OK", v -> { stopCountdown(); finish(); });
        ok.setTextSize(24);
        root.addView(ok, new LinearLayout.LayoutParams(-1, ui.dp(120)));
        ui.button(root, "Call 112", v -> startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:112"))));
        setContentView(root);
        handler.post(tick);
    }

    @Override protected void onNewIntent(Intent intent) { super.onNewIntent(intent); handleOk(intent); }

    private boolean handleOk(Intent intent) {
        if (intent == null || !intent.getBooleanExtra(EXTRA_OK, false)) return false;
        stopCountdown();
        finish();
        return true;
    }

    private static void stopCountdown() { CrashGuard guard = CrashGuard.current(); if (guard != null) guard.cancel(); }

    @Override protected void onDestroy() { handler.removeCallbacks(tick); super.onDestroy(); }
}
