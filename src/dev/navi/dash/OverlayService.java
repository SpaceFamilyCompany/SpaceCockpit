package dev.navi.dash;

import android.Manifest;
import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.FileDescriptor;
import java.io.PrintWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 全画面の CarPlay の左下だけに重ねる画面。
 * 本物の案内カード・地図・メニューには重ねない。画面の読み取りも、CarPlay の操作もしない。
 */
public class OverlayService extends Service implements LocationListener, Runnable {
    /** CarPlay のホームで、地図は左から744px、案内カードは上から約352pxまで。 */
    private static final int WIDTH = 740, TOP = 360, HEIGHT = 360;
    /** CarPlay のホームで、地図が出る場所。案内カードと右端のメニューには重ねない。 */
    private static final int MAP_X = 744, MAP_Y = 12, MAP_W = 1016, MAP_H = 696;
    private static final long MENU_MS = 5000, OWN_CHECK_MS = 80;
    private static final int CLOCK = 0, HUD = 1, AMA = 2, MUSIC = 3;
    private static final int FILL = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final long STALE_MS = 5000, MUSIC_IDLE_MS = 60000;
    private static final String CHANNEL = "overlay";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat time = new SimpleDateFormat("HH:mm", Locale.JAPAN);
    private final SimpleDateFormat date = new SimpleDateFormat("M月d日 (E)", Locale.JAPAN);

    private WindowManager windows;
    private LocationManager locations;
    private SharedPreferences prefs;
    private ZlinkProbe probe;
    private Weather weather;
    private Location last;
    private Skin skin;

    private OwnLayout root;
    private final FrameLayout[] pages = new FrameLayout[4];
    private final TextView[] tabs = new TextView[4];
    private TextView clock, day, speed, sky, musicNote;
    private WebView ama, music;
    private boolean musicPlaying;
    private int page;

    private final DriveData drive = new DriveData();
    private HudView hud;
    private DriveCamera camera;
    private CameraPane pane;
    private TextView cameraButton, recordButton;
    /** 録画したい状態か。実際に録画できているかは recordingNow で見る。 */
    private boolean recordOn, started;
    private static final int MAX_RETRY = 3;
    private static final long RETRY_MS = 10000, STABLE_MS = 60000;
    private int retries;
    private static final long HEALTH_MS = 15000;
    /** 録画の画質を下げる800MBより先に、AIを止める。 */
    private static final int AI_MIN_MB = 1000;
    private final QualityPolicy policy = new QualityPolicy();
    private int freeMb, thermal;
    private boolean lowMemory;
    private final Runnable health = new Runnable() {
        @Override public void run() {
            if (!recordOn) return;
            readHealth();
            QualityPolicy.Level before = policy.level();
            QualityPolicy.Level now = policy.check(freeMb, lowMemory, thermal);
            if (now != before) applyQuality(now);
            if (recordOn) handler.postDelayed(this, HEALTH_MS);
        }
    };
    private final Runnable retryRecord = new Runnable() {
        @Override public void run() {
            if (recordOn && !recordingNow) refreshCamera();
        }
    };
    private final Runnable stable = new Runnable() {
        @Override public void run() { if (recordingNow) retries = 0; }
    };

    private final PanelState state = new PanelState();
    /** 右端に固定した丸いボタンと、そのメニュー。 */
    private OwnLayout ball, menu, paneWindow;
    private TextView ballText, menuLeft, menuCamera, menuRecord;
    private long ownDown = -1;
    private boolean recordingNow, recordFailed;

    private final OwnLayout.Listener touches = new OwnLayout.Listener() {
        @Override public void onOwnDown(long downTime) { ownDown = downTime; }

        @Override public void onOutside(final long downTime) {
            // 自分の別の画面に触れたときも届くので、少し待って見分ける。
            // 分からないときは、CarPlay に触れたとみなして小さくする。
            handler.postDelayed(new Runnable() {
                @Override public void run() {
                    if (ownDown == downTime) return;
                    hideMenu();
                    state.outside();
                    applyVisibility();
                }
            }, OWN_CHECK_MS);
        }
    };
    private final Runnable closeMenu = new Runnable() {
        @Override public void run() { hideMenu(); }
    };
    private String lastStatus = "なし";

