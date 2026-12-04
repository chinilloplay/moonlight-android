package com.limelight.nubeplay;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;
import android.view.KeyEvent;
import android.widget.SeekBar;
import android.widget.Toast;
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
 * - a red "Leave session" button on that panel,
 * - a gear button (top right, while playing) with every option that can change during play.
 * The stream keeps running underneath, so retrying needs no reconnect.
 */
public class NubeStreamOverlay {
    /** What the stream screen lets the gear menu change while playing. */
    public interface Controls {
        void keyboard();
        boolean controlsOn();
        void setControls(boolean on);
        void editControls();
        void setEditMode(int mode);          // 0 = playing, 1 = move buttons, 2 = resize buttons
        void setControlsHidden(boolean hidden);
        void reloadLinks();
        void refreshControls();
        boolean trackpad();
        void setTrackpad(boolean on);
        boolean stats();
        void setStats(boolean on);
        void sendKey(int androidKeyCode);
    }

    // the same saved settings the full settings screen uses, so changes stick for next time
    private static final String PREF_CONTROLS = "checkbox_show_onscreen_controls";
    private static final String PREF_TRACKPAD = "checkbox_touchscreen_trackpad";
    private static final String PREF_STATS = "checkbox_enable_perf_overlay";
    private static final String PREF_OPACITY = "seekbar_osc_opacity";

    private final Activity activity;
    private final Controls controls;
    private final TextView gear;
    private final LinearLayout editBar;
    private final TextView editHint;
    private boolean editing;
    private boolean controlsHidden;
    private long busyUntil;          // after "Try again" / "End session": keep "please wait" up for a while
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

    public NubeStreamOverlay(Activity a, Controls c) {
        activity = a;
        controls = c;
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

        gear = NubeUi.text(a, "\u2699", 24, Color.WHITE, true);
        gear.setGravity(Gravity.CENTER);
        gear.setBackground(NubeUi.rounded(0x88000000, NubeUi.dp(a, 22)));
        gear.setAlpha(0.8f);
        gear.setOnClickListener(v -> openMenu());
        FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(NubeUi.dp(a, 44), NubeUi.dp(a, 44),
                Gravity.TOP | Gravity.END);
        glp.setMargins(0, NubeUi.dp(a, 8), NubeUi.dp(a, 12), 0);
        gear.setVisibility(View.GONE);
        root.addView(gear, glp);

        // bar shown while moving / resizing the on-screen buttons
        editBar = NubeUi.column(a);
        editBar.setGravity(Gravity.CENTER);
        editBar.setBackground(NubeUi.rounded(0xDD000000, NubeUi.dp(a, 10)));
        editBar.setPadding(p * 2, p, p * 2, p);
        editHint = NubeUi.text(a, "", 13, Color.WHITE, false);
        editHint.setGravity(Gravity.CENTER);
        editBar.addView(editHint);
        LinearLayout editButtons = NubeUi.row(a);
        editButtons.setGravity(Gravity.CENTER);
        String[] editLabels = {"\u2725 Move", "\u2922 Resize", "\u2714 Save"};
        int[] editColors = {NubeUi.LINE, NubeUi.LINE, NubeUi.ACCENT};
        for (int i = 0; i < 3; i++) {
            Button b = NubeUi.button(a, editLabels[i], editColors[i]);
            final int mode = i == 2 ? 0 : i + 1;
            b.setOnClickListener(v -> setEditing(mode));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            blp.leftMargin = blp.rightMargin = NubeUi.dp(a, 4);
            blp.topMargin = NubeUi.dp(a, 6);
            editButtons.addView(b, blp);
        }
        editBar.addView(editButtons);
        FrameLayout.LayoutParams elp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        elp.setMargins(0, NubeUi.dp(a, 48), 0, 0);
        editBar.setVisibility(View.GONE);
        root.addView(editBar, elp);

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
        gear.setVisibility(View.GONE);
        if (editing) {
            setEditing(0);
        }
        hideControls(true);
        panel.setVisibility(View.VISIBLE);
    }

    private void hideControls(boolean hide) {
        if (controls != null && hide != controlsHidden) {
            controlsHidden = hide;
            controls.setControlsHidden(hide);
        }
    }

    /** 0 = stop editing and save, 1 = move buttons, 2 = resize buttons. */
    private void setEditing(int mode) {
        if (controls == null) {
            return;
        }
        controls.setEditMode(mode);
        editing = mode != 0;
        if (mode == 1) {
            editHint.setText("MOVE: drag any button to where you want it");
        } else if (mode == 2) {
            editHint.setText("RESIZE: touch a button and slide your finger right / down to make it bigger, "
                    + "left / up to make it smaller");
        } else {
            toast("Button layout saved");
        }
        editBar.setVisibility(editing ? View.VISIBLE : View.GONE);
        gear.setVisibility(editing ? View.GONE : View.VISIBLE);
    }

