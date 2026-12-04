package com.limelight.nubeplay;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/**
 * Drawn on top of the stream (Moonlight's Game screen) during a NubePlay session:
 * - a small time-left clock at the top center,
 * - a full-screen panel while the game loads or after it crashes (Try again / End session),
 * - a red "Leave session" button on that panel.
 * The stream keeps running underneath, so retrying needs no reconnect.
 */
public class NubeStreamOverlay {
    private final Activity activity;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final TextView clock;
    private final FrameLayout panel;
    private final TextView title;
    private final TextView message;
    private final ProgressBar spinner;
    private final LinearLayout buttons;
    private String shownPrompt = "";
    private boolean stopped;

    // smooth countdown: only corrected by the server when it is more than 3 seconds off
    private double left;
    private boolean running;
    private long lastSync;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (stopped) {
                return;
            }
            update();
            handler.postDelayed(this, 500);
        }
    };

    public NubeStreamOverlay(Activity a) {
        activity = a;
        FrameLayout root = a.findViewById(android.R.id.content);

        clock = NubeUi.text(a, "", 13, Color.WHITE, true);
        clock.setBackground(NubeUi.rounded(0x99000000, NubeUi.dp(a, 6)));
        int p = NubeUi.dp(a, 6);
        clock.setPadding(p * 2, p, p * 2, p);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        clp.setMargins(0, NubeUi.dp(a, 8), 0, 0);     // top-left belongs to the on-screen controls' gear button
        clock.setVisibility(View.GONE);
        root.addView(clock, clp);

        panel = new FrameLayout(a);
        panel.setBackgroundColor(0xF0000000);
        panel.setClickable(true);       // touches on the panel don't reach the game
        panel.setVisibility(View.GONE);
        LinearLayout center = NubeUi.column(a);
        center.setGravity(Gravity.CENTER);
        int pad = NubeUi.dp(a, 24);
        center.setPadding(pad, pad, pad, pad);
        title = NubeUi.text(a, "", 26, Color.WHITE, true);
        title.setGravity(Gravity.CENTER);
        center.addView(title);
        message = NubeUi.text(a, "", 16, NubeUi.MUTED, false);
        message.setGravity(Gravity.CENTER);
        message.setPadding(0, NubeUi.dp(a, 12), 0, NubeUi.dp(a, 12));
        center.addView(message);
        spinner = new ProgressBar(a);
        center.addView(spinner);
        buttons = NubeUi.row(a);
        buttons.setGravity(Gravity.CENTER);
        center.addView(buttons);
        panel.addView(center, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        Button leave = NubeUi.button(a, "✕  Leave session", NubeUi.BAD);
        leave.setOnClickListener(v -> askLeave());
        FrameLayout.LayoutParams llp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        llp.setMargins(0, NubeUi.dp(a, 16), NubeUi.dp(a, 16), 0);
        panel.addView(leave, llp);
        root.addView(panel, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        handler.post(tick);
    }

    public void stop() {
        stopped = true;
        handler.removeCallbacks(tick);
    }

    /** True while our panel is showing (the game screen should ignore the back button then). */
    public boolean panelVisible() {
        return panel.getVisibility() == View.VISIBLE;
    }

    private void askLeave() {
        new AlertDialog.Builder(activity).setMessage("Leave this session? Your time stops.")
                .setPositiveButton("Leave", (d, w) -> {
                    NubeSession s = NubeSession.current();
                    if (s != null) {
                        s.leave();
                    }
                    activity.finish();
                })
                .setNegativeButton("Stay", null).show();
    }

    private void showPanel(String key, String t, String msg, String[] labels, Runnable[] actions) {
        message.setText(msg);
        if (key.equals(shownPrompt) && panelVisible()) {
            return;
        }
        shownPrompt = key;
        title.setText(t);
        buttons.removeAllViews();
        spinner.setVisibility(labels.length == 0 ? View.VISIBLE : View.GONE);
        for (int i = 0; i < labels.length; i++) {
            Button b = NubeUi.button(activity, labels[i], i == 0 ? NubeUi.ACCENT : NubeUi.LINE);
            final Runnable a = actions[i];
            b.setOnClickListener(v -> a.run());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = lp.rightMargin = NubeUi.dp(activity, 6);
            lp.topMargin = NubeUi.dp(activity, 12);
            buttons.addView(b, lp);
        }
        panel.setVisibility(View.VISIBLE);
    }

    private void update() {
        NubeSession s = NubeSession.current();
        if (s == null || s.finished) {
            activity.finish();         // the session screen shows the result
            return;
        }
        String st = s.state();
        if ("ENDED".equals(st)) {
            activity.finish();
            return;
        }

        // clock
        long now = System.currentTimeMillis();
        double predicted = left - (running ? (now - lastSync) / 1000.0 : 0);
        long server = s.remainingSeconds();
        boolean serverRunning = s.timerRunning();
        if (!(serverRunning && running && Math.abs(predicted - server) <= 3)) {
            left = server;
            running = serverRunning;
            lastSync = now;
            predicted = left;
        }
        clock.setText((running ? "Time left " : "Paused · ") + NubeUi.clock(Math.round(predicted)));
        clock.setTextColor(predicted < 60 ? NubeUi.BAD : predicted < 300 ? NubeUi.WARN : Color.WHITE);
        clock.setVisibility(View.VISIBLE);

        String game = s.gameName != null ? s.gameName : "NubePlay";
        switch (st) {
            case "PLAYING":
                panel.setVisibility(View.GONE);
                shownPrompt = "";
                break;
            case "CRASHED":
                showPanel("crashed:" + s.message(), "The game stopped", s.message() + "\nThe timer is paused.",
                        new String[]{"Try again", "End session"},
                        new Runnable[]{() -> {
                            shownPrompt = "";
                            showPanel("retry", game, "Restarting the game...", new String[0], new Runnable[0]);
                            s.retry();
                        }, () -> {
                            showPanel("ending", game, "Ending the session...", new String[0], new Runnable[0]);
                            s.end();
                        }});
                break;
            default:   // LOADING and anything before it
                String m = s.offlineMessage != null ? s.offlineMessage : s.message();
                showPanel("loading:" + m, game, m.isEmpty() ? "Loading your game..." : m,
                        new String[0], new Runnable[0]);
                break;
        }
    }
}
