package br.monitor.energia;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.SystemClock;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Leitura do estado atual do Wi-Fi do celular. */
final class WifiUtil {
    private WifiUtil() {}

    static final class Status {
        boolean connected;   // há uma rede Wi-Fi conectada
        boolean validated;   // a rede Wi-Fi tem acesso à internet
        String ssid;         // nome da rede; null se o Android não permitir ler
    }

    static boolean hasLocation(Context c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    @SuppressWarnings("deprecation")
    static Status current(Context c) {
        ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
        WifiManager wm = c.getApplicationContext().getSystemService(WifiManager.class);
        Status s = new Status();
        if (cm == null) return s;
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities caps = cm.getNetworkCapabilities(n);
            if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue;
            s.connected = true;
            if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) s.validated = true;
            if (Build.VERSION.SDK_INT >= 31 && caps.getTransportInfo() instanceof WifiInfo) {
                String x = clean(((WifiInfo) caps.getTransportInfo()).getSSID());
                if (x != null) s.ssid = x;
            }
        }
        if (s.connected && s.ssid == null && wm != null) {
            WifiInfo wi = wm.getConnectionInfo();
            if (wi != null) s.ssid = clean(wi.getSSID());
        }
        return s;
    }

    /** SSID visível -> intensidade do sinal (0..4). */
    static Map<String, Integer> scan(Context c) {
        return scan(c, 0);
    }

    /**
     * Como {@link #scan(Context)}, mas só considera redes vistas nos últimos {@code maxAgeMs}
     * milissegundos (0 = sem limite).
     */
    @SuppressWarnings("deprecation")
    static Map<String, Integer> scan(Context c, long maxAgeMs) {
        Map<String, Integer> out = new HashMap<>();
        WifiManager wm = c.getApplicationContext().getSystemService(WifiManager.class);
        if (wm == null || !hasLocation(c)) return out;
        long minMicros = maxAgeMs > 0 ? (SystemClock.elapsedRealtime() - maxAgeMs) * 1000L : 0;
        try {
            List<ScanResult> list = wm.getScanResults();
            for (ScanResult r : list) {
                if (r.timestamp < minMicros) continue;
                String ssid = clean(r.SSID);
                if (ssid == null) continue;
                int lvl = WifiManager.calculateSignalLevel(r.level, 5);
                Integer prev = out.get(ssid);
                if (prev == null || lvl > prev) out.put(ssid, lvl);
            }
        } catch (SecurityException ignored) {
        }
        return out;
    }

    @SuppressWarnings("deprecation")
    static void startScan(Context c) {
        WifiManager wm = c.getApplicationContext().getSystemService(WifiManager.class);
        try {
            if (wm != null) wm.startScan();
        } catch (Exception ignored) {
        }
    }

    static boolean isWifiEnabled(Context c) {
        WifiManager wm = c.getApplicationContext().getSystemService(WifiManager.class);
        return wm != null && wm.isWifiEnabled();
    }

    static String clean(String ssid) {
        if (ssid == null) return null;
        String s = ssid.trim();
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) s = s.substring(1, s.length() - 1);
        if (s.isEmpty() || s.equals("<unknown ssid>") || s.equals(WifiManager.UNKNOWN_SSID)) return null;
        return s;
    }
}
