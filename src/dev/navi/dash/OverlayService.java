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
import android.graphics.Outline;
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
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileDescriptor;
import java.io.PrintWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.function.Supplier;

/**
 * 全画面の CarPlay の左下だけに重ねる画面。
 * 本物の案内カード・地図・メニューには重ねない。画面の読み取りも、CarPlay の操作もしない。
 */
public class OverlayService extends Service implements LocationListener, Runnable {
    /** CarPlay のホームで、地図は左から744px、案内カードは上から約352pxまで。 */
    private static final int WIDTH = 740, TOP = 360, HEIGHT = 360;
    /** CarPlay のホームで、地図が出る場所。案内カードと右端のメニューには重ねない。 */
    private static final int MAP_X = 744, MAP_Y = 12, MAP_W = 1016, MAP_H = 696;
    /** 単体版のカメラの場所（x, y, 幅, 高さ）。左の画面は、その左に上から下まで出す。 */
    static final int[] SOLO_CAMERA = {752, 12, 1156, 696};
    /** 単体版の並び。0=カメラが右・時計などが左、1=カメラが左・時計などが右。 */
    static final String SOLO_SWAP = "soloSwap";

    static boolean swapped(SharedPreferences p) { return p.getInt(SOLO_SWAP, 0) == 1; }

    /** 単体版のカメラの場所。入れ替えたときは、左右を映した位置にする。 */
    static int[] soloCamera(SharedPreferences p) {
        int[] r = SOLO_CAMERA;
        return swapped(p) ? new int[] {1920 - r[0] - r[2], r[1], r[2], r[3]} : r;
    }
    private static final int SOLO_HEIGHT = 720;
    static final String SOLO = "dev.navi.dash.SOLO";
    /** 単体版の土台が見えているか。どちらも画面のスレッドだけで使う。 */
    private static boolean soloShown;
    private static OverlayService running;
    private static final long MENU_MS = 5000, OWN_CHECK_MS = 80;
    private static final int CLOCK = 0, HUD = 1, STATION = 2;
    private static final int FILL = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final long STALE_MS = 5000, PAGE_IDLE_MS = 60000;
    private static final String CHANNEL = "overlay";
    private static final String STOP_RECORD = "dev.navi.dash.STOP_RECORD";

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
    private final FrameLayout[] pages = new FrameLayout[3];
    /** スペファミニュース（放送局）。一度開いたら、ほかのページに移っても、聞き続けられるように残す。 */
    private android.webkit.WebView station;
    private TextView clock, day, speed, sky;
    private int page;

    private final DriveData drive = new DriveData();
    private HudView hud;
    private DriveCamera camera;
    private CompassView compass;
    /** 車内カメラ（2台目）。単体版だけで使い、録画は720p。 */
    private DriveCamera cabin;
    private android.graphics.SurfaceTexture cabinTexture;
    private int cabinRetries;
    private boolean cabinRecording;
    private static final String CABIN_MAIN = "cabinMain", CABIN_SMALL = "cabinSmall",
            CABIN_FLIP = "cabinFlip";
    /** 設定の画面で選ぶ。メニューは 0=右・1=左、0=下・1=上。車内の向きは 0=自動・1=そのまま・2=上下逆。 */
    static final String MENU_SIDE = "menuSide", MENU_EDGE = "menuEdge", CABIN_ORIENT = "cabinOrient",
            MENU_HIDE = "menuKeep", LANE_WARN = "laneWarn",
            BLINK_MIC = "blinkMic", VOICE = "voice", APPROACH = "approachWarn",
            BLINK_LAG = "blinkLag", BLINK_RELEARN = "blinkRelearn", SHOW_STATS = "showStats", LAYER = "layerAlpha", HUD_SKIN = "hudSkin",
            BALL_X = "ballX", BALL_Y = "ballY";
    /** 全画面の濃さ：0=薄い（最初）、1=とても薄い、2=ふつう。 */
    static int layerAlpha(int choice) { return choice == 1 ? 60 : choice == 2 ? 255 : 110; }
    /** ウインカーの音を聞くマイク（試し）。 */
    private final BlinkerMic blinkerMic = new BlinkerMic();
    /** 前のカメラで見つけたものの記録。録画に枠とレーダーを重ねるため。 */
    private Trace trace;
    private final Runnable retryCabin = new Runnable() {
        @Override public void run() { refreshCabin(); }
    };
    private CameraPane pane;
    private TextView cameraButton, recordButton;
    /** 録画したい状態か。実際に録画できているかは recordingNow で見る。 */
    private boolean recordOn, started;
    private static final int MAX_RETRY = 3;
    private static final long RETRY_MS = 10000, STABLE_MS = 60000;
    private int retries;
    private static final long HEALTH_MS = 15000;
    private final AiGate aiGate = new AiGate();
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
    private TomBubble tom;
    private TextView ballText, menuLeft, menuCamera, menuRecord;
    private long ownDown = -1;
    private boolean recordingNow, recordFailed;

