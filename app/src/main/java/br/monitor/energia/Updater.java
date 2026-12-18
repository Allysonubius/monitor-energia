package br.monitor.energia;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Busca, baixa e instala novas versões publicadas nas Releases do GitHub. */
final class Updater {
    static final String REPO = "Allysonubius/monitor-energia";
    static final String RELEASES_PAGE = "https://github.com/" + REPO + "/releases/latest";
    private static final String API_LATEST = "https://api.github.com/repos/" + REPO + "/releases/latest";
    private static final int NOTIF_UPDATE = 10;

    private Updater() {}

    static final class Release {
        String tag;
        String name;
        String notes;
        String apkUrl;
        String pageUrl;
        long size;

        String version() { return tag.startsWith("v") || tag.startsWith("V") ? tag.substring(1) : tag; }
    }

    interface Progress {
        void onProgress(long done, long total);
    }

    static String currentVersion(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return pi.versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "0";
        }
    }

    /** Compara versões no formato 1.2.3. Retorna >0 se a for maior que b. */
    static int compare(String a, String b) {
        String[] pa = a.replaceAll("[^0-9.]", "").split("\\.");
        String[] pb = b.replaceAll("[^0-9.]", "").split("\\.");
        for (int i = 0; i < Math.max(pa.length, pb.length); i++) {
            int x = i < pa.length && !pa[i].isEmpty() ? Integer.parseInt(pa[i]) : 0;
            int y = i < pb.length && !pb[i].isEmpty() ? Integer.parseInt(pb[i]) : 0;
            if (x != y) return x - y;
        }
        return 0;
    }

    static boolean isNewer(Context c, Release r) {
        return r != null && r.apkUrl != null && compare(r.version(), currentVersion(c)) > 0;
    }

    /** Executa em thread de fundo. */
    static Release fetchLatest() throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(API_LATEST).openConnection();
        con.setConnectTimeout(15000);
        con.setReadTimeout(15000);
        con.setRequestProperty("Accept", "application/vnd.github+json");
        con.setRequestProperty("User-Agent", "MonitorEnergia-Android");
        try {
            int code = con.getResponseCode();
            if (code == 404) throw new Exception("Nenhuma versão publicada ainda.");
            if (code != 200) throw new Exception("GitHub respondeu " + code);
            JSONObject o = new JSONObject(readAll(con.getInputStream()));
            Release r = new Release();
            r.tag = o.optString("tag_name", "0");
            r.name = o.optString("name", r.tag);
            r.notes = o.optString("body", "");
            r.pageUrl = o.optString("html_url", RELEASES_PAGE);
            JSONArray assets = o.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.getJSONObject(i);
                    if (a.optString("name").toLowerCase().endsWith(".apk")) {
                        r.apkUrl = a.optString("browser_download_url");
                        r.size = a.optLong("size");
                        break;
                    }
                }
            }
            return r;
        } finally {
            con.disconnect();
        }
    }

    /** Executa em thread de fundo. */
    static File download(Context c, Release r, Progress p) throws Exception {
        File dir = new File(c.getCacheDir(), "updates");
        if (!dir.exists() && !dir.mkdirs()) throw new Exception("Sem espaço para baixar.");
        File[] old = dir.listFiles();
        if (old != null) for (File f : old) //noinspection ResultOfMethodCallIgnored
            f.delete();
        File out = new File(dir, "MonitorEnergia-" + r.version() + ".apk");

        URL url = new URL(r.apkUrl);
        HttpURLConnection con = null;
        for (int redirects = 0; redirects < 5; redirects++) {
            con = (HttpURLConnection) url.openConnection();
            con.setInstanceFollowRedirects(false);
            con.setConnectTimeout(20000);
            con.setReadTimeout(30000);
            con.setRequestProperty("User-Agent", "MonitorEnergia-Android");
            int code = con.getResponseCode();
            if (code >= 300 && code < 400) {
                url = new URL(url, con.getHeaderField("Location"));
                con.disconnect();
                continue;
            }
            if (code != 200) throw new Exception("Download falhou (" + code + ")");
            break;
        }
        long total = con.getContentLengthLong() > 0 ? con.getContentLengthLong() : r.size;
        try (InputStream in = con.getInputStream(); OutputStream os = new FileOutputStream(out)) {
            byte[] buf = new byte[16 * 1024];
            long done = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                os.write(buf, 0, n);
                done += n;
                if (p != null) p.onProgress(done, total);
            }
        } finally {
            con.disconnect();
        }
        return out;
    }

    /** Envia o APK ao instalador do Android; ele pede a confirmação do usuário. */
    static void install(Context c, File apk) throws Exception {
        PackageInstaller pi = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(c.getPackageName());
        params.setSize(apk.length());
        int id = pi.createSession(params);
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (InputStream in = new FileInputStream(apk);
                 OutputStream out = s.openWrite("app.apk", 0, apk.length())) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                s.fsync(out);
            }
            PendingIntent status = PendingIntent.getBroadcast(c, id,
                    new Intent(c, InstallReceiver.class),
                    PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            s.commit(status.getIntentSender());
        }
    }

    /** Verificação automática periódica; notifica se houver versão nova. */
    static void checkInBackground(Context ctx, boolean force) {
        Context c = ctx.getApplicationContext();
        if (!force && !Prefs.isAutoUpdateCheck(c)) return;
        new Thread(() -> {
            try {
                Release r = fetchLatest();
                Prefs.setLastUpdateCheck(c, System.currentTimeMillis());
                if (isNewer(c, r) && !r.tag.equals(Prefs.getNotifiedTag(c))) {
                    Prefs.setNotifiedTag(c, r.tag);
                    new Handler(Looper.getMainLooper()).post(() -> notifyAvailable(c, r));
                }
            } catch (Exception ignored) {
            }
        }, "update-check").start();
    }

    static void notifyAvailable(Context c, Release r) {
        MonitorService.createChannels(c);
        Intent open = new Intent(c, MainActivity.class)
                .putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, 20, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        c.getSystemService(NotificationManager.class).notify(NOTIF_UPDATE,
                new Notification.Builder(c, MonitorService.CH_INFO)
                        .setSmallIcon(R.drawable.ic_stat_power)
                        .setContentTitle("Atualização disponível: " + r.tag)
                        .setContentText("Toque para baixar e instalar a nova versão.")
                        .setContentIntent(pi)
                        .setAutoCancel(true)
                        .build());
    }

    private static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        return bos.toString("UTF-8");
    }
}
