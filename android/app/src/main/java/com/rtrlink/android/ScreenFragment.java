package com.rtrlink.android;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.fragment.app.Fragment;

import java.util.Collections;
import java.util.Map;

/** A scrolling page with a Back button. Subclasses add their content and may refresh it once a second. */
public abstract class ScreenFragment extends Fragment {
    Ui ui;
    AppSettings settings;
    private LinearLayout content;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (getActivity() == null) return;
            refresh();
            handler.postDelayed(this, 1000);
        }
    };

    abstract String title();
    abstract void build(LinearLayout page);
    void refresh() { }

    @Override public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle state) {
        Context context = requireContext();
        ui = new Ui(context);
        settings = new AppSettings(context);
        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Color.BLACK);
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(28));
        scroll.addView(page);
        LinearLayout top = ui.row();
        TextView back = ui.text("‹  Back", 14, Ui.ORANGE, true);
        back.setGravity(Gravity.CENTER_VERTICAL);
        back.setOnClickListener(v -> main().goBack());
        top.addView(back, new LinearLayout.LayoutParams(ui.dp(80), ui.dp(48)));
        TextView title = ui.text(title(), 18, Color.WHITE, true);
        title.setGravity(Gravity.CENTER);
        top.addView(title, new LinearLayout.LayoutParams(0, ui.dp(48), 1));
        top.addView(new View(context), new LinearLayout.LayoutParams(ui.dp(80), 1));
        page.addView(top);
        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        page.addView(content);
        build(content);
        return scroll;
    }

    void rebuild() {
        if (content == null || getActivity() == null) return;
        content.removeAllViews();
        build(content);
    }

    @Override public void onResume() { super.onResume(); handler.removeCallbacks(tick); handler.post(tick); }
    @Override public void onPause() { handler.removeCallbacks(tick); super.onPause(); }

    MainActivity main() { return (MainActivity) requireActivity(); }
    BikeBleService bike() { return getActivity() == null ? null : main().getBikeService(); }
    Map<String, String> telemetry() { BikeBleService b = bike(); return b == null ? Collections.emptyMap() : b.getTelemetry(); }
    void toast(String text) { if (getContext() != null) Toast.makeText(getContext(), text, Toast.LENGTH_SHORT).show(); }

    void open(Intent intent) {
        try { startActivity(intent); } catch (RuntimeException e) { toast("No app on this phone can open that"); }
    }

    void dial(String number) { open(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number)))); }
    void searchMap(String what) { open(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(what)))); }
}
