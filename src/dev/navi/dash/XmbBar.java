package dev.navi.dash;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * スペースダッシュボード（026）と同じ考え方のメニュー。下にアイコンの列を置き、左右で種類、
 * 上下で種類の中の項目を選ぶ。列は指に付いてきて、離すと近い種類に、ばねのように止まる。
 * 8秒さわらなければ下へしまい、下の取っ手か下の端をさわると戻る。
 */
class XmbBar extends FrameLayout {
    interface Category {
        /** 選んだとき。ページを切り替えるなど。 */
        void onSelect();
    }

    /**
     * メニューを自分の窓に入れて、画面のどこへでも動かす係（進化型クロスメディアバー、2026-12-03）。
     * 窓は、出ているときはバー（と項目）の大きさ、隠れているときは取っ手の大きさだけにする。
     * そうすると、ほかの場所のタッチ（放送局の再生ボタンなど）をふさがない。
     */
    interface Host {
        /** 隠れた・出た・項目が出た／消えたので、窓の大きさを合わせてほしい。 */
        void layoutChanged();
        /** 取っ手か ⋮⋮ をつかんで動かしている（画面の画素）。 */
        void dragBy(float dx, float dy);
        /** 動かし終わった。場所を覚えてほしい。 */
        void dragEnd();
    }

    private Host host;

    void setHost(Host host) { this.host = host; }

    boolean isHidden() { return hidden; }

    /** 今の種類に、上に出る項目があるか。 */
    boolean hasSubs() { return !hidden && at < items.size() && !items.get(at).isEmpty(); }

    static final int GRIP_W = 44;
    private final TextView grip;
    private float rawX, rawY;
    private boolean handleDrag;

    /** 選んでいる種類を、もう一度押したときの動き（設定を開くなど）。ないものは null。 */
    private final List<Runnable> again = new ArrayList<>();

    static final long IDLE_MS = 8000;
    private static final int BAR_H = 76, CAT_W = (int) XmbMath.STEP;
    private final float d;
    private final Skin skin;
    private final LinearLayout rail, subs;
    private final FrameLayout bar;
    /** 選んだ種類の後ろの枠。列は動かさず、この枠だけが、すべって移る。 */
    private final View pill;
    private final TextView peek;
    private final List<TextView> icons = new ArrayList<>(), names = new ArrayList<>();
    private final List<Category> actions = new ArrayList<>();
    private final List<List<TextView>> items = new ArrayList<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final PathInterpolator spring = new PathInterpolator(.22f, 1f, .36f, 1f);
    private int at, sub;
    /** 列を置く場所。右寄せか左寄せか、下か上か。設定で選ぶ。 */
    private boolean right = true, top;
    /** 8秒でしまうか。ハンドルで取っ手が隠れて戻せなくなったので、最初はしまわない。 */
    private boolean autoHide;

    void setAutoHide(boolean on) {
        autoHide = on;
        if (!on) wake();
    }
    private float startX, startY, offset;
    private boolean dragging, hidden;
    private long lastTouch = SystemClock.uptimeMillis();
    private final float[] sampleX = new float[5];
    private final long[] sampleT = new long[5];
    private int samples;
    private ValueAnimator moving;

    private final Runnable idle = new Runnable() {
        @Override public void run() {
            if (autoHide && !hidden && !dragging && SystemClock.uptimeMillis() - lastTouch >= IDLE_MS) sleep();
            handler.postDelayed(this, 1000);
        }
    };

