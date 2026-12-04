package com.limelight.nubeplay;

import android.content.Context;
import android.content.Intent;

import com.limelight.Game;
import com.limelight.LimeLog;
import com.limelight.binding.crypto.AndroidCryptoProvider;
import com.limelight.computers.IdentityManager;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvApp;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.nvstream.http.PairingManager;

import org.json.JSONObject;

import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;

/**
 * One play session from "Play" to the end, running in the background for as long as the app lives.
 * Talks to the server every second (heartbeat), pairs with the host inside the app (no Moonlight screens),
 * and prepares the Intent that opens the stream. Screens only read its state.
 */
public class NubeSession implements Runnable {
    public static final String EXTRA_NUBEPLAY = "NubePlaySession";
    private static final String APP_NAME = "NubePlay";       // the app the Host Agent creates in Sunshine
    private static final long PAIR_TIMEOUT_MS = 75000;
    private static final int PAIR_ATTEMPTS = 3;

    private static NubeSession current;

    private final Context app;
    private final NubeApi api;
    private final Integer gameId;
    public final String gameName;
    private final List<String> actions = new ArrayList<>();

    public volatile long sid;
    public volatile JSONObject view;
    public volatile boolean videoOk;
    public volatile boolean finished;
    public volatile String offlineMessage;
    public volatile Intent streamIntent;      // ready when pairing finished
    public volatile boolean streamRequested;  // the screen opened the stream
    private volatile boolean stopped;

    private Thread pairThread;
    private volatile boolean paired;
    private volatile boolean pairFailed;
    private int pairAttempts;
    private long pairStarted;
    private long offlineSince;

    private NubeSession(Context c, NubeApi api, Integer gameId, long sessionId, String gameName) {
        this.app = c.getApplicationContext();
        this.api = api;
        this.gameId = gameId;
        this.sid = sessionId;
        this.gameName = gameName;
    }

    public static synchronized NubeSession current() {
        return current;
    }

    public static synchronized NubeSession start(Context c, NubeApi api, Integer gameId, long sessionId,
                                                 String gameName) {
        if (current != null && !current.finished) {
            return current;
        }
        current = new NubeSession(c, api, gameId, sessionId, gameName);
        new Thread(current, "nubeplay-session").start();
        return current;
    }

    public static synchronized void clear() {
        current = null;
    }

    // ---------------- read by screens
    public String state() {
        JSONObject v = view;
        return v != null ? v.optString("state", "MATCHING") : "MATCHING";
    }

    public String message() {
        JSONObject v = view;
        return v != null ? v.optString("message", "") : "";
    }

    public long remainingSeconds() {
        JSONObject v = view;
        return v != null ? v.optLong("remaining_seconds", 0) : 0;
    }

    public boolean timerRunning() {
        JSONObject v = view;
        return v != null && v.optBoolean("timer_running", false);
    }

    // ---------------- actions from screens
    public void retry() {
        synchronized (actions) {
            actions.add("retry");
        }
    }

    public void end() {
        synchronized (actions) {
            actions.add("end");
        }
    }

    /** Called by the screen right after it opened the stream. */
    public void streamOpened() {
        streamRequested = true;
        synchronized (actions) {
            actions.add("streaming");
        }
    }

    /** Leaves at once, even if the server can't be reached (the server ends it when this phone goes quiet). */
    public void leave() {
        stopped = true;
        finished = true;
        final long id = sid;
        new Thread(() -> {
            try {
                if (id > 0) {
                    api.post("/api/sessions/" + id + "/end", null);
                }
            } catch (NubeApi.ApiException ignored) {
            }
        }).start();
    }

    // ---------------- background loop
    @Override
    public void run() {
        try {
            if (sid <= 0) {
                JSONObject body = new JSONObject();
                body.put("game_id", gameId);
                view = api.post("/api/sessions", body).getJSONObject("session");
                sid = view.getLong("id");
            }
        } catch (Exception e) {
            fail(e);
            return;
        }
        while (!stopped) {
            try {
                step();
                offlineSince = 0;
                offlineMessage = null;
            } catch (NubeApi.ApiException e) {
                if (e.status == 401 || e.status == 403 || e.status == 404) {
                    fail(e);
                    return;
                }
                if (offlineSince == 0) {
                    offlineSince = System.currentTimeMillis();
                }
                long secs = (System.currentTimeMillis() - offlineSince) / 1000;
                offlineMessage = "Can't reach NubePlay (" + secs + " s). Retrying...";
            } catch (Exception e) {
                LimeLog.warning("NubePlay session error: " + e);
            }
            if (finished) {
                return;
            }
            sleep(1000);
        }
    }

    private void fail(Exception e) {
        try {
            JSONObject v = new JSONObject();
            v.put("id", sid);
            v.put("state", "ENDED");
            v.put("end_reason", "error");
            v.put("message", e.getMessage());
            v.put("billed_seconds", 0);
            view = v;
        } catch (Exception ignored) {
        }
        finished = true;
    }

