package com.limelight.nubeplay;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.RatingBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Home: Games, Buy time, My sessions, Support, Settings. */
public class NubeHomeActivity extends Activity {
    /** Moonlight's own setting for the on-screen game controls. */
    static final String PREF_ONSCREEN = "checkbox_show_onscreen_controls";
    private static final String[] TABS = {"Games", "Buy time", "My sessions", "Support", "Settings"};

    private final ExecutorService bg = Executors.newCachedThreadPool();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private NubeApi api;
    private LinearLayout content;
    private TextView balance;
    private final Button[] tabButtons = new Button[TABS.length];
    private String currentTab = "Games";
    private JSONObject me;

    interface Job {
        JSONObject run() throws Exception;
    }

    interface Done {
        void run(JSONObject r) throws Exception;
    }

    /** Runs a server call in the background, then 'done' on the screen thread. Errors become a message. */
    private void call(Job job, Done done) {
        bg.execute(() -> {
            try {
                JSONObject r = job.run();
                ui.post(() -> {
                    try {
                        if (!isFinishing()) {
                            done.run(r);
                        }
                    } catch (Exception e) {
                        toast("Something went wrong: " + e.getMessage());
                    }
                });
            } catch (NubeApi.ApiException e) {
                ui.post(() -> {
                    if (e.status == 401) {
                        api.logout();
                        startActivity(new Intent(this, NubeLoginActivity.class));
                        finish();
                    } else {
                        toast(e.getMessage());
                    }
                });
            } catch (Exception e) {
                ui.post(() -> toast("Something went wrong: " + e.getMessage()));
            }
        });
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        api = NubeApi.get(this);
        NubeUi.darkWindow(this);

        LinearLayout root = NubeUi.column(this);
        int pad = NubeUi.dp(this, 16);

        LinearLayout header = NubeUi.row(this);
        header.setPadding(pad, pad, pad, NubeUi.dp(this, 8));
        TextView title = NubeUi.text(this, "NubePlay", 22, NubeUi.TEXT, true);
        header.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        balance = NubeUi.text(this, "", 16, NubeUi.TEXT, true);
        balance.setPadding(0, 0, NubeUi.dp(this, 12), 0);
        header.addView(balance);
        Button buy = NubeUi.button(this, "Buy time", NubeUi.ACCENT);
        buy.setOnClickListener(v -> show("Buy time"));
        header.addView(buy);
        root.addView(header);

        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout tabs = NubeUi.row(this);
        tabs.setPadding(pad, 0, pad, NubeUi.dp(this, 8));
        for (int i = 0; i < TABS.length; i++) {
            final String name = TABS[i];
            Button b = NubeUi.button(this, name, NubeUi.PANEL);
            b.setOnClickListener(v -> show(name));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = NubeUi.dp(this, 6);
            tabs.addView(b, lp);
            tabButtons[i] = b;
        }
        tabScroll.addView(tabs);
        root.addView(tabScroll);

        ScrollView scroll = new ScrollView(this);
        content = NubeUi.column(this);
        content.setPadding(pad, NubeUi.dp(this, 4), pad, pad);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshBalance();
        NubeSession s = NubeSession.current();
        if (s != null && !s.finished) {
            startActivity(new Intent(this, NubeSessionActivity.class));   // a session is still running
            return;
        }
        show(currentTab);
        offerResume();
    }

    private void refreshBalance() {
        call(() -> api.get("/api/me"), r -> {
            me = r.getJSONObject("user");
            balance.setText("⏱ " + NubeUi.minutes(me.optLong("balance_seconds")));
        });
    }

    private void offerResume() {
        call(() -> api.get("/api/sessions/active"), r -> {
            JSONObject s = r.optJSONObject("session");
            if (s == null || NubeSession.current() != null && !NubeSession.current().finished) {
                return;
            }
            JSONObject game = s.getJSONObject("game");
            new AlertDialog.Builder(this).setTitle("Unfinished session")
                    .setMessage("You have an unfinished session for " + game.optString("name") + ". Continue it?")
                    .setPositiveButton("Continue", (d, w) -> startSession(game.optInt("id"), s.optLong("id"),
                            game.optString("name")))
                    .setNegativeButton("End it", (d, w) -> call(
                            () -> api.post("/api/sessions/" + s.optLong("id") + "/end", null), x -> refreshBalance()))
                    .show();
        });
    }

