package com.rtrlink.android;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** The look shared by every screen. */
final class Ui {
    // App palette: the original green + burnt-orange accents on a neutral dark background.
    static final int ACCENT = Color.rgb(233, 89, 55);   // burnt orange  #E95937 — primary action
    static final int POSITIVE = Color.rgb(200, 241, 105);// green/lime    #C8F169 — connected / live
    static final int DANGER = Color.rgb(190, 30, 30);   // red           #BE1E1E — SOS / emergency
    static final int BG = Color.rgb(8, 9, 11);          // app background #08090B
    static final int PANEL = Color.rgb(20, 21, 25);     // card surface   #141519
    static final int PANEL2 = Color.rgb(27, 29, 34);    // inner tile     #1B1D22
    static final int BORDER = Color.rgb(38, 40, 46);    // hairline       #26282E
    static final int DIM = Color.rgb(154, 160, 166);    // secondary text #9AA0A6
    static final int FAINT = Color.rgb(107, 112, 119);  // section labels #6B7077
    // Legacy aliases kept so existing references keep compiling.
    static final int ORANGE = ACCENT;
    static final int LIME = POSITIVE;

    interface OnToggle { void changed(boolean on); }

    private final Context c;
    Ui(Context context) { c = context; }

    int dp(float value) { return Math.round(c.getResources().getDisplayMetrics().density * value); }

    TextView text(String value, int sp, int color, boolean bold) {
        TextView view = new TextView(c);
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(color);
        if (bold) view.setTypeface(null, Typeface.BOLD);
        return view;
    }

    TextView note(LinearLayout parent, String value) {
        TextView view = text(value, 12, Color.LTGRAY, false);
        view.setPadding(0, dp(4), 0, dp(8));
        parent.addView(view);
        return view;
    }

    void section(LinearLayout parent, String value) {
        TextView label = text(value.toUpperCase(Locale.ENGLISH), 11, FAINT, true);
        label.setLetterSpacing(0.14f);
        label.setPadding(dp(4), dp(18), dp(4), dp(8));
        parent.addView(label);
    }

    LinearLayout card(LinearLayout parent) {
        LinearLayout view = new LinearLayout(c);
        view.setOrientation(LinearLayout.VERTICAL);
        view.setPadding(dp(16), dp(16), dp(16), dp(16));
        style(view, 16);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(10);
        parent.addView(view, params);
        return view;
    }

    LinearLayout row() {
        LinearLayout view = new LinearLayout(c);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    void style(View view, int radiusDp) { view.setBackground(round(PANEL, radiusDp)); }

    GradientDrawable round(int color, int radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radiusDp));
        shape.setStroke(dp(1), BORDER);
        return shape;
    }

    /** A solid rounded fill with no border — the shared button/pill background. */
    GradientDrawable fill(int color, int radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radiusDp));
        return shape;
    }

    /** The one button style used everywhere. */
    Button button(LinearLayout parent, String label, View.OnClickListener action) {
        Button button = new Button(c);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextColor(Color.WHITE);
        button.setTypeface(null, Typeface.BOLD);
        button.setTextSize(14);
        button.setBackground(fill(ORANGE, 12));
        button.setStateListAnimator(null);
        button.setElevation(0);
        button.setMinHeight(dp(46));
        button.setMinimumHeight(dp(46));
        button.setPadding(dp(18), dp(10), dp(18), dp(10));
        button.setOnClickListener(action);
        if (parent != null) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.topMargin = dp(8);
            parent.addView(button, params);
        }
        return button;
    }

    EditText input(LinearLayout parent, String hint, String value) {
        EditText input = new EditText(c);
        input.setSingleLine(true);
        input.setHint(hint);
        input.setHintTextColor(Color.GRAY);
        input.setTextColor(Color.WHITE);
        input.setTextSize(15);
        input.setText(value);
        input.setPadding(dp(12), dp(8), dp(12), dp(8));
        input.setBackground(round(PANEL, 10));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(50));
        params.topMargin = dp(6);
        params.bottomMargin = dp(6);
        if (parent != null) parent.addView(input, params);
        return input;
    }

    @SuppressWarnings("deprecation")
    Switch toggle(LinearLayout parent, String label, String detail, boolean on, OnToggle action) {
        Switch view = new Switch(c);
        view.setText(label);
        view.setTextColor(Color.WHITE);
        view.setTextSize(15);
        view.setMinHeight(dp(48));
        view.setChecked(on);
        view.setOnCheckedChangeListener((v, checked) -> action.changed(checked));
        parent.addView(view, new LinearLayout.LayoutParams(-1, -2));
        if (detail != null) note(parent, detail);
        return view;
    }

    /** A label with a value on the right. Returns the value view. */
    TextView field(LinearLayout parent, String label, String value) {
        LinearLayout row = row();
        row.setMinimumHeight(dp(36));
        row.addView(text(label, 13, Color.LTGRAY, false), new LinearLayout.LayoutParams(0, -2, 1));
        TextView right = text(value, 14, Color.WHITE, true);
        right.setGravity(Gravity.END);
        row.addView(right, new LinearLayout.LayoutParams(0, -2, 1));
        parent.addView(row);
        return right;
    }

    /** A tappable line that opens another screen: title + subtitle on the left, chevron on the right. */
    TextView link(LinearLayout parent, String title, String detail, View.OnClickListener action) {
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(13), dp(11), dp(13), dp(11));
        card.setBackground(round(PANEL, 13));
        LinearLayout labels = new LinearLayout(c);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.addView(text(title, 14, Color.WHITE, true));
        TextView sub = text(detail, 11, DIM, false);
        sub.setPadding(0, dp(1), 0, 0);
        labels.addView(sub);
        card.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(text("›", 18, FAINT, false));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(8);
        card.setLayoutParams(params);
        card.setOnClickListener(action);
        parent.addView(card);
        return sub;
    }

    static String date(long time) { return time <= 0 ? "—" : new SimpleDateFormat("d MMM yyyy", Locale.ENGLISH).format(new Date(time)); }
    static String dateTime(long time) { return time <= 0 ? "—" : new SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH).format(new Date(time)); }
}