    private void step() throws Exception {
        List<String> todo;
        synchronized (actions) {
            todo = new ArrayList<>(actions);
            actions.clear();
        }
        for (String a : todo) {
            if (a.equals("end")) {
                view = api.post("/api/sessions/" + sid + "/end", null).getJSONObject("session");
            } else if (a.equals("retry") && "CRASHED".equals(state())) {
                view = api.post("/api/sessions/" + sid + "/retry", null).getJSONObject("session");
            } else if (a.equals("streaming")) {
                view = api.post("/api/sessions/" + sid + "/streaming", null).getJSONObject("session");
            }
        }

        JSONObject hb = new JSONObject();
        hb.put("video_ok", videoOk);
        JSONObject v = api.post("/api/sessions/" + sid + "/heartbeat", hb).getJSONObject("session");
        view = v;
        String st = v.optString("state");

        if (st.equals("CONNECTING")) {
            connect(v);
        } else if (st.equals("ENDED")) {
            if (!v.isNull("next_session_id") && v.optLong("next_session_id", 0) > 0) {
                // too many failures on that host: the server already found another one
                sid = v.getLong("next_session_id");
                resetConnection();
            } else {
                finished = true;
            }
        }
    }

    private void resetConnection() {
        paired = false;
        pairFailed = false;
        pairThread = null;
        pairAttempts = 0;
        streamIntent = null;
        streamRequested = false;
        videoOk = false;
    }

    private void connect(JSONObject v) throws Exception {
        JSONObject host = v.optJSONObject("host");
        if (host == null || streamIntent != null) {
            return;
        }
        boolean running = pairThread != null && pairThread.isAlive();
        if (!running && !paired) {
            if (pairAttempts >= PAIR_ATTEMPTS
                    || (pairThread != null && System.currentTimeMillis() - pairStarted > PAIR_TIMEOUT_MS * PAIR_ATTEMPTS)) {
                view = api.post("/api/sessions/" + sid + "/end", null).getJSONObject("session");
                return;
            }
            pairAttempts++;
            pairStarted = System.currentTimeMillis();
            final String address = host.getString("address");
            final String pin = host.getString("pin");
            api.post("/api/sessions/" + sid + "/pairing_started", null);
            pairThread = new Thread(() -> pairAndPrepare(address, pin), "nubeplay-pair");
            pairThread.start();
        }
    }

    /** Pairs with the host's Sunshine using the server's one-time PIN, then builds the stream Intent. */
    private void pairAndPrepare(String address, String pin) {
        try {
            AndroidCryptoProvider crypto = new AndroidCryptoProvider(app);
            String uniqueId = new IdentityManager(app).getUniqueId();
            ComputerDetails.AddressTuple tuple = new ComputerDetails.AddressTuple(address, NvHTTP.DEFAULT_HTTP_PORT);

            NvHTTP http = new NvHTTP(tuple, 0, uniqueId, null, crypto);
            String info = http.getServerInfo(true);
            PairingManager pm = http.getPairingManager();
            PairingManager.PairState st = pm.pair(info, pin);
            if (st != PairingManager.PairState.PAIRED) {
                LimeLog.warning("NubePlay pairing result: " + st);
                pairFailed = true;
                return;
            }
            X509Certificate cert = pm.getPairedCert();
            int httpsPort = http.getHttpsPort(info);

            NvHTTP https = new NvHTTP(tuple, httpsPort, uniqueId, cert, crypto);
            String info2 = https.getServerInfo(true);
            ComputerDetails details = https.getComputerDetails(info2);
            NvApp nubeApp = https.getAppByName(APP_NAME);
            if (nubeApp == null) {
                LimeLog.warning("NubePlay app not found on the host");
                pairFailed = true;
                return;
            }

            Intent i = new Intent(app, Game.class);
            i.putExtra(Game.EXTRA_HOST, address);
            i.putExtra(Game.EXTRA_PORT, NvHTTP.DEFAULT_HTTP_PORT);
            i.putExtra(Game.EXTRA_HTTPS_PORT, httpsPort);
            i.putExtra(Game.EXTRA_APP_NAME, APP_NAME);
            i.putExtra(Game.EXTRA_APP_ID, nubeApp.getAppId());
            i.putExtra(Game.EXTRA_APP_HDR, nubeApp.isHdrSupported());
            i.putExtra(Game.EXTRA_UNIQUEID, uniqueId);
            i.putExtra(Game.EXTRA_PC_UUID, details.uuid);
            i.putExtra(Game.EXTRA_PC_NAME, "NubePlay");
            if (cert != null) {
                i.putExtra(Game.EXTRA_SERVER_CERT, cert.getEncoded());
            }
            i.putExtra(EXTRA_NUBEPLAY, true);
            paired = true;
            streamIntent = i;
        } catch (Exception e) {
            LimeLog.warning("NubePlay pairing failed: " + e);
            pairFailed = true;
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }
}
