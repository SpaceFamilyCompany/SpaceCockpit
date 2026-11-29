package dev.navi.dash;

import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;

/** 左右のスワイプでページを切り替える。縦の動きとタップは中の部品に渡す。 */
class Pager extends FrameLayout {
    interface Listener { void onPage(int index); }

    private final int slop;
    private Listener listener;
    private int current;
    private float downX, downY;
    private final java.util.List<Object[]> noSwipe = new java.util.ArrayList<>();
    private boolean blocked;

    Pager(Context context) {
        super(context);
        slop = ViewConfiguration.get(context).getScaledPagingTouchSlop();
    }

    void setListener(Listener l) { listener = l; }

    int current() { return current; }

    /** この部品の右側（上の部分を除く）で始まった操作では、ページを切り替えない。 */
    void setNoSwipe(View view, int rightWidth, int top) {
        noSwipe.add(new Object[] {view, rightWidth, top});
    }

    private boolean inNoSwipe(MotionEvent e) {
        for (Object[] area : noSwipe) {
            View v = (View) area[0];
            if (!v.isAttachedToWindow()) continue;
            int[] at = new int[2];
            v.getLocationOnScreen(at);
            float x = e.getRawX() - at[0], y = e.getRawY() - at[1];
            // 幅が負の値なら、部品全体を対象にする。
            int left = (Integer) area[1] < 0 ? 0 : v.getWidth() - (Integer) area[1];
            if (x >= left && y >= (Integer) area[2] && x < v.getWidth() && y < v.getHeight()) {
                return true;
            }
        }
        return false;
    }

    void show(int index, boolean animate) {
        if (getChildCount() == 0) return;
        current = Math.max(0, Math.min(index, getChildCount() - 1));
        settle(animate);
        if (listener != null) listener.onPage(current);
    }

    private void settle(boolean animate) {
        for (int i = 0; i < getChildCount(); i++) {
            View page = getChildAt(i);
            float x = (i - current) * (float) getWidth();
            page.animate().cancel();
            if (animate) page.animate().translationX(x).setDuration(180).start();
            else page.setTranslationX(x);
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        settle(false);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            downX = e.getX();
            downY = e.getY();
            blocked = inNoSwipe(e);
        } else if (!blocked && e.getActionMasked() == MotionEvent.ACTION_MOVE) {
            float dx = Math.abs(e.getX() - downX);
            return dx > slop && dx > 1.5f * Math.abs(e.getY() - downY);
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (blocked) return true;
        float dx = e.getX() - downX;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                return true;
            case MotionEvent.ACTION_MOVE:
                for (int i = 0; i < getChildCount(); i++) {
                    getChildAt(i).setTranslationX((i - current) * (float) getWidth() + dx);
                }
                return true;
            case MotionEvent.ACTION_UP:
                int step = Math.abs(dx) > getWidth() / 6f ? (dx < 0 ? 1 : -1) : 0;
                show(current + step, true);
                return true;
            case MotionEvent.ACTION_CANCEL:
                settle(true);
                return true;
            default:
                return true;
        }
    }
}
