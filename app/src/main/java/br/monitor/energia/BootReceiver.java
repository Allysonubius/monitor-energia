package br.monitor.energia;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Retoma o monitoramento após reiniciar o celular ou atualizar o app, se estava ativado. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Prefs.isArmed(context)) return;
        try {
            context.startForegroundService(
                    new Intent(context, MonitorService.class).setAction(MonitorService.ACTION_START));
            Prefs.addLog(context, "Monitoramento retomado automaticamente");
        } catch (Exception e) {
            Prefs.addLog(context, "Não foi possível retomar sozinho: abra o app");
        }
    }
}
