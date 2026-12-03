package dev.navi.dash;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 専用機の管理画面。左上を3秒以内に7回押すと開く。
 * PINがまだなければ、先にPINを決める（PINがないまま固定すると、画面から戻せなくなる）。
 * 単体版と同じタスクで開くので、固定を外す操作もここからできる。
 */
public class AdminActivity extends Activity {
    static final String SETUP = "setup";

    static void open(android.content.Context c) {
        c.startActivity(new Intent(c, AdminActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private Kiosk kiosk;
    private LinearLayout box;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        kiosk = new Kiosk(this);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF0B0F14);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = dp(24);
        box.setPadding(pad * 4, pad, pad * 4, pad);
        scroll.addView(box);
        setContentView(scroll);
        if (!kiosk.hasPin()) showSetup();
        else askPin();
    }

    private void showSetup() {
        box.removeAllViews();
        title("管理用のPINを決めてください");
        note("専用機から戻るときに使います。数字4〜8桁。忘れたときは、Macから adb で解除します。");
        final EditText first = pin("PIN"), second = pin("もう一度入力");
        final TextView msg = note("");
        button("このPINにする", new View.OnClickListener() {
            @Override public void onClick(View v) {
                String p = first.getText().toString();
                if (!PinHash.isValid(p)) msg.setText("PINは、数字4〜8桁で入力してください。");
                else if (!p.equals(second.getText().toString())) msg.setText("2つのPINが違います。");
                else if (!kiosk.prefs.edit().putString(Kiosk.KEY_PIN, PinHash.create(p)).commit()) {
                    msg.setText("PINを保存できませんでした。もう一度試してください。");
                } else {
                    Health.event("KIOSK pin set");
                    backToHud();
                }
            }
        });
        if (getIntent().getBooleanExtra(SETUP, false)) return;
        button("やめる", new View.OnClickListener() { @Override public void onClick(View v) { finish(); } });
    }

    private void askPin() {
        box.removeAllViews();
        long wait = Math.max(0, Math.min(PinHash.MAX_WAIT_MS,
                kiosk.prefs.getLong(Kiosk.KEY_WAIT_UNTIL, 0) - System.currentTimeMillis()));
        title("管理用のPINを入力してください");
        if (wait > 0) {
            note("PINを続けて間違えました。あと約" + ((wait + 59_999) / 60_000) + "分待ってください。");
            button("閉じる", new View.OnClickListener() { @Override public void onClick(View v) { finish(); } });
            return;
        }
        final EditText field = pin("PIN");
        final TextView msg = note("");
        button("開く", new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean ok = PinHash.matches(field.getText().toString(),
                        kiosk.prefs.getString(Kiosk.KEY_PIN, null));
                int fails = ok ? 0 : kiosk.prefs.getInt(Kiosk.KEY_FAILS, 0) + 1;
                kiosk.prefs.edit().putInt(Kiosk.KEY_FAILS, fails)
                        .putLong(Kiosk.KEY_WAIT_UNTIL, System.currentTimeMillis() + PinHash.waitAfter(fails)).commit();
                Health.event("KIOSK pin " + (ok ? "ok" : "wrong n=" + fails));
                if (ok) showMenu();
                else if (PinHash.waitAfter(fails) > 0) askPin();
                else msg.setText("PINが違います。");
            }
        });
        button("閉じる", new View.OnClickListener() { @Override public void onClick(View v) { finish(); } });
    }

    private void showMenu() {
        box.removeAllViews();
        title("専用機の管理");
        note(kiosk.isOwner() ? (kiosk.paused() ? "今は、固定を外しています。" : "今は、専用機として固定しています。")
                : "まだ端末管理者ではありません（Macから設定します）。");
        button("HUDに戻る", new View.OnClickListener() { @Override public void onClick(View v) { backToHud(); } });
        button("Tailscale を開く", new View.OnClickListener() {
            @Override public void onClick(View v) { kiosk.open(Kiosk.TAILSCALE); finish(); }
        });
        if (kiosk.paused()) {
            button("専用機の固定に戻す", new View.OnClickListener() {
                @Override public void onClick(View v) {
                    kiosk.setPaused(false);
                    Health.event("KIOSK resume");
                    backToHud();
                }
            });
        } else {
            button("しばらく固定を外す（次に固定に戻すまで）", new View.OnClickListener() {
                @Override public void onClick(View v) { unlock(); showMenu(); }
            });
        }
        button("Android の設定を開く（固定を外します）", new View.OnClickListener() {
            @Override public void onClick(View v) {
                unlock();
                startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                finish();
            }
        });
        button("PINを変える", new View.OnClickListener() { @Override public void onClick(View v) { showSetup(); } });
        if (kiosk.isOwner()) {
            button("専用機をやめる", new View.OnClickListener() {
                @Override public void onClick(View v) { confirmRelease(); }
            });
        }
    }

    private void unlock() {
        kiosk.setPaused(true);
        Health.event("KIOSK pause");
        try {
            if (Kiosk.locked(this)) stopLockTask();
        } catch (RuntimeException e) {
            // 固定していないときなど。
        }
    }

    private void confirmRelease() {
        new AlertDialog.Builder(this).setTitle("専用機をやめますか？")
                .setMessage("固定とホームの設定を外し、端末管理者もやめます。"
                        + "もう一度専用機にするには、Macから設定し直します。")
                .setPositiveButton("やめる", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        unlock();
                        boolean ok = kiosk.release();
                        Health.event("KIOSK release ok=" + ok);
                        showMenu();
                    }
                }).setNegativeButton("戻る", null).show();
    }

    private void backToHud() {
        startActivity(new Intent(this, SoloActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
        finish();
    }

    // ---- 部品 ----

    private void title(String text) {
        TextView t = text(text, 26, 0xFFEAF2F8);
        t.setPadding(0, 0, 0, dp(8));
    }

    private TextView note(String text) { return text(text, 18, 0xFFA9B8C6); }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        box.addView(t, new LinearLayout.LayoutParams(-1, -2));
        return t;
    }

    private EditText pin(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        e.setTextColor(0xFFEAF2F8);
        e.setHintTextColor(0xFF6B7785);
        e.setGravity(Gravity.CENTER);
        box.addView(e, new LinearLayout.LayoutParams(dp(360), -2));
        return e;
    }

    private void button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(520), dp(64));
        lp.topMargin = dp(8);
        box.addView(b, lp);
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
