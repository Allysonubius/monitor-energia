package br.monitor.energia;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.media.ToneGenerator;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Serviço em primeiro plano que vigia as redes Wi-Fi de casa.
 *
 * Duas formas de detecção, com o alarme ativado:
 *  1. Conexão: o celular estava numa rede monitorada e ficou sem nenhuma rede monitorada
 *     por mais que o tempo de confirmação.
 *  2. Sinal (opcional): uma rede monitorada que estava visível no ar sumiu de várias buscas
 *     seguidas, mesmo sem o celular estar conectado a ela. Permite vigiar vários roteadores.
 *
 * Em ambos os casos toca o alarme por 5 minutos (ou até desativar).
 */
public class MonitorService extends Service {
    static final String ACTION_START = "br.monitor.energia.START";
    static final String ACTION_STOP_ALARM = "br.monitor.energia.STOP_ALARM";
    static final String ACTION_TEST = "br.monitor.energia.TEST";

    static final String CH_MONITOR = "monitor";
    static final String CH_ALERT = "alerta";
    static final String CH_INFO = "avisos";

    private static final int NOTIF_MONITOR = 1;
    private static final int NOTIF_ALARM = 2;
    private static final int NOTIF_INFO = 3;

    static final long ALARM_DURATION_MS = 5 * 60 * 1000L;
    private static final long POLL_MS = 30_000L;
    private static final long SCAN_MS = 60_000L;
    private static final long SCAN_MAX_AGE_MS = 90_000L;
    private static final int BEACON_MISSES = 3;
    private static final long BEACON_MIN_GONE_MS = 120_000L;
    private static final long UPDATE_EVERY_MS = 6 * 60 * 60 * 1000L;

    // Estado compartilhado com as telas (mesmo processo).
    static volatile boolean running = false;
    static volatile boolean alarmActive = false;
    static volatile long alarmEndsAt = 0;
    static volatile String alarmMessage = "";
    /** Redes monitoradas vistas no ar nesta sessão -> último instante visto (elapsedRealtime). */
    static final Map<String, Long> lastSeen = new HashMap<>();
    /** Redes monitoradas que dispararam alarme e ainda não voltaram. */
    static final Set<String> downNetworks = new HashSet<>();

    private ConnectivityManager cm;
    private NotificationManager nm;
    private Handler h;
    private ConnectivityManager.NetworkCallback callback;
    private boolean scanReceiverOn = false;
    private PowerManager.WakeLock graceLock;
    private PowerManager.WakeLock alarmLock;
    private MediaPlayer player;
    private ToneGenerator tone;
    private Vibrator vibrator;
    private int savedAlarmVolume = -1;

