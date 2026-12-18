package br.monitor.energia;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/** Tela cheia exibida sobre a tela de bloqueio enquanto o alarme toca. */
public class AlarmActivity extends Activity {
    private final Handler h = new Handler(Looper.getMainLooper());
    private TextView tvMsg;
    private TextView tvCountdown;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!MonitorService.alarmActive) {
                finish();
                return;
            }
            tvMsg.setText(MonitorService.alarmMessage);
            long left = Math.max(0, MonitorService.alarmEndsAt - System.currentTimeMillis()) / 1000;
            tvCountdown.setText(String.format(Locale.getDefault(),
                    "Tocando… para sozinho em %d:%02d", left / 60, left % 60));
            h.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        int pad = dp(28);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(Color.parseColor("#B71C1C"));
        root.setPadding(pad, pad, pad, pad);

        TextView title = text("⚠\nQUEDA DE ENERGIA", 36);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        tvMsg = text("", 18);
        tvCountdown = text("", 20);

        Button stop = new Button(this);
        stop.setText("DESATIVAR ALARME");
        stop.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        stop.setTypeface(Typeface.DEFAULT_BOLD);
        stop.setTextColor(Color.parseColor("#B71C1C"));
        stop.setBackgroundColor(Color.WHITE);
        stop.setOnClickListener(v -> {
            startService(new Intent(this, MonitorService.class).setAction(MonitorService.ACTION_STOP_ALARM));
            finish();
        });

        root.addView(title, lp(0));
        root.addView(tvMsg, lp(dp(24)));
        root.addView(tvCountdown, lp(dp(24)));
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(120));
        bl.topMargin = dp(48);
        root.addView(stop, bl);
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        h.post(tick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        h.removeCallbacks(tick);
    }

    private TextView text(String s, int sp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private LinearLayout.LayoutParams lp(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = top;
        return p;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