    XmbBar(Context context, Skin skin) {
        super(context);
        this.skin = skin;
        d = getResources().getDisplayMetrics().density;
        subs = new LinearLayout(context);
        subs.setOrientation(LinearLayout.VERTICAL);
        // 項目も、選んだ種類の上（右下）に出す。
        LayoutParams sp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END);
        sp.bottomMargin = dp(BAR_H + 10);
        sp.rightMargin = dp(CAT_W + 16);
        addView(subs, sp);
        bar = new FrameLayout(context);
        GradientDrawable glass = new GradientDrawable();
        // 自分の窓になって、カメラや部品の上にも置けるので、後ろの文字が透けないように、ほぼ不透明にする。
        glass.setColor((skin.top & 0x00FFFFFF) | 0xF2000000);
        glass.setStroke(dp(1), (skin.text & 0x00FFFFFF) | 0x40000000);
        glass.setCornerRadius(dp(26));
        bar.setBackground(glass);
        bar.setClipChildren(true);
        pill = new View(context);
        GradientDrawable glow = new GradientDrawable();
        glow.setColor((skin.text & 0x00FFFFFF) | 0x26000000);
        glow.setStroke(dp(1), (skin.text & 0x00FFFFFF) | 0x50000000);
        glow.setCornerRadius(dp(22));
        pill.setBackground(glow);
        FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(0, dp(BAR_H - 8), Gravity.CENTER_VERTICAL);
        pl.leftMargin = dp(GRIP_W);
        bar.addView(pill, pl);
        rail = new LinearLayout(context);
        FrameLayout.LayoutParams rl = new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(BAR_H));
        rl.leftMargin = dp(GRIP_W);
        bar.addView(rail, rl);
        // 左の端の ⋮⋮ をつかむと、メニューごと画面のどこへでも動かせる。
        grip = new TextView(context);
        grip.setText("⋮⋮");
        grip.setTextSize(20);
        grip.setTextColor(skin.sub);
        grip.setGravity(Gravity.CENTER);
        grip.setContentDescription("メニューを動かす");
        bar.addView(grip, new FrameLayout.LayoutParams(dp(GRIP_W), dp(BAR_H), Gravity.START | Gravity.CENTER_VERTICAL));
        grip.setOnTouchListener(new OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) {
                if (host == null) return false;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        rawX = e.getRawX();
                        rawY = e.getRawY();
                        poke();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        host.dragBy(e.getRawX() - rawX, e.getRawY() - rawY);
                        rawX = e.getRawX();
                        rawY = e.getRawY();
                        lastTouch = SystemClock.uptimeMillis();
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        host.dragEnd();
                        poke();
                        return true;
                    default:
                        return true;
                }
            }
        });
        LayoutParams bp = new LayoutParams(LayoutParams.MATCH_PARENT, dp(BAR_H), Gravity.BOTTOM);
        bp.setMargins(dp(8), 0, dp(8), dp(6));
        addView(bar, bp);
        // 隠れている間は、文字のない細い線だけを出す。下の90dpのあたりのどこをタップしても出る。
        peek = new TextView(context);
        GradientDrawable tab = new GradientDrawable();
        tab.setColor(skin.accent);
        tab.setCornerRadius(dp(4));
        peek.setBackground(tab);
        peek.setAlpha(0.8f);
        peek.setGravity(Gravity.CENTER);
        peek.setVisibility(GONE);
        peek.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { wake(); }
        });
        LayoutParams kp = new LayoutParams(dp(96), dp(8), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        kp.setMargins(dp(24), dp(18), dp(24), dp(18));
        addView(peek, kp);
        // 下に重ねるだけで、上のページへのタッチは邪魔しない。
        setClipChildren(false);
    }

    /** 種類を足す。項目は、押すと動くもの。 */
    TextView[] add(String icon, String name, Category select, String... subNames) {
        LinearLayout cell = new LinearLayout(getContext());
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        TextView i = new TextView(getContext());
        i.setText(icon);
        i.setTextSize(22);
        i.setGravity(Gravity.CENTER);
        TextView n = new TextView(getContext());
        n.setText(name);
        n.setTextSize(11);
        n.setGravity(Gravity.CENTER);
        n.setSingleLine();
        cell.addView(i);
        cell.addView(n);
        final int index = icons.size();
        cell.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                // 選んでいる種類をもう一度押したら、その種類の動きをする（選ぶ→押す、の2回）。
                if (index == at && again.get(index) != null) {
                    poke();
                    again.get(index).run();
                } else {
                    select(index);
                }
            }
        });
        rail.addView(cell, new LinearLayout.LayoutParams(0, dp(BAR_H), 1f));
        // 列は枠より長いので、幅を決めておく（決めないと、枠の幅で切れる）。
        icons.add(i);
        names.add(n);
        actions.add(select);
        again.add(null);
        List<TextView> list = new ArrayList<>();
        for (String s : subNames) {
            TextView t = new TextView(getContext());
            t.setText(s);
            t.setTextSize(15);
            t.setMinHeight(dp(44));
            t.setGravity(Gravity.CENTER_VERTICAL);
            t.setPadding(dp(12), 0, dp(12), 0);
            list.add(t);
        }
        items.add(list);
        return list.toArray(new TextView[0]);
    }

    /** 項目を出さず、選んでからもう一度押すと動く種類を足す。 */
    void addAction(String icon, String name, Runnable open) {
        add(icon, name, new Category() { @Override public void onSelect() { } });
        again.set(again.size() - 1, open);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        handler.removeCallbacks(idle);
        handler.postDelayed(idle, 1000);
        bar.post(new Runnable() { @Override public void run() { place(0); paint(); } });
    }

    /** 列と項目と取っ手を、選んだ場所に置き直す。 */
    void setPlace(boolean right, boolean top) {
        this.right = right;
        this.top = top;
        int side = right ? Gravity.END : Gravity.START, edge = top ? Gravity.TOP : Gravity.BOTTOM;
        LayoutParams sp = (LayoutParams) subs.getLayoutParams();
        sp.gravity = edge | side;
        sp.setMargins(right ? 0 : dp(CAT_W + 16), top ? dp(BAR_H + 16) : 0,
                right ? dp(CAT_W + 16) : 0, top ? 0 : dp(BAR_H + 10));
        subs.setGravity(side);
        subs.setLayoutParams(sp);
        LayoutParams bp = (LayoutParams) bar.getLayoutParams();
        bp.gravity = edge;
        bp.setMargins(dp(8), top ? dp(6) : 0, dp(8), top ? 0 : dp(6));
        bar.setLayoutParams(bp);
        LayoutParams pp = (LayoutParams) peek.getLayoutParams();
        pp.gravity = edge | (host != null ? Gravity.CENTER_HORIZONTAL : side);
        peek.setLayoutParams(pp);
        if (hidden) bar.setTranslationY(hiddenY());
        bar.post(new Runnable() { @Override public void run() { place(0); paint(); } });
    }

    private float hiddenY() { return (top ? -1 : 1) * dp(BAR_H + 30); }

    @Override protected void onDetachedFromWindow() {
        handler.removeCallbacks(idle);
        super.onDetachedFromWindow();
    }

    int at() { return at; }

    /** 外からページを変えたときに、印だけ合わせる。 */
    void mark(int index) {
        at = Math.max(0, Math.min(icons.size() - 1, index));
        sub = 0;
        glide();
        paint();
    }

    void select(int index) {
        poke();
        mark(index);
        actions.get(at).onSelect();
    }

    private void paint() {
        for (int k = 0; k < icons.size(); k++) {
            boolean on = k == at;
            icons.get(k).setTextColor(on ? skin.accent : skin.sub);
            icons.get(k).animate().scaleX(on ? 1.3f : 1f).scaleY(on ? 1.3f : 1f)
                    .setDuration(450).setInterpolator(spring).start();
            names.get(k).setTextColor(on ? skin.text : skin.sub);
            names.get(k).setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
        subs.removeAllViews();
        List<TextView> list = items.get(at);
        for (int k = 0; k < list.size(); k++) {
            TextView t = list.get(k);
            boolean on = k == sub;
            GradientDrawable edge = new GradientDrawable();
            // 後ろの文字が透けて読みにくかったので、ほぼ不透明にする（2026-12-03）。
            edge.setColor(on ? (skin.top & 0x00FFFFFF) | 0xF5000000 : (skin.top & 0x00FFFFFF) | 0xE6000000);
            edge.setStroke(dp(on ? 2 : 1), on ? skin.accent : skin.sub);
            edge.setCornerRadius(dp(10));
            t.setBackground(edge);
            t.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            if (t.getCurrentTextColor() == skin.sub || t.getCurrentTextColor() == skin.text) {
                t.setTextColor(on ? skin.text : skin.sub);
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(4);
            if (t.getParent() != null) ((LinearLayout) t.getParent()).removeView(t);
            subs.addView(t, lp);
        }
        subs.setVisibility(hidden || list.isEmpty() ? GONE : VISIBLE);
        if (host != null && !hidden) host.layoutChanged();
    }

    /** 右寄せでは、選んだ種類が右から2番目に来る（運転席から押しやすい）。左寄せでは左から2番目。 */
    private float target() {
        return cellW() * at + dp(3);
    }

    /** 列は枠いっぱいに、種類を同じ幅で並べる。 */
    private float cellW() {
        return rail.getWidth() / (float) Math.max(1, icons.size());
    }

    private void place(float drag) {
        offset = drag;
        int w = Math.round(cellW()) - dp(6);
        if (w > 0 && pill.getLayoutParams().width != w) {
            pill.getLayoutParams().width = w;
            pill.requestLayout();
        }
        float x = target() + drag;
        pill.setTranslationX(Math.max(0, Math.min(rail.getWidth() - w, x)));
    }

    private void glide() {
        if (moving != null) moving.cancel();
        moving = ValueAnimator.ofFloat(pill.getTranslationX(), target());
        moving.setDuration(550);
        moving.setInterpolator(spring);
        moving.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                pill.setTranslationX((Float) a.getAnimatedValue());
            }
        });
        moving.start();
        offset = 0;
    }

    private void step(int delta) {
        List<TextView> list = items.get(at);
        if (list.isEmpty()) return;
        sub = Math.max(0, Math.min(list.size() - 1, sub + delta));
        paint();
    }

    void poke() {
        lastTouch = SystemClock.uptimeMillis();
        if (hidden) wake();
    }

    private void sleep() {
        hidden = true;
        bar.animate().translationY(hiddenY()).alpha(0f).setDuration(400)
                .setInterpolator(spring).start();
        subs.setVisibility(GONE);
        peek.setVisibility(VISIBLE);
        // 隠れ終わってから、窓を取っ手の大きさに縮める。
        if (host != null) handler.postDelayed(new Runnable() {
            @Override public void run() { if (hidden) host.layoutChanged(); }
        }, 420);
    }

    void wake() {
        lastTouch = SystemClock.uptimeMillis();
        if (!hidden) return;
        hidden = false;
        // 先に窓を広げてから、浮き上がらせる。
        if (host != null) host.layoutChanged();
        bar.animate().translationY(0).alpha(1f).setDuration(400).setInterpolator(spring).start();
        peek.setVisibility(GONE);
        paint();
    }

    /** バーと項目の上だけで受ける。上のページへのタッチは、そのまま下へ通す。 */
    private boolean mine(MotionEvent e) {
        // 自分の窓にいるときは、窓がバーや取っ手の大きさなので、全部自分のもの。
        if (host != null) return true;
        float y = e.getY();
        if (hidden) return top ? y < dp(90) : y > getHeight() - dp(90);
        if (onBar(y)) return true;
        return subs.getVisibility() == VISIBLE && y > subs.getTop() && y < subs.getBottom()
                && e.getX() > subs.getLeft() && e.getX() < subs.getRight();
    }

    private boolean onBar(float y) {
        return y > bar.getTop() - dp(4) && y < bar.getBottom() + dp(4);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN && !mine(e)) return false;
        return super.dispatchTouchEvent(e);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                startX = e.getX();
                startY = e.getY();
                dragging = false;
                samples = 0;
                record(e);
                // 取っ手だけのときは、こちらで受けて、押したら出す・つかんだら動かす。
                if (hidden && host != null) {
                    rawX = e.getRawX();
                    rawY = e.getRawY();
                    handleDrag = false;
                    return true;
                }
                poke();
                return false;
            case MotionEvent.ACTION_MOVE:
                float dx = e.getX() - startX, dy = e.getY() - startY;
                // 列の上で横に動かしたら、指に付いてくる。項目の上の縦の動きは、項目を送る。
                if (Math.abs(dx) > 6 * d && Math.abs(dx) > Math.abs(dy) && onBar(e.getY())) {
                    dragging = true;
                    if (moving != null) moving.cancel();
                    return true;
                }
                return Math.abs(dy) > 12 * d && Math.abs(dy) > Math.abs(dx);
            default:
                return false;
        }
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (hidden && host != null) return handleTouch(e);
        float dx = e.getX() - startX, dy = e.getY() - startY;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                startX = e.getX();
                startY = e.getY();
                if (hidden) wake();
                return true;
            case MotionEvent.ACTION_MOVE:
                record(e);
                if (!dragging && Math.abs(dx) > 6 * d && Math.abs(dx) > Math.abs(dy)) dragging = true;
                // 枠が指に付いてくる。端より先は、ゴムのように重くする。
                if (dragging) place(-XmbMath.rubber(at, icons.size(), -dx / d) * d);
                return true;
            case MotionEvent.ACTION_UP:
                poke();
                if (dragging) {
                    dragging = false;
                    int n = XmbMath.steps(at, icons.size(), -dx / d, -speed(), cellW() / d);
                    select(at + n);
                } else {
                    int s = XmbMath.swipe(dx / d, dy / d);
                    // 枠を動かす向きと同じ。右へはらうと右の種類へ。
                    if (s == 1 || s == -1) select(at - s);
                    else if (s != 0) step(s > 0 ? 1 : -1);
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (dragging) {
                    dragging = false;
                    glide();
                }
                return true;
            default:
                return true;
        }
    }

    /** 取っ手：押したら出す。10dp以上動かしたら、メニューの場所ごと動かす。 */
    private boolean handleTouch(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                rawX = e.getRawX();
                rawY = e.getRawY();
                startX = rawX;
                startY = rawY;
                handleDrag = false;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!handleDrag && Math.hypot(e.getRawX() - startX, e.getRawY() - startY) < 10 * d) return true;
                handleDrag = true;
                host.dragBy(e.getRawX() - rawX, e.getRawY() - rawY);
                rawX = e.getRawX();
                rawY = e.getRawY();
                return true;
            case MotionEvent.ACTION_UP:
                if (handleDrag) host.dragEnd();
                else wake();
                handleDrag = false;
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (handleDrag) host.dragEnd();
                handleDrag = false;
                return true;
            default:
                return true;
        }
    }

    private void record(MotionEvent e) {
        if (samples == sampleX.length) {
            System.arraycopy(sampleX, 1, sampleX, 0, samples - 1);
            System.arraycopy(sampleT, 1, sampleT, 0, samples - 1);
            samples--;
        }
        sampleX[samples] = e.getX();
        sampleT[samples++] = e.getEventTime();
    }

    /** 離す直前の速さ（dp/ms）。 */
    private float speed() {
        if (samples < 2 || sampleT[samples - 1] <= sampleT[0]) return 0;
        return (sampleX[samples - 1] - sampleX[0]) / d / (sampleT[samples - 1] - sampleT[0]);
    }

    private int dp(float v) { return Math.round(v * d); }
}