    // ---------------- gear menu ----------------

    private SharedPreferences prefs() {
        return PreferenceManager.getDefaultSharedPreferences(activity);
    }

    private static String onOff(boolean on) {
        return on ? "ON" : "OFF";
    }

    private void openMenu() {
        if (controls == null) {
            return;
        }
        final boolean ctl = controls.controlsOn();
        final boolean pad = controls.trackpad();
        final boolean st = controls.stats();
        String[] items = {
                "\u2328  Show / hide keyboard",
                "\uD83C\uDFAE  On-screen controller: " + onOff(ctl),
                "\u270B  Move / resize controller buttons",
                "\uD83D\uDD17  Button links (one button also presses another)",
                "\u25D0  Controller transparency",
                "\u261D  Touch mode: " + (pad ? "Trackpad (moves a mouse pointer)" : "Direct touch (tap where you click)"),
                "\uD83D\uDCCA  Performance stats: " + onOff(st),
                "\u2386  Send a key (Esc, Enter, Tab...)",
                "\u2753  Touch gestures help",
                "\u2699  All streaming settings (resolution, FPS, audio...)",
                "\u23F8  Close the picture (game and time keep running)",
                "\u2715  Leave session (your time stops)",
        };
        new AlertDialog.Builder(activity)
                .setTitle("Menu")
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0:
                            controls.keyboard();
                            break;
                        case 1:
                            controls.setControls(!ctl);
                            prefs().edit().putBoolean(PREF_CONTROLS, !ctl).apply();
                            toast("On-screen controller " + onOff(!ctl));
                            break;
                        case 2:
                            if (!ctl) {
                                controls.setControls(true);
                                prefs().edit().putBoolean(PREF_CONTROLS, true).apply();
                            }
                            setEditing(1);
                            break;
                        case 3:
                            linksDialog();
                            break;
                        case 4:
                            opacityDialog();
                            break;
                        case 5:
                            controls.setTrackpad(!pad);
                            prefs().edit().putBoolean(PREF_TRACKPAD, !pad).apply();
                            toast(!pad ? "Trackpad mode" : "Direct touch mode");
                            break;
                        case 6:
                            controls.setStats(!st);
                            prefs().edit().putBoolean(PREF_STATS, !st).apply();
                            break;
                        case 7:
                            keysDialog();
                            break;
                        case 8:
                            new AlertDialog.Builder(activity).setTitle("Touch gestures")
                                    .setMessage("Anywhere:\n"
                                            + "\u2022 Tap with 3 fingers: show / hide keyboard\n\n"
                                            + "Direct touch mode:\n"
                                            + "\u2022 Tap: click there\n"
                                            + "\u2022 Touch and hold: right click\n\n"
                                            + "Trackpad mode:\n"
                                            + "\u2022 Slide 1 finger: move the pointer\n"
                                            + "\u2022 Tap: left click\n"
                                            + "\u2022 Tap with 2 fingers: right click\n"
                                            + "\u2022 Slide 2 fingers: scroll\n"
                                            + "\u2022 Touch and hold, then slide: drag")
                                    .setPositiveButton("OK", null).show();
                            break;
                        case 9:
                            new AlertDialog.Builder(activity).setTitle("All streaming settings")
                                    .setMessage("The picture closes while you change settings. Your game keeps "
                                            + "running and your time keeps counting.\n\n"
                                            + "When you're done press Back, then tap \"Reconnect\" to use the new settings.")
                                    .setPositiveButton("Open settings", (d2, w2) -> {
                                        Intent i = new Intent();
                                        i.setClassName(activity, "com.limelight.preferences.StreamSettings");
                                        activity.startActivity(i);
                                        activity.finish();
                                    })
                                    .setNegativeButton("Cancel", null).show();
                            break;
                        case 10:
                            new AlertDialog.Builder(activity)
                                    .setMessage("Close the picture? The game stays open and your time keeps counting. "
                                            + "Tap \"Reconnect\" to come back.")
                                    .setPositiveButton("Close picture", (d2, w2) -> activity.finish())
                                    .setNegativeButton("Cancel", null).show();
                            break;
                        default:
                            askLeave();
                            break;
                    }
                })
                .setNegativeButton("Back to game", null)
                .show();
    }

    private void opacityDialog() {
        final SeekBar bar = new SeekBar(activity);
        bar.setMax(100);
        bar.setProgress(prefs().getInt(PREF_OPACITY, 90));
        int p = NubeUi.dp(activity, 20);
        bar.setPadding(p, p, p, p);
        new AlertDialog.Builder(activity).setTitle("Controller visibility (0 = invisible, 100 = solid)")
                .setView(bar)
                .setPositiveButton("Save", (d, w) -> {
                    prefs().edit().putInt(PREF_OPACITY, bar.getProgress()).commit();
                    controls.refreshControls();
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void linksDialog() {
        final java.util.List<int[]> links = NubeLinks.load(activity);
        final String[] items = new String[links.size() + 1];
        for (int i = 0; i < links.size(); i++) {
            items[i] = "\u2715  " + NubeLinks.describe(links.get(i));
        }
        items[links.size()] = links.size() < NubeLinks.MAX_LINKS ? "\u2795  Add a link" : "(limit reached)";
        new AlertDialog.Builder(activity)
                .setTitle(links.isEmpty() ? "Button links \u2013 none yet" : "Button links \u2013 tap one to remove it")
                .setItems(items, (d, which) -> {
                    if (which < links.size()) {
                        links.remove(which);
                        saveLinks(links);
                        toast("Link removed");
                        linksDialog();
                    } else if (links.size() < NubeLinks.MAX_LINKS) {
                        pickLinkFrom(links);
                    }
                })
                .setNegativeButton("Back to game", null).show();
    }

    private void pickLinkFrom(final java.util.List<int[]> links) {
        new AlertDialog.Builder(activity).setTitle("When I use...")
                .setItems(NubeLinks.NAMES, (d, from) -> {
                    final java.util.List<Integer> targets = new java.util.ArrayList<>();
                    for (int t = 0; t < NubeLinks.TARGET_COUNT; t++) {
                        if (t != from) {
                            targets.add(t);
                        }
                    }
                    String[] names = new String[targets.size()];
                    for (int i = 0; i < names.length; i++) {
                        names[i] = NubeLinks.NAMES[targets.get(i)];
                    }
                    new AlertDialog.Builder(activity).setTitle("...also press")
                            .setItems(names, (d2, which) -> {
                                links.add(new int[]{from, targets.get(which)});
                                saveLinks(links);
                                toast("Linked: " + NubeLinks.describe(links.get(links.size() - 1)));
                                linksDialog();
                            })
                            .setNegativeButton("Cancel", null).show();
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void saveLinks(java.util.List<int[]> links) {
        NubeLinks.save(activity, links);
        if (controls != null) {
            controls.reloadLinks();
        }
    }

    private void keysDialog() {
        final String[] names = {"Esc", "Enter", "Tab", "Space", "Backspace",
                "Arrow up", "Arrow down", "Arrow left", "Arrow right", "F11"};
        final int[] codes = {KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_TAB,
                KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_F11};
        new AlertDialog.Builder(activity).setTitle("Send a key")
                .setItems(names, (d, which) -> controls.sendKey(codes[which]))
                .setNegativeButton("Cancel", null).show();
    }

    private void toast(String t) {
        Toast.makeText(activity, t, Toast.LENGTH_SHORT).show();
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
                busyUntil = 0;
                gear.setVisibility(editing ? View.GONE : View.VISIBLE);
                panel.setVisibility(View.GONE);
                hideControls(false);
                shownPrompt = "";
                break;
            case "CRASHED":
                if (System.currentTimeMillis() < busyUntil) {
                    break;      // the server hasn't caught up with "Try again" / "End session" yet
                }
                showPanel("crashed:" + s.message(), "The game stopped", s.message() + "\nThe timer is paused.",
                        new String[]{"Try again", "End session"},
                        new Runnable[]{() -> {
                            busyUntil = System.currentTimeMillis() + 20000;
                            showPanel("retry", game, "Restarting the game...", new String[0], new Runnable[0]);
                            s.retry();
                        }, () -> {
                            busyUntil = System.currentTimeMillis() + 20000;
                            showPanel("ending", game, "Ending the session...", new String[0], new Runnable[0]);
                            s.end();
                        }});
                break;
            default:   // LOADING and anything before it
                busyUntil = 0;
                String m = s.offlineMessage != null ? s.offlineMessage : s.message();
                showPanel("loading:" + m, game, m.isEmpty() ? "Loading your game..." : m,
                        new String[0], new Runnable[0]);
                break;
        }
    }
}
