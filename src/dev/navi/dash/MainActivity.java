package dev.navi.dash;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Typeface;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** ダッシュボードOS。Androidは書き換えず、普通のアプリとして動く。 */
public class MainActivity extends Activity implements LocationListener, Runnable {
    private static final String ZLINK = "com.zjinnova.zlink";
    private static final String ZLINK_MAIN = "com.zjinnova.android.zlink.features.main.MainActivity";
    private static final int COLUMNS = 4;
    private static final int AMA_PAGE = 3;
    private static final int MUSIC_PAGE = 4;
    /** 再生していない音楽ページを閉じて、メモリを空けるまでの時間。 */
    private static final long MUSIC_IDLE_MS = 60000;
    private static final int FILL = LinearLayout.LayoutParams.MATCH_PARENT;
    private static final int WRAP = LinearLayout.LayoutParams.WRAP_CONTENT;
    /** これより古い測位は、今の速度として表示しない。 */
    private static final long STALE_MS = 5000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat time = new SimpleDateFormat("HH:mm", Locale.JAPAN);
    private final SimpleDateFormat date = new SimpleDateFormat("M月d日 (E)", Locale.JAPAN);
    private final List<TextView> clocks = new ArrayList<>();
    private final List<TextView> dates = new ArrayList<>();
    private final List<TextView> speeds = new ArrayList<>();

