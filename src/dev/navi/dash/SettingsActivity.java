package dev.navi.dash;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** 設定の画面。登録したカレンダーのURLは、二度と画面に出さない。操作は停車中だけ。 */
public class SettingsActivity extends Activity {
    private static final int FILL = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private SharedPreferences prefs;
    private Skin skin;
    private EditText url;
    private TextView linked;
    private final TextView[] levels = new TextView[Exposure.NAMES.length];
    private final TextView[] huds = new TextView[CameraHud.NAMES.length];

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        // 入力中のURLが、スクショや最近のアプリの画面に残らないようにする。
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        prefs = getSharedPreferences("dash", MODE_PRIVATE);
        int index = prefs.getInt("skin", 0);
        skin = Skin.ALL[index >= 0 && index < Skin.ALL.length ? index : 0];

        LinearLayout page = column();
        // 左上には、ナビ本体の丸いボタンがあるので空ける。
        page.setPadding(dp(70), dp(12), dp(24), dp(12));
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(label("設定（操作は停車中だけ）", 24, skin.text),
                new LinearLayout.LayoutParams(0, WRAP, 1f));
        head.addView(button("閉じる", new Runnable() {
            @Override public void run() { finish(); }
        }));
        page.addView(head);

        LinearLayout row = new LinearLayout(this);
        row.addView(calendarCard(), card());
        LinearLayout right = column();
        right.addView(cameraCard());
        LinearLayout.LayoutParams below = new LinearLayout.LayoutParams(FILL, WRAP);
        below.topMargin = dp(12);
        right.addView(hudCard(), below);
        LinearLayout.LayoutParams below2 = new LinearLayout.LayoutParams(FILL, WRAP);
        below2.topMargin = dp(12);
        LinearLayout place = box("メニューと車内カメラ");
        // ボタンは、画面の向きと同じ順（左を左、上を先）に並べる。覚える値は前と同じ。
        place.addView(choice("単体版の並び", OverlayService.SOLO_SWAP,
                new String[] {"カメラを左", "カメラを右"}, new int[] {1, 0}));
        place.addView(choice("メニューの縦の位置", OverlayService.MENU_EDGE,
                new String[] {"上", "下"}, new int[] {1, 0}));
        place.addView(choice("メニューを8秒で隠す（下のあたりをタップで出る）", OverlayService.MENU_HIDE,
                new String[] {"隠す", "隠さない"}, new int[] {0, 1}));
        place.addView(choice("車内カメラの向き", OverlayService.CABIN_ORIENT,
                new String[] {"自動", "そのまま", "上下逆"}, new int[] {0, 1, 2}));
        place.addView(label("「自動」は、開いてから約20秒で、AIが向きを決めます", 15, skin.sub));
        place.addView(choice("車線のはみ出しの音（補助）", OverlayService.LANE_WARN,
                new String[] {"鳴らす", "鳴らさない"}, new int[] {0, 1}));
        place.addView(choice("本体の様子（FPS・CPU・温度）をカメラに出す", OverlayService.SHOW_STATS,
                new String[] {"出さない", "出す"}, new int[] {0, 1}));
        place.addView(choice("カメラの上の見た目（スキン）", OverlayService.HUD_SKIN,
                new String[] {"標準", "ゲーム風", "宇宙"}, new int[] {0, 1, 2}));
        place.addView(label("カメラの上のレーダーをダブルタップしても、順に切り替わります", 15, skin.sub));
        place.addView(choice("レーダーの全画面（道に重ねる表示）の濃さ", OverlayService.LAYER,
                new String[] {"とても薄い", "薄い", "ふつう"}, new int[] {1, 0, 2}));
        place.addView(choice("声のお知らせ", OverlayService.VOICE,
                new String[] {"出す", "出さない"}, new int[] {0, 1}));
        place.addView(choice("前に急に近づいたときの音（補助）", OverlayService.APPROACH,
                new String[] {"鳴らす", "鳴らさない"}, new int[] {0, 1}));
        place.addView(choice("ウインカーの音をマイクで聞く（試し・音は残さない）", OverlayService.BLINK_MIC,
                new String[] {"聞く", "聞かない"}, new int[] {0, 1}));
        int lag = prefs.getInt(OverlayService.BLINK_LAG, 0);
        final TextView blinkNote = label(lag > 0
                ? "この車のウインカー：毎分" + Blinker.perMinute(lag) + "回（覚えました）"
                : "この車のウインカー：まだ覚えていません（最初の5回で覚えます）", 15, skin.sub);
        place.addView(blinkNote);
        place.addView(button("ウインカーの速さを覚え直す", new Runnable() {
            @Override public void run() {
                prefs.edit().putInt(OverlayService.BLINK_LAG, 0)
                        .putInt(OverlayService.BLINK_RELEARN, prefs.getInt(OverlayService.BLINK_RELEARN, 0) + 1).apply();
                blinkNote.setText("この車のウインカー：覚え直しています（次の5回で覚えます）");
            }
        }));
        right.addView(place, below2);
        row.addView(right, card());
        page.addView(row);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setFitsSystemWindows(true);
        scroll.setBackground(skin.background());
        scroll.addView(page);
        setContentView(scroll);
        showCalendar();
        showLevel();
        showHud();
    }

    private View calendarCard() {
        LinearLayout v = box("Googleカレンダー");
        linked = label("", 17, skin.accent);
        v.addView(linked);
        url = secret("iCal形式の非公開URL");
        v.addView(url, new LinearLayout.LayoutParams(FILL, WRAP));
        LinearLayout row = new LinearLayout(this);
        row.addView(button("貼り付け", new Runnable() {
            @Override public void run() { paste(url, linked); }
        }));
        row.addView(button("保存", new Runnable() {
            @Override public void run() { save(); }
        }));
        row.addView(button("連携を解除", new Runnable() {
            @Override public void run() {
                CalendarFeed.unlink(SettingsActivity.this);
                url.setText("");
                showCalendar();
            }
        }));
        v.addView(row);
        return v;
    }

    private EditText secret(String hint) {
        EditText v = new EditText(this);
        v.setHint(hint);
        v.setTextSize(17);
        v.setTextColor(skin.text);
        v.setHintTextColor(skin.sub);
        v.setSingleLine(true);
        // 文字を隠し、キーボードの学習や自動入力にも残さない。
        v.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        v.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_ACTION_DONE);
        v.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        v.setSaveEnabled(false);
        return v;
    }

    private void paste(EditText field, TextView note) {
        ClipData clip = getSystemService(ClipboardManager.class).getPrimaryClip();
        CharSequence text = clip == null || clip.getItemCount() == 0 ? null
                : clip.getItemAt(0).getText();
        if (text == null) note.setText("コピーした文字がありません");
        else field.setText(text.toString().trim());
    }

    private void save() {
        if (CalendarFeed.save(this, url.getText().toString().trim())) {
            url.setText("");
            linked.setText("保存しました。単体版の「予定へ」で確認できます");
        } else {
            linked.setText("URLの形が違います。「iCal形式の非公開URL」を入れてください");
        }
    }

    private void showCalendar() {
        linked.setText(CalendarFeed.linked(this) ? "URLを登録済み" : "未連携");
    }

    private View cameraCard() {
        LinearLayout v = box("カメラの明るさ");
        v.addView(label("画面と録画の両方が変わります", 15, skin.sub));
        LinearLayout row = new LinearLayout(this);
        for (int i = 0; i < levels.length; i++) {
            final int level = i;
            levels[i] = button(Exposure.NAMES[i], new Runnable() {
                @Override public void run() {
                    prefs.edit().putInt(Exposure.KEY, level).apply();
                    showLevel();
                }
            });
            row.addView(levels[i]);
        }
        v.addView(row);
        return v;
    }

    /** 数字で覚える設定を、ボタンの列で選ぶ。 */
    private View choice(String title, final String key, String[] names, final int[] values) {
        LinearLayout v = column();
        v.addView(label(title, 15, skin.sub));
        LinearLayout row = new LinearLayout(this);
        final TextView[] all = new TextView[names.length];
        final Runnable show = new Runnable() {
            @Override public void run() {
                int now = prefs.getInt(key, 0);
                for (int i = 0; i < all.length; i++) {
                    all[i].setTextColor(values[i] == now ? skin.accent : skin.sub);
                    all[i].setSelected(values[i] == now);
                }
            }
        };
        for (int i = 0; i < names.length; i++) {
            final int value = values[i];
            all[i] = button(names[i], new Runnable() {
                @Override public void run() {
                    prefs.edit().putInt(key, value).apply();
                    show.run();
                }
            });
            row.addView(all[i]);
        }
        v.addView(row);
        show.run();
        return v;
    }

    private View hudCard() {
        LinearLayout v = box("カメラに重ねる表示");
        v.addView(label("AIは「フル」のときだけ動きます", 15, skin.sub));
        LinearLayout row = new LinearLayout(this);
        for (int i = 0; i < huds.length; i++) {
            final int mode = i;
            huds[i] = button(CameraHud.NAMES[i], new Runnable() {
                @Override public void run() {
                    prefs.edit().putInt(CameraHud.KEY, mode).apply();
                    showHud();
                }
            });
            row.addView(huds[i]);
        }
        v.addView(row);
        return v;
    }

    private void showHud() {
        int now = CameraHud.mode(prefs);
        for (int i = 0; i < huds.length; i++) {
            huds[i].setTextColor(i == now ? skin.accent : skin.sub);
            huds[i].setSelected(i == now);
        }
    }

    private void showLevel() {
        int now = Exposure.level(prefs.getInt(Exposure.KEY, Exposure.DEFAULT));
        for (int i = 0; i < levels.length; i++) {
            levels[i].setTextColor(i == now ? skin.accent : skin.sub);
            levels[i].setSelected(i == now);
        }
    }

    // ---- 部品 ----

    private LinearLayout box(String title) {
        LinearLayout v = column();
        v.setPadding(dp(18), dp(14), dp(18), dp(14));
        v.setBackground(skin.card(dp(20)));
        v.addView(label(title, 21, skin.text));
        return v;
    }

    private LinearLayout.LayoutParams card() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, FILL, 1f);
        lp.setMargins(0, dp(12), dp(12), 0);
        return lp;
    }

    private LinearLayout column() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        return v;
    }

    private TextView label(String text, int sp, int color) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(sp);
        v.setTextColor(color);
        v.setPadding(0, dp(4), 0, dp(4));
        return v;
    }

    private TextView button(String text, final Runnable action) {
        TextView v = label(text, 17, skin.text);
        v.setGravity(Gravity.CENTER);
        v.setMinHeight(dp(52));
        v.setPadding(dp(18), dp(8), dp(18), dp(8));
        v.setBackground(skin.card(dp(14)));
        v.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { action.run(); }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(WRAP, WRAP);
        lp.setMargins(0, dp(8), dp(8), 0);
        v.setLayoutParams(lp);
        return v;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
