package dev.navi.dash;

import android.content.Context;
import android.view.MotionEvent;
import android.widget.LinearLayout;

/** 自分の画面に触れたか、外側に触れたかを知らせる。外側の触れた場所や中身は使わない。 */
class OwnLayout extends LinearLayout {
    interface Listener {
        void onOwnDown(long downTime);
        void onOutside(long downTime);
        /** 画面の下の端（BOTTOM_DP）に触れたとき。カメラの上でも、メニューの列を出す。 */
        default void onBottomDown() { }
    }

    static final int BOTTOM_DP = 90;

    private final Listener listener;

    OwnLayout(Context context, Listener listener) {
        super(context);
        this.listener = listener;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
            listener.onOutside(e.getDownTime());
            return true;
        }
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            listener.onOwnDown(e.getDownTime());
            float bottom = getResources().getDisplayMetrics().heightPixels
                    - BOTTOM_DP * getResources().getDisplayMetrics().density;
            if (e.getRawY() >= bottom) listener.onBottomDown();
            // 専用機の管理画面の入り口（左上を3秒以内に7回）。
            if (CornerTaps.SHARED.down(e.getRawX(), e.getRawY(), e.getEventTime())) {
                AdminActivity.open(getContext());
            }
        }
        return super.dispatchTouchEvent(e);
    }
}
