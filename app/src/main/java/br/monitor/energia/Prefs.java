package br.monitor.energia;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Configurações persistentes e histórico de eventos. */
final class Prefs {
    private static final String FILE = "monitor";
    private static final int MAX_LOG_LINES = 60;

    private Prefs() {}

    private static SharedPreferences p(Context c) {
        return c.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------ alarme

    static boolean isArmed(Context c) { return p(c).getBoolean("armed", false); }

    static void setArmed(Context c, boolean v) { p(c).edit().putBoolean("armed", v).apply(); }

    // ------------------------------------------------------------ redes monitoradas

    static Set<String> getMonitored(Context c) {
        return new HashSet<>(p(c).getStringSet("monitored", Collections.emptySet()));
    }

    static void setMonitored(Context c, Set<String> s) {
        p(c).edit().putStringSet("monitored", new HashSet<>(s)).apply();
    }

    // ------------------------------------------------------------ redes validadas
    // Guardadas como "timestamp|internet(0/1)|ssid".

    static final class Validation {
        final String ssid;
        final long when;
        final boolean internet;

        Validation(String ssid, long when, boolean internet) {
            this.ssid = ssid;
            this.when = when;
            this.internet = internet;
        }
    }

    static Map<String, Validation> getValidated(Context c) {
        Map<String, Validation> out = new LinkedHashMap<>();
        for (String e : p(c).getStringSet("validated", Collections.emptySet())) {
            String[] parts = e.split("\\|", 3);
            if (parts.length != 3) continue;
            try {
                out.put(parts[2], new Validation(parts[2], Long.parseLong(parts[0]), "1".equals(parts[1])));
            } catch (NumberFormatException ignored) {
            }
        }
        // Compatibilidade com a versão 1.0: redes monitoradas contam como validadas.
        for (String m : getMonitored(c)) {
            if (!out.containsKey(m)) out.put(m, new Validation(m, 0, false));
        }
        return out;
    }

    static void putValidated(Context c, String ssid, boolean internet) {
        Map<String, Validation> cur = getValidated(c);
        cur.put(ssid, new Validation(ssid, System.currentTimeMillis(), internet));
        saveValidated(c, cur);
    }

    static void removeValidated(Context c, String ssid) {
        Map<String, Validation> cur = getValidated(c);
        cur.remove(ssid);
        saveValidated(c, cur);
        Set<String> mon = getMonitored(c);
        if (mon.remove(ssid)) setMonitored(c, mon);
    }

    private static void saveValidated(Context c, Map<String, Validation> m) {
        Set<String> s = new HashSet<>();
        for (Validation v : m.values()) s.add(v.when + "|" + (v.internet ? 1 : 0) + "|" + v.ssid);
        p(c).edit().putStringSet("validated", s).apply();
    }

    // ------------------------------------------------------------ ajustes

    static int getGraceSec(Context c) { return p(c).getInt("grace", 20); }

    static void setGraceSec(Context c, int v) { p(c).edit().putInt("grace", v).apply(); }

    /** Vigiar pelo sinal as redes monitoradas às quais o celular não está conectado. */
    static boolean isBeaconWatch(Context c) { return p(c).getBoolean("beacon", true); }

    static void setBeaconWatch(Context c, boolean v) { p(c).edit().putBoolean("beacon", v).apply(); }

    static boolean isAutoUpdateCheck(Context c) { return p(c).getBoolean("autoupd", true); }

    static void setAutoUpdateCheck(Context c, boolean v) { p(c).edit().putBoolean("autoupd", v).apply(); }

    static long getLastUpdateCheck(Context c) { return p(c).getLong("updcheck", 0); }

    static void setLastUpdateCheck(Context c, long v) { p(c).edit().putLong("updcheck", v).apply(); }

    static String getNotifiedTag(Context c) { return p(c).getString("updtag", ""); }

    static void setNotifiedTag(Context c, String v) { p(c).edit().putString("updtag", v).apply(); }

    // ------------------------------------------------------------ histórico

    static synchronized void addLog(Context c, String msg) {
        String ts = new SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault()).format(new Date());
        String[] old = p(c).getString("log", "").split("\n");
        StringBuilder sb = new StringBuilder(ts).append("  ").append(msg);
        for (int i = 0; i < old.length && i < MAX_LOG_LINES - 1; i++) {
            if (!old[i].isEmpty()) sb.append('\n').append(old[i]);
        }
        p(c).edit().putString("log", sb.toString()).apply();
    }

    static String getLog(Context c) {
        String l = p(c).getString("log", "");
        return l.isEmpty() ? "Nenhum evento ainda." : l;
    }

    static void clearLog(Context c) { p(c).edit().remove("log").apply(); }

    static String fmt(long ts) {
        return new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(new Date(ts));
    }
}
