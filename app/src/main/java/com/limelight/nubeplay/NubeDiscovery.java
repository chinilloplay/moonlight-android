package com.limelight.nubeplay;

import org.json.JSONObject;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Finds the NubePlay server without anyone typing an address:
 * saved address -> built-in (cloud) address -> answer to a network broadcast -> scan of the local network.
 */
public class NubeDiscovery {
    /** Put the cloud server's address here when there is one, e.g. "https://play.nubeplay.app". */
    public static final String BUILT_IN_SERVER = "";
    private static final int DISCOVERY_PORT = 47870;
    private static final int SERVER_PORT = 8770;

    public static boolean reachable(String url, int timeoutMs) {
        if (url == null || url.isEmpty()) {
            return false;
        }
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url + "/api/ping").openConnection();
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            if (conn.getResponseCode() != 200) {
                return false;
            }
            return new JSONObject(NubeApi.readAll(conn.getInputStream())).optBoolean("nubeplay", false);
        } catch (Exception e) {
            return false;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    /** What someone may type: "play.example.com", "1.2.3.4", "1.2.3.4:8770" or a full https:// address. */
    public static java.util.List<String> candidates(String addr) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (addr == null) {
            return out;
        }
        addr = addr.trim();
        while (addr.endsWith("/")) {
            addr = addr.substring(0, addr.length() - 1);
        }
        if (addr.isEmpty()) {
            return out;
        }
        if (addr.startsWith("http://") || addr.startsWith("https://")) {
            out.add(addr);
        } else if (addr.contains(":")) {
            out.add("http://" + addr);
        } else {
            out.add("https://" + addr);
            out.add("http://" + addr + ":" + SERVER_PORT);
        }
        return out;
    }

    public static String find(String saved) {
        for (String c : candidates(saved)) {
            if (reachable(c, 3000)) {
                return c;
            }
        }
        if (reachable(BUILT_IN_SERVER, 4000)) {
            return BUILT_IN_SERVER;
        }
        String url = broadcast();
        if (url != null) {
            return url;
        }
        return scan();
    }

    static List<String> localIPv4() {
        List<String> out = new ArrayList<>();
        try {
            for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nif.isUp() || nif.isLoopback()) {
                    continue;
                }
                for (InetAddress a : Collections.list(nif.getInetAddresses())) {
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) {
                        out.add(a.getHostAddress());
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static String broadcast() {
        try (DatagramSocket s = new DatagramSocket()) {
            s.setBroadcast(true);
            s.setSoTimeout(2000);
            byte[] msg = "NUBEPLAY?".getBytes(StandardCharsets.US_ASCII);
            List<String> targets = new ArrayList<>();
            targets.add("255.255.255.255");
            for (String ip : localIPv4()) {
                targets.add(ip.substring(0, ip.lastIndexOf('.')) + ".255");
            }
            for (String t : targets) {
                try {
                    s.send(new DatagramPacket(msg, msg.length, InetAddress.getByName(t), DISCOVERY_PORT));
                } catch (Exception ignored) {
                }
            }
            long deadline = System.currentTimeMillis() + 2000;
            byte[] buf = new byte[2048];
            while (System.currentTimeMillis() < deadline) {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                s.receive(p);
                try {
                    String url = new JSONObject(new String(p.getData(), 0, p.getLength(),
                            StandardCharsets.UTF_8)).optString("url", "");
                    if (reachable(url, 2000)) {
                        return url;
                    }
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static String scan() {
        List<String> candidates = new ArrayList<>();
        for (String ip : localIPv4()) {
            String prefix = ip.substring(0, ip.lastIndexOf('.'));
            for (int n = 1; n < 255; n++) {
                String candidate = prefix + "." + n;
                if (!candidate.equals(ip)) {
                    candidates.add("http://" + candidate + ":" + SERVER_PORT);
                }
            }
        }
        if (candidates.isEmpty()) {
            return null;
        }
        ExecutorService pool = Executors.newFixedThreadPool(48);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (String url : candidates) {
                results.add(pool.submit(() -> reachable(url, 700)));
            }
            for (int i = 0; i < results.size(); i++) {
                try {
                    if (results.get(i).get(10, TimeUnit.SECONDS)) {
                        return candidates.get(i);
                    }
                } catch (Exception ignored) {
                }
            }
            return null;
        } finally {
            pool.shutdownNow();
        }
    }
}
