package com.limelight.nubeplay;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Talks to the NubePlay central server (JSON over HTTP). Never call from the main thread.
 */
public class NubeApi {
    public static class ApiException extends Exception {
        public final int status;

        public ApiException(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    private static final String PREFS = "nubeplay";
    private static NubeApi instance;

    private final SharedPreferences prefs;
    public volatile String base;
    public volatile String token;

    private NubeApi(Context c) {
        prefs = c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        base = prefs.getString("server_url", "");
        token = prefs.getString("token", "");
    }

    public static synchronized NubeApi get(Context c) {
        if (instance == null) {
            instance = new NubeApi(c);
        }
        return instance;
    }

    public String username() {
        return prefs.getString("username", "");
    }

    public void saveLogin(String server, String newToken, String username) {
        base = server;
        token = newToken;
        prefs.edit().putString("server_url", server).putString("token", newToken)
                .putString("username", username).apply();
    }

    public void saveServer(String server) {
        base = server;
        prefs.edit().putString("server_url", server).apply();
    }

    public void logout() {
        token = "";
        prefs.edit().putString("token", "").apply();
    }

    public SharedPreferences prefs() {
        return prefs;
    }

    public JSONObject get(String path) throws ApiException {
        return call("GET", path, null);
    }

    public JSONObject post(String path, JSONObject body) throws ApiException {
        return call("POST", path, body != null ? body : new JSONObject());
    }

    public JSONObject call(String method, String path, JSONObject body) throws ApiException {
        if (base == null || base.isEmpty()) {
            throw new ApiException(0, "Not connected to the NubePlay server");
        }
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(base + path).openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(20000);
            conn.setRequestProperty("Accept", "application/json");
            if (token != null && !token.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + token);
            }
            if (body != null) {
                byte[] data = body.toString().getBytes(StandardCharsets.UTF_8);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setFixedLengthStreamingMode(data.length);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(data);
                }
            }
            int code = conn.getResponseCode();
            InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String text = in != null ? readAll(in) : "";
            JSONObject json;
            try {
                json = text.isEmpty() ? new JSONObject() : new JSONObject(text);
            } catch (JSONException e) {
                throw new ApiException(code, "Unexpected answer from the server");
            }
            if (code >= 400) {
                throw new ApiException(code, json.optString("error", "Server error " + code));
            }
            return json;
        } catch (IOException e) {
            throw new ApiException(0, "Can't reach NubePlay. Check your connection.");
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
        }
        in.close();
        return out.toString("UTF-8");
    }
}
