package br.monitor.energia;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Insets;
import android.location.LocationManager;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity {
    static final String EXTRA_TAB = "tab";
    static final int TAB_HOME = 0, TAB_NETWORKS = 1, TAB_SETTINGS = 2, TAB_LOG = 3;
    private static final String[] TAB_ICONS = {"🏠", "📶", "⚙️", "📜"};
    private static final String[] TAB_LABELS = {"Início", "Redes", "Ajustes", "Histórico"};

    private static final int REQ_BASIC = 1;
    private static final int REQ_BACKGROUND = 2;
    private static final int[] GRACE_VALUES = {10, 20, 30, 60, 120};
    private static final long AUTO_CHECK_EVERY_MS = 6 * 60 * 60 * 1000L;
    private static final int MAX_CONTENT_DP = 760;

    private Ui ui;
    private final Handler h = new Handler(Looper.getMainLooper());
    private int tab = TAB_HOME;

    private LinearLayout header;
    private TextView headerStatus;
    private ScrollView scroll;
    private LinearLayout content;
    private LinearLayout nav;
    private final List<TextView[]> navItems = new ArrayList<>();

    // Atualização
    private Updater.Release latest;
    private String updateStatus = "";
    private boolean updateBusy = false;
    private ProgressBar updateProgress;
    private TextView updateStatusView;

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            updateHeader();
            if (tab == TAB_HOME) render(false);
            h.postDelayed(this, 4000);
        }
    };

    private final BroadcastReceiver scanReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (tab == TAB_NETWORKS || tab == TAB_HOME) render(false);
        }
    };

    // ================================================================= ciclo de vida

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ui = new Ui(this);
        MonitorService.createChannels(this);
        if (savedInstanceState != null) tab = savedInstanceState.getInt(EXTRA_TAB, TAB_HOME);
        tab = getIntent().getIntExtra(EXTRA_TAB, tab);
        buildShell();
        selectTab(tab);
        requestBasicPermissions();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent.hasExtra(EXTRA_TAB)) selectTab(intent.getIntExtra(EXTRA_TAB, TAB_HOME));
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt(EXTRA_TAB, tab);
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter f = new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(scanReceiver, f, Context.RECEIVER_EXPORTED);
        else registerReceiver(scanReceiver, f);
        WifiUtil.startScan(this);
        render(true);
        h.post(ticker);
        if (Prefs.isAutoUpdateCheck(this)
                && System.currentTimeMillis() - Prefs.getLastUpdateCheck(this) > AUTO_CHECK_EVERY_MS) {
            checkUpdates(true);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        try { unregisterReceiver(scanReceiver); } catch (Exception ignored) {}
        h.removeCallbacks(ticker);
    }

    // ================================================================= estrutura

    private void buildShell() {
        LinearLayout root = ui.column();
        root.setBackgroundColor(Ui.BG);

        header = ui.column();
        header.setBackgroundColor(Ui.BLUE);
        header.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12));
        TextView appTitle = ui.text("⚡ Monitor de Energia", 20, Color.WHITE, true);
        headerStatus = ui.text("", 13.5f, 0xE6FFFFFF, false);
        header.addView(appTitle);
        header.addView(headerStatus);
        root.addView(header, Ui.matchWrap());

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        FrameLayout holder = new FrameLayout(this);
        content = ui.column();
        holder.addView(content, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        scroll.addView(holder);
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        nav = ui.row();
        nav.setBackgroundColor(Color.WHITE);
        nav.setElevation(ui.dp(8));
        for (int i = 0; i < TAB_LABELS.length; i++) {
            final int idx = i;
            LinearLayout item = ui.column();
            item.setGravity(Gravity.CENTER);
            item.setPadding(0, ui.dp(8), 0, ui.dp(8));
            item.setBackground(getDrawable(android.R.drawable.list_selector_background));
            TextView icon = ui.text(TAB_ICONS[i], 20, Ui.GRAY, false);
            icon.setGravity(Gravity.CENTER);
            TextView label = ui.text(TAB_LABELS[i], 12, Ui.GRAY, true);
            label.setGravity(Gravity.CENTER);
            item.addView(icon);
            item.addView(label);
            item.setOnClickListener(v -> selectTab(idx));
            nav.addView(item, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            navItems.add(new TextView[]{icon, label});
        }
        root.addView(nav, Ui.matchWrap());

        // Respeita barras do sistema (edge-to-edge no Android 15) e entalhes.
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int top, bottom, left, right;
            if (Build.VERSION.SDK_INT >= 30) {
                Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                top = i.top; bottom = i.bottom; left = i.left; right = i.right;
            } else {
                top = insets.getSystemWindowInsetTop();
                bottom = insets.getSystemWindowInsetBottom();
                left = insets.getSystemWindowInsetLeft();
                right = insets.getSystemWindowInsetRight();
            }
            int side = ui.dp(16);
            header.setPadding(side + left, top + ui.dp(12), side + right, ui.dp(12));
            nav.setPadding(left, 0, right, bottom);
            scroll.setPadding(left, 0, right, 0);
            return insets;
        });
        if (Build.VERSION.SDK_INT < 35) getWindow().setStatusBarColor(Ui.BLUE);
        setContentView(root);
    }

    private void selectTab(int t) {
        tab = Math.max(0, Math.min(TAB_LABELS.length - 1, t));
        for (int i = 0; i < navItems.size(); i++) {
            int color = i == tab ? Ui.BLUE : Ui.GRAY;
            navItems.get(i)[0].setTextColor(color);
            navItems.get(i)[1].setTextColor(color);
            navItems.get(i)[0].setAlpha(i == tab ? 1f : 0.6f);
        }
        render(true);
        if (tab == TAB_NETWORKS) WifiUtil.startScan(this);
    }

    /** Reconstrói a aba atual. Coluna central com largura máxima para telas grandes. */
    private void render(boolean resetScroll) {
        if (content == null) return;
        int scrollY = scroll.getScrollY();
        content.removeAllViews();
        int widthDp = getResources().getConfiguration().screenWidthDp;
        int side = Math.max(ui.dp(14), ui.dp((widthDp - MAX_CONTENT_DP) / 2f));
        content.setPadding(side, ui.dp(14), side, ui.dp(14));
        updateProgress = null;
        updateStatusView = null;
        switch (tab) {
            case TAB_NETWORKS: buildNetworks(); break;
            case TAB_SETTINGS: buildSettings(); break;
            case TAB_LOG: buildLog(); break;
            default: buildHome();
        }
        updateHeader();
        if (resetScroll) scroll.scrollTo(0, 0);
        else scroll.post(() -> scroll.scrollTo(0, scrollY));
    }

    private void updateHeader() {
        if (MonitorService.alarmActive) headerStatus.setText("🚨 Alarme tocando");
        else if (Prefs.isArmed(this)) headerStatus.setText("🛡 Alarme ativado • vigiando "
                + Prefs.getMonitored(this).size() + " rede(s)");
        else headerStatus.setText("Alarme desativado");
    }

    // ================================================================= aba Início

    private void buildHome() {
        boolean armed = Prefs.isArmed(this);
        boolean ringing = MonitorService.alarmActive;
        Set<String> monitored = Prefs.getMonitored(this);
        WifiUtil.Status st = WifiUtil.current(this);

        if (latest != null && Updater.isNewer(this, latest)) {
            LinearLayout up = ui.card(content);
            up.setBackground(ui.rounded(Color.parseColor("#FFF3E0"), 14));
            ui.title(up, "Nova versão disponível: " + latest.tag);
            ui.addFull(up, ui.button("Ver e instalar", Ui.ORANGE, v -> selectTab(TAB_SETTINGS)), 4);
        }

        // Cartão de estado
        LinearLayout status = ui.card(content);
        int color = ringing ? Ui.RED : armed ? Ui.GREEN : Ui.GRAY;
        status.setBackground(ui.rounded(color, 14));
        TextView big = ui.text(ringing ? "🚨 ALARME TOCANDO" : armed ? "🛡 ALARME ATIVADO" : "ALARME DESATIVADO",
                24, Color.WHITE, true);
        big.setGravity(Gravity.CENTER);
        status.addView(big, Ui.matchWrap());
        String sub = ringing ? MonitorService.alarmMessage
                : armed ? "Se o Wi-Fi de casa cair, o celular toca por 5 minutos."
                : "Ative quando estiver em casa. Desative antes de sair.";
        TextView subT = ui.text(sub, 14, 0xF0FFFFFF, false);
        subT.setGravity(Gravity.CENTER);
        subT.setPadding(0, ui.dp(6), 0, ui.dp(4));
        status.addView(subT, Ui.matchWrap());

        if (ringing) {
            ui.addFull(content, ui.button("PARAR ALARME", Ui.RED, v -> stopAlarm()), 0);
        } else {
            Button arm = ui.button(armed ? "Desativar alarme (vou sair de casa)" : "Ativar alarme (estou em casa)",
                    armed ? Ui.GRAY : Ui.GREEN, v -> toggleArm());
            arm.setMinHeight(ui.dp(58));
            ui.addFull(content, arm, 0);
        }

        // Conexão atual
        LinearLayout conn = ui.card(content);
        ((LinearLayout.LayoutParams) conn.getLayoutParams()).topMargin = ui.dp(12);
        ui.title(conn, "Conexão atual");
        if (!WifiUtil.isWifiEnabled(this)) {
            ui.body(conn, "Wi-Fi do celular está DESLIGADO.");
        } else if (!st.connected) {
            ui.body(conn, "Wi-Fi não conectado.");
        } else {
            String name = st.ssid != null ? st.ssid : "(nome indisponível – permita a localização)";
            ui.body(conn, name + (st.validated ? "  •  com internet" : "  •  sem internet"));
            boolean mon = st.ssid != null && monitored.contains(st.ssid);
            ui.muted(conn, mon ? "✔ Esta rede está sendo monitorada." : "Esta rede não está monitorada.");
        }

        // Redes monitoradas
        LinearLayout list = ui.card(content);
        ui.title(list, "Redes monitoradas (" + monitored.size() + ")");
        if (monitored.isEmpty()) {
            ui.muted(list, "Nenhuma. Vá na aba Redes, conecte-se a cada Wi-Fi da casa e toque em Validar.");
            ui.addFull(list, ui.outline("Abrir aba Redes", Ui.BLUE, v -> selectTab(TAB_NETWORKS)), 8);
        } else {
            Map<String, Integer> scan = WifiUtil.scan(this, 3 * 60 * 1000L);
            boolean first = true;
            for (String ssid : sorted(monitored)) {
                if (!first) ui.divider(list);
                first = false;
                LinearLayout r = ui.row();
                r.addView(ui.text(ssid, 15, Ui.TEXT, true), Ui.weight(1));
                r.addView(ui.text(networkState(ssid, st, scan), 13, Ui.MUTED, false));
                list.addView(r, Ui.matchWrap());
            }
        }

        LinearLayout test = ui.card(content);
        ui.title(test, "Teste");
        ui.muted(test, "Toca o alarme de verdade para você conferir volume e tela cheia.");
        ui.addFull(test, ui.outline(ringing ? "Parar alarme" : "Testar alarme", Ui.BLUE,
                v -> { if (MonitorService.alarmActive) stopAlarm(); else testAlarm(); }), 8);
    }

    private String networkState(String ssid, WifiUtil.Status st, Map<String, Integer> scan) {
        if (st.connected && ssid.equals(st.ssid)) return "🟢 Conectado";
        if (MonitorService.downNetworks.contains(ssid)) return "🔴 Fora do ar";
        Integer lvl = scan.get(ssid);
        if (lvl != null) return "🟢 No ar " + Ui.bars(lvl);
        Long seen;
        synchronized (MonitorService.lastSeen) { seen = MonitorService.lastSeen.get(ssid); }
        if (seen != null) return "🟡 Visto há " + ((SystemClock.elapsedRealtime() - seen) / 1000) + "s";
        return "⚪ Fora de alcance";
    }

    // ================================================================= aba Redes

    private void buildNetworks() {
        WifiUtil.Status st = WifiUtil.current(this);
        Map<String, Integer> scan = WifiUtil.scan(this);
        Map<String, Prefs.Validation> validated = Prefs.getValidated(this);
        Set<String> monitored = Prefs.getMonitored(this);

        LinearLayout how = ui.card(content);
        ui.title(how, "Como cadastrar várias redes");
        ui.body(how, "1. Conecte o celular a um Wi-Fi da casa.\n"
                + "2. Toque em Validar nessa rede (confirma que está conectado).\n"
                + "3. Repita para cada Wi-Fi (roteador, repetidor, 2.4/5 GHz).\n"
                + "4. Deixe \"Monitorar\" ligado nas redes que quer vigiar.");
        ui.addFull(how, ui.outline("🔄 Buscar redes", Ui.BLUE, v -> {
            WifiUtil.startScan(this);
            toast("Procurando redes…");
            render(false);
        }), 10);

        // Validadas
        LinearLayout val = ui.card(content);
        ui.title(val, "Redes validadas (" + validated.size() + ")");
        if (validated.isEmpty()) ui.muted(val, "Nenhuma rede validada ainda.");
        boolean first = true;
        for (String ssid : sorted(validated.keySet())) {
            if (!first) ui.divider(val);
            first = false;
            Prefs.Validation v = validated.get(ssid);
            boolean connectedHere = st.connected && ssid.equals(st.ssid);

            LinearLayout r = ui.row();
            LinearLayout texts = ui.column();
            texts.addView(ui.text(ssid, 16, Ui.TEXT, true));
            String when = v.when > 0 ? "Validada em " + Prefs.fmt(v.when) + (v.internet ? " • tinha internet" : " • sem internet")
                    : "Validada (versão anterior)";
            texts.addView(ui.text(when, 12.5f, Ui.MUTED, false));
            texts.addView(ui.text(networkState(ssid, st, scan), 12.5f,
                    connectedHere ? Ui.BLUE : Ui.MUTED, false));
            r.addView(texts, Ui.weight(1));

            LinearLayout sideCol = ui.column();
            sideCol.setGravity(Gravity.END);
            Switch sw = new Switch(this);
            sw.setText("Monitorar ");
            sw.setTextColor(Ui.MUTED);
            sw.setChecked(monitored.contains(ssid));
            sw.setOnCheckedChangeListener((b, checked) -> setMonitored(ssid, checked));
            sideCol.addView(sw);
            Button remove = ui.outline("Remover", Ui.RED, x -> removeNetwork(ssid));
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rl.topMargin = ui.dp(6);
            rl.gravity = Gravity.END;
            sideCol.addView(remove, rl);
            r.addView(sideCol);
            val.addView(r, Ui.matchWrap());
        }

        // Disponíveis
        LinearLayout avail = ui.card(content);
        ui.title(avail, "Redes ao alcance");
        List<String> names = new ArrayList<>();
        if (st.connected && st.ssid != null) names.add(st.ssid);
        List<Map.Entry<String, Integer>> entries = new ArrayList<>(scan.entrySet());
        entries.sort((a, b) -> b.getValue() - a.getValue());
        for (Map.Entry<String, Integer> e : entries) if (!names.contains(e.getKey())) names.add(e.getKey());

        if (names.isEmpty()) {
            ui.muted(avail, "Nenhuma rede encontrada. Verifique se o Wi-Fi e a localização estão ligados "
                    + "e se a permissão de localização foi concedida (aba Ajustes).");
        }
        first = true;
        for (String ssid : names) {
            if (!first) ui.divider(avail);
            first = false;
            boolean connectedHere = st.connected && ssid.equals(st.ssid);
            boolean isValid = validated.containsKey(ssid);
            Integer lvl = scan.get(ssid);

            LinearLayout r = ui.row();
            LinearLayout texts = ui.column();
            texts.addView(ui.text(ssid, 15.5f, Ui.TEXT, true));
            String info = connectedHere
                    ? (st.validated ? "CONECTADO • com internet" : "CONECTADO • sem internet")
                    : (lvl != null ? "Sinal " + Ui.bars(lvl) + " • não conectado" : "não conectado");
            if (isValid) info += " • ✔ validada";
            texts.addView(ui.text(info, 12.5f, connectedHere ? Ui.BLUE : Ui.MUTED, false));
            r.addView(texts, Ui.weight(1));

            Button b;
            if (connectedHere) {
                b = ui.button(isValid ? "Revalidar" : "Validar", Ui.GREEN, x -> validate(ssid));
            } else {
                b = ui.outline("Conectar", Ui.GRAY, x -> {
                    toast("Conecte-se a \"" + ssid + "\" nas configurações de Wi-Fi e volte para validar.");
                    startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));
                });
            }
            r.addView(b);
            if (connectedHere) r.setBackground(ui.rounded(Color.parseColor("#E8F1FC"), 10));
            r.setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(6));
            avail.addView(r, Ui.matchWrap());
        }
    }

    private void validate(String ssid) {
        WifiUtil.Status st = WifiUtil.current(this);
        if (!(st.connected && ssid.equals(st.ssid))) {
            toast("O celular não está conectado a \"" + ssid + "\".");
            render(false);
            return;
        }
        Prefs.putValidated(this, ssid, st.validated);
        Set<String> mon = Prefs.getMonitored(this);
        mon.add(ssid);
        Prefs.setMonitored(this, mon);
        Prefs.addLog(this, "Rede validada e monitorada: " + ssid + (st.validated ? " (com internet)" : " (sem internet)"));
        toast(st.validated ? "✔ \"" + ssid + "\" validada com acesso à internet."
                : "✔ \"" + ssid + "\" validada (conectada, mas sem internet agora).");
        render(false);
    }

    private void setMonitored(String ssid, boolean on) {
        Set<String> mon = Prefs.getMonitored(this);
        if (on) mon.add(ssid); else mon.remove(ssid);
        Prefs.setMonitored(this, mon);
        Prefs.addLog(this, (on ? "Monitorando: " : "Deixou de monitorar: ") + ssid);
        if (mon.isEmpty() && Prefs.isArmed(this)) {
            disarm();
            toast("Nenhuma rede monitorada: alarme desativado.");
        }
        h.post(() -> render(false));
    }

    private void removeNetwork(String ssid) {
        new android.app.AlertDialog.Builder(this)
                .setTitle("Remover rede")
                .setMessage("Remover \"" + ssid + "\" das redes validadas?")
                .setPositiveButton("Remover", (d, w) -> {
                    Prefs.removeValidated(this, ssid);
                    Prefs.addLog(this, "Rede removida: " + ssid);
                    if (Prefs.getMonitored(this).isEmpty() && Prefs.isArmed(this)) disarm();
                    render(false);
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    // ================================================================= aba Ajustes

    private void buildSettings() {
        // Detecção
        LinearLayout det = ui.card(content);
        ui.title(det, "Detecção");
        ui.body(det, "Tempo de confirmação antes de tocar");
        ui.muted(det, "Evita alarme falso em oscilações rápidas do roteador.");
        Spinner sp = new Spinner(this);
        String[] labels = new String[GRACE_VALUES.length];
        int sel = 1, cur = Prefs.getGraceSec(this);
        for (int i = 0; i < GRACE_VALUES.length; i++) {
            labels[i] = GRACE_VALUES[i] + " segundos";
            if (GRACE_VALUES[i] == cur) sel = i;
        }
        ArrayAdapter<String> ad = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, labels);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sp.setAdapter(ad);
        sp.setSelection(sel, false);
        sp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                Prefs.setGraceSec(MainActivity.this, GRACE_VALUES[pos]);
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
        ui.addFull(det, sp, 4);
        ui.divider(det);

        Switch beacon = new Switch(this);
        beacon.setText("Vigiar também pelo sinal");
        beacon.setTextSize(15);
        beacon.setTextColor(Ui.TEXT);
        beacon.setChecked(Prefs.isBeaconWatch(this));
        beacon.setOnCheckedChangeListener((b, c) -> Prefs.setBeaconWatch(this, c));
        det.addView(beacon, Ui.matchWrap());
        ui.muted(det, "Dispara o alarme se uma rede monitorada que estava no ar sumir, mesmo sem o celular "
                + "estar conectado a ela. Assim dá para vigiar vários roteadores ao mesmo tempo. "
                + "Só vale para redes vistas depois de ativar o alarme.");

        // Permissões
        LinearLayout perm = ui.card(content);
        ui.title(perm, "Permissões e ajustes do celular");
        int issues = addPermissionFixes(perm);
        if (issues == 0) {
            TextView ok = ui.text("✔ Tudo configurado.", 14.5f, Ui.GREEN, true);
            perm.addView(ok);
        }

        // Atualizações
        LinearLayout upd = ui.card(content);
        ui.title(upd, "Atualizações");
        ui.body(upd, "Versão instalada: " + Updater.currentVersion(this));
        if (latest != null) {
            ui.body(upd, "Última versão no GitHub: " + latest.tag);
            if (latest.notes != null && !latest.notes.trim().isEmpty() && Updater.isNewer(this, latest)) {
                TextView notes = ui.muted(upd, latest.notes.trim());
                notes.setPadding(0, ui.dp(4), 0, 0);
            }
        }
        updateStatusView = ui.muted(upd, updateStatus);
        updateProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        updateProgress.setMax(100);
        updateProgress.setVisibility(updateBusy ? View.VISIBLE : View.GONE);
        updateProgress.setIndeterminate(true);
        ui.addFull(upd, updateProgress, 6);

        LinearLayout btns = ui.row();
        Button check = ui.outline("Verificar agora", Ui.BLUE, v -> checkUpdates(false));
        check.setEnabled(!updateBusy);
        btns.addView(check, Ui.weight(1));
        if (latest != null && Updater.isNewer(this, latest)) {
            Button inst = ui.button("Baixar e instalar", Ui.GREEN, v -> downloadAndInstall());
            inst.setEnabled(!updateBusy);
            LinearLayout.LayoutParams lp = Ui.weight(1);
            lp.leftMargin = ui.dp(8);
            btns.addView(inst, lp);
        }
        ui.addFull(upd, btns, 8);
        ui.addFull(upd, ui.outline("Abrir página de versões no navegador", Ui.GRAY, v ->
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(Updater.RELEASES_PAGE)))), 8);

        Switch auto = new Switch(this);
        auto.setText("Verificar atualizações automaticamente");
        auto.setTextColor(Ui.TEXT);
        auto.setChecked(Prefs.isAutoUpdateCheck(this));
        auto.setOnCheckedChangeListener((b, c) -> Prefs.setAutoUpdateCheck(this, c));
        ui.addFull(upd, auto, 8);

        LinearLayout about = ui.card(content);
        ui.title(about, "Sobre");
        ui.muted(about, "Detecta queda de energia pela queda do Wi-Fi de casa. O roteador precisa estar "
                + "na tomada (sem nobreak) e o celular precisa ter bateria.\n\n"
                + "Código e versões: github.com/" + Updater.REPO);
    }

    private int addPermissionFixes(LinearLayout parent) {
        int n = 0;
        if (!WifiUtil.hasLocation(this)) {
            n += fix(parent, "Permitir localização (necessária para ler o nome do Wi-Fi)", this::requestBasicPermissions);
        }
        LocationManager lm = getSystemService(LocationManager.class);
        if (lm != null && Build.VERSION.SDK_INT >= 28 && !lm.isLocationEnabled()) {
            n += fix(parent, "Ligar a localização do celular", () ->
                    startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)));
        }
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) {
            n += fix(parent, "Permitir notificações", this::requestBasicPermissions);
        }
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= 34 && !nm.canUseFullScreenIntent()) {
            n += fix(parent, "Permitir alarme em tela cheia", () -> startActivity(new Intent(
                    Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:" + getPackageName()))));
        }
        PowerManager pm = getSystemService(PowerManager.class);
        if (!pm.isIgnoringBatteryOptimizations(getPackageName())) {
            n += fix(parent, "Liberar bateria em segundo plano (evita o Android fechar o app)", () -> {
                try {
                    startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:" + getPackageName())));
                } catch (Exception e) {
                    startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                }
            });
        }
        if (Build.VERSION.SDK_INT >= 29 && WifiUtil.hasLocation(this)
                && !granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) {
            n += fix(parent, "Localização \"Permitir o tempo todo\" (recomendado)", () ->
                    requestPermissions(new String[]{Manifest.permission.ACCESS_BACKGROUND_LOCATION}, REQ_BACKGROUND));
        }
        if (!getPackageManager().canRequestPackageInstalls()) {
            n += fix(parent, "Permitir instalar atualizações deste app", this::openInstallPermission);
        }
        return n;
    }

    private int fix(LinearLayout parent, String label, Runnable action) {
        Button b = ui.outline("⚠  " + label, Ui.ORANGE, v -> action.run());
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        ui.addFull(parent, b, 6);
        return 1;
    }

    private void openInstallPermission() {
        startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + getPackageName())));
    }

    // ================================================================= aba Histórico

    private void buildLog() {
        LinearLayout card = ui.card(content);
        LinearLayout top = ui.row();
        top.addView(ui.text("Histórico de eventos", 17, Ui.TEXT, true), Ui.weight(1));
        top.addView(ui.outline("Limpar", Ui.GRAY, v -> {
            Prefs.clearLog(this);
            render(false);
        }));
        card.addView(top, Ui.matchWrap());
        TextView log = ui.text(Prefs.getLog(this), 12.5f, Ui.TEXT, false);
        log.setTypeface(android.graphics.Typeface.MONOSPACE);
        log.setTextIsSelectable(true);
        ui.addFull(card, log, 10);
    }

    // ================================================================= ações

    private void toggleArm() {
        if (Prefs.isArmed(this)) {
            disarm();
            render(false);
            return;
        }
        if (!WifiUtil.hasLocation(this)) {
            toast("Permita a localização para identificar o Wi-Fi.");
            requestBasicPermissions();
            return;
        }
        Set<String> mon = Prefs.getMonitored(this);
        if (mon.isEmpty()) {
            toast("Valide pelo menos uma rede na aba Redes.");
            selectTab(TAB_NETWORKS);
            return;
        }
        WifiUtil.Status st = WifiUtil.current(this);
        boolean onMonitored = st.connected && (st.ssid == null || mon.contains(st.ssid));
        boolean anyVisible = false;
        if (Prefs.isBeaconWatch(this)) {
            for (String s : WifiUtil.scan(this, 5 * 60 * 1000L).keySet()) if (mon.contains(s)) anyVisible = true;
        }
        if (!onMonitored && !anyVisible) {
            toast("Conecte o celular a uma das redes monitoradas antes de ativar.");
            return;
        }
        Prefs.setArmed(this, true);
        Prefs.addLog(this, "Alarme ATIVADO (" + String.join(", ", sorted(mon)) + ")");
        startForegroundService(new Intent(this, MonitorService.class).setAction(MonitorService.ACTION_START));
        render(false);
    }

    private void disarm() {
        Prefs.setArmed(this, false);
        Prefs.addLog(this, "Alarme desativado");
        stopService(new Intent(this, MonitorService.class));
    }

    private void testAlarm() {
        Prefs.addLog(this, "Teste de alarme iniciado");
        startForegroundService(new Intent(this, MonitorService.class).setAction(MonitorService.ACTION_TEST));
        h.postDelayed(() -> render(false), 600);
    }

    private void stopAlarm() {
        startService(new Intent(this, MonitorService.class).setAction(MonitorService.ACTION_STOP_ALARM));
        h.postDelayed(() -> render(false), 600);
    }

    // ================================================================= atualização

    private void checkUpdates(boolean silent) {
        if (updateBusy) return;
        updateBusy = true;
        updateStatus = "Verificando…";
        if (tab == TAB_SETTINGS) render(false);
        new Thread(() -> {
            String msg;
            Updater.Release r = null;
            try {
                r = Updater.fetchLatest();
                Prefs.setLastUpdateCheck(this, System.currentTimeMillis());
                msg = Updater.isNewer(this, r) ? "Nova versão disponível: " + r.tag
                        : "Você já está na versão mais recente.";
            } catch (Exception e) {
                msg = "Não foi possível verificar: " + e.getMessage();
            }
            final String fmsg = msg;
            final Updater.Release fr = r;
            runOnUiThread(() -> {
                updateBusy = false;
                if (fr != null) latest = fr;
                updateStatus = fmsg;
                if (!silent && tab != TAB_SETTINGS) toast(fmsg);
                render(false);
            });
        }, "update-check").start();
    }

    private void downloadAndInstall() {
        if (latest == null || latest.apkUrl == null) return;
        if (!getPackageManager().canRequestPackageInstalls()) {
            toast("Permita \"instalar apps desconhecidos\" para o Monitor de Energia e volte aqui.");
            openInstallPermission();
            return;
        }
        updateBusy = true;
        updateStatus = "Baixando " + latest.tag + "…";
        render(false);
        final Updater.Release r = latest;
        new Thread(() -> {
            try {
                File apk = Updater.download(this, r, (done, total) -> runOnUiThread(() -> {
                    if (updateProgress != null && total > 0) {
                        updateProgress.setIndeterminate(false);
                        updateProgress.setProgress((int) (done * 100 / total));
                    }
                    if (updateStatusView != null) {
                        updateStatusView.setText("Baixando… " + (done / 1024) + " KB"
                                + (total > 0 ? " de " + (total / 1024) + " KB" : ""));
                    }
                }));
                runOnUiThread(() -> {
                    updateStatus = "Confirme a instalação na janela do Android.";
                    render(false);
                });
                Updater.install(this, apk);
                runOnUiThread(() -> updateBusy = false);
            } catch (Exception e) {
                runOnUiThread(() -> {
                    updateBusy = false;
                    updateStatus = "Falha: " + e.getMessage();
                    render(false);
                });
            }
        }, "update-download").start();
    }

    // ================================================================= permissões

    private void requestBasicPermissions() {
        List<String> perms = new ArrayList<>();
        if (!WifiUtil.hasLocation(this)) {
            perms.add(Manifest.permission.ACCESS_FINE_LOCATION);
            perms.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!perms.isEmpty()) requestPermissions(perms.toArray(new String[0]), REQ_BASIC);
    }

    private boolean granted(String p) {
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        WifiUtil.startScan(this);
        render(false);
    }

    // ================================================================= util

    private static List<String> sorted(Set<String> s) {
        List<String> l = new ArrayList<>(s);
        l.sort(String.CASE_INSENSITIVE_ORDER);
        return l;
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}