    private final Runnable closeIdleMusic = new Runnable() {
        @Override public void run() { if (!musicPlaying && page != MUSIC) dropMusic(); }
    };

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences("dash", MODE_PRIVATE);
        windows = getSystemService(WindowManager.class);
        locations = getSystemService(LocationManager.class);
        startForeground(1, notification());
        if (!Settings.canDrawOverlays(this)) {
            stopSelf();
            return;
        }
        int index = prefs.getInt("skin", 0);
        skin = Skin.ALL[index >= 0 && index < Skin.ALL.length ? index : 0];
        probe = new ZlinkProbe(prefs, new ZlinkProbe.StatusListener() {
            @Override public void onStatus(String status) { onZlink(status); }
        }, null);
        registerReceiver(probe, new IntentFilter(ZlinkProbe.ACTION));
        weather = new Weather(prefs, handler, new Weather.Locator() {
            @Override public Location get() { return last; }
        }, new Weather.Listener() {
            @Override public void onWeather() { showWeather(); }
        });
        camera = new DriveCamera(this, handler, new DriveCamera.Listener() {
            @Override public void onState(boolean recording, String message) {
                handler.removeCallbacks(retryRecord);
                handler.removeCallbacks(stable);
                if (recording) {
                    handler.postDelayed(stable, STABLE_MS);
                } else if (!message.isEmpty() && recordOn) {
                    // 止まったら少し待ってやり直す。続けて失敗したら、あきらめて知らせる。
                    if (retries++ < MAX_RETRY) handler.postDelayed(retryRecord, RETRY_MS);
                    else recordOn = false;
                }
                if (pane != null) pane.setState(camera.size(), message);
                recordingNow = recording;
                recordFailed = !message.isEmpty();
                showCameraButtons();
            }
        });
        build();
        addWindow();
        startLocation();
        weather.start();
        handler.post(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // アイコンを押したときは、隠れたままにならないように必ず出し直す。
        state.start();
        applyVisibility();
        // ドラレコなので、開いたら自動で録画する。手動で止めた後に、この回で勝手には再開しない。
        if (!started && camera != null) {
            started = true;
            setRecord(true);
        }
        // システムに止められても、勝手には出し直さない。
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (weather != null) weather.stop();
        locations.removeUpdates(this);
        if (probe != null) unregisterReceiver(probe);
        hidePane();
        if (camera != null) camera.close();
        dropMusic();
        dropAma();
        if (root != null && root.getParent() != null) windows.removeViewImmediate(root);
        for (View v : new View[] {ball, menu}) {
            if (v != null && v.getParent() != null) windows.removeViewImmediate(v);
        }
        super.onDestroy();
    }

