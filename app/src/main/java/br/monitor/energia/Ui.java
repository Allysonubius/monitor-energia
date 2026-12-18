package br.monitor.energia;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Pequena biblioteca de componentes visuais (sem dependências externas). */
final class Ui {
    static final int BLUE = Color.parseColor("#1565C0");
    static final int GREEN = Color.parseColor("#2E7D32");
    static final int RED = Color.parseColor("#C62828");
    static final int ORANGE = Color.parseColor("#EF6C00");
    static final int GRAY = Color.parseColor("#616161");
    static final int TEXT = Color.parseColor("#1F2328");
    static final int MUTED = Color.parseColor("#5F6B7A");
    static final int BG = Color.parseColor("#F2F4F7");
    static final int CARD = Color.WHITE;
    static final int DIVIDER = Color.parseColor("#E3E7ED");

    private final Context c;

    Ui(Context c) { this.c = c; }

    int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics()));
    }

    GradientDrawable rounded(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    LinearLayout column() {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    LinearLayout row() {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    /** Cartão branco arredondado, já adicionado ao pai. */
    LinearLayout card(LinearLayout parent) {
        LinearLayout card = column();
        card.setBackground(rounded(CARD, 14));
        card.setElevation(dp(1.5f));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams lp = matchWrap();
        lp.bottomMargin = dp(12);
        parent.addView(card, lp);
        return card;
    }

    TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLineSpacing(0, 1.1f);
        return t;
    }

    TextView title(LinearLayout parent, String s) {
        TextView t = text(s, 17, TEXT, true);
        t.setPadding(0, 0, 0, dp(6));
        parent.addView(t);
        return t;
    }

    TextView body(LinearLayout parent, String s) {
        TextView t = text(s, 14.5f, TEXT, false);
        parent.addView(t);
        return t;
    }

    TextView muted(LinearLayout parent, String s) {
        TextView t = text(s, 13, MUTED, false);
        parent.addView(t);
        return t;
    }

    Button button(String label, int color, View.OnClickListener l) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setStateListAnimator(null);
        b.setMinHeight(dp(48));
        b.setPadding(dp(16), dp(10), dp(16), dp(10));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), rounded(color, 10), null));
        b.setOnClickListener(l);
        return b;
    }

    Button outline(String label, int color, View.OnClickListener l) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(color);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setStateListAnimator(null);
        b.setMinHeight(dp(44));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        GradientDrawable g = rounded(Color.TRANSPARENT, 10);
        g.setStroke(dp(1.2f), color);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22000000), g, null));
        b.setOnClickListener(l);
        return b;
    }

    void addFull(LinearLayout parent, View v, int topMarginDp) {
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(topMarginDp);
        parent.addView(v, lp);
    }

    void divider(LinearLayout parent) {
        View v = new View(c);
        v.setBackgroundColor(DIVIDER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        lp.topMargin = dp(8);
        lp.bottomMargin = dp(8);
        parent.addView(v, lp);
    }

    static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    static LinearLayout.LayoutParams weight(float w) {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, w);
    }

    static String bars(int level) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 4; i++) sb.append(i < level ? '▮' : '▯');
        return sb.toString();
    }
}
