package dev.navi.dash;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.Gravity;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;

/**
 * 単体版（CarPlay を使わない全画面）の土台。背景と、カレンダー・予定のカードを出す。
 * 左の画面とカメラは OverlayService が上に重ね、この画面が見えている間だけ出す。
 */
public class SoloActivity extends Activity {
    private static SoloActivity current;

    private static final long REDRAW_MS = 30000;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable redraw = new Runnable() {
        @Override public void run() {
            // 日付が変わったときと、終わった予定を消すため。
            calendar.invalidate();
            handler.postDelayed(this, REDRAW_MS);
        }
    };
    private CalendarFeed feed;
    private CalendarView calendar;

    /** 単体版を閉じる。画面のスレッドで呼ぶ。 */
    static void close() {
        if (current != null) current.finishAndRemoveTask();
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        current = this;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        int index = getSharedPreferences("dash", MODE_PRIVATE).getInt("skin", 0);
        Skin skin = Skin.ALL[index >= 0 && index < Skin.ALL.length ? index : 0];

        FrameLayout root = new FrameLayout(this);
        root.setBackground(skin.background());
        feed = new CalendarFeed(this, new CalendarFeed.Listener() {
            @Override public void onCalendar() { if (calendar != null) calendar.invalidate(); }
        });
        calendar = new CalendarView(this, skin, feed);
        // カメラと同じ場所。カメラを出すと、その後ろに隠れる。
        root.addView(calendar, calendarPlace());
        setContentView(root);

        getWindow().setDecorFitsSystemWindows(false);
        WindowInsetsController bars = root.getWindowInsetsController();
        if (bars != null) {
            bars.hide(WindowInsets.Type.systemBars());
            bars.setSystemBarsBehavior(
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    /** カメラと同じ場所（設定で左右を入れ替えたときも合わせる）。 */
    private FrameLayout.LayoutParams calendarPlace() {
        int[] r = OverlayService.soloCamera(getSharedPreferences("dash", MODE_PRIVATE));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(r[2], r[3], Gravity.TOP | Gravity.LEFT);
        lp.leftMargin = r[0];
        lp.topMargin = r[1];
        return lp;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN
                && CornerTaps.SHARED.down(e.getRawX(), e.getRawY(), e.getEventTime())) {
            AdminActivity.open(this);
        }
        return super.dispatchTouchEvent(e);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 専用機：端末管理者なら、PINを決めてから固定する。固定を外しているときは固定しない。
        Kiosk kiosk = new Kiosk(this);
        if (!kiosk.isOwner()) return;
        kiosk.apply();
        if (!kiosk.hasPin()) {
            startActivity(new Intent(this, AdminActivity.class).putExtra(AdminActivity.SETUP, true));
            return;
        }
        if (kiosk.shouldLock() && !Kiosk.locked(this)) {
            try {
                startLockTask();
                Health.event("KIOSK lock");
            } catch (RuntimeException e) {
                Health.event("KIOSK lock failed " + e.getClass().getSimpleName());
            }
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (calendar != null) calendar.setLayoutParams(calendarPlace());
        if (!Settings.canDrawOverlays(this)) {
            // 許可の案内は、CarPlay版と同じ入り口に任せる。
            startActivity(new Intent(this, SideActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            finish();
            return;
        }
        feed.start();
        handler.post(redraw);
        OverlayService.soloVisible(true);
        startForegroundService(new Intent(this, OverlayService.class).setAction(OverlayService.SOLO));
    }

    @Override
    protected void onStop() {
        // ほかの画面や CarPlay の上に、重ねた画面を残さない。録画は続ける。
        OverlayService.soloVisible(false);
        feed.stop();
        handler.removeCallbacks(redraw);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (current == this) current = null;
        feed.close();
        super.onDestroy();
    }
}
