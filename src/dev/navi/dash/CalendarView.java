package dev.navi.dash;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** 左に今月のカレンダー、右にこれからの予定のカード。動かさず、押しても何もしない。 */
class CalendarView extends View {
    private static final int PINK = 0xFFFF4FA3, MAX_CARDS = 4;
    private static final String[] WEEK = {"日", "月", "火", "水", "木", "金", "土"};
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("H:mm");
    private static final DateTimeFormatter DAY =
            DateTimeFormatter.ofPattern("M/d (E)", Locale.JAPAN);

    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shape = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final Typeface light = Typeface.create("sans-serif-light", Typeface.NORMAL);
    private final Skin skin;
    private final CalendarFeed feed;
    private final float d;

    CalendarView(Context context, Skin skin, CalendarFeed feed) {
        super(context);
        this.skin = skin;
        this.feed = feed;
        d = getResources().getDisplayMetrics().density;
        text.setFontFeatureSettings("tnum");
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), gap = 12 * d, split = w * 0.54f;
        card(c, 0, 0, split, h);
        month(c, 16 * d, 14 * d, split - 16 * d, h - 12 * d);
        cards(c, split + gap, 0, w, h);
    }

    private void card(Canvas c, float l, float t, float r, float b) {
        shape.setColor(skin.card);
        box.set(l, t, r, b);
        c.drawRoundRect(box, 20 * d, 20 * d, shape);
    }

    private void month(Canvas c, float l, float t, float r, float b) {
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = LocalDate.now(zone), first = today.withDayOfMonth(1);
        write(c, today.getYear() + "年 " + today.getMonthValue() + "月", l + 6 * d, t + 26 * d,
                26, skin.text, Paint.Align.LEFT, light);

        Set<LocalDate> busy = new HashSet<>();
        for (Ics.Event e : feed.events) {
            LocalDate day = date(e.start, zone), end = date(Math.max(e.start, e.end - 1), zone);
            for (int i = 0; i < 62 && !day.isAfter(end); i++, day = day.plusDays(1)) busy.add(day);
        }

        float cw = (r - l) / 7, top = t + 46 * d, head = 24 * d;
        for (int i = 0; i < 7; i++) {
            write(c, WEEK[i], l + cw * (i + 0.5f), top + 15 * d, 14, color(i, skin.sub),
                    Paint.Align.CENTER, Typeface.DEFAULT);
        }
        int offset = first.getDayOfWeek().getValue() % 7;
        int rows = (offset + first.lengthOfMonth() + 6) / 7;
        float ch = (b - top - head) / rows;
        for (int n = 1; n <= first.lengthOfMonth(); n++) {
            int i = offset + n - 1;
            float x = l + cw * (i % 7 + 0.5f), y = top + head + ch * (i / 7 + 0.45f);
            boolean now = n == today.getDayOfMonth();
            if (now) {
                shape.setColor(skin.accent);
                c.drawCircle(x, y, 18 * d, shape);
            }
            write(c, String.valueOf(n), x, y + 7 * d, 20,
                    now ? skin.top | 0xFF000000 : color(i % 7, skin.text),
                    Paint.Align.CENTER, Typeface.DEFAULT);
            if (busy.contains(first.withDayOfMonth(n))) {
                shape.setColor(PINK);
                c.drawCircle(x, y + 24 * d, 3 * d, shape);
            }
        }
    }

    private int color(int week, int normal) {
        return week == 0 ? PINK : week == 6 ? skin.accent : normal;
    }

    private void cards(Canvas c, float l, float t, float r, float b) {
        ZoneId zone = ZoneId.systemDefault();
        long now = System.currentTimeMillis();
        float note = 26 * d, gap = 10 * d, height = (b - t - note - gap * (MAX_CARDS - 1)) / MAX_CARDS;
        int count = 0;
        for (Ics.Event e : feed.events) {
            if (e.end <= now && e.start < now) continue;
            if (count == MAX_CARDS) break;
            float y = t + (height + gap) * count++;
            card(c, l, y, r, y + height);
            shape.setColor(e.start <= now ? PINK : skin.accent);
            box.set(l + 14 * d, y + 18 * d, l + 18 * d, y + height - 18 * d);
            c.drawRoundRect(box, 2 * d, 2 * d, shape);
            float x = l + 30 * d, middle = y + height / 2;
            write(c, label(e, zone, now), x, middle - 8 * d, 15, skin.sub,
                    Paint.Align.LEFT, Typeface.DEFAULT);
            text.setTextSize(21 * d);
            text.setTypeface(Typeface.DEFAULT);
            String title = TextUtils.ellipsize(e.title, text, r - x - 14 * d,
                    TextUtils.TruncateAt.END).toString();
            write(c, title, x, middle + 22 * d, 21, skin.text, Paint.Align.LEFT, Typeface.DEFAULT);
        }
        if (count == 0) {
            card(c, l, t, r, b - note);
            write(c, empty(), (l + r) / 2, (t + b - note) / 2 + 7 * d, 19, skin.text,
                    Paint.Align.CENTER, Typeface.DEFAULT);
        }
        write(c, status(zone), r - 6 * d, b - 5 * d, 12, skin.sub, Paint.Align.RIGHT,
                Typeface.DEFAULT);
    }

    private String empty() {
        switch (feed.state) {
            case NOT_LINKED: return "Googleカレンダーは未連携です";
            case LOADING: return "予定を読み込んでいます…";
            case FAILED: if (feed.updated == 0) return "予定を読めませんでした";
            default: return "来月末までの予定はありません";
        }
    }

    /** 古い予定を、今の予定だと思わせない。 */
    private String status(ZoneId zone) {
        if (feed.updated == 0) return "";
        String at = Instant.ofEpochMilli(feed.updated).atZone(zone).format(TIME);
        return feed.state == CalendarFeed.State.FAILED
                ? "更新できません（" + at + "の予定）" : at + " 更新";
    }

    private static String label(Ics.Event e, ZoneId zone, long now) {
        LocalDate today = date(now, zone), day = date(e.start, zone);
        // 前の日から続いている予定は、今日の予定として出す。
        if (day.isBefore(today)) return e.allDay ? "今日  終日" : "進行中  " + time(e.end, zone) + " まで";
        String name = day.equals(today) ? "今日" : day.equals(today.plusDays(1)) ? "明日" : day.format(DAY);
        if (e.allDay) return name + "  終日";
        return name + "  " + time(e.start, zone)
                + (e.end > e.start ? " – " + time(e.end, zone) : "");
    }

    private static LocalDate date(long ms, ZoneId zone) {
        return Instant.ofEpochMilli(ms).atZone(zone).toLocalDate();
    }

    private static String time(long ms, ZoneId zone) {
        return Instant.ofEpochMilli(ms).atZone(zone).format(TIME);
    }

    private void write(Canvas c, String s, float x, float y, float size, int color,
            Paint.Align align, Typeface face) {
        text.setTypeface(face);
        text.setTextSize(size * d);
        text.setColor(color);
        text.setTextAlign(align);
        c.drawText(s, x, y, text);
    }
}
