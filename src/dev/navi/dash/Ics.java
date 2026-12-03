package dev.navi.dash;

import java.io.BufferedReader;
import java.io.IOException;
import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * iCal 形式の予定を読む。使うのは題名と日時だけで、場所・参加者・説明は残さない。
 * 繰り返しは、日・週・月・年ごとに対応する。時間ごとなど、対応していない形は最初の1回だけ出す。
 */
final class Ics {
    static class Event {
        final String title;
        /** ミリ秒。終日の予定は、その日の0時から、最後の日の次の0時まで。 */
        final long start, end;
        final boolean allDay;

        Event(String title, long start, long end, boolean allDay) {
            this.title = title;
            this.start = start;
            this.end = end;
            this.allDay = allDay;
        }
    }

    private static class Prop {
        final String params, value;
        Prop(String params, String value) { this.params = params; this.value = value; }
    }

    /** 日時。終日なら time は0時で、zone は表示する地域。 */
    private static class When {
        final LocalDateTime local;
        final ZoneId zone;
        final boolean allDay;
        When(LocalDateTime local, ZoneId zone, boolean allDay) {
            this.local = local;
            this.zone = zone;
            this.allDay = allDay;
        }
        long ms() { return local.atZone(zone).toInstant().toEpochMilli(); }
    }

    private static class Master {
        String uid, title, rule;
        When start;
        long length;
        int days;
        final Set<Long> except = new HashSet<>();
    }

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss");
    private static final List<String> WEEK = Arrays.asList("MO", "TU", "WE", "TH", "FR", "SA", "SU");

    private final ZoneId zone;
    private final long from, to;
    private final LocalDate last;
    private final List<Event> out = new ArrayList<>();
    private final List<Master> masters = new ArrayList<>();
    private final Set<String> replaced = new HashSet<>();

    private Ics(LocalDate first, LocalDate last, ZoneId zone) {
        this.zone = zone;
        this.last = last;
        from = first.atStartOfDay(zone).toInstant().toEpochMilli();
        to = last.atStartOfDay(zone).toInstant().toEpochMilli();
    }

    /** first から last の前日までにかかる予定を、早い順に返す。 */
    static List<Event> read(BufferedReader in, LocalDate first, LocalDate last, ZoneId zone)
            throws IOException {
        Ics ics = new Ics(first, last, zone);
        ics.parse(in);
        for (Master m : ics.masters) ics.expand(m);
        Collections.sort(ics.out, new Comparator<Event>() {
            @Override public int compare(Event a, Event b) {
                int c = Long.compare(a.start, b.start);
                return c != 0 ? c : Long.compare(a.end, b.end);
            }
        });
        return ics.out;
    }

    private void parse(BufferedReader in) throws IOException {
        Map<String, Prop> event = null;
        List<Prop> except = new ArrayList<>();
        int nested = 0;
        boolean ended = false;
        String next = in.readLine();
        if (next == null || !next.replace("﻿", "").startsWith("BEGIN:VCALENDAR")) {
            throw new IOException("iCal 形式ではありません");
        }
        while (next != null) {
            // 長い行は、次の行の頭に空白を付けて続く。
            StringBuilder text = new StringBuilder(next);
            while ((next = in.readLine()) != null
                    && (next.startsWith(" ") || next.startsWith("\t"))) {
                text.append(next, 1, next.length());
            }
            String line = text.toString();
            if (line.equals("END:VCALENDAR")) ended = true;
            if (line.equals("BEGIN:VEVENT")) {
                event = new HashMap<>();
                except.clear();
                nested = 0;
            } else if (event == null) {
                continue;
            } else if (line.equals("END:VEVENT")) {
                try {
                    add(event, except);
                } catch (DateTimeException | ArithmeticException | IllegalArgumentException e) {
                    // 読めない予定だけを飛ばす。
                }
                event = null;
            } else if (line.startsWith("BEGIN:")) {
                nested++;
            } else if (line.startsWith("END:")) {
                nested--;
            } else if (nested == 0) {
                int colon = colon(line);
                if (colon < 0) continue;
                String head = line.substring(0, colon);
                int semi = head.indexOf(';');
                String name = semi < 0 ? head : head.substring(0, semi);
                Prop p = new Prop(semi < 0 ? "" : head.substring(semi), line.substring(colon + 1));
                if (name.equals("EXDATE")) except.add(p);
                else if (name.matches("UID|SUMMARY|DTSTART|DTEND|DURATION|RRULE|RECURRENCE-ID|STATUS")) {
                    event.put(name, p);
                }
            }
        }
        // 途中で切れたものを、全部の予定だと思わせない。
        if (!ended) throw new IOException("途中で切れています");
    }