    private final OwnLayout.Listener touches = new OwnLayout.Listener() {
        @Override public void onOwnDown(long downTime) { ownDown = downTime; }

        // 左でもカメラの上でも、下の端に触れたらメニューの列を出す（所長の希望、2026-12-03）。
        // 下のあたりのどこでも出す動きはやめた。押せなくなるボタンがあったので、取っ手だけで出す（2026-12-03）。
        @Override public void onBottomDown() { }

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
    private static final long OPENING_MS = 30000;
    private final Runnable endOpening = new Runnable() {
        @Override public void run() { state.endOpening(); }
    };
    /** 単体版の土台が、見えたときと隠れたときに呼ぶ。 */
    static void soloVisible(boolean visible) {
        soloShown = visible;
        if (running == null || !running.state.solo()) return;
        running.state.soloVisible(visible);
        running.applyVisibility();
    }

    private LinearLayout clockRow;
    private XmbBar xmb;

    /** CarPlay版と単体版で、左の画面の大きさと時計の並べ方を変える。 */
    private void applyLayout() {
        boolean solo = state.solo();
        WindowManager.LayoutParams lp = (WindowManager.LayoutParams) root.getLayoutParams();
        lp.x = solo && swapped(prefs) ? 1920 - WIDTH : 0;
        lp.y = solo ? 0 : TOP;
        lp.height = solo ? SOLO_HEIGHT : HEIGHT;
        // 単体版では、土台の背景をそのまま見せて、境目をなくす。
        root.setBackground(solo ? null : skin.background());
        clockRow.setOrientation(solo ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        // CarPlay版の左下は狭いので、方位は単体版だけに出す。
        compass.setVisibility(solo ? View.VISIBLE : View.GONE);
        for (int i = 0; i < clockRow.getChildCount(); i++) {
            float weight = i == 0 ? 1.2f : 1f;
            LinearLayout.LayoutParams c = solo
                    ? new LinearLayout.LayoutParams(FILL, 0, weight) : cell(weight);
            if (solo) c.setMargins(dp(4), dp(4), dp(4), dp(4));
            clockRow.getChildAt(i).setLayoutParams(c);
        }
        clock.setAutoSizeTextTypeUniformWithConfiguration(16, solo ? 110 : 60, 2,
                TypedValue.COMPLEX_UNIT_SP);
        speed.setAutoSizeTextTypeUniformWithConfiguration(16, solo ? 72 : 40, 2,
                TypedValue.COMPLEX_UNIT_SP);
    }

    /** 単体版をタスク一覧から消したときは、録画も含めて終わる。 */
    @Override
    public void onTaskRemoved(Intent rootIntent) {
        if (state.solo() && rootIntent != null && rootIntent.getComponent() != null
                && SoloActivity.class.getName().equals(rootIntent.getComponent().getClassName())) {
            stopSelf();
        }
    }

    /** 設定の画面で変えた明るさを、すぐに反映する。 */
    private final SharedPreferences.OnSharedPreferenceChangeListener settings =
            new SharedPreferences.OnSharedPreferenceChangeListener() {
        @Override public void onSharedPreferenceChanged(SharedPreferences p, String key) {
            if (Exposure.KEY.equals(key)) {
                camera.setExposure(p.getInt(key, Exposure.DEFAULT));
                cabin.setExposure(p.getInt(key, Exposure.DEFAULT));
            }
            if (MENU_SIDE.equals(key) || MENU_EDGE.equals(key) || MENU_HIDE.equals(key)) placeMenu();
            if (SOLO_SWAP.equals(key) && state.solo()) {
                Health.event("SOLO swap=" + swapped(p));
                applyLayout();
                applyVisibility();
                placeMenu();
                if (paneWindow != null && !full) {
                    int[] r = soloCamera(p);
                    WindowManager.LayoutParams lp =
                            (WindowManager.LayoutParams) paneWindow.getLayoutParams();
                    lp.x = r[0];
                    lp.y = r[1];
                    windows.updateViewLayout(paneWindow, lp);
                }
            }
            if (CABIN_ORIENT.equals(key)) applyOrient();
            if (LANE_WARN.equals(key) && pane != null) pane.setLaneWarn(p.getInt(key, 0) == 0);
            if (VOICE.equals(key) && pane != null) pane.setVoice(p.getInt(key, 0) == 0);
            if (SHOW_STATS.equals(key) && pane != null) pane.setShowStats(p.getInt(key, 0) == 1);
            if (LAYER.equals(key) && pane != null) pane.setLayerAlpha(layerAlpha(p.getInt(key, 0)));
            if (HUD_SKIN.equals(key) && pane != null) pane.setHudSkin(p.getInt(key, 0));
            if (APPROACH.equals(key) && pane != null) pane.setApproachWarn(p.getInt(key, 0) == 0);
            if (BLINK_RELEARN.equals(key)) blinkerMic.relearn();
            if (BLINK_MIC.equals(key)) {
                if (p.getInt(key, 0) == 0) blinkerMic.start(OverlayService.this);
                else blinkerMic.stop();
            }
            if (CameraHud.KEY.equals(key)) {
                Health.event("HUD mode=" + CameraHud.mode(p));
                if (pane != null) pane.setHud(CameraHud.mode(p));
            }
        }
    };
    private final Runnable closeMenu = new Runnable() {
        @Override public void run() { hideMenu(); }
    };
    private String lastStatus = "なし";

    /**
     * 放送局のページは、見ていなくて、音も鳴っていなければ閉じる。
     * WebView は1つ動いているだけで約160MBを使い、AIを始める空きが足りなくなった（2026-12-03 19:27〜）。
     * 鳴っているかは、ページの中の audio と video が止まっているかで見る。
     */
    private final Runnable closeIdlePages = new Runnable() {
        @Override public void run() {
            if (page != STATION) closeIfSilent(station, new Runnable() { @Override public void run() { dropStation(); } });
        }
    };

    /**
     * 音が鳴っているか。放送局の飾りの動画は音を消して流れ続けるので、音の出ないものは数えない。
     */
    private static final String PLAYING_JS = "(function(){try{"
            + "return Array.prototype.some.call(document.querySelectorAll('audio,video'),"
            + "function(m){return !m.paused&&!m.ended&&!m.muted&&m.volume>0;});}catch(e){return true;}})()";

    private void closeIfSilent(final WebView web, final Runnable close) {
        if (web == null) return;
        web.evaluateJavascript(PLAYING_JS, new android.webkit.ValueCallback<String>() {
            @Override public void onReceiveValue(String v) {
                if ("false".equals(v)) {
                    close.run();
                    Health.event("PAGE closed (idle) freeMb=" + freeMb);
                } else {
                    // 鳴っている（か分からない）ときは、あとでもう一度見る。
                    handler.postDelayed(closeIdlePages, PAGE_IDLE_MS);
                }
            }
        });
    }

    private void dropStation() { destroy(station); station = null; }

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
        cabin = new DriveCamera(this, handler, true, new DriveCamera.Listener() {
            @Override public void onState(boolean recording, String message) {
                Health.event("CABIN record=" + recording + " size=" + cabin.recordSize()
                        + " message=" + message);
                handler.removeCallbacks(retryCabin);
                cabinRecording = recording;
                if (message.isEmpty()) {
                    if (recording) cabinRetries = 0;
                } else if (cabinRetries++ < MAX_RETRY) {
                    handler.postDelayed(retryCabin, RETRY_MS);
                }
                if (pane != null) pane.setCabinState(cabin.size(), message);
            }
        });
        cabin.setQuality(QualityPolicy.Level.HD);
        camera = new DriveCamera(this, handler, false, new DriveCamera.Listener() {
            @Override public void onState(boolean recording, String message) {
                Health.event("RECORD on=" + recording + " size=" + camera.recordSize()
                        + " message=" + message);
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
                boolean changed = recordingNow != recording;
                recordingNow = recording;
                if (changed) {
                    getSystemService(NotificationManager.class).notify(1, notification());
                }
                recordFailed = !message.isEmpty();
                showCameraButtons();
            }
        });
        running = this;
        Health.event("OVERLAY start");
        Health.source(new Supplier<String>() {
            @Override public String get() { return stateLine(); }
        });
        camera.setExposure(prefs.getInt(Exposure.KEY, Exposure.DEFAULT));
        cabin.setExposure(prefs.getInt(Exposure.KEY, Exposure.DEFAULT));
        prefs.registerOnSharedPreferenceChangeListener(settings);
        build();
        addWindow();
        startLocation();
        weather.start();
        handler.post(this);
        handler.postDelayed(courierTick, 2 * 60 * 1000L);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP_RECORD.equals(intent.getAction())) {
            // 丸いボタンが隠れているときも止められるように、通知から届く。隠した画面は出さない。
            Health.event("RECORD stop from notification");
            started = true;
            if (camera != null) setRecord(false);
            else stopSelf();
            return START_NOT_STICKY;
        }
        // アイコンを押したときは、隠れたままにならないように必ず出し直す。
        if (root == null) return START_NOT_STICKY;
        boolean solo = intent != null && SOLO.equals(intent.getAction());
        handler.removeCallbacks(endOpening);
        if (solo != state.solo() && pane != null) {
            // カメラの場所が変わるので、一度閉じる。録画だけは続ける。
            hidePane();
            refreshCamera();
        }
        if (!solo) {
            // CarPlay が開く間の知らせでは、左の画面を閉じない。それより後は、今までどおり小さくする。
            state.startOpen();
            handler.postDelayed(endOpening, OPENING_MS);
        } else if (state.solo()) {
            // 単体版に戻っただけなら、カメラを消した状態などはそのままにする。
            state.soloVisible(soloShown);
        } else {
            state.startSolo(soloShown);
        }
        Health.event("OPEN solo=" + solo);
        // CarPlay版に切り替えたら、車内カメラは止める。
        if (!state.solo()) refreshCabin();
        applyLayout();
        applyVisibility();
        getSystemService(NotificationManager.class).notify(1, notification());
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
        blinkerMic.stop();
        if (trace != null) trace.release();
        trace = null;
        handler.removeCallbacks(closeIdlePages);
        dropStation();
        if (running == this) running = null;
        prefs.unregisterOnSharedPreferenceChangeListener(settings);
        Health.event("OVERLAY stop");
        Health.source(null);
        handler.removeCallbacksAndMessages(null);
        courier.shutdown();
        if (weather != null) weather.stop();
        locations.removeUpdates(this);
        if (probe != null) unregisterReceiver(probe);
        if (compass != null) prefs.edit().putFloat("heading", compass.heading()).apply();
        hidePane();
        if (camera != null) camera.close();
        if (cabin != null) cabin.close();
        if (root != null && root.getParent() != null) windows.removeViewImmediate(root);
        for (View v : new View[] {xmbWin, ball, menu, updateCard, edgeLeft, edgeRight}) {
            if (v != null && v.getParent() != null) windows.removeViewImmediate(v);
        }
        super.onDestroy();
    }