    private String lastOnMonitored = null; // última rede monitorada à qual estava conectado
    private boolean pendingCheck = false;  // aguardando confirmação da queda de conexão
    private boolean connAlerted = false;   // alarme de conexão já disparado
    private final Map<String, Integer> misses = new HashMap<>();

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            evaluate();
            h.postDelayed(this, POLL_MS);
        }
    };
    private final Runnable scanTick = new Runnable() {
        @Override public void run() {
            if (Prefs.isBeaconWatch(MonitorService.this)) WifiUtil.startScan(MonitorService.this);
            h.postDelayed(this, SCAN_MS);
        }
    };
    private final Runnable updateTick = new Runnable() {
        @Override public void run() {
            Updater.checkInBackground(MonitorService.this, false);
            h.postDelayed(this, UPDATE_EVERY_MS);
        }
    };
    private final Runnable graceCheck = this::confirmConnectionLoss;
    private final Runnable autoStop = () -> {
        String msg = alarmMessage;
        stopAlarm(false);
        notifyInfo("Queda de energia detectada", msg + " (às " + now() + ")");
        if (!Prefs.isArmed(this)) shutdown();
    };
    private final Runnable beep = new Runnable() {
        @Override public void run() {
            if (tone != null) tone.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 900);
            h.postDelayed(this, 1200);
        }
    };

    private final BroadcastReceiver scanReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            onScanResults(i.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false));
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        cm = getSystemService(ConnectivityManager.class);
        nm = getSystemService(NotificationManager.class);
        h = new Handler(Looper.getMainLooper());
        PowerManager pm = getSystemService(PowerManager.class);
        graceLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MonitorEnergia:grace");
        graceLock.setReferenceCounted(false);
        alarmLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MonitorEnergia:alarm");
        alarmLock.setReferenceCounted(false);
        createChannels(this);
        synchronized (lastSeen) { lastSeen.clear(); }
        downNetworks.clear();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        goForeground(Prefs.isArmed(this) ? "Iniciando monitoramento…" : "Alarme de teste");

        if (ACTION_STOP_ALARM.equals(action)) {
            stopAlarm(true);
        } else if (ACTION_TEST.equals(action)) {
            startAlarm("Teste do alarme. Toque em DESATIVAR para parar.", true);
        }

        if (Prefs.isArmed(this)) {
            ensureMonitoring();
        } else if (!alarmActive) {
            shutdown();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    // ---------------------------------------------------------------- primeiro plano

    private void goForeground(String text) {
        Notification n = monitorNotification(text);
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                int base = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
                try {
                    int type = WifiUtil.hasLocation(this)
                            ? base | ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION : base;
                    startForeground(NOTIF_MONITOR, n, type);
                } catch (SecurityException e) {
                    // Iniciado em segundo plano sem localização "o tempo todo": segue sem ler o SSID.
                    startForeground(NOTIF_MONITOR, n, base);
                }
            } else if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_MONITOR, n, WifiUtil.hasLocation(this)
                        ? ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION : 0);
            } else {
                startForeground(NOTIF_MONITOR, n);
            }
        } catch (Exception e) {
            Prefs.addLog(this, "Falha ao iniciar em primeiro plano: " + e.getClass().getSimpleName());
        }
    }

    // ---------------------------------------------------------------- monitoramento

    private void ensureMonitoring() {
        if (callback == null) {
            NetworkRequest req = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .build();
            callback = new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network network) { h.post(MonitorService.this::evaluate); }
                @Override public void onLost(Network network) { h.post(MonitorService.this::evaluate); }
                @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                    h.post(MonitorService.this::evaluate);
                }
            };
            try {
                cm.registerNetworkCallback(req, callback);
            } catch (Exception e) {
                callback = null;
                Prefs.addLog(this, "Erro ao registrar monitor de rede");
            }
        }
        if (!scanReceiverOn) {
            IntentFilter f = new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(scanReceiver, f, Context.RECEIVER_EXPORTED);
            else registerReceiver(scanReceiver, f);
            scanReceiverOn = true;
            h.post(scanTick);
            h.postDelayed(updateTick, 2 * 60 * 1000L);
        }
        h.removeCallbacks(poll);
        h.postDelayed(poll, POLL_MS);
        evaluate();
    }

    /** true se o celular está numa rede monitorada (ou conectado sem poder ler o nome). */
    private static boolean onMonitoredNetwork(WifiUtil.Status st, Set<String> monitored) {
        if (!st.connected) return false;
        return st.ssid == null || monitored.contains(st.ssid);
    }

    private void evaluate() {
        if (!Prefs.isArmed(this)) return;
        Set<String> monitored = Prefs.getMonitored(this);
        WifiUtil.Status st = WifiUtil.current(this);
        if (onMonitoredNetwork(st, monitored)) {
            String name = st.ssid != null ? st.ssid : (lastOnMonitored != null ? lastOnMonitored : "Wi-Fi");
            if (st.ssid != null) markSeen(st.ssid);
            if (pendingCheck) {
                cancelGrace();
                Prefs.addLog(this, "Wi-Fi oscilou e voltou (sem alarme)");
            }
            if (connAlerted) {
                connAlerted = false;
                if (lastOnMonitored != null) downNetworks.remove(lastOnMonitored);
                Prefs.addLog(this, "Conectado de novo a " + name + ": energia restabelecida");
                notifyInfo("Energia restabelecida", "Conectado a " + name + " às " + now() + ".");
            }
            lastOnMonitored = name;
            refreshMonitorNotification(st);
        } else if (lastOnMonitored != null && !pendingCheck && !connAlerted) {
            int grace = Prefs.getGraceSec(this);
            pendingCheck = true;
            graceLock.acquire((grace + 15) * 1000L);
            h.postDelayed(graceCheck, grace * 1000L);
            Prefs.addLog(this, "Perdeu a rede " + lastOnMonitored + ", confirmando em " + grace + "s…");
            updateMonitorNotification("Wi-Fi " + lastOnMonitored + " perdido! Confirmando em " + grace + "s…");
        } else if (lastOnMonitored == null) {
            refreshMonitorNotification(st);
        }
    }

    private void cancelGrace() {
        pendingCheck = false;
        h.removeCallbacks(graceCheck);
        if (graceLock.isHeld()) graceLock.release();
    }

    private void confirmConnectionLoss() {
        pendingCheck = false;
        try {
            if (!Prefs.isArmed(this)) return;
            Set<String> monitored = Prefs.getMonitored(this);
            WifiUtil.Status st = WifiUtil.current(this);
            if (onMonitoredNetwork(st, monitored)) {
                evaluate();
                return;
            }
            connAlerted = true;
            if (!WifiUtil.isWifiEnabled(this)) {
                Prefs.addLog(this, "Wi-Fi do celular foi desligado (sem alarme)");
                notifyInfo("Wi-Fi do celular desligado",
                        "Ligue o Wi-Fi para o monitor de energia funcionar.");
                updateMonitorNotification("Wi-Fi do celular desligado");
                return;
            }
            String lost = lastOnMonitored != null ? lastOnMonitored : "de casa";
            downNetworks.add(lost);
            String msg = st.connected && st.ssid != null
                    ? "A rede " + lost + " caiu e o celular mudou para \"" + st.ssid + "\". Possível queda de energia."
                    : "A rede " + lost + " desligou. Possível queda de energia.";
            Prefs.addLog(this, "ALARME: " + msg);
            updateMonitorNotification("Queda detectada às " + now());
            startAlarm(msg, false);
        } finally {
            if (graceLock.isHeld()) graceLock.release();
        }
    }

    private void markSeen(String ssid) {
        synchronized (lastSeen) { lastSeen.put(ssid, SystemClock.elapsedRealtime()); }
        misses.put(ssid, 0);
    }

    /** Vigilância pelo sinal das redes monitoradas. */
    private void onScanResults(boolean fresh) {
        if (!Prefs.isArmed(this) || !Prefs.isBeaconWatch(this)) return;
        if (!WifiUtil.isWifiEnabled(this)) return;
        Set<String> monitored = Prefs.getMonitored(this);
        Map<String, Integer> visible = WifiUtil.scan(this, SCAN_MAX_AGE_MS);
        WifiUtil.Status st = WifiUtil.current(this);
        long now = SystemClock.elapsedRealtime();
        long minGone = Math.max(BEACON_MIN_GONE_MS, Prefs.getGraceSec(this) * 1000L);

        for (String ssid : monitored) {
            boolean here = visible.containsKey(ssid) || (st.connected && ssid.equals(st.ssid));
            Long seen;
            synchronized (lastSeen) { seen = lastSeen.get(ssid); }
            if (here) {
                markSeen(ssid);
                if (downNetworks.remove(ssid) && !ssid.equals(lastOnMonitored)) {
                    Prefs.addLog(this, "A rede " + ssid + " voltou ao ar: energia restabelecida");
                    notifyInfo("Energia restabelecida", "A rede " + ssid + " voltou às " + now() + ".");
                }
                continue;
            }
            // Só vigia redes que foram vistas desde a ativação (evita alarme de redes fora de alcance).
            if (!fresh || seen == null || downNetworks.contains(ssid)) continue;
            int m = misses.getOrDefault(ssid, 0) + 1;
            misses.put(ssid, m);
            if (m >= BEACON_MISSES && now - seen >= minGone) {
                downNetworks.add(ssid);
                String msg = "A rede " + ssid + " sumiu do ar. Possível queda de energia.";
                Prefs.addLog(this, "ALARME (sinal): " + msg);
                startAlarm(msg, false);
            }
        }
        refreshMonitorNotification(st);
    }

    private void refreshMonitorNotification(WifiUtil.Status st) {
        if (pendingCheck) return;
        Set<String> monitored = Prefs.getMonitored(this);
        StringBuilder sb = new StringBuilder();
        if (onMonitoredNetwork(st, monitored)) {
            sb.append("Conectado a ").append(st.ssid != null ? st.ssid : "Wi-Fi")
                    .append(st.validated ? " • com internet" : " • sem internet");
        } else {
            sb.append("Aguardando conexão a uma rede monitorada");
        }
        if (monitored.size() > 1) sb.append(" • vigiando ").append(monitored.size()).append(" redes");
        if (!downNetworks.isEmpty()) sb.append(" • fora do ar: ").append(String.join(", ", downNetworks));
        updateMonitorNotification(sb.toString());
    }

    // ---------------------------------------------------------------- alarme

    private void startAlarm(String msg, boolean test) {
        if (alarmActive) {
            alarmMessage = alarmMessage + "\n" + msg;
            return;
        }
        alarmActive = true;
        alarmMessage = msg;
        alarmEndsAt = System.currentTimeMillis() + ALARM_DURATION_MS;
        alarmLock.acquire(ALARM_DURATION_MS + 15_000L);

        AudioManager am = getSystemService(AudioManager.class);
        try {
            savedAlarmVolume = am.getStreamVolume(AudioManager.STREAM_ALARM);
            am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0);
        } catch (Exception e) {
            savedAlarmVolume = -1;
        }
        playSound();

        vibrator = getSystemService(Vibrator.class);
        if (vibrator != null && vibrator.hasVibrator()) {
            AudioAttributes aa = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build();
            vibrator.vibrate(VibrationEffect.createWaveform(new long[]{0, 900, 500}, 0), aa);
        }

        Intent ai = new Intent(this, AlarmActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_USER_ACTION);
        PendingIntent full = PendingIntent.getActivity(this, 1, ai,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getForegroundService(this, 2,
                new Intent(this, MonitorService.class).setAction(ACTION_STOP_ALARM),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(this, CH_ALERT)
                .setSmallIcon(R.drawable.ic_stat_power)
                .setContentTitle(test ? "Teste de alarme" : "⚠ QUEDA DE ENERGIA!")
                .setContentText(msg)
                .setStyle(new Notification.BigTextStyle().bigText(msg))
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setColor(0xFFD32F2F)
                .setFullScreenIntent(full, true)
                .setContentIntent(full)
                .setOngoing(true)
                .setAutoCancel(false)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, R.drawable.ic_stat_power), "DESATIVAR ALARME", stop).build())
                .build();
        nm.notify(NOTIF_ALARM, n);
        try {
            startActivity(ai); // funciona se o app estiver aberto; senão vale a notificação em tela cheia
        } catch (Exception ignored) {
        }

        h.removeCallbacks(autoStop);
        h.postDelayed(autoStop, ALARM_DURATION_MS);
    }

    private void playSound() {
        int[] types = {RingtoneManager.TYPE_ALARM, RingtoneManager.TYPE_RINGTONE, RingtoneManager.TYPE_NOTIFICATION};
        for (int t : types) {
            Uri uri = RingtoneManager.getDefaultUri(t);
            if (uri == null) continue;
            try {
                MediaPlayer mp = new MediaPlayer();
                mp.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build());
                mp.setDataSource(this, uri);
                mp.setLooping(true);
                mp.prepare();
                mp.start();
                player = mp;
                return;
            } catch (Exception ignored) {
            }
        }
        // Sem toque disponível: bipes de emergência.
        try {
            tone = new ToneGenerator(AudioManager.STREAM_ALARM, ToneGenerator.MAX_VOLUME);
            h.post(beep);
        } catch (Exception ignored) {
        }
    }

    private void stopAlarm(boolean byUser) {
        if (!alarmActive) return;
        alarmActive = false;
        h.removeCallbacks(autoStop);
        h.removeCallbacks(beep);
        if (player != null) {
            try { player.stop(); } catch (Exception ignored) {}
            player.release();
            player = null;
        }
        if (tone != null) {
            tone.release();
            tone = null;
        }
        if (vibrator != null) vibrator.cancel();
        if (savedAlarmVolume >= 0) {
            try {
                getSystemService(AudioManager.class)
                        .setStreamVolume(AudioManager.STREAM_ALARM, savedAlarmVolume, 0);
            } catch (Exception ignored) {
            }
            savedAlarmVolume = -1;
        }
        nm.cancel(NOTIF_ALARM);
        if (alarmLock.isHeld()) alarmLock.release();
        Prefs.addLog(this, byUser ? "Alarme desativado pelo usuário" : "Alarme encerrado após 5 minutos");
    }

    // ---------------------------------------------------------------- notificações

    static void createChannels(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        NotificationChannel mon = new NotificationChannel(CH_MONITOR, "Monitoramento ativo",
                NotificationManager.IMPORTANCE_LOW);
        mon.setShowBadge(false);

        NotificationChannel alert = new NotificationChannel(CH_ALERT, "Alarme de queda de energia",
                NotificationManager.IMPORTANCE_HIGH);
        alert.setSound(null, null);       // o som é tocado pelo próprio serviço (canal de alarme)
        alert.enableVibration(false);
        alert.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        alert.setBypassDnd(true);

        NotificationChannel info = new NotificationChannel(CH_INFO, "Avisos e atualizações",
                NotificationManager.IMPORTANCE_DEFAULT);

        nm.createNotificationChannel(mon);
        nm.createNotificationChannel(alert);
        nm.createNotificationChannel(info);
    }

    private Notification monitorNotification(String text) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CH_MONITOR)
                .setSmallIcon(R.drawable.ic_stat_power)
                .setContentTitle(Prefs.isArmed(this) ? "Alarme de energia ATIVADO" : "Monitor de energia")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();
    }

    private void updateMonitorNotification(String text) {
        nm.notify(NOTIF_MONITOR, monitorNotification(text));
    }

    private void notifyInfo(String title, String text) {
        PendingIntent open = PendingIntent.getActivity(this, 3, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        nm.notify(NOTIF_INFO, new Notification.Builder(this, CH_INFO)
                .setSmallIcon(R.drawable.ic_stat_power)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build());
    }

    private static String now() {
        return new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date());
    }

    // ---------------------------------------------------------------- ciclo de vida

    private void shutdown() {
        h.removeCallbacks(poll);
        h.removeCallbacks(scanTick);
        h.removeCallbacks(updateTick);
        cancelGrace();
        unregisterAll();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void unregisterAll() {
        if (callback != null) {
            try { cm.unregisterNetworkCallback(callback); } catch (Exception ignored) {}
            callback = null;
        }
        if (scanReceiverOn) {
            try { unregisterReceiver(scanReceiver); } catch (Exception ignored) {}
            scanReceiverOn = false;
        }
    }

    @Override
    public void onDestroy() {
        stopAlarm(true);
        h.removeCallbacksAndMessages(null);
        unregisterAll();
        if (graceLock.isHeld()) graceLock.release();
        synchronized (lastSeen) { lastSeen.clear(); }
        downNetworks.clear();
        running = false;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
