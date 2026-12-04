package com.limelight.nubeplay;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The NubePlay look (dark, rounded) for screens built in code. */
public final class NubeUi {
    public static final int BG = Color.parseColor("#0F1115");
    public static final int PANEL = Color.parseColor("#181B22");
    public static final int LINE = Color.parseColor("#2A2F3A");
    public static final int TEXT = Color.parseColor("#E8EAF0");
    public static final int MUTED = Color.parseColor("#9AA3B2");
    public static final int ACCENT = Color.parseColor("#4F8CFF");
    public static final int GOOD = Color.parseColor("#3ECF8E");
    public static final int BAD = Color.parseColor("#F05252");
    public static final int WARN = Color.parseColor("#F5A524");

    private NubeUi() {
    }

    public static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics()));
    }

    public static GradientDrawable rounded(int color, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radiusPx);
        return d;
    }

    public static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) {
            t.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return t;
    }

    public static Button button(Context c, String label, int color) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(rounded(color, dp(c, 10)));
        int p = dp(c, 12);
        b.setPadding(dp(c, 20), p, dp(c, 20), p);
        b.setMinHeight(dp(c, 48));
        return b;
    }

    public static EditText input(Context c, String hint, boolean password) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setHintTextColor(MUTED);
        e.setTextColor(TEXT);
        e.setSingleLine(true);
        e.setBackground(rounded(Color.parseColor("#0B0D11"), dp(c, 8)));
        int p = dp(c, 12);
        e.setPadding(p, p, p, p);
        e.setInputType(password
                ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        return e;
    }

    public static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public static LinearLayout card(Context c) {
        LinearLayout l = column(c);
        l.setBackground(rounded(PANEL, dp(c, 12)));
        int p = dp(c, 14);
        l.setPadding(p, p, p, p);
        return l;
    }

    /** Adds a view with full width and a bottom margin. */
    public static void add(ViewGroup parent, View v, float marginBottomDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(parent.getContext(), marginBottomDp);
        parent.addView(v, lp);
    }

    public static void darkWindow(Activity a) {
        a.getWindow().getDecorView().setBackgroundColor(BG);
        if (android.os.Build.VERSION.SDK_INT >= 21) {
            a.getWindow().setStatusBarColor(BG);
            a.getWindow().setNavigationBarColor(BG);
        }
    }

    public static String clock(long seconds) {
        if (seconds < 0) {
            seconds = 0;
        }
        return String.format(java.util.Locale.US, "%d:%02d:%02d", seconds / 3600, (seconds / 60) % 60, seconds % 60);
    }

    public static String minutes(long seconds) {
        long m = seconds / 60;
        return m >= 60 ? (m / 60) + " h " + (m % 60) + " min" : m + " min";
    }
}
