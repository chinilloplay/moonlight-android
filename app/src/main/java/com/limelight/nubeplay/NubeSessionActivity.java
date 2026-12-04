package com.limelight.nubeplay;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONObject;

/**
 * Loading screen shown while a host is found, the game is prepared and the stream connects.
 * Opens the stream (Moonlight's Game screen) when pairing is done, and takes over again when
 * the stream closes: "Reconnect / End session", the end-of-session message and the rating.
 */
public class NubeSessionActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private NubeSession s;
    private TextView title;
    private TextView message;
    private TextView timer;
    private ProgressBar spinner;
    private LinearLayout buttons;
    private String shownPrompt = "";
    private boolean streamOnScreen;
    private boolean finishedShown;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            update();
            handler.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        NubeUi.darkWindow(this);
        s = NubeSession.current();
        if (s == null) {
            finish();
            return;
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);

        LinearLayout center = NubeUi.column(this);
        center.setGravity(Gravity.CENTER);
        int pad = NubeUi.dp(this, 24);
        center.setPadding(pad, pad, pad, pad);
        title = NubeUi.text(this, s.gameName, 28, 0xFFFFFFFF, true);
        title.setGravity(Gravity.CENTER);
        center.addView(title);
        message = NubeUi.text(this, "Looking for a host...", 17, NubeUi.MUTED, false);
        message.setGravity(Gravity.CENTER);
        message.setPadding(0, NubeUi.dp(this, 14), 0, NubeUi.dp(this, 14));
        center.addView(message);
        spinner = new ProgressBar(this);
        center.addView(spinner);
        buttons = NubeUi.row(this);
        buttons.setGravity(Gravity.CENTER);
        buttons.setPadding(0, NubeUi.dp(this, 16), 0, 0);
        center.addView(buttons);
        timer = NubeUi.text(this, "", 14, NubeUi.MUTED, false);
        timer.setGravity(Gravity.CENTER);
        timer.setPadding(0, NubeUi.dp(this, 14), 0, 0);
        center.addView(timer);
        root.addView(center, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        Button leave = NubeUi.button(this, "✕  Leave session", NubeUi.BAD);
        leave.setOnClickListener(v -> askLeave());
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        lp.setMargins(0, NubeUi.dp(this, 16), NubeUi.dp(this, 16), 0);
        root.addView(leave, lp);

        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        streamOnScreen = false;     // we are visible again: the stream screen closed
        shownPrompt = "";
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(tick);
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        askLeave();
    }

    private void askLeave() {
        new AlertDialog.Builder(this).setMessage("Leave this session? Your time stops.")
                .setPositiveButton("Leave", (d, w) -> {
                    s.leave();
                    NubeSession.clear();
                    finish();
                })
                .setNegativeButton("Stay", null).show();
    }

    private void prompt(String key, String text, String[] labels, Runnable[] actions) {
        message.setText(text);
        if (key.equals(shownPrompt)) {
            return;
        }
        shownPrompt = key;
        buttons.removeAllViews();
        spinner.setVisibility(labels.length == 0 ? View.VISIBLE : View.GONE);
        for (int i = 0; i < labels.length; i++) {
            Button b = NubeUi.button(this, labels[i], i == 0 ? NubeUi.ACCENT : NubeUi.LINE);
            final Runnable a = actions[i];
            b.setOnClickListener(v -> a.run());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = lp.rightMargin = NubeUi.dp(this, 6);
            buttons.addView(b, lp);
        }
    }

    private void update() {
        if (s.finished) {
            showFinished();
            return;
        }
        if (s.offlineMessage != null) {
            prompt("offline", s.offlineMessage + "\nTap Leave session to close this screen.", new String[0],
                    new Runnable[0]);
            return;
        }
        String st = s.state();
        timer.setText((s.timerRunning() ? "Time left " : "Time left (paused) ") + NubeUi.clock(s.remainingSeconds()));

        // Pairing finished: open the stream. The stream screen shows its own loading text and the timer.
        if (s.streamIntent != null && !s.streamRequested) {
            openStream();
            return;
        }
        switch (st) {
            case "MATCHING":
            case "PREPARING":
                prompt("wait:" + s.message(), s.message().isEmpty() ? "Preparing your game..." : s.message(),
                        new String[0], new Runnable[0]);
                break;
            case "CONNECTING":
                prompt("connecting", "Connecting to the host...", new String[0], new Runnable[0]);
                break;
            case "CRASHED":
                prompt("crashed:" + s.message(), s.message() + "\nThe timer is paused.",
                        new String[]{"Try again", "End session"},
                        new Runnable[]{this::retry, this::endSession});
                break;
            case "LOADING":
            case "PLAYING":
                if (s.streamRequested && !streamOnScreen) {
                    prompt("closed", "The stream is closed. The game is still waiting for you. Your timer is paused.",
                            new String[]{"Reconnect", "End session"},
                            new Runnable[]{this::openStream, this::endSession});
                }
                break;
            default:
                break;
        }
    }

    private void openStream() {
        if (s.streamIntent == null) {
            return;
        }
        streamOnScreen = true;
        boolean first = !s.streamRequested;
        startActivity(s.streamIntent);
        if (first) {
            s.streamOpened();
        }
    }

    private void retry() {
        shownPrompt = "";
        prompt("retrying", "Restarting the game...", new String[0], new Runnable[0]);
        s.retry();
        if (s.streamIntent != null) {
            handler.postDelayed(this::openStream, 800);
        }
    }

    private void endSession() {
        prompt("ending", "Ending the session...", new String[0], new Runnable[0]);
        s.end();
    }

    private void showFinished() {
        if (finishedShown) {
            return;
        }
        finishedShown = true;
        handler.removeCallbacks(tick);
        JSONObject v = s.view;
        String reason = v != null ? v.optString("end_reason", "") : "";
        long played = v != null ? v.optLong("billed_seconds", 0) : 0;
        long id = v != null ? v.optLong("id", s.sid) : s.sid;
        String text;
        switch (reason) {
            case "player_quit": text = "You ended the session."; break;
            case "out_of_time": text = "Your time ran out. Buy more time to keep playing."; break;
            case "no_host": text = "No host is available for this game right now. Please try again later."; break;
            case "too_many_failures": text = "The game failed too many times on that host."; break;
            case "host_disconnected": text = "The host went offline."; break;
            case "player_disconnected": text = "Your connection was lost."; break;
            default: text = v != null && !v.optString("message").isEmpty() ? v.optString("message")
                    : "Session finished.";
        }
        if (played > 0) {
            text += "\n\nYou played " + NubeUi.clock(played) + ".";
        }
        NubeSession.clear();
        final boolean rate = played > 0 && !"error".equals(reason);
        new AlertDialog.Builder(this).setTitle("NubePlay").setMessage(text).setCancelable(false)
                .setPositiveButton("OK", (d, w) -> {
                    if (rate) {
                        NubeHomeActivity.rateDialog(this, NubeApi.get(this), id, this::finish);
                    } else {
                        finish();
                    }
                })
                .show();
    }
}