    private void show(String tab) {
        currentTab = tab;
        for (int i = 0; i < TABS.length; i++) {
            tabButtons[i].setBackground(NubeUi.rounded(TABS[i].equals(tab) ? NubeUi.ACCENT : NubeUi.PANEL,
                    NubeUi.dp(this, 10)));
        }
        content.removeAllViews();
        content.addView(NubeUi.text(this, "Loading...", 14, NubeUi.MUTED, false));
        switch (tab) {
            case "Games": showGames(); break;
            case "Buy time": showBuy(); break;
            case "My sessions": showSessions(); break;
            case "Support": showSupport(); break;
            default: showSettings(); break;
        }
    }

    // ------------------------------------------------------------------ games
    private void showGames() {
        call(() -> api.get("/api/catalog"), r -> {
            content.removeAllViews();
            JSONArray games = r.getJSONArray("games");
            if (games.length() == 0) {
                content.addView(NubeUi.text(this, "No games yet.", 15, NubeUi.MUTED, false));
            }
            for (int i = 0; i < games.length(); i++) {
                JSONObject g = games.getJSONObject(i);
                LinearLayout card = NubeUi.card(this);
                card.addView(NubeUi.text(this, g.optString("name"), 18, NubeUi.TEXT, true));
                int free = g.optInt("hosts_free"), online = g.optInt("hosts_online");
                String info = free > 0 ? free + " host(s) ready" : online > 0 ? "All hosts busy - you'll wait in line"
                        : "No host online";
                TextView t = NubeUi.text(this, info, 14, free > 0 ? NubeUi.GOOD : online > 0 ? NubeUi.WARN
                        : NubeUi.MUTED, false);
                t.setPadding(0, NubeUi.dp(this, 2), 0, NubeUi.dp(this, 10));
                card.addView(t);
                Button play = NubeUi.button(this, "Play", online > 0 ? NubeUi.ACCENT : NubeUi.LINE);
                play.setEnabled(online > 0);
                play.setOnClickListener(v -> startSession(g.optInt("id"), 0, g.optString("name")));
                card.addView(play);
                NubeUi.add(content, card, 10);
            }
        });
    }

    private void startSession(int gameId, long sessionId, String gameName) {
        NubeSession.start(this, api, gameId, sessionId, gameName);
        startActivity(new Intent(this, NubeSessionActivity.class));
    }

    // ------------------------------------------------------------------ buy time
    private void showBuy() {
        call(() -> api.get("/api/tokens/packs"), r -> {
            content.removeAllViews();
            if (r.optBoolean("test_mode")) {
                NubeUi.add(content, NubeUi.text(this, "TEST MODE: purchases are free and instant.", 14,
                        NubeUi.WARN, true), 6);
            }
            double minutesPerToken = r.optDouble("minutes_per_token", 10);
            NubeUi.add(content, NubeUi.text(this, String.format(Locale.US,
                    "1 token = %s minutes of play. The clock only runs while your game is on screen.",
                    trim(minutesPerToken)), 14, NubeUi.MUTED, false), 10);

            RadioGroup providers = new RadioGroup(this);
            providers.setOrientation(RadioGroup.HORIZONTAL);
            String[][] options = {{"paypal", "PayPal"}, {"stripe", "Card"}, {"crypto", "Crypto"}};
            for (int i = 0; i < options.length; i++) {
                RadioButton rb = new RadioButton(this);
                rb.setText(options[i][1]);
                rb.setTextColor(NubeUi.TEXT);
                rb.setId(1000 + i);
                rb.setTag(options[i][0]);
                providers.addView(rb);
            }
            providers.check(1000);
            NubeUi.add(content, providers, 10);

            JSONArray packs = r.getJSONArray("packs");
            for (int i = 0; i < packs.length(); i++) {
                JSONObject p = packs.getJSONObject(i);
                LinearLayout card = NubeUi.card(this);
                card.addView(NubeUi.text(this, p.optString("name"), 17, NubeUi.TEXT, true));
                long secs = Math.round(p.optInt("tokens") * minutesPerToken * 60);
                card.addView(NubeUi.text(this, p.optInt("tokens") + " tokens = " + NubeUi.minutes(secs), 14,
                        NubeUi.MUTED, false));
                TextView price = NubeUi.text(this, String.format(Locale.US, "$%.2f", p.optDouble("price_usd")),
                        22, NubeUi.TEXT, true);
                price.setPadding(0, NubeUi.dp(this, 4), 0, NubeUi.dp(this, 8));
                card.addView(price);
                Button b = NubeUi.button(this, "Buy", NubeUi.ACCENT);
                b.setOnClickListener(v -> {
                    JSONObject body = new JSONObject();
                    try {
                        body.put("pack_id", p.getInt("id"));
                        body.put("provider", selectedProvider(providers));
                    } catch (Exception ignored) {
                    }
                    buy("/api/tokens/buy", body);
                });
                card.addView(b);
                NubeUi.add(content, card, 10);
            }

            LinearLayout saves = NubeUi.card(this);
            saves.addView(NubeUi.text(this, "Cloud saves", 17, NubeUi.TEXT, true));
            saves.addView(NubeUi.text(this, String.format(Locale.US, "Your progress follows you to any host. "
                    + "$%.2f per month.", r.optDouble("save_sub_price_usd")), 14, NubeUi.MUTED, false));
            boolean active = me != null && !me.isNull("cloud_saves_until");
            TextView st = NubeUi.text(this, active ? "Active" : "Not active: games start without your progress.",
                    14, active ? NubeUi.GOOD : NubeUi.MUTED, false);
            st.setPadding(0, NubeUi.dp(this, 4), 0, NubeUi.dp(this, 8));
            saves.addView(st);
            Button sub = NubeUi.button(this, active ? "Add 1 month" : "Subscribe 1 month", NubeUi.ACCENT);
            sub.setOnClickListener(v -> {
                JSONObject body = new JSONObject();
                try {
                    body.put("months", 1);
                    body.put("provider", selectedProvider(providers));
                } catch (Exception ignored) {
                }
                buy("/api/saves/subscribe", body);
            });
            saves.addView(sub);
            NubeUi.add(content, saves, 10);
        });
    }

