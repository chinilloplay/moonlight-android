package com.limelight.nubeplay;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.UiModeManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Bundle;
import android.preference.PreferenceManager;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** First screen: finds the server by itself, then username + password. */
public class NubeLoginActivity extends Activity {
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private NubeApi api;
    private TextView serverStatus;
    private TextView error;
    private EditText user;
    private EditText pass;
    private boolean serverFound;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        api = NubeApi.get(this);
        NubeUi.darkWindow(this);
        enableTouchControlsOnFirstRun(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout outer = NubeUi.column(this);
        outer.setGravity(Gravity.CENTER);
        int pad = NubeUi.dp(this, 24);
        outer.setPadding(pad, pad, pad, pad);
        scroll.addView(outer);

        LinearLayout card = NubeUi.card(this);
        card.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(NubeUi.dp(this, 360),
                LinearLayout.LayoutParams.WRAP_CONTENT);
        outer.addView(card, cardLp);

        TextView title = NubeUi.text(this, "NubePlay", 30, NubeUi.TEXT, true);
        title.setGravity(Gravity.CENTER);
        NubeUi.add(card, title, 4);
        TextView sub = NubeUi.text(this, "Play PC games streamed to your phone", 14, NubeUi.MUTED, false);
        sub.setGravity(Gravity.CENTER);
        NubeUi.add(card, sub, 20);

        user = NubeUi.input(this, "Username", false);
        user.setText(api.username());
        NubeUi.add(card, user, 10);
        pass = NubeUi.input(this, "Password", true);
        NubeUi.add(card, pass, 10);

        error = NubeUi.text(this, "", 14, NubeUi.BAD, false);
        NubeUi.add(card, error, 6);

        Button login = NubeUi.button(this, "Log in", NubeUi.ACCENT);
        login.setOnClickListener(v -> go(false));
        NubeUi.add(card, login, 8);
        Button create = NubeUi.button(this, "Create account", NubeUi.LINE);
        create.setOnClickListener(v -> go(true));
        NubeUi.add(card, create, 16);

        serverStatus = NubeUi.text(this, "", 13, NubeUi.MUTED, false);
        serverStatus.setGravity(Gravity.CENTER);
        NubeUi.add(card, serverStatus, 8);
        LinearLayout links = NubeUi.row(this);
        links.setGravity(Gravity.CENTER);
        Button retry = NubeUi.button(this, "Retry", NubeUi.LINE);
        retry.setOnClickListener(v -> findServer(""));
        links.addView(retry);
        Button manual = NubeUi.button(this, "Server address...", NubeUi.LINE);
        manual.setOnClickListener(v -> askAddress());
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        mlp.leftMargin = NubeUi.dp(this, 8);
        links.addView(manual, mlp);
        card.addView(links);

        setContentView(scroll);

        if (!api.token.isEmpty()) {
            checkSavedLogin();
        } else {
            findServer("");
        }
    }

    /** Phones and tablets get the on-screen game controls by default (the player can turn them off). */
    static void enableTouchControlsOnFirstRun(Context c) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(c);
        if (prefs.contains(NubeHomeActivity.PREF_ONSCREEN)) {
            return;
        }
        UiModeManager ui = (UiModeManager) c.getSystemService(Context.UI_MODE_SERVICE);
        boolean tv = ui != null && ui.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION;
        boolean touch = c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN);
        prefs.edit().putBoolean(NubeHomeActivity.PREF_ONSCREEN, touch && !tv).apply();
    }

    private void checkSavedLogin() {
        serverStatus.setText("Connecting...");
        bg.execute(() -> {
            String url = NubeDiscovery.find(api.base);
            if (url == null) {
                runOnUiThread(this::serverNotFound);
                return;
            }
            api.saveServer(url);
            try {
                api.get("/api/me");
                runOnUiThread(this::openHome);
            } catch (NubeApi.ApiException e) {
                runOnUiThread(() -> {
                    serverFound = true;
                    serverStatus.setText("Connected to NubePlay.");
                    serverStatus.setTextColor(NubeUi.GOOD);
                });
            }
        });
    }

    private void findServer(String hint) {
        serverFound = false;
        serverStatus.setText("Looking for the NubePlay server...");
        serverStatus.setTextColor(NubeUi.MUTED);
        bg.execute(() -> {
            String url = NubeDiscovery.find(hint.isEmpty() ? api.base : hint);
            runOnUiThread(() -> {
                if (url == null) {
                    serverNotFound();
                } else {
                    api.saveServer(url);
                    serverFound = true;
                    serverStatus.setText("Connected to NubePlay.");
                    serverStatus.setTextColor(NubeUi.GOOD);
                }
            });
        });
    }

    private void serverNotFound() {
        serverStatus.setText("Can't reach NubePlay. Check your Wi-Fi or internet, then tap Retry.");
        serverStatus.setTextColor(NubeUi.BAD);
    }

    private void askAddress() {
        EditText e = NubeUi.input(this, "http://192.168.1.10:8770", false);
        e.setText(api.base);
        new AlertDialog.Builder(this).setTitle("Server address").setView(e)
                .setPositiveButton("Use", (d, w) -> {
                    String url = e.getText().toString().trim();
                    while (url.endsWith("/")) {
                        url = url.substring(0, url.length() - 1);
                    }
                    if (!url.startsWith("http")) {
                        url = "http://" + url;
                    }
                    findServer(url);
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void go(boolean register) {
        String u = user.getText().toString().trim();
        String p = pass.getText().toString();
        if (u.isEmpty() || p.isEmpty()) {
            error.setText("Type a username and password.");
            return;
        }
        if (!serverFound) {
            error.setText("Not connected to the NubePlay server yet.");
            return;
        }
        error.setText("");
        bg.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("username", u);
                body.put("password", p);
                api.token = "";
                JSONObject r = api.post(register ? "/api/auth/register" : "/api/auth/login", body);
                JSONObject me = r.getJSONObject("user");
                api.saveLogin(api.base, r.getString("token"), me.getString("username"));
                boolean isHost = "host".equals(me.optString("role"));
                runOnUiThread(() -> {
                    if (isHost) {
                        error.setText("This is a host account. Create a separate account to play.");
                        api.logout();
                    } else {
                        openHome();
                    }
                });
            } catch (NubeApi.ApiException e) {
                runOnUiThread(() -> error.setText(e.getMessage()));
            } catch (Exception e) {
                runOnUiThread(() -> error.setText("Something went wrong. Try again."));
            }
        });
    }

    private void openHome() {
        startActivity(new Intent(this, NubeHomeActivity.class));
        finish();
    }

    @Override
    protected void onDestroy() {
        bg.shutdownNow();
        super.onDestroy();
    }
}