    /** 引用符の外にある、最初のコロン。 */
    private static int colon(String line) {
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') quoted = !quoted;
            if (c == ':' && !quoted) return i;
        }
        return -1;
    }

    private void add(Map<String, Prop> e, List<Prop> except) {
        Prop startProp = e.get("DTSTART");
        if (startProp == null) return;
        Master m = new Master();
        m.uid = e.containsKey("UID") ? e.get("UID").value : "";
        Prop id = e.get("RECURRENCE-ID");
        // 繰り返しのうち、1回だけ変更・取り消しされた予定。元の回は出さない。
        if (id != null) replaced.add(m.uid + "|" + when(id.params, id.value).ms());
        if (e.containsKey("STATUS") && e.get("STATUS").value.equals("CANCELLED")) return;
        m.title = e.containsKey("SUMMARY") ? unescape(e.get("SUMMARY").value) : "";
        if (m.title.isEmpty()) m.title = "（題名なし）";
        m.start = when(startProp.params, startProp.value);
        Prop end = e.get("DTEND");
        if (m.start.allDay) {
            m.days = end == null ? 1 : (int) Math.max(1, ChronoUnit.DAYS.between(
                    m.start.local.toLocalDate(), when(end.params, end.value).local.toLocalDate()));
        } else if (end != null) {
            m.length = Math.max(0, when(end.params, end.value).ms() - m.start.ms());
        } else if (e.containsKey("DURATION")) {
            m.length = Math.max(0, Duration.parse(e.get("DURATION").value).toMillis());
        }
        if (id == null && e.containsKey("RRULE")) {
            m.rule = e.get("RRULE").value;
            for (Prop p : except) {
                for (String v : p.value.split(",")) m.except.add(when(p.params, v).ms());
            }
            masters.add(m);
        } else {
            emit(m, m.start.local);
        }
    }

    private When when(String params, String value) {
        if (value.length() == 8) {
            return new When(LocalDate.parse(value, DAY).atStartOfDay(), zone, true);
        }
        if (value.endsWith("Z")) {
            return new When(LocalDateTime.parse(value.substring(0, value.length() - 1), TIME),
                    ZoneOffset.UTC, false);
        }
        ZoneId z = zone;
        for (String p : params.split(";")) {
            if (!p.startsWith("TZID=")) continue;
            try {
                z = ZoneId.of(p.substring(5).replace("\"", ""));
            } catch (DateTimeException ex) {
                // 知らない地域の名前なら、表示する地域の時刻とみなす。
            }
        }
        return new When(LocalDateTime.parse(value, TIME), z, false);
    }

    private static String unescape(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                c = s.charAt(++i);
                if (c == 'n' || c == 'N') c = ' ';
            }
            b.append(c);
        }
        return b.toString().trim();
    }

    private void emit(Master m, LocalDateTime at) {
        long start = new When(at, m.start.zone, m.start.allDay).ms();
        long end = m.start.allDay
                ? new When(at.plusDays(m.days), m.start.zone, true).ms() : start + m.length;
        if (start < to && (end > from || start >= from)) {
            out.add(new Event(m.title, start, end, m.start.allDay));
        }
    }

    // ---- 繰り返し ----

    private void expand(Master m) {
        Map<String, String> r = new HashMap<>();
        for (String part : m.rule.split(";")) {
            int eq = part.indexOf('=');
            if (eq > 0) r.put(part.substring(0, eq), part.substring(eq + 1));
        }
        LocalDate first = m.start.local.toLocalDate();
        LocalTime time = m.start.local.toLocalTime();
        long until = Long.MAX_VALUE;
        int interval, count;
        try {
            interval = Math.max(1, Integer.parseInt(r.getOrDefault("INTERVAL", "1")));
            count = Integer.parseInt(r.getOrDefault("COUNT", String.valueOf(Integer.MAX_VALUE)));
            if (r.containsKey("UNTIL")) {
                When u = when("", r.get("UNTIL"));
                // 日付だけなら、その日の終わりまで。
                until = u.allDay ? u.local.plusDays(1).atZone(m.start.zone).toInstant()
                        .toEpochMilli() - 1 : u.ms();
            }
            int found = 0;
            // 地域の違いで日付がずれても漏らさないように、1日多く調べる。
            for (LocalDate day = first; !day.isAfter(last.plusDays(1)) && found < count;
                    day = day.plusDays(1)) {
                if (!day.equals(first) && !matches(r, first, day, interval)) continue;
                found++;
                LocalDateTime at = day.atTime(time);
                long ms = new When(at, m.start.zone, m.start.allDay).ms();
                if (ms > until) break;
                if (m.except.contains(ms) || replaced.contains(m.uid + "|" + ms)) continue;
                emit(m, at);
            }
        } catch (DateTimeException | IllegalArgumentException e) {
            // 読めない繰り返しの予定だけを飛ばす。
        }
    }

    private static boolean matches(Map<String, String> r, LocalDate first, LocalDate day,
            int interval) {
        if (r.containsKey("BYMONTH")
                && !Arrays.asList(r.get("BYMONTH").split(",")).contains("" + day.getMonthValue())) {
            return false;
        }
        String byDay = r.get("BYDAY");
        String week = WEEK.get(day.getDayOfWeek().getValue() - 1);
        switch (r.getOrDefault("FREQ", "")) {
            case "DAILY":
                return ChronoUnit.DAYS.between(first, day) % interval == 0
                        && (byDay == null || Arrays.asList(byDay.split(",")).contains(week));
            case "WEEKLY": {
                int w = Math.max(0, WEEK.indexOf(r.getOrDefault("WKST", "MO")));
                DayOfWeek begin = DayOfWeek.of(w + 1);
                long weeks = ChronoUnit.WEEKS.between(weekStart(first, begin), weekStart(day, begin));
                return weeks % interval == 0 && (byDay == null
                        ? day.getDayOfWeek() == first.getDayOfWeek()
                        : Arrays.asList(byDay.split(",")).contains(week));
            }
            case "MONTHLY":
                return ChronoUnit.MONTHS.between(YearMonth.from(first), YearMonth.from(day))
                        % interval == 0 && inMonth(r, first, day);
            case "YEARLY":
                return (day.getYear() - first.getYear()) % interval == 0
                        && (r.containsKey("BYMONTH") || day.getMonth() == first.getMonth())
                        && inMonth(r, first, day);
            default:
                return false;
        }
    }

    private static LocalDate weekStart(LocalDate day, DayOfWeek begin) {
        return day.minusDays(Math.floorMod(day.getDayOfWeek().getValue() - begin.getValue(), 7));
    }

    private static boolean inMonth(Map<String, String> r, LocalDate first, LocalDate day) {
        if (!candidate(r, first, day)) return false;
        if (!r.containsKey("BYSETPOS")) return true;
        List<LocalDate> all = new ArrayList<>();
        YearMonth month = YearMonth.from(day);
        for (int i = 1; i <= month.lengthOfMonth(); i++) {
            if (candidate(r, first, month.atDay(i))) all.add(month.atDay(i));
        }
        int place = all.indexOf(day);
        for (String s : r.get("BYSETPOS").split(",")) {
            int n = Integer.parseInt(s);
            if (place == (n > 0 ? n - 1 : all.size() + n)) return true;
        }
        return false;
    }

    private static boolean candidate(Map<String, String> r, LocalDate first, LocalDate day) {
        int length = day.lengthOfMonth(), date = day.getDayOfMonth();
        String byDate = r.get("BYMONTHDAY"), byDay = r.get("BYDAY");
        if (byDate != null) {
            boolean hit = false;
            for (String s : byDate.split(",")) {
                int n = Integer.parseInt(s);
                hit |= date == (n > 0 ? n : length + 1 + n);
            }
            if (!hit) return false;
        }
        if (byDay == null) return byDate != null || date == first.getDayOfMonth();
        String week = WEEK.get(day.getDayOfWeek().getValue() - 1);
        for (String s : byDay.split(",")) {
            if (!s.endsWith(week)) continue;
            String order = s.substring(0, s.length() - 2);
            if (order.isEmpty()) return true;
            int n = Integer.parseInt(order);
            if (n > 0 ? (date - 1) / 7 + 1 == n : (length - date) / 7 + 1 == -n) return true;
        }
        return false;
    }
}