    private Notification notification() {
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "左側の表示", NotificationManager.IMPORTANCE_LOW));
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle(recordingNow ? "録画しています" : state.solo() ? "単体版を表示中" : "ダッシュボードを左に表示中")
                .setContentText(state.solo() ? "終わるときは、単体版の ✕ を押します"
                        : "消すときは、丸いボタンのメニューから「閉じる」を押します")
                .setContentIntent(PendingIntent.getActivity(this, 0,
                        new Intent(this, state.solo() ? SoloActivity.class : SideActivity.class),
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
                .setOngoing(true);
        if (recordingNow) {
            b.addAction(new Notification.Action.Builder(null, "録画を停止",
                    PendingIntent.getService(this, 1,
                            new Intent(this, OverlayService.class).setAction(STOP_RECORD),
                            PendingIntent.FLAG_IMMUTABLE)).build());
        }
        return b.build();
    }

    private void addWindow() {
        WindowManager.LayoutParams lp = params(0, TOP, WIDTH, HEIGHT);
        lp.setTitle("DashboardLeft");
        lp.flags |= WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
        // 最初の一瞬も、全部は出さない。
        lp.alpha = 0f;
        lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        windows.addView(root, lp);

        addXmbWindow();
        addBall();
        addMenu();
        addEdges();
    }

    // ---- 進化型クロスメディアバー（2026-12-03、所長と試作で決めた「取っ手型」） ----

    static final String XMB_X = "xmbX", XMB_Y = "xmbY";
    private FrameLayout xmbWin;
    /** バーの左上（画面の画素）。 */
    private int barX, barY;

    private int barBox() { return dp(76 + 12); }

    private void addXmbWindow() {
        xmbWin = new FrameLayout(this);
        xmbWin.setClipChildren(false);
        xmbWin.addView(xmb, new FrameLayout.LayoutParams(FILL, FILL));
        barX = prefs.getInt(XMB_X, ((WindowManager.LayoutParams) root.getLayoutParams()).x);
        barY = prefs.getInt(XMB_Y, 720 - barBox());
        WindowManager.LayoutParams lp = params(0, 0, WIDTH, barBox());
        lp.setTitle("DashboardXmb");
        windows.addView(xmbWin, lp);
        xmb.setHost(new XmbBar.Host() {
            @Override public void layoutChanged() { layoutXmb(); }
            @Override public void dragBy(float dx, float dy) {
                barX += Math.round(dx);
                barY += Math.round(dy);
                layoutXmb();
            }
            @Override public void dragEnd() {
                placeMenu();
                layoutXmb();
                prefs.edit().putInt(XMB_X, barX).putInt(XMB_Y, barY).apply();
                Health.event("XMB at " + barX + "," + barY);
            }
        });
        placeMenu();
        layoutXmb();
    }

    /** 上の端の近くにあるときは、項目をバーの下に出す。 */
    private boolean xmbTop() { return barY < dp(200); }

    /** 窓の大きさと場所を、バーの場所と、隠れているか・項目が出ているかに合わせる。 */
    private void layoutXmb() {
        if (xmbWin == null || xmbWin.getParent() == null) return;
        barX = Math.max(0, Math.min(1920 - WIDTH, barX));
        barY = Math.max(0, Math.min(720 - barBox(), barY));
        boolean top = xmbTop();
        WindowManager.LayoutParams lp = (WindowManager.LayoutParams) xmbWin.getLayoutParams();
        if (xmb.isHidden()) {
            // 取っ手だけ。まわりも押しやすいように、200×56dp。
            lp.width = dp(200);
            lp.height = dp(56);
            lp.x = barX + WIDTH / 2 - lp.width / 2;
            lp.y = top ? barY : barY + barBox() - lp.height;
        } else {
            int extra = xmb.hasSubs() ? dp(190) : 0;
            lp.width = WIDTH;
            lp.height = barBox() + extra;
            lp.x = barX;
            lp.y = top ? barY : barY - extra;
        }
        windows.updateViewLayout(xmbWin, lp);
    }

    // ---- 画面の端から真ん中へ滑らせると HUD に戻る（所長の希望、2026-12-04） ----
    // Googleマップや設定を開いているあいだだけ、左右の端に見えない細い帯を出す。帯の上で内側へ60dp以上滑らせたら、HUD を開く。

    private View edgeLeft, edgeRight;

    private void addEdges() {
        edgeLeft = edge(true);
        edgeRight = edge(false);
    }

    private View edge(final boolean left) {
        View v = new View(this);
        v.setContentDescription(left ? "左の端：内側へ滑らせると HUD に戻る" : "右の端：内側へ滑らせると HUD に戻る");
        v.setOnTouchListener(new View.OnTouchListener() {
            private float downX;
            private boolean fired;
            @Override public boolean onTouch(View view, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        fired = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = (e.getRawX() - downX) * (left ? 1 : -1);
                        if (!fired && dx > dp(60)) {
                            fired = true;
                            Health.event("EDGE back to HUD");
                            startActivity(new Intent(OverlayService.this, SoloActivity.class)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
                        }
                        return true;
                    default:
                        return true;
                }
            }
        });
        WindowManager.LayoutParams lp = params(left ? 0 : 1920 - dp(18), 0, dp(18), 720);
        lp.setTitle(left ? "DashboardEdgeL" : "DashboardEdgeR");
        v.setVisibility(View.GONE);
        windows.addView(v, lp);
        return v;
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
                // 単体版で地図などを開いているときは、HUDへ戻るボタンにする。
                if (state.solo()) {
                    startActivity(new Intent(OverlayService.this, SoloActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
                    return;
                }
                if (menu.getVisibility() == View.VISIBLE) hideMenu();
                else showMenu();
            }
        });
        // 丸いボタンも、指で好きな場所へ動かせる（所長の希望、2026-12-03）。少し動かしたら、押したことにはしない。
        final int saved = prefs.getInt(BALL_X, Integer.MIN_VALUE);
        if (saved != Integer.MIN_VALUE) {
            lp.x = saved;
            lp.y = prefs.getInt(BALL_Y, lp.y);
        }
        ballText.setOnTouchListener(new View.OnTouchListener() {
            private float downX, downY;
            private int startX, startY;
            private boolean moved;
            @Override public boolean onTouch(View v, MotionEvent e) {
                WindowManager.LayoutParams p = (WindowManager.LayoutParams) ball.getLayoutParams();
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        downY = e.getRawY();
                        startX = p.x;
                        startY = p.y;
                        moved = false;
                        return false;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                        if (!moved && Math.hypot(dx, dy) < dp(10)) return false;
                        moved = true;
                        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
                        p.x = Math.max(0, Math.min(dm.widthPixels - p.width, Math.round(startX + dx)));
                        p.y = Math.max(0, Math.min(dm.heightPixels - p.height, Math.round(startY + dy)));
                        windows.updateViewLayout(ball, p);
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (!moved) return false;
                        prefs.edit().putInt(BALL_X, p.x).putInt(BALL_Y, p.y).apply();
                        v.setPressed(false);
                        return true;
                    default:
                        return moved;
                }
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
        // CarPlay が切れた時刻を調べるため。通話と Siri の知らせは残さない。
        if ("CONNECTED".equals(status) || "DISCONNECT".equals(status)
                || "MAIN_PAGE_SHOW".equals(status) || "MAIN_PAGE_HIDDEN".equals(status)) {
            Health.event("ZLINK " + status);
        }
        if ("PHONE_CALL_ON".equals(status)) {
            // 放送局の音を止める。通話が終わっても、自動では再生しない。
            if (station != null) station.evaluateJavascript(
                    "document.querySelectorAll('audio,video').forEach(function(m){m.pause();})", null);
        }
        if (!state.status(status)) return;
        applyVisibility();
    }

    private void applyVisibility() {
        if (root == null || ball == null || menuLeft == null) return;
        PanelState.Mode mode = state.mode();
        boolean full = mode == PanelState.Mode.FULL;
        syncCamera();
        if (mode == PanelState.Mode.HIDDEN) hideMenu();
        root.setVisibility(mode == PanelState.Mode.HIDDEN ? View.GONE : View.VISIBLE);
        if (xmbWin != null) xmbWin.setVisibility(full ? View.VISIBLE : View.GONE);
        // 小さくしたときは、透明にしてタッチも通す。音楽の処理は止めない。
        WindowManager.LayoutParams lp = (WindowManager.LayoutParams) root.getLayoutParams();
        lp.alpha = full ? 1f : 0f;
        if (full) lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        windows.updateViewLayout(root, lp);
        // 左の画面を開いていても、丸いボタンは右端に残す。隠すのは、通話中やCarPlayを離れたときだけ。
        // 単体版では、同じ操作が左の画面にあるので出さない。
        // 単体版で地図などを開いている間は、HUDへ戻るボタンとして出す。
        boolean back = state.solo() && mode == PanelState.Mode.HIDDEN;
        ballText.setText(back ? "HUD" : "DASH");
        ball.setVisibility(back || (mode != PanelState.Mode.HIDDEN && !state.solo()) ? View.VISIBLE : View.GONE);
        // ほかのアプリ（地図・設定）を開いているあいだだけ、端の帯を出す。
        if (edgeLeft != null) {
            edgeLeft.setVisibility(back ? View.VISIBLE : View.GONE);
            edgeRight.setVisibility(back ? View.VISIBLE : View.GONE);
        }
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
            refreshCamera();
            return;
        }
        pane = new CameraPane(this, CameraHud.mode(prefs), state.solo(),
                prefs.getBoolean(CABIN_MAIN, false), prefs.getBoolean(CABIN_SMALL, true),
                new CameraPane.Listener() {
            @Override public void onCabinSurface(android.graphics.SurfaceTexture t) {
                cabinTexture = t;
                if (t != null && pane != null) refreshCabin();
            }
            @Override public void onTom(android.graphics.Bitmap still) { keepTom(still); }
            @Override public void onGuard(android.graphics.Bitmap still) { keepGuard(still); }
            @Override public void onDoubleTap() { toggleFull(); }
            @Override public void onEvent(int kind) { markEvent(kind); }
            @Override public void onSkinNext() {
                int next = (prefs.getInt(HUD_SKIN, 0) + 1) % CameraHud.SKINS;
                prefs.edit().putInt(HUD_SKIN, next).apply();
                Health.event("SKIN " + next);
            }
            @Override public void onCabinFlip(boolean flip) {
                prefs.edit().putBoolean(CABIN_FLIP, flip).apply();
                refreshCabin();
            }
            @Override public void onView(boolean cabinMain, boolean small) {
                prefs.edit().putBoolean(CABIN_MAIN, cabinMain)
                        .putBoolean(CABIN_SMALL, small).apply();
                Health.event("VIEW cabinMain=" + cabinMain + " small=" + small);
            }
            @Override public void onSurface(android.graphics.SurfaceTexture t) {
                texture = t;
                if (t != null && pane != null) camera.update(0, t, recordOn);
            }
        });
        pane.setState(null, "カメラを開いています…");
        pane.setCabinFlip(prefs.getBoolean(CABIN_FLIP, false));
        pane.setLaneWarn(prefs.getInt(LANE_WARN, 0) == 0);
        pane.setBlinker(blinkerMic);
        pane.setVoice(prefs.getInt(VOICE, 0) == 0);
        pane.setShowStats(prefs.getInt(SHOW_STATS, 0) == 1);
        pane.setLayerAlpha(layerAlpha(prefs.getInt(LAYER, 0)));
        pane.setHudSkin(prefs.getInt(HUD_SKIN, 0));
        if (last != null) pane.setPosition(last.getLatitude(), last.getLongitude(), last.getBearing(), last.hasBearing());
        pane.setLimit(limitNow.kmh, limitNow.assumed);
        pane.setApproachWarn(prefs.getInt(APPROACH, 0) == 0);
        if (trace == null) {
            java.io.File ext = getExternalFilesDir("trace");
            if (ext != null) trace = new Trace(ext);
        }
        pane.setTrace(trace);
        if (prefs.getInt(BLINK_MIC, 0) == 0) blinkerMic.start(this);
        if (prefs.getInt(CABIN_ORIENT, 0) != 0) pane.stopUpright();
        paneWindow = new OwnLayout(this, touches);
        paneWindow.addView(pane, new LinearLayout.LayoutParams(FILL, FILL));
        int[] r = state.solo() ? soloCamera(prefs) : new int[] {MAP_X, MAP_Y, MAP_W, MAP_H};
        if (state.solo()) {
            pane.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(20));
                }
            });
            pane.setClipToOutline(true);
        }
        WindowManager.LayoutParams lp = params(r[0], r[1], r[2], r[3]);
        lp.setTitle("DashboardCamera");
        windows.addView(paneWindow, lp);
        // カメラの上の部品とトムくんは、それぞれ自分の窓。カメラの外（左の画面の上）にも動かせる。
        pane.attachFloats(windows, r[0], r[1], r[2], r[3]);
        tom = new TomBubble(this, windows, prefs);
        tom.attach();
        pane.setTom(tom);
        // カメラの後ろに隠れないように、ボタンとメニューを上に出し直す。
        for (View v : new View[] {xmbWin, ball, menu}) {
            if (v == null) continue;
            ViewGroup.LayoutParams top = v.getLayoutParams();
            windows.removeViewImmediate(v);
            windows.addView(v, top);
        }
    }

    private android.graphics.SurfaceTexture texture;
    /** 単体版のカメラを、画面全体に広げているか。CarPlay版では地図を隠すので広げない。 */
    private boolean full;

    private void toggleFull() {
        if (paneWindow == null || !state.solo()) return;
        full = !full;
        int[] r = full ? new int[] {0, 0, 1920, 720} : soloCamera(prefs);
        WindowManager.LayoutParams lp = (WindowManager.LayoutParams) paneWindow.getLayoutParams();
        WindowManager.LayoutParams to = params(r[0], r[1], r[2], r[3]);
        lp.x = to.x;
        lp.y = to.y;
        lp.width = to.width;
        lp.height = to.height;
        windows.updateViewLayout(paneWindow, lp);
        Health.event("VIEW full=" + full);
    }

    private void setRecord(boolean on) {
        recordOn = on;
        retries = 0;
        cabinRetries = 0;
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
        refreshCabin();
    }

    private void placeMenu() {
        if (xmb == null) return;
        // 項目と取っ手は、画面の真ん中の側に寄せる。左右を入れ替えると、一緒に反対へ移る（ハンドルの左右に合わせる）。
        xmb.setPlace(!(state.solo() && swapped(prefs)), xmbWin != null ? xmbTop() : prefs.getInt(MENU_EDGE, 0) == 1);
        // ふだんは隠す（0）。所長の要望（2026-12-03）。
        xmb.setAutoHide(prefs.getInt(MENU_HIDE, 0) == 0);
    }

    /** 設定の「車内カメラの向き」を反映する。自動は、次にカメラを開いたときに調べる。 */
    private void applyOrient() {
        int mode = prefs.getInt(CABIN_ORIENT, 0);
        Health.event("cabin orient " + mode);
        if (mode == 0) return;
        boolean on = mode == 2;
        prefs.edit().putBoolean(CABIN_FLIP, on).apply();
        if (pane != null) {
            pane.stopUpright();
            pane.setCabinFlip(on);
        }
        refreshCabin();
    }

    private void refreshCabin() {
        handler.removeCallbacks(retryCabin);
        boolean solo = state.solo();
        cabin.flip(prefs.getBoolean(CABIN_FLIP, false));
        cabin.update(1, solo && pane != null ? cabinTexture : null, solo && recordOn);
    }

    private static final long STILL_MS = 10000;
    private long stillAt = -STILL_MS;

    /** 見張りの場面を残す（files/guard）。前と車内の今の録画を移し、写真を1枚。合計1GBまで。 */
    private void keepGuard(android.graphics.Bitmap still) {
        final File base = getExternalFilesDir("guard");
        if (base == null) return;
        if (camera != null && camera.keep(base)) Health.event("GUARD front video kept");
        if (cabin != null && cabin.keep(base)) Health.event("GUARD cabin video kept");
        if (still == null) return;
        final android.graphics.Bitmap copy = still.copy(android.graphics.Bitmap.Config.ARGB_8888, false);
        final File out = new File(base, "guard-"
                + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".jpg");
        new Thread(new Runnable() {
            @Override public void run() {
                try (java.io.FileOutputStream s = new java.io.FileOutputStream(out)) {
                    copy.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, s);
                    TomShots.trim(base, TomShots.MAX_BYTES);
                    Health.event("GUARD still saved");
                } catch (java.io.IOException e) {
                    Health.error("guard still", e);
                }
                copy.recycle();
            }
        }, "guard-still").start();
    }

    /** トムくんの場面を残す。動画は今の1分を移し、写真は10秒に1枚まで。 */
    private void keepTom(android.graphics.Bitmap still) {
        File base = getExternalFilesDir("tom");
        if (base == null) return;
        if (cabin.keep(base)) Health.event("TOM video kept");
        long now = SystemClock.elapsedRealtime();
        if (now - stillAt < STILL_MS) return;
        stillAt = now;
        final android.graphics.Bitmap copy = still.copy(android.graphics.Bitmap.Config.ARGB_8888, false);
        final File out = new File(base, "tom-"
                + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".jpg");
        new Thread(new Runnable() {
            @Override public void run() {
                try (java.io.FileOutputStream s = new java.io.FileOutputStream(out)) {
                    copy.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, s);
                    TomShots.trim(out.getParentFile(), TomShots.MAX_BYTES);
                    Health.event("TOM still saved");
                    // トムくんは、見つけたらすぐ Mac mini（トムくんスタジオ）へ。
                    queueTom();
                    sendNow();
                } catch (java.io.IOException e) {
                    Health.error("tom still", e);
                }
                copy.recycle();
            }
        }).start();
    }

    // ---- 録画を Mac mini へ運ぶ（所長の希望、2026-12-04） ----
    // 走っている間は、知らせが出た場面の前後10秒だけ。トムくんは見つけたらすぐ。1時間ごとにまとめて送る。
    // 送り先は Tailscale の中の Mac mini の受け取り口。URLと合言葉は、パソコンから config/hub.txt で渡す（秘密なので、Gitやログに出さない）。

    static final String HUB = "hub";
    static final long COURIER_MS = 30 * 60 * 1000L;
    private final java.util.concurrent.ExecutorService courier = java.util.concurrent.Executors.newSingleThreadExecutor();

    private File eventsFile() {
        File dir = getExternalFilesDir("events");
        return dir == null ? null : new File(dir, "pending.txt");
    }

    private File outbox() { return getExternalFilesDir("outbox"); }

    private void markEvent(final int kind) {
        final long now = System.currentTimeMillis();
        courier.execute(new Runnable() {
            @Override public void run() {
                File f = eventsFile();
                if (f == null) return;
                String key = kind >= Notifier.DANGER ? "danger" : kind >= Notifier.CAUTION ? "caution" : "notice";
                try (java.io.FileWriter w = new java.io.FileWriter(f, true)) {
                    w.write(now + " " + key + "\n");
                } catch (java.io.IOException e) {
                    Health.error("event mark", e);
                }
            }
        });
    }

    /** 1時間ごと（起動して2分後から）。場面を切り出して、送る。 */
    private final Runnable courierTick = new Runnable() {
        @Override public void run() {
            handler.postDelayed(this, COURIER_MS);
            courier.execute(new Runnable() {
                @Override public void run() {
                    // 運ぶ係のどこで失敗しても、アプリ（HUD）は落とさない（2.13.5 では権限がなくて落ちた）。
                    try {
                        takeHub();
                        // 更新の確認は小さいので先に。大きい送りもので、お知らせが遅れないように。
                        checkUpdate();
                        cutEvents();
                        queueTom();
                        upload();
                    } catch (RuntimeException e) {
                        Health.error("courier", e);
                    }
                }
            });
        }
    };

    private void sendNow() {
        courier.execute(new Runnable() {
            @Override public void run() {
                try {
                    upload();
                } catch (RuntimeException e) {
                    Health.error("courier send", e);
                }
            }
        });
    }

    private void takeHub() {
        String v = HandOff.take(this, "hub.txt", "https?://[A-Za-z0-9.:\\[\\]_-]+(/[A-Za-z0-9._/-]*)? [A-Za-z0-9_-]{16,128}");
        if (v != null) prefs.edit().putString(HUB, v).apply();
    }

    private void cutEvents() {
        File f = eventsFile(), box = outbox();
        if (f == null || box == null || !f.isFile()) return;
        java.util.List<String> keep = new java.util.ArrayList<>();
        // 録画は SDカードにも本体にもありうる（エンジン直後は本体）。両方から探す。
        java.util.List<File> all = new java.util.ArrayList<>();
        for (File d : getExternalFilesDirs("drive")) {
            File[] l = d == null ? null : d.listFiles();
            if (l != null) all.addAll(java.util.Arrays.asList(l));
        }
        File[] segs = all.toArray(new File[0]);
        long now = System.currentTimeMillis();
        try {
            for (String line : java.nio.file.Files.readAllLines(f.toPath())) {
                String[] p = line.trim().split(" ");
                if (p.length < 2) continue;
                long at = Long.parseLong(p[0]);
                File seg = Courier.segmentFor(segs, at);
                if (seg == null) continue;   // 録画がない（古くて消えた）場面は、あきらめる
                if (!Courier.ready(at, now, RecordingStore.WRITING.contains(seg))) {
                    keep.add(line);
                    continue;
                }
                long start = Courier.startOf(seg.getName());
                String name = Courier.eventName(at, p[1]);
                File clip = new File(box, name);
                if (ClipCutter.cut(seg, at - start - Courier.BEFORE_S * 1000L, at - start + Courier.AFTER_S * 1000L, clip)) {
                    Courier.addJob(box, clip, Courier.EVENT, name, true);
                }
            }
            java.nio.file.Files.write(f.toPath(), keep);
            int dropped = Courier.trim(box, Courier.OUTBOX_MAX);
            if (dropped > 0) Health.event("COURIER dropped " + dropped);
        } catch (Exception e) {
            Health.error("cut events", e);
        }
    }

    /** トムくんのフォルダの、まだ並べていない写真と動画を並べる。動画は書き終わってから（90秒たってから）。 */
    private void queueTom() {
        File dir = getExternalFilesDir("tom"), box = outbox();
        if (dir == null || box == null) return;
        File list = new File(dir, ".queued");
        java.util.Set<String> done = new java.util.HashSet<>();
        try {
            File[] all = dir.listFiles();
            if (all == null) return;
            // はじめて動いたときは、それまでにたまっていた分は送らない（テザリングで大量に送らないため）。これから見つけた分だけ送る。
            if (!list.isFile()) {
                try (java.io.FileWriter w = new java.io.FileWriter(list)) {
                    for (File t : all) w.write(t.getName() + "\n");
                }
                Health.event("COURIER tom backlog skipped " + all.length);
                return;
            }
            done.addAll(java.nio.file.Files.readAllLines(list.toPath()));
            long now = System.currentTimeMillis();
            try (java.io.FileWriter w = new java.io.FileWriter(list, true)) {
                for (File t : all) {
                    String n = t.getName();
                    if (n.startsWith(".") || done.contains(n)) continue;
                    if (n.endsWith(".mp4") && now - t.lastModified() < 90_000) continue;
                    Courier.addJob(box, t, Courier.TOM, n, false);
                    w.write(n + "\n");
                }
            }
        } catch (Exception e) {
            Health.error("queue tom", e);
        }
    }

    private void upload() {
        String hub = prefs.getString(HUB, "");
        File box = outbox();
        if (hub.isEmpty() || box == null) return;
        String[] p = hub.split(" ");
        if (p.length != 2) return;
        android.net.ConnectivityManager cm = getSystemService(android.net.ConnectivityManager.class);
        android.net.NetworkCapabilities caps = cm == null ? null : cm.getNetworkCapabilities(cm.getActiveNetwork());
        if (caps == null) return;
        boolean wifi = caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI);
        boolean parked = pane == null || pane.stopped();
        int sent = 0;
        for (Courier.Job j : Courier.jobs(box)) {
            if (!j.payload.isFile()) {
                j.job.delete();
                continue;
            }
            if (!Courier.allowed(j.kind, wifi, parked)) continue;
            try {
                if (!Uploader.send(p[0], p[1], j.payload, j.kind, j.name)) break;
                Courier.done(j);
                sent++;
            } catch (java.io.IOException e) {
                Health.event("COURIER offline " + e.getClass().getSimpleName());
                break;   // つながらないときは、次の回に
            }
        }
        if (sent > 0) Health.event("COURIER sent " + sent);
    }

    // ---- 自動更新（所長の希望、2026-12-04）：届いたら画面にお知らせ、押したら入れ替える ----

    private volatile UpdateInfo updateReady;
    private File updateApk;
    private OwnLayout updateCard;
    private TextView updateTitle, updateGo;
    private long updateLaterUntil;

    /** 受け取り口に新しい版があれば、落として確かめ、画面にお知らせを出す。 */
    private void checkUpdate() {
        String hub = prefs.getString(HUB, "");
        String[] p = hub.split(" ");
        if (p.length != 2 || updateReady != null) return;
        try {
            UpdateInfo info = UpdateInfo.fetch(p[0], p[1]);
            int now = (int) getPackageManager().getPackageInfo(getPackageName(), 0).getLongVersionCode();
            if (info == null || !info.newerThan(now)) return;
            File dir = getExternalFilesDir("update");
            if (dir == null) return;
            File[] old = dir.listFiles();
            if (old != null) for (File f : old) f.delete();
            File apk = new File(dir, "app-" + info.versionCode + ".apk");
            if (!info.download(p[0], p[1], apk)) {
                Health.event("UPDATE download bad");
                return;
            }
            String why = AppUpdater.check(this, apk, info.versionCode);
            if (why != null) {
                apk.delete();
                Health.event("UPDATE rejected " + why);
                return;
            }
            updateApk = apk;
            updateReady = info;
            Health.event("UPDATE ready " + info.versionName);
            handler.post(new Runnable() { @Override public void run() { showUpdateCard(); } });
        } catch (Exception e) {
            Health.event("UPDATE check failed " + e.getClass().getSimpleName());
        }
    }

    /** 画面の上の真ん中に「更新が届きました」。［更新する］は止まっているときだけ押せる。 */
    private void showUpdateCard() {
        if (updateReady == null || SystemClock.elapsedRealtime() < updateLaterUntil) return;
        if (updateCard == null) {
            updateCard = new OwnLayout(this, touches);
            updateCard.setOrientation(LinearLayout.VERTICAL);
            updateCard.setPadding(dp(18), dp(14), dp(18), dp(14));
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setColor((skin.top & 0x00FFFFFF) | 0xF5000000);
            bg.setStroke(dp(1), skin.accent);
            bg.setCornerRadius(dp(20));
            updateCard.setBackground(bg);
            updateTitle = label("", 18, skin.text);
            updateCard.addView(updateTitle);
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.END);
            TextView later = label("あとで", 16, skin.sub);
            later.setPadding(dp(18), dp(10), dp(18), dp(10));
            later.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    updateLaterUntil = SystemClock.elapsedRealtime() + 60 * 60 * 1000L;
                    hideUpdateCard();
                }
            });
            updateGo = label("更新する", 16, skin.accent);
            updateGo.setTypeface(Typeface.DEFAULT_BOLD);
            updateGo.setPadding(dp(18), dp(10), dp(18), dp(10));
            updateGo.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { startUpdate(); }
            });
            row.addView(later);
            row.addView(updateGo);
            updateCard.addView(row, new LinearLayout.LayoutParams(FILL, LinearLayout.LayoutParams.WRAP_CONTENT));
            WindowManager.LayoutParams lp = params(1920 / 2 - dp(260), dp(16), dp(520), LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setTitle("DashboardUpdate");
            windows.addView(updateCard, lp);
        }
        updateCard.setVisibility(View.VISIBLE);
        refreshUpdateCard.run();
    }

    private final Runnable refreshUpdateCard = new Runnable() {
        @Override public void run() {
            if (updateCard == null || updateCard.getVisibility() != View.VISIBLE || updateReady == null) return;
            boolean parked = pane == null || pane.stopped();
            String notes = updateReady.notes.isEmpty() ? "" : "\n" + updateReady.notes;
            set(updateTitle, "更新が届きました（" + updateReady.versionName + "）" + notes);
            // 押せないようにはしない（押したら理由を出す）。渋滞で止まる・動くが入れ替わると、押した瞬間に消えて分かりにくいため。
            updateGo.setAlpha(parked ? 1f : 0.4f);
            updateGo.setText(parked ? "更新する" : "停車中に更新できます");
            handler.postDelayed(this, 2000);
        }
    };

    private void hideUpdateCard() {
        handler.removeCallbacks(refreshUpdateCard);
        if (updateCard != null) updateCard.setVisibility(View.GONE);
    }

    /** 入れ替えに失敗した（AppUpdater.Result から）。カードに理由を出して、もう一度押せるようにする。 */
    static void updateFailed(final String why) {
        final OverlayService s = running;
        if (s == null) return;
        s.handler.post(new Runnable() {
            @Override public void run() {
                if (s.updateTitle == null) return;
                s.set(s.updateTitle, "更新できませんでした（" + (why == null ? "理由不明" : why.split(":")[0]) + "）");
                s.updateGo.setEnabled(true);
                s.updateGo.setText("もう一度");
            }
        });
    }

    private void startUpdate() {
        boolean parked = pane == null || pane.stopped();
        Health.event("UPDATE tap parked=" + parked + " apk=" + (updateApk != null));
        if (updateApk == null) {
            set(updateTitle, "更新のファイルがありません。次の確認を待ちます");
            return;
        }
        if (!parked) {
            set(updateTitle, "走行中なので更新しません。止まってから押してください");
            return;
        }
        set(updateTitle, "更新しています… 少しのあいだ画面が消えます");
        updateGo.setEnabled(false);
        final File apk = updateApk;
        // 送りものと同じ順番待ちに入れると、大きい動画を送っている間ずっと待たされた（2.13.7）。自分の道で、すぐ始める。
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    AppUpdater.install(OverlayService.this, apk);
                } catch (Exception e) {
                    Health.error("update install", e);
                    handler.post(new Runnable() {
                        @Override public void run() { set(updateTitle, "更新できませんでした。Mac から入れます"); }
                    });
                }
            }
        }, "app-update").start();
    }

    private void readHealth() {
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        getSystemService(ActivityManager.class).getMemoryInfo(memory);
        freeMb = (int) (memory.availMem >> 20);
        lowMemory = memory.lowMemory;
        thermal = Heat.level(getSystemService(PowerManager.class).getCurrentThermalStatus(),
                Health.vitals().temp);
    }

    /** 画質を変えると、録画は新しいファイルに分かれ、その間の短い時間は録画されない。 */
    private void applyQuality(QualityPolicy.Level level) {
        Health.event("QUALITY " + level + " freeMb=" + freeMb + " low=" + lowMemory
                + " thermal=" + thermal);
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
        full = false;
        cabinTexture = null;
        handler.removeCallbacks(retryCabin);
        if (pane == null) return;
        // 映像の出口がなくなる前に、カメラを止める。
        if (camera != null) camera.close();
        if (cabin != null) cabin.close();
        pane.release();
        pane = null;
        tom = null;
        windows.removeViewImmediate(paneWindow);
        paneWindow = null;
    }

    private void showCameraButtons() {
        if (cameraButton == null || menuCamera == null) return;
        String cam = pane == null ? "カメラへ" : state.solo() ? "予定へ" : "地図へ";
        String rec = recordingNow ? "■ 停止" : recordFailed ? "録画不可" : "● 録画";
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

    /** ログにも残すので、位置・速度・通話の状態は入れない。 */
    private String stateLine() {
        return "camera=" + (pane != null) + " recording=" + recordingNow
                + " quality=" + policy.level() + " size=" + camera.recordSize()
                + " ai=" + (pane == null ? "off" : pane.aiState())
                + " view=" + (pane == null ? "off" : pane.viewState())
                + " cabinRecording=" + cabinRecording
                + " page=" + page + " station=" + (station != null);
    }

    /** 確認用。項目の名前と、出しているかどうかだけを出す。 */
    @Override
    protected void dump(FileDescriptor fd, PrintWriter out, String[] args) {
        out.println(state + " " + stateLine() + " freeMb=" + freeMb + " thermal=" + thermal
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
        // スペースダッシュボード（026）と同じメニュー。下のアイコンの列を左右、項目を上下で選ぶ。
        FrameLayout body = new FrameLayout(this);
        body.addView(stage, new FrameLayout.LayoutParams(FILL, FILL));
        xmb = new XmbBar(this, skin);
        String[][] pagesInfo = {{"◷", "時計"}, {"◈", "HUD"}, {"✦", "放送局"}};
        for (int i = 0; i < pagesInfo.length; i++) {
            final int index = i;
            xmb.add(pagesInfo[i][0], pagesInfo[i][1], new XmbBar.Category() {
                @Override public void onSelect() { show(index); }
            });
        }
        XmbBar.Category stay = new XmbBar.Category() { @Override public void onSelect() { } };
        TextView[] cam = xmb.add("◉", "カメラ", stay, "カメラへ", "全画面にする", "車内の上下を反転");
        cameraButton = cam[0];
        cameraButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleCamera(); }
        });
        cam[1].setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleFull(); }
        });
        // 手で反転したら、設定の「車内カメラの向き」も、その向きに合わせる（自動ではなくなる）。
        cam[2].setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean on = !prefs.getBoolean(CABIN_FLIP, false);
                prefs.edit().putInt(CABIN_ORIENT, on ? 2 : 1).apply();
            }
        });
        // 専用機では、地図は Googleマップを使う。HUD へは右下の「HUD」ボタンで戻る。
        xmb.addAction("⌖", "地図", new Runnable() {
            @Override public void run() {
                if (!new Kiosk(OverlayService.this).openMaps()) {
                    android.widget.Toast.makeText(OverlayService.this, "Googleマップが入っていません",
                            android.widget.Toast.LENGTH_LONG).show();
                }
            }
        });
        recordButton = xmb.add("●", "録画", stay, "● 録画")[0];
        recordButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setRecord(!recordOn); }
        });
        // 設定は、選んでから、もう一度押すと開く。
        xmb.addAction("⚙", "設定", new Runnable() {
            @Override public void run() {
                startActivity(new Intent(OverlayService.this, SettingsActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            }
        });
        // 間違って押さないように、選んでから項目を押したときだけ終わる。
        xmb.add("✕", "終了", stay, "しまう・終わる")[0].setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (state.solo()) {
                    SoloActivity.close();
                    stopSelf();
                    return;
                }
                state.shrink();
                applyVisibility();
            }
        });
        // メニューは自分の窓に入れる（addXmbWindow）。左の画面の上には置かない。
        placeMenu();
        root.addView(body, new LinearLayout.LayoutParams(FILL, 0, 1f));
        show(CLOCK);
    }

    private View clockPage() {
        LinearLayout row = clockRow = new LinearLayout(this);
        row.setPadding(dp(6), dp(8), dp(6), dp(4));
        LinearLayout left = card();
        clock = big(left, 60, skin.text);
        day = label("", 16, skin.sub);
        left.addView(day);
        row.addView(left, cell(1.2f));
        LinearLayout right = card();
        right.addView(label("GPS の速度", 13, skin.sub));
        speed = big(right, 40, skin.accent);
        compass = new CompassView(this, skin.text, skin.accent);
        compass.restore(prefs.getFloat("heading", Float.NaN));
        // 縦に並べると速度の場所がなくなるので、方位と速度は横に並べる。
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        right.removeView(speed);
        line.addView(compass, new LinearLayout.LayoutParams(0, dp(90), 1.3f));
        line.addView(speed, new LinearLayout.LayoutParams(0, FILL, 1f));
        right.addView(line, new LinearLayout.LayoutParams(FILL, 0, 1f));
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
        }
        if (xmb != null && xmb.at() != index) xmb.mark(index);
        handler.removeCallbacks(closeIdlePages);
        if (index == STATION && station == null) {
            station = Station.create(this);
            pages[STATION].addView(station, new FrameLayout.LayoutParams(FILL, FILL));
        }
        // 見ていないページは、1分たっても鳴っていなければ閉じる。
        if (station != null && index != STATION) handler.postDelayed(closeIdlePages, PAGE_IDLE_MS);
        showWeather();
    }

    private void destroy(WebView web) {
        if (web == null) return;
        if (web.getParent() != null) ((ViewGroup) web.getParent()).removeView(web);
        web.destroy();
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

    /** AIの門が前に開いていたか（変わったときだけログに残す）。 */
    private boolean aiGateWas = true;

    @Override
    public void run() {
        Date now = new Date();
        boolean fresh = last != null && last.hasSpeed() && SystemClock.elapsedRealtime()
                - last.getElapsedRealtimeNanos() / 1000000L <= STALE_MS;
        if (page == HUD) hud.invalidate();
        float bearing = drive.bearing(SystemClock.elapsedRealtime());
        // 電源が急に切れても残るように、向きが大きく変わったら保存する。
        if (Math.abs(bearing % 360 - prefs.getFloat("heading", -999)) >= 20) {
            prefs.edit().putFloat("heading", bearing % 360).apply();
        }
        compass.set(bearing);
        if (pane != null) {
            readHealth();
            boolean aiOk = aiGate.check(SystemClock.elapsedRealtime(), freeMb, lowMemory, thermal);
            if (aiOk != aiGateWas) {
                Health.event("AI gate " + (aiOk ? "on" : "off") + " thermal=" + thermal + " freeMb=" + freeMb + " low=" + lowMemory);
                aiGateWas = aiOk;
            }
            pane.allowAi(aiOk);
            pane.setAiReason(aiGate.reason);
            pane.tick(drive.kmh(SystemClock.elapsedRealtime()), recordingNow, freeMb);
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
    }

    @Override
    public void onLocationChanged(Location location) {
        last = location;
        GpsReader.read(drive, location);
        if (pane != null) {
            boolean moving = location.hasBearing() && location.hasSpeed() && location.getSpeed() > 1.5f;
            pane.setPosition(location.getLatitude(), location.getLongitude(), location.getBearing(), moving);
        }
        checkLimit(location);
    }

    // ---- 高速道路の最高速度（3.0） ----

    private double limitLat = Double.NaN, limitLon;
    private long limitAt;
    private volatile boolean limitBusy;
    private SpeedLimit.Result limitNow = SpeedLimit.NONE;
    private static final String OVERPASS = "https://overpass-api.de/api/interpreter?data=";
    private static final String AGENT = "SpaceCockpit-navi/3 (personal in-car display; dev.navi.dash)";

    /** SDカード（なければ本体）の maps/jp-motorway.bin。あればネットを使わずに引く。 */
    private volatile OfflineLimits offline;
    private boolean offlineTried;

    private void loadOffline() {
        if (offlineTried) return;
        offlineTried = true;
        new Thread(new Runnable() {
            @Override public void run() {
                for (java.io.File dir : getExternalFilesDirs("maps")) {
                    if (dir == null) continue;
                    java.io.File f = new java.io.File(dir, "jp-motorway.bin");
                    if (!f.isFile()) continue;
                    try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                        offline = OfflineLimits.read(in);
                        Health.event("LIMIT offline " + offline.size() + " lines from " + f);
                        return;
                    } catch (Exception e) {
                        Health.event("LIMIT offline failed " + e.getClass().getSimpleName());
                    }
                }
            }
        }, "motorway-load").start();
    }

    private void showLimit(SpeedLimit.Result result) {
        if (result.kmh != limitNow.kmh || result.assumed != limitNow.assumed) {
            Health.event("LIMIT " + result.kmh + (result.assumed ? " assumed" : ""));
        }
        limitNow = result;
        if (pane != null) pane.setLimit(result.kmh, result.assumed);
    }

    /** 速く走っているときだけ、400m か 90秒ごとに、近くの道を調べる。手元のデータがあればそれで、なければ OpenStreetMap に聞く。 */
    private void checkLimit(Location l) {
        loadOffline();
        if (offline != null && l.hasSpeed() && l.getSpeed() * 3.6 >= 60) {
            // 手元なら軽いので、毎回引く。
            showLimit(offline.lookup(l.getLatitude(), l.getLongitude()));
            return;
        }
        if (limitBusy || !l.hasSpeed()) return;
        long now = SystemClock.elapsedRealtime();
        boolean never = Double.isNaN(limitLat);
        double moved = never ? 0 : SpeedLimit.meters(limitLat, limitLon, l.getLatitude(), l.getLongitude());
        if (!SpeedLimit.due(l.getSpeed() * 3.6, moved, now - limitAt, never)) return;
        limitBusy = true;
        limitLat = l.getLatitude();
        limitLon = l.getLongitude();
        limitAt = now;
        final String url = OVERPASS + android.net.Uri.encode(SpeedLimit.query(limitLat, limitLon));
        new Thread(new Runnable() {
            @Override public void run() {
                SpeedLimit.Result r = null;
                try {
                    r = SpeedLimit.pick(fetchWays(url));
                } catch (Exception e) {
                    Health.event("LIMIT failed " + e.getClass().getSimpleName());
                }
                final SpeedLimit.Result result = r;
                handler.post(new Runnable() {
                    @Override public void run() {
                        limitBusy = false;
                        if (result == null) return;   // 失敗したら、前の値のまま
                        showLimit(result);
                    }
                });
            }
        }, "speed-limit").start();
    }

    private static java.util.List<SpeedLimit.Way> fetchWays(String url) throws Exception {
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(10000);
        c.setRequestProperty("User-Agent", AGENT);
        try {
            if (c.getResponseCode() != 200) throw new java.io.IOException("HTTP " + c.getResponseCode());
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            try (java.io.InputStream in = c.getInputStream()) {
                byte[] b = new byte[8192];
                int n;
                while ((n = in.read(b)) > 0 && out.size() < 512 * 1024) out.write(b, 0, n);
            }
            org.json.JSONArray els = new org.json.JSONObject(out.toString("UTF-8")).optJSONArray("elements");
            java.util.List<SpeedLimit.Way> ways = new java.util.ArrayList<>();
            if (els != null) for (int i = 0; i < els.length(); i++) {
                org.json.JSONObject t = els.getJSONObject(i).optJSONObject("tags");
                if (t == null) continue;
                ways.add(new SpeedLimit.Way(t.optString("highway", null), t.optString("maxspeed", null),
                        t.optString("name", null)));
            }
            return ways;
        } finally {
            c.disconnect();
        }
    }

    @Override public void onProviderEnabled(String provider) { }

    @Override public void onProviderDisabled(String provider) {
        last = null;
        if (pane != null) pane.clearPosition();
    }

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