    private SharedPreferences prefs;
    private LocationManager locations;
    private Location last;
    private boolean asked;
    private Weather weather;
    private TextView weatherText;
    private ZlinkProbe probe;
    private final DriveData drive = new DriveData();
    private HudView hud;
    private Skin skin;
    private Pager pager;
    private GridLayout grid;
    private TextView dots;
    private FrameLayout amaHolder;
    /** 初めて開いたときに作り、スキンを変えても使い続ける。 */
    private WebView ama;
    private FrameLayout musicHolder;
    private TextView musicNote;
    private WebView music;
    private boolean musicPlaying;
    private final Runnable closeIdleMusic = new Runnable() {
        @Override public void run() {
            if (!musicPlaying && pager.current() != MUSIC_PAGE) dropMusic();
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences("dash", MODE_PRIVATE);
        if (!prefs.getBoolean("sw_cleared", false)) {
            Music.clearServiceWorker(this);
            prefs.edit().putBoolean("sw_cleared", true).apply();
        }
        locations = getSystemService(LocationManager.class);
        asked = state != null && state.getBoolean("asked");
        probe = new ZlinkProbe(prefs, null, null);
        registerReceiver(probe, new android.content.IntentFilter(ZlinkProbe.ACTION));
        weather = new Weather(prefs, handler, new Weather.Locator() {
            @Override public Location get() { return last; }
        }, new Weather.Listener() {
            @Override public void onWeather() { showWeather(); }
        });
        build(state == null ? 0 : state.getInt("page"));
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("page", pager.current());
        out.putBoolean("asked", asked);
    }

    // ---- 画面の組み立て ----

    private void build(int page) {
        clocks.clear();
        dates.clear();
        speeds.clear();
        int index = prefs.getInt("skin", 0);
        skin = Skin.ALL[index >= 0 && index < Skin.ALL.length ? index : 0];

        LinearLayout root = column();
        root.setBackground(skin.background());
        root.setFitsSystemWindows(true);

        pager = new Pager(this);
        pager.addView(homePage());
        pager.addView(drivePage());
        pager.addView(hudPage());
        pager.addView(amaPage());
        pager.addView(musicPage());
        // 天ノ音の右側（スライダーと再生ボタン）では、ページを切り替えない。
        pager.setNoSwipe(amaHolder, dp(236), dp(50));
        // 音楽ページは、再生位置を動かせるように全体を対象にする。下の ●○ で切り替える。
        pager.setNoSwipe(musicHolder, -1, 0);
        root.addView(pager, new LinearLayout.LayoutParams(FILL, 0, 1f));

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(16), dp(4), dp(16), dp(10));
        bar.addView(button("CarPlay", new View.OnClickListener() {
            @Override public void onClick(View v) { openCarPlay(); }
        }));
        dots = label("", 20, skin.accent);
        dots.setMinHeight(dp(52));
        dots.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                pager.show((pager.current() + 1) % pager.getChildCount(), true);
            }
        });
        bar.addView(dots, new LinearLayout.LayoutParams(0, WRAP, 1f));
        bar.addView(button("スキン: " + skin.name, new View.OnClickListener() {
            @Override public void onClick(View v) { nextSkin(); }
        }));
        root.addView(bar);

        pager.setListener(new Pager.Listener() {
            @Override public void onPage(int i) {
                StringBuilder s = new StringBuilder();
                for (int n = 0; n < pager.getChildCount(); n++) s.append(n == i ? "● " : "○ ");
                dots.setText(s.toString().trim());
                if (i == AMA_PAGE) showAma();
                sendWeather();
                handler.removeCallbacks(closeIdleMusic);
                if (i == MUSIC_PAGE) showMusic();
                else if (music != null) handler.postDelayed(closeIdleMusic, MUSIC_IDLE_MS);
            }
        });
        setContentView(root);
        pager.show(page, false);

        // 明るいスキンでは、ステータスバーの文字を暗くする。
        getWindow().setStatusBarColor(skin.top);
        WindowInsetsController insets = getWindow().getInsetsController();
        if (insets != null) {
            int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS;
            insets.setSystemBarsAppearance(
                    android.graphics.Color.luminance(skin.top) > 0.5f ? light : 0, light);
        }
        refresh();
    }

    private View homePage() {
        LinearLayout page = page();
        LinearLayout widgets = new LinearLayout(this);
        LinearLayout clock = card();
        addClock(clock, 52);
        addDate(clock, 18);
        LinearLayout speed = card();
        speed.addView(label("GPS の速度", 16, skin.sub));
        addSpeed(speed, 44);
        widgets.addView(clock, cell());
        widgets.addView(speed, cell());
        LinearLayout sky = card();
        sky.addView(label("天気", 16, skin.sub));
        weatherText = big(sky, 30, skin.text);
        sky.addView(label("Open-Meteo.com", 11, skin.sub));
        sky.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickWeather(); }
        });
        widgets.addView(sky, cell());
        showWeather();
        page.addView(widgets, new LinearLayout.LayoutParams(FILL, dp(130)));

        grid = new GridLayout(this);
        grid.setColumnCount(COLUMNS);
        fillGrid();
        ScrollView scroll = new ScrollView(this);
        scroll.addView(grid);
        page.addView(scroll, new LinearLayout.LayoutParams(FILL, 0, 1f));
        return page;
    }

    private View drivePage() {
        LinearLayout page = page();
        LinearLayout box = card();
        addSpeed(box, 110);
        addClock(box, 72);
        addDate(box, 22);
        page.addView(box, new LinearLayout.LayoutParams(FILL, 0, 1f));
        return page;
    }

    /**
     * 走行データだけを出す。正しい道案内を受け取れるようになるまで、矢印や案内の距離は出さない。
     * 見本でも、CarPlay の本物の案内と並ぶと間違えるおそれがある。
     */
    private View hudPage() {
        LinearLayout page = page();
        hud = new HudView(this, drive, skin);
        // ZLink の受信テストの結果は、長押ししたときだけ出す。
        hud.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                new AlertDialog.Builder(MainActivity.this).setTitle("受信テスト（停車中のみ）")
                        .setMessage(probe.summary()).setPositiveButton("閉じる", null).show();
                return true;
            }
        });
        page.addView(hud, new LinearLayout.LayoutParams(FILL, 0, 1f));
        return page;
    }

    private View amaPage() {
        LinearLayout page = column();
        amaHolder = new FrameLayout(this);
        page.addView(amaHolder, new LinearLayout.LayoutParams(FILL, 0, 1f));
        if (ama != null) attachAma();
        return page;
    }

    // ---- スペースミュージック ----

    private View musicPage() {
        LinearLayout page = column();
        musicHolder = new FrameLayout(this);
        musicNote = label("", 20, skin.text);
        musicNote.setPadding(dp(24), 0, dp(24), 0);
        musicNote.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dropMusic(); showMusic(); }
        });
        musicHolder.addView(musicNote, new FrameLayout.LayoutParams(FILL, FILL));
        page.addView(musicHolder, new LinearLayout.LayoutParams(FILL, 0, 1f));
        if (music != null) attachMusic();
        return page;
    }

    private void showMusic() {
        if (music != null) return;
        musicNote.setText("スペースミュージックを開いています…");
        try {
            music = Music.create(this, new Music.Listener() {
                @Override public void onMessage(String m) {
                    boolean playing = "navi:play".equals(m);
                    if (!playing && !"navi:stop".equals(m)) {
                        shareVolume(m, music, ama);
                        return;
                    }
                    musicPlaying = playing;
                    handler.removeCallbacks(closeIdleMusic);
                    if (playing) pause(ama);
                    else if (pager.current() != MUSIC_PAGE) {
                        handler.postDelayed(closeIdleMusic, MUSIC_IDLE_MS);
                    }
                }
                @Override public void onLoaded(boolean ok) {
                    if (ok) {
                        if (music != null) music.setVisibility(View.VISIBLE);
                    } else {
                        musicFailed();
                    }
                }
                @Override public void onGone() { musicFailed(); }
            });
        } catch (RuntimeException e) {
            musicFailed();
            return;
        }
        music.setVisibility(View.INVISIBLE);
        attachMusic();
    }

    private void musicFailed() {
        // WebView からの通知が終わってから閉じる。
        handler.post(new Runnable() {
            @Override public void run() {
                dropMusic();
                musicNote.setText("スペースミュージックにつながりません。\n"
                        + "Tailscale がオンか確認して、ここを押すともう一度開きます。");
            }
        });
    }

    private void attachMusic() {
        if (music.getParent() != null) ((ViewGroup) music.getParent()).removeView(music);
        musicHolder.addView(music, new FrameLayout.LayoutParams(FILL, FILL));
    }

    private void dropMusic() {
        handler.removeCallbacks(closeIdleMusic);
        musicPlaying = false;
        if (music == null) return;
        if (music.getParent() != null) ((ViewGroup) music.getParent()).removeView(music);
        music.destroy();
        music = null;
    }

    /** 音量は、天ノ音とスペースミュージックで共通の1つ（0〜100）。 */
    private void shareVolume(String message, WebView from, WebView other) {
        if ("navi:ready".equals(message)) {
            sendVolume(from, prefs.getInt("volume", 60));
        } else if (message != null && message.matches("navi:volume:\\d{1,3}")) {
            int value = Math.min(100, Integer.parseInt(message.substring("navi:volume:".length())));
            prefs.edit().putInt("volume", value).apply();
            sendVolume(other, value);
        }
    }

    private void sendVolume(WebView web, int value) {
        if (web != null) {
            web.evaluateJavascript("window.naviVolume&&naviVolume(" + value + ")", null);
        }
    }

    /** もう片方の音楽を止める。 */
    private void pause(WebView web) {
        if (web != null) web.evaluateJavascript("window.naviPause&&naviPause()", null);
    }

    // ---- 天気 ----

    private void showWeather() {
        if (weatherText != null) set(weatherText, weather.text());
        sendWeather();
    }

    /** 天ノ音に今の天気を伝える。渡すのは決まった単語だけ。 */
    private void sendWeather() {
        if (ama == null) return;
        ama.evaluateJavascript("window.naviWeather&&naviWeather('" + weather.kind() + "')", null);
    }

    private void pickWeather() {
        final String[] items = new String[Weather.PLACES.length + 1];
        items[0] = "使わない（通信しない）";
        System.arraycopy(Weather.PLACES, 0, items, 1, Weather.PLACES.length);
        new AlertDialog.Builder(this).setTitle("天気の場所（停車中のみ）")
                .setSingleChoiceItems(items, weather.place() + 1, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        d.dismiss();
                        if (which == 0) weather.setPlace(Weather.OFF);
                        else confirmWeather(which - 1);
                    }
                }).setNegativeButton("閉じる", null).show();
    }

    private void confirmWeather(final int place) {
        double[] p = weather.point(place);
        String where = p == null ? "現在地を約10km単位に丸めた緯度・経度（今はGPS待ち）"
                : String.format(Locale.JAPAN, "緯度 %.1f・経度 %.1f（約10km単位）", p[0], p[1]);
        if (place == Weather.GPS) where += "\n※走った場所に合わせて変わります";
        new AlertDialog.Builder(this).setTitle("天気を使いますか？")
                .setMessage("送り先: " + Weather.HOST + "\n送る内容: " + where
                        + "\n回数: アプリを開いている間、30分に1回"
                        + "\n\n通信なので、IPアドレスも相手に伝わります。"
                        + "座標などの記録は、90日後に削除されるそうです。"
                        + "\n無料版は、個人的・非商用の利用だけです。"
                        + "\n\nWeather data by Open-Meteo.com (CC BY 4.0)")
                .setPositiveButton("使う", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { weather.setPlace(place); }
                }).setNegativeButton("やめる", null).show();
    }

    private void showAma() {
        if (ama != null) return;
        try {
            ama = AmaNoNe.create(this, new AmaNoNe.Listener() {
                @Override public void onMessage(String m) {
                    if ("navi:play".equals(m)) pause(music);
                    else shareVolume(m, ama, music);
                }
                @Override public void onGone() { dropAma(); }
            });
        } catch (RuntimeException e) {
            Toast.makeText(this, "天ノ音を開けませんでした", Toast.LENGTH_LONG).show();
            return;
        }
        attachAma();
    }

    private void attachAma() {
        if (ama.getParent() != null) ((ViewGroup) ama.getParent()).removeView(ama);
        amaHolder.addView(ama, new FrameLayout.LayoutParams(FILL, FILL));
    }

    private void dropAma() {
        if (ama == null) return;
        if (ama.getParent() != null) ((ViewGroup) ama.getParent()).removeView(ama);
        ama.destroy();
        ama = null;
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(probe);
        dropAma();
        dropMusic();
        super.onDestroy();
    }

    // ---- ホームのアイコン ----

    private List<String> icons() {
        String saved = prefs.getString("icons", "");
        return saved.isEmpty() ? new ArrayList<String>()
                : new ArrayList<>(Arrays.asList(saved.split("\n")));
    }

    private void saveIcons(List<String> list) {
        prefs.edit().putString("icons", TextUtils.join("\n", list)).apply();
        fillGrid();
    }

    private void fillGrid() {
        grid.removeAllViews();
        PackageManager pm = getPackageManager();
        for (final String id : icons()) {
            final ComponentName component = ComponentName.unflattenFromString(id);
            if (component == null) continue;
            LinearLayout tile = tile();
            CharSequence name;
            try {
                ImageView image = new ImageView(this);
                image.setImageDrawable(pm.getActivityIcon(component));
                tile.addView(image, new LinearLayout.LayoutParams(dp(56), dp(56)));
                name = pm.getActivityInfo(component, 0).loadLabel(pm);
            } catch (PackageManager.NameNotFoundException e) {
                // 消されたアプリも、長押しで外せるように残す。
                tile.removeAllViews();
                name = "見つかりません";
            }
            TextView text = label(name.toString(), 14, skin.text);
            text.setSingleLine(true);
            text.setEllipsize(TextUtils.TruncateAt.END);
            tile.addView(text);
            tile.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { open(component, 0); }
            });
            tile.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) { editIcon(id); return true; }
            });
            addTile(tile);
        }
        LinearLayout add = tile();
        add.addView(label("＋", 40, skin.accent));
        add.addView(label("追加", 14, skin.sub));
        add.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickApp(); }
        });
        addTile(add);
        // 空きの列にも幅を持たせ、アイコンの大きさをそろえる。
        while (grid.getChildCount() < COLUMNS) addTile(new View(this));
    }

    private void addTile(View view) {
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED),
                GridLayout.spec(GridLayout.UNDEFINED, 1f));
        lp.width = 0;
        lp.height = dp(104);
        grid.addView(view, lp);
    }

    private void editIcon(final String id) {
        final String[] actions = {"前へ移動", "後ろへ移動", "ホームから外す"};
        new AlertDialog.Builder(this).setTitle("アイコンの編集（停車中のみ）")
                .setItems(actions, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        List<String> list = icons();
                        int i = list.indexOf(id);
                        if (i < 0) return;
                        if (which == 0 && i > 0) Collections.swap(list, i, i - 1);
                        if (which == 1 && i < list.size() - 1) Collections.swap(list, i, i + 1);
                        if (which == 2) list.remove(i);
                        saveIcons(list);
                    }
                }).setNegativeButton("閉じる", null).show();
    }

    private void pickApp() {
        final PackageManager pm = getPackageManager();
        final List<ResolveInfo> apps = new ArrayList<>(pm.queryIntentActivities(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0));
        Collections.sort(apps, new ResolveInfo.DisplayNameComparator(pm));
        String[] names = new String[apps.size()];
        for (int i = 0; i < names.length; i++) names[i] = apps.get(i).loadLabel(pm).toString();
        new AlertDialog.Builder(this).setTitle("追加するアプリ（停車中のみ）")
                .setItems(names, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        String id = new ComponentName(apps.get(which).activityInfo.packageName,
                                apps.get(which).activityInfo.name).flattenToString();
                        List<String> list = icons();
                        if (!list.contains(id)) list.add(id);
                        saveIcons(list);
                    }
                }).setNegativeButton("閉じる", null).show();
    }

    /** すでに画面を分けているときだけ隣に開く。分けていなければ全画面になる。 */
    private void openCarPlay() {
        open(new ComponentName(ZLINK, ZLINK_MAIN), Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT);
    }

    private void open(ComponentName component, int flags) {
        try {
            startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | flags));
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, "開けませんでした", Toast.LENGTH_LONG).show();
        }
    }

    private void nextSkin() {
        prefs.edit().putInt("skin", (Arrays.asList(Skin.ALL).indexOf(skin) + 1) % Skin.ALL.length).apply();
        build(pager.current());
    }

    // ---- 部品 ----

    private LinearLayout column() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        return v;
    }

    private LinearLayout page() {
        LinearLayout v = column();
        v.setPadding(dp(16), dp(12), dp(16), dp(8));
        return v;
    }

    private LinearLayout card() {
        LinearLayout v = column();
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(12), dp(8), dp(12), dp(8));
        v.setBackground(skin.card(dp(20)));
        return v;
    }

    private LinearLayout tile() {
        LinearLayout v = column();
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(4), dp(8), dp(4), dp(4));
        return v;
    }

    private LinearLayout.LayoutParams cell() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, FILL, 1f);
        lp.setMargins(dp(6), 0, dp(6), dp(8));
        return lp;
    }

    private TextView label(String text, int sp, int color) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(sp);
        v.setTextColor(color);
        v.setGravity(Gravity.CENTER);
        return v;
    }

    /** 幅や高さが足りないときは、文字を自動で小さくする。 */
    private TextView big(LinearLayout parent, int sp, int color) {
        TextView v = label("", sp, color);
        v.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        v.setFontFeatureSettings("tnum");
        v.setMaxLines(1);
        v.setAutoSizeTextTypeUniformWithConfiguration(18, sp, 2, TypedValue.COMPLEX_UNIT_SP);
        parent.addView(v, new LinearLayout.LayoutParams(FILL, 0, sp));
        return v;
    }

    private void addClock(LinearLayout p, int sp) { clocks.add(big(p, sp, skin.text)); }

    private void addSpeed(LinearLayout p, int sp) { speeds.add(big(p, sp, skin.accent)); }

    private void addDate(LinearLayout p, int sp) {
        TextView v = label("", sp, skin.sub);
        dates.add(v);
        p.addView(v);
    }

    private TextView button(String text, View.OnClickListener action) {
        TextView v = label(text, 18, skin.text);
        v.setMinHeight(dp(52));
        v.setPadding(dp(20), 0, dp(20), 0);
        v.setBackground(skin.card(dp(26)));
        v.setOnClickListener(action);
        return v;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    // ---- 時計と速度 ----

    @Override
    protected void onResume() {
        super.onResume();
        // 音が二重に鳴らないように、左側に重ねた表示は閉じる。
        stopService(new Intent(this, OverlayService.class));
        weather.start();
        if (hasLocation()) {
            try {
                if (locations.getAllProviders().contains(LocationManager.GPS_PROVIDER)) {
                    locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this);
                }
            } catch (SecurityException e) {
                // 確認の直後に許可が取り消された場合。速度は「--」のままにする。
            }
        } else if (!asked) {
            asked = true;
            requestPermissions(new String[] {Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, 1);
        }
        handler.post(this);
    }

    @Override
    protected void onPause() {
        super.onPause();
        weather.stop();
        handler.removeCallbacks(this);
        locations.removeUpdates(this);
    }

    private boolean hasLocation() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void run() {
        refresh();
        handler.postDelayed(this, 500);
    }

    private void refresh() {
        Date now = new Date();
        boolean fresh = last != null && last.hasSpeed() && SystemClock.elapsedRealtime()
                - last.getElapsedRealtimeNanos() / 1000000L <= STALE_MS;
        String speed = fresh
                ? String.format(Locale.JAPAN, "%.0f km/h", last.getSpeed() * 3.6f) : "-- km/h";
        if (hud != null) hud.invalidate();
        for (TextView v : clocks) set(v, time.format(now));
        for (TextView v : dates) set(v, date.format(now));
        for (TextView v : speeds) set(v, speed);
    }

    private void set(TextView v, String text) {
        if (!TextUtils.equals(v.getText(), text)) v.setText(text);
    }

    @Override
    public void onLocationChanged(Location location) {
        last = location;
        GpsReader.read(drive, location);
    }

    @Override public void onProviderEnabled(String provider) { }

    @Override public void onProviderDisabled(String provider) { last = null; }
}