    private Notification notification() {
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "左側の表示", NotificationManager.IMPORTANCE_LOW));
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle("ダッシュボードを左に表示中")
                .setContentText("消すときは、丸いボタンのメニューから「閉じる」を押します")
                .setContentIntent(PendingIntent.getActivity(this, 0,
                        new Intent(this, SideActivity.class), PendingIntent.FLAG_IMMUTABLE))
                .setOngoing(true)
                .build();
    }

    private void addWindow() {
        WindowManager.LayoutParams lp = params(0, TOP, WIDTH, HEIGHT);
        lp.setTitle("DashboardLeft");
        lp.flags |= WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
        // 最初の一瞬も、全部は出さない。
        lp.alpha = 0f;
        lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        windows.addView(root, lp);

        addBall();
        addMenu();
    }

    private void addBall() {
        ball = new OwnLayout(this, touches);
        ballText = label("DASH", 12, skin.accent);
        ballText.setTypeface(Typeface.DEFAULT_BOLD);
        ballText.setContentDescription("ダッシュボードのメニュー");
        ball.addView(ballText, new LinearLayout.LayoutParams(FILL, FILL));
        WindowManager.LayoutParams lp = params(ButtonSpot.BALL);
        lp.setTitle("DashboardBall");
        lp.flags |= WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
        ballText.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (menu.getVisibility() == View.VISIBLE) hideMenu();
                else showMenu();
            }
        });
        windows.addView(ball, lp);
    }

    private void addMenu() {
        menu = new OwnLayout(this, touches);
        menu.setPadding(dp(4), dp(4), dp(4), dp(4));
        menu.setBackgroundColor(skin.top | 0xFF000000);
        menuLeft = menuItem("左を開く", new Runnable() {
            @Override public void run() {
                if (state.mode() == PanelState.Mode.FULL) state.shrink();
                else state.open();
                applyVisibility();
            }
        });
        menuCamera = menuItem("カメラへ", new Runnable() {
            @Override public void run() { toggleCamera(); }
        });
        menuRecord = menuItem("● 録画", new Runnable() {
            @Override public void run() { setRecord(!recordOn); }
        });
        menuItem("✕ 閉じる", new Runnable() {
            @Override public void run() { stopSelf(); }
        });
        menu.setVisibility(View.GONE);
        WindowManager.LayoutParams lp = params(ButtonSpot.MENU);
        lp.setTitle("DashboardMenu");
        windows.addView(menu, lp);
    }

    private TextView menuItem(String text, final Runnable action) {
        TextView v = tab(text, new View.OnClickListener() {
            @Override public void onClick(View view) {
                hideMenu();
                action.run();
            }
        });
        v.setTextColor(skin.text);
        v.setBackground(skin.card(dp(12)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, FILL, 1f);
        lp.setMargins(dp(2), 0, dp(2), 0);
        menu.addView(v, lp);
        return v;
    }

    private void showMenu() {
        if (state.mode() == PanelState.Mode.HIDDEN) return;
        menu.setVisibility(View.VISIBLE);
        handler.removeCallbacks(closeMenu);
        handler.postDelayed(closeMenu, MENU_MS);
    }

    private void hideMenu() {
        handler.removeCallbacks(closeMenu);
        if (menu != null) menu.setVisibility(View.GONE);
    }

    private WindowManager.LayoutParams params(int[] r) {
        return params(r[0], r[1], r[2] - r[0], r[3] - r[1]);
    }

    private WindowManager.LayoutParams params(int x, int y, int width, int height) {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(width, height,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                // 文字の入力を奪わず、外側のタッチは後ろの CarPlay に届ける。
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.x = x;
        lp.y = y;
        lp.setFitInsetsTypes(0);
        return lp;
    }

    // ---- 出す・隠す ----

    private void onZlink(String status) {
        lastStatus = status;
        if (!state.status(status)) return;
        if ("PHONE_CALL_ON".equals(status)) {
            // 通話が終わっても、自動では再生しない。
            pause(ama);
            pause(music);
        }
        applyVisibility();
    }

    private void applyVisibility() {
        if (root == null || ball == null || menuLeft == null) return;
        PanelState.Mode mode = state.mode();
        boolean full = mode == PanelState.Mode.FULL;
        syncCamera();
        if (mode == PanelState.Mode.HIDDEN) hideMenu();
        root.setVisibility(mode == PanelState.Mode.HIDDEN ? View.GONE : View.VISIBLE);
        // 小さくしたときは、透明にしてタッチも通す。音楽の処理は止めない。
        WindowManager.LayoutParams lp = (WindowManager.LayoutParams) root.getLayoutParams();
        lp.alpha = full ? 1f : 0f;
        if (full) lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        windows.updateViewLayout(root, lp);
        // 左の画面を開いていても、丸いボタンは右端に残す。隠すのは、通話中やCarPlayを離れたときだけ。
        ball.setVisibility(mode == PanelState.Mode.HIDDEN ? View.GONE : View.VISIBLE);
        menuLeft.setText(full ? "左をしまう" : "左を開く");
        showCameraButtons();
    }

    // ---- カメラ ----

    private void toggleCamera() {
        state.toggleCamera();
        applyVisibility();
    }

    /** 表示を、今の状態に合わせる。カメラは「地図へ」を押すまで映し、通話中だけ隠す。 */
    private void syncCamera() {
        boolean want = state.camera();
        if (want == (pane != null)) return;
        if (!want) {
            hidePane();
            camera.update(0, null, recordOn);
            return;
        }
        pane = new CameraPane(this, Math.floorMod(prefs.getInt("camera_hud", 0), 3),
                new CameraPane.Listener() {
            @Override public void onHudMode(int mode) {
                prefs.edit().putInt("camera_hud", mode).apply();
            }

            @Override public void onSurface(android.graphics.SurfaceTexture t) {
                texture = t;
                if (t != null && pane != null) camera.update(0, t, recordOn);
            }
        });
        pane.setState(null, "カメラを開いています…");
        paneWindow = new OwnLayout(this, touches);
        paneWindow.addView(pane, new LinearLayout.LayoutParams(FILL, FILL));
        WindowManager.LayoutParams lp = params(MAP_X, MAP_Y, MAP_W, MAP_H);
        lp.setTitle("DashboardCamera");
        windows.addView(paneWindow, lp);
        // カメラの後ろに隠れないように、ボタンとメニューを上に出し直す。
        for (View v : new View[] {ball, menu}) {
            ViewGroup.LayoutParams top = v.getLayoutParams();
            windows.removeViewImmediate(v);
            windows.addView(v, top);
        }
    }

    private android.graphics.SurfaceTexture texture;

    private void setRecord(boolean on) {
        recordOn = on;
        retries = 0;
        handler.removeCallbacks(retryRecord);
        handler.removeCallbacks(health);
        if (!on) {
            refreshCamera();
            return;
        }
        readHealth();
        applyQuality(policy.start(freeMb, lowMemory, thermal));
        if (recordOn) handler.postDelayed(health, HEALTH_MS);
    }

    private void refreshCamera() {
        camera.update(0, pane != null ? texture : null, recordOn);
    }

    private void readHealth() {
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        getSystemService(ActivityManager.class).getMemoryInfo(memory);
        freeMb = (int) (memory.availMem >> 20);
        lowMemory = memory.lowMemory;
        thermal = getSystemService(PowerManager.class).getCurrentThermalStatus();
    }

    /** 画質を変えると、録画は新しいファイルに分かれ、その間の短い時間は録画されない。 */
    private void applyQuality(QualityPolicy.Level level) {
        if (level == QualityPolicy.Level.STOP) {
            // ナビの動作を優先して止める。カメラを出していれば、表示だけ続ける。
            recordOn = false;
            refreshCamera();
            recordFailed = true;
            showCameraButtons();
            return;
        }
        camera.setQuality(level);
        refreshCamera();
    }

    private void hidePane() {
        texture = null;
        if (pane == null) return;
        // 映像の出口がなくなる前に、カメラを止める。
        if (camera != null) camera.close();
        pane.release();
        pane = null;
        windows.removeViewImmediate(paneWindow);
        paneWindow = null;
    }

    private void showCameraButtons() {
        if (cameraButton == null || menuCamera == null) return;
        String cam = pane != null ? "地図へ" : "カメラへ";
        String rec = recordingNow ? "■ 停止" : recordFailed ? "録画できません" : "● 録画";
        int color = recordingNow ? 0xFFFF5A5A : skin.text;
        cameraButton.setText(cam);
        menuCamera.setText(cam);
        for (TextView v : new TextView[] {recordButton, menuRecord}) {
            v.setText(rec);
            v.setTextColor(color);
        }
        // 録画中は、丸いボタンを赤くする。
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(recordingNow ? 0xFFB3261E : skin.top | 0xFF000000);
        circle.setStroke(dp(2), skin.accent);
        ballText.setBackground(circle);
        ballText.setTextColor(recordingNow ? 0xFFFFFFFF : skin.accent);
    }

    /** 確認用。項目の名前と、出しているかどうかだけを出す。 */
    @Override
    protected void dump(FileDescriptor fd, PrintWriter out, String[] args) {
        out.println(state + " camera=" + (pane != null) + " recording=" + recordingNow + " quality=" + policy.level()
                + " size=" + camera.recordSize() + " ai=" + (pane == null ? "off" : pane.aiState()) + " freeMb=" + freeMb + " thermal=" + thermal
                + " last=" + lastStatus);
        if (probe != null) out.println(probe.summary());
    }

    // ---- 画面 ----

    private void build() {
        root = new OwnLayout(this, touches);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(skin.background());

        FrameLayout stage = new FrameLayout(this);
        for (int i = 0; i < pages.length; i++) {
            pages[i] = new FrameLayout(this);
            stage.addView(pages[i], new FrameLayout.LayoutParams(FILL, FILL));
        }
        pages[CLOCK].addView(clockPage(), new FrameLayout.LayoutParams(FILL, FILL));
        hud = new HudView(this, drive, skin);
        pages[HUD].addView(hud, new FrameLayout.LayoutParams(FILL, FILL));
        musicNote = label("", 16, skin.text);
        musicNote.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dropMusic(); openMusic(); }
        });
        pages[MUSIC].addView(musicNote, new FrameLayout.LayoutParams(FILL, FILL));
        root.addView(stage, new LinearLayout.LayoutParams(FILL, 0, 1f));

        LinearLayout bar = new LinearLayout(this);
        bar.setPadding(dp(6), 0, dp(6), dp(2));
        String[] names = {"時計", "HUD", "天ノ音", "音楽"};
        for (int i = 0; i < names.length; i++) {
            final int index = i;
            tabs[i] = tab(names[i], new View.OnClickListener() {
                @Override public void onClick(View v) { show(index); }
            });
            bar.addView(tabs[i], new LinearLayout.LayoutParams(0, dp(40), 1f));
        }
        cameraButton = tab("カメラへ", new View.OnClickListener() {
            @Override public void onClick(View v) { toggleCamera(); }
        });
        recordButton = tab("● 録画", new View.OnClickListener() {
            @Override public void onClick(View v) { setRecord(!recordOn); }
        });
        for (TextView v : new TextView[] {cameraButton, recordButton}) {
            v.setTextColor(skin.text);
            v.setTextSize(15);
            v.setBackground(skin.card(dp(12)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(88), dp(40));
            lp.setMarginStart(dp(4));
            bar.addView(v, lp);
        }
        TextView close = tab("✕", new View.OnClickListener() {
            @Override public void onClick(View v) {
                state.shrink();
                applyVisibility();
            }
        });
        close.setContentDescription("左の画面をしまって、丸いボタンにする");
        bar.addView(close, new LinearLayout.LayoutParams(dp(48), dp(40)));
        root.addView(bar);
        show(CLOCK);
    }

    private View clockPage() {
        LinearLayout row = new LinearLayout(this);
        row.setPadding(dp(6), dp(8), dp(6), dp(4));
        LinearLayout left = card();
        clock = big(left, 60, skin.text);
        day = label("", 16, skin.sub);
        left.addView(day);
        row.addView(left, cell(1.2f));
        LinearLayout right = card();
        right.addView(label("GPS の速度", 13, skin.sub));
        speed = big(right, 40, skin.accent);
        sky = label("", 16, skin.text);
        right.addView(sky);
        right.addView(label("Open-Meteo.com", 10, skin.sub));
        row.addView(right, cell(1f));
        return row;
    }

    private void show(int index) {
        page = index;
        for (int i = 0; i < pages.length; i++) {
            // 見えないページは横に外す。隠すと、天ノ音の鳴らし方が変わるため。
            pages[i].setTranslationX(i == index ? 0 : WIDTH * 2);
            tabs[i].setTextColor(i == index ? skin.accent : skin.sub);
        }
        handler.removeCallbacks(closeIdleMusic);
        if (index == AMA) openAma();
        if (index == MUSIC) openMusic();
        else if (music != null) handler.postDelayed(closeIdleMusic, MUSIC_IDLE_MS);
        showWeather();
    }

    // ---- 天ノ音とスペースミュージック ----

    private void openAma() {
        if (ama != null) return;
        try {
            ama = AmaNoNe.create(this, new AmaNoNe.Listener() {
                @Override public void onMessage(String m) {
                    if ("navi:play".equals(m)) pause(music);
                    else shareVolume(m, ama, music);
                }
                @Override public void onGone() {
                    handler.post(new Runnable() { @Override public void run() { dropAma(); } });
                }
            });
            pages[AMA].addView(ama, new FrameLayout.LayoutParams(FILL, FILL));
        } catch (RuntimeException e) {
            ama = null;
        }
    }

    private void openMusic() {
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
                    else if (page != MUSIC) handler.postDelayed(closeIdleMusic, MUSIC_IDLE_MS);
                }
                @Override public void onLoaded(boolean ok) {
                    if (!ok) musicFailed();
                    else if (music != null) music.setVisibility(View.VISIBLE);
                }
                @Override public void onGone() { musicFailed(); }
            });
            music.setVisibility(View.INVISIBLE);
            pages[MUSIC].addView(music, new FrameLayout.LayoutParams(FILL, FILL));
        } catch (RuntimeException e) {
            musicFailed();
        }
    }

    private void musicFailed() {
        handler.post(new Runnable() {
            @Override public void run() {
                dropMusic();
                musicNote.setText("つながりません。Tailscale を確認して、\nここを押すともう一度開きます。");
            }
        });
    }

    private void dropAma() { destroy(ama); ama = null; }

    private void dropMusic() {
        handler.removeCallbacks(closeIdleMusic);
        musicPlaying = false;
        destroy(music);
        music = null;
    }

    private void destroy(WebView web) {
        if (web == null) return;
        if (web.getParent() != null) ((ViewGroup) web.getParent()).removeView(web);
        web.destroy();
    }

    private void pause(WebView web) {
        if (web != null) web.evaluateJavascript("window.naviPause&&naviPause()", null);
    }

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

    // ---- 時計・速度・天気 ----

    private void startLocation() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED
                || !locations.getAllProviders().contains(LocationManager.GPS_PROVIDER)) return;
        try {
            locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this);
        } catch (SecurityException e) {
            // 許可が取り消された場合。速度は「--」のままにする。
        }
    }

    @Override
    public void run() {
        Date now = new Date();
        boolean fresh = last != null && last.hasSpeed() && SystemClock.elapsedRealtime()
                - last.getElapsedRealtimeNanos() / 1000000L <= STALE_MS;
        if (page == HUD) hud.invalidate();
        if (pane != null) {
            readHealth();
            pane.allowAi(!lowMemory && freeMb >= AI_MIN_MB && thermal < QualityPolicy.WARM);
            pane.tick(drive.kmh(SystemClock.elapsedRealtime()), recordingNow);
        }
        set(clock, time.format(now));
        set(day, date.format(now));
        set(speed, fresh ? String.format(Locale.JAPAN, "%.0f km/h", last.getSpeed() * 3.6f)
                : "-- km/h");
        handler.postDelayed(this, 500);
    }

    private void showWeather() {
        if (weather == null) return;
        if (sky != null) set(sky, "天気: " + weather.text());
        if (ama != null) {
            ama.evaluateJavascript("window.naviWeather&&naviWeather('" + weather.kind() + "')", null);
        }
    }

    @Override
    public void onLocationChanged(Location location) {
        last = location;
        GpsReader.read(drive, location);
    }

    @Override public void onProviderEnabled(String provider) { }

    @Override public void onProviderDisabled(String provider) { last = null; }

    // ---- 部品 ----

    private void set(TextView v, String text) {
        if (!TextUtils.equals(v.getText(), text)) v.setText(text);
    }

    private TextView label(String text, int sp, int color) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(sp);
        v.setTextColor(color);
        v.setGravity(Gravity.CENTER);
        return v;
    }

    private TextView tab(String text, View.OnClickListener action) {
        TextView v = label(text, 16, skin.sub);
        v.setOnClickListener(action);
        return v;
    }

    private TextView big(LinearLayout parent, int sp, int color) {
        TextView v = label("", sp, color);
        v.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        v.setFontFeatureSettings("tnum");
        v.setMaxLines(1);
        v.setAutoSizeTextTypeUniformWithConfiguration(16, sp, 2, TypedValue.COMPLEX_UNIT_SP);
        parent.addView(v, new LinearLayout.LayoutParams(FILL, 0, 1f));
        return v;
    }

    private LinearLayout card() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(10), dp(6), dp(10), dp(6));
        v.setBackground(skin.card(dp(16)));
        return v;
    }

    private LinearLayout.LayoutParams cell(float weight) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, FILL, weight);
        lp.setMargins(dp(4), 0, dp(4), 0);
        return lp;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