    private static String selectedProvider(RadioGroup g) {
        View v = g.findViewById(g.getCheckedRadioButtonId());
        return v != null ? (String) v.getTag() : "paypal";
    }

    private static String trim(double d) {
        return d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d);
    }

    private void buy(String path, JSONObject body) {
        call(() -> api.post(path, body), r -> {
            String status = r.optString("status");
            if ("paid".equals(status)) {
                toast("Done! Added to your account.");
                refreshBalance();
                ui.postDelayed(() -> show("Buy time"), 600);
            } else if (r.has("checkout_url")) {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(r.getString("checkout_url"))));
                toast("Finish the payment in your browser. Your time is added automatically.");
                watchPurchase(r.getLong("purchase_id"), 200);
            } else {
                cryptoDialog(r);
            }
        });
    }

    private void watchPurchase(long id, int tries) {
        call(() -> api.get("/api/purchases/" + id), r -> {
            String st = r.getJSONObject("purchase").optString("status");
            if ("paid".equals(st)) {
                toast("Payment received. Thank you!");
                refreshBalance();
            } else if ("pending".equals(st) && tries > 0) {
                ui.postDelayed(() -> watchPurchase(id, tries - 1), 3000);
            }
        });
    }

    private void cryptoDialog(JSONObject r) {
        LinearLayout box = NubeUi.column(this);
        int p = NubeUi.dp(this, 16);
        box.setPadding(p, p, p, p);
        TextView t = NubeUi.text(this, r.optString("instructions"), 14, NubeUi.TEXT, false);
        t.setTextIsSelectable(true);
        NubeUi.add(box, t, 10);
        EditText tx = NubeUi.input(this, "Transaction ID (after you pay)", false);
        box.addView(tx);
        long id = r.optLong("purchase_id");
        new AlertDialog.Builder(this).setTitle("Pay with crypto").setView(box)
                .setPositiveButton("Submit", (d, w) -> {
                    JSONObject body = new JSONObject();
                    try {
                        body.put("tx_id", tx.getText().toString().trim());
                    } catch (Exception ignored) {
                    }
                    call(() -> api.post("/api/purchases/" + id + "/crypto-tx", body), x -> {
                        toast(x.optString("message"));
                        watchPurchase(id, 200);
                    });
                })
                .setNegativeButton("Later", null).show();
    }

    // ------------------------------------------------------------------ sessions
    private void showSessions() {
        call(() -> api.get("/api/me/sessions"), r -> {
            content.removeAllViews();
            JSONArray list = r.getJSONArray("sessions");
            if (list.length() == 0) {
                content.addView(NubeUi.text(this, "You haven't played yet.", 15, NubeUi.MUTED, false));
            }
            SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
            for (int i = 0; i < list.length(); i++) {
                JSONObject s = list.getJSONObject(i);
                LinearLayout card = NubeUi.card(this);
                card.addView(NubeUi.text(this, s.optString("game"), 16, NubeUi.TEXT, true));
                String host = s.isNull("host") ? "-" : s.optString("host");
                card.addView(NubeUi.text(this, fmt.format(new Date(s.optLong("created") * 1000)) + " · host " + host
                        + " · played " + NubeUi.clock(s.optLong("billed_seconds")), 13, NubeUi.MUTED, false));
                int stars = s.optInt("stars", 0);
                if (stars > 0) {
                    card.addView(NubeUi.text(this, new String(new char[stars]).replace("\0", "★"), 15,
                            NubeUi.WARN, false));
                } else if ("ENDED".equals(s.optString("state")) && !s.isNull("host")) {
                    Button rate = NubeUi.button(this, "Rate this host", NubeUi.LINE);
                    rate.setOnClickListener(v -> rateDialog(this, api, s.optLong("id"), () -> show("My sessions")));
                    NubeUi.add(card, rate, 0);
                }
                NubeUi.add(content, card, 8);
            }
        });
    }

    /** Star rating + comment, used after a session and from My sessions. */
    static void rateDialog(Activity a, NubeApi api, long sessionId, Runnable after) {
        LinearLayout box = NubeUi.column(a);
        int p = NubeUi.dp(a, 16);
        box.setPadding(p, p, p, p);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        RatingBar bar = new RatingBar(a);
        bar.setNumStars(5);
        bar.setStepSize(1);
        bar.setRating(5);
        box.addView(bar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        EditText comment = NubeUi.input(a, "Comment (optional)", false);
        comment.setSingleLine(false);
        comment.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        comment.setMinLines(2);
        NubeUi.add(box, comment, 0);
        new AlertDialog.Builder(a).setTitle("How was this host?").setView(box)
                .setPositiveButton("Send", (d, w) -> {
                    int stars = Math.max(1, Math.round(bar.getRating()));
                    String text = comment.getText().toString().trim();
                    new Thread(() -> {
                        try {
                            JSONObject body = new JSONObject();
                            body.put("stars", stars);
                            body.put("comment", text);
                            api.post("/api/sessions/" + sessionId + "/rating", body);
                            a.runOnUiThread(() -> {
                                Toast.makeText(a, "Thanks for your rating!", Toast.LENGTH_SHORT).show();
                                if (after != null) {
                                    after.run();
                                }
                            });
                        } catch (Exception e) {
                            a.runOnUiThread(() -> Toast.makeText(a, e.getMessage(), Toast.LENGTH_LONG).show());
                        }
                    }).start();
                })
                .setNegativeButton("Skip", (d, w) -> {
                    if (after != null) {
                        after.run();
                    }
                })
                .show();
    }

    // ------------------------------------------------------------------ support
    private void showSupport() {
        call(() -> api.get("/api/support"), r -> {
            content.removeAllViews();
            LinearLayout form = NubeUi.card(this);
            form.addView(NubeUi.text(this, "New ticket", 16, NubeUi.TEXT, true));
            EditText subject = NubeUi.input(this, "Subject", false);
            NubeUi.add(form, subject, 8);
            EditText message = NubeUi.input(this, "Message", false);
            message.setSingleLine(false);
            message.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
            message.setMinLines(3);
            NubeUi.add(form, message, 8);
            Button send = NubeUi.button(this, "Send", NubeUi.ACCENT);
            send.setOnClickListener(v -> {
                JSONObject body = new JSONObject();
                try {
                    body.put("subject", subject.getText().toString().trim());
                    body.put("message", message.getText().toString().trim());
                } catch (Exception ignored) {
                }
                call(() -> api.post("/api/support", body), x -> {
                    toast("Sent. We'll answer here.");
                    show("Support");
                });
            });
            form.addView(send);
            NubeUi.add(content, form, 12);

            JSONArray tickets = r.getJSONArray("tickets");
            for (int i = 0; i < tickets.length(); i++) {
                JSONObject t = tickets.getJSONObject(i);
                LinearLayout card = NubeUi.card(this);
                card.addView(NubeUi.text(this, "#" + t.optInt("id") + "  " + t.optString("subject") + "  ("
                        + t.optString("status") + ")", 15, NubeUi.TEXT, true));
                JSONArray msgs = t.getJSONArray("messages");
                for (int j = 0; j < msgs.length(); j++) {
                    JSONObject m = msgs.getJSONObject(j);
                    String who = "admin".equals(m.optString("role")) ? "Support" : "You";
                    TextView mt = NubeUi.text(this, who + ": " + m.optString("body"), 14,
                            "Support".equals(who) ? NubeUi.ACCENT : NubeUi.MUTED, false);
                    mt.setPadding(0, NubeUi.dp(this, 4), 0, 0);
                    card.addView(mt);
                }
                EditText reply = NubeUi.input(this, "Reply", false);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.topMargin = NubeUi.dp(this, 8);
                card.addView(reply, lp);
                Button rb = NubeUi.button(this, "Reply", NubeUi.LINE);
                rb.setOnClickListener(v -> {
                    JSONObject body = new JSONObject();
                    try {
                        body.put("message", reply.getText().toString().trim());
                    } catch (Exception ignored) {
                    }
                    call(() -> api.post("/api/support/" + t.optInt("id"), body), x -> show("Support"));
                });
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                blp.topMargin = NubeUi.dp(this, 6);
                card.addView(rb, blp);
                NubeUi.add(content, card, 8);
            }
        });
    }

    // ------------------------------------------------------------------ settings
    private void showSettings() {
        content.removeAllViews();
        LinearLayout controls = NubeUi.card(this);
        CheckBox onscreen = new CheckBox(this);
        onscreen.setText("Show on-screen game controls");
        onscreen.setTextColor(NubeUi.TEXT);
        onscreen.setTextSize(16);
        android.content.SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
        onscreen.setChecked(prefs.getBoolean(PREF_ONSCREEN, false));
        onscreen.setOnCheckedChangeListener((b, on) -> prefs.edit().putBoolean(PREF_ONSCREEN, on).apply());
        controls.addView(onscreen);
        controls.addView(NubeUi.text(this, "Turn off when you play with a gamepad. To move or resize the buttons, "
                + "tap the faint gear in the top-left corner while playing, drag them, then tap the gear again. "
                + "More options (opacity, vibration, layout reset) are in Stream quality below.",
                13, NubeUi.MUTED, false));
        NubeUi.add(content, controls, 10);
        Button stream = NubeUi.button(this, "Stream quality and controls (resolution, frame rate, touch)", NubeUi.LINE);
        stream.setOnClickListener(v -> startActivity(new Intent(this, com.limelight.preferences.StreamSettings.class)));
        NubeUi.add(content, stream, 10);
        // TEMPORARY review section: every Moonlight options screen, to decide what NubePlay keeps
        LinearLayout review = NubeUi.card(this);
        review.addView(NubeUi.text(this, "Moonlight options (for review)", 16, NubeUi.WARN, true));
        review.addView(NubeUi.text(this, "Temporary: everything the original app offers, so you can decide what "
                + "NubePlay keeps. Players won't see this section.", 13, NubeUi.MUTED, false));
        Button all = NubeUi.button(this, "All streaming settings", NubeUi.LINE);
        all.setOnClickListener(v -> startActivity(new Intent(this, com.limelight.preferences.StreamSettings.class)));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = NubeUi.dp(this, 8);
        review.addView(all, rlp);
        Button main = NubeUi.button(this, "Original main screen (PC list, menu: add PC, network test, help)",
                NubeUi.LINE);
        main.setOnClickListener(v -> startActivity(new Intent(this, com.limelight.PcView.class)));
        review.addView(main, new LinearLayout.LayoutParams(rlp));
        TextView gestures = NubeUi.text(this, "During a stream (original gestures): tap with 3 fingers = keyboard, "
                + "long-press = right click, 2 fingers = scroll, Back = leave the stream.", 13, NubeUi.MUTED, false);
        gestures.setPadding(0, NubeUi.dp(this, 8), 0, 0);
        review.addView(gestures);
        NubeUi.add(content, review, 10);

        Button logout = NubeUi.button(this, "Log out", NubeUi.LINE);
        logout.setOnClickListener(v -> {
            api.logout();
            startActivity(new Intent(this, NubeLoginActivity.class));
            finish();
        });
        NubeUi.add(content, logout, 16);
        NubeUi.add(content, NubeUi.text(this, "Signed in as " + api.username() + "\nServer " + api.base,
                13, NubeUi.MUTED, false), 0);
    }

    @Override
    protected void onDestroy() {
        bg.shutdownNow();
        super.onDestroy();
    }
}
