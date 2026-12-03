package dev.navi.dash;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** 予定はすべて、テスト用に作ったもの。 */
public class IcsTest {
    static final ZoneId TOKYO = ZoneId.of("Asia/Tokyo");
    static int n;
    static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("NG " + name);
        n++;
        System.out.println("PASS " + name);
    }
    static List<Ics.Event> read(String body) throws IOException {
        return Ics.read(new BufferedReader(new StringReader("BEGIN:VCALENDAR\r\n" + body + "END:VCALENDAR\r\n")),
                LocalDate.of(2026, 11, 1), LocalDate.of(2027, 1, 1), TOKYO);
    }
    static String ev(String... lines) {
        return "BEGIN:VEVENT\r\nUID:a\r\nSUMMARY:x\r\n" + String.join("\r\n", lines) + "\r\nEND:VEVENT\r\n";
    }
    static String days(String... lines) throws IOException {
        StringBuilder b = new StringBuilder();
        for (Ics.Event e : read(ev(lines))) b.append(Instant.ofEpochMilli(e.start).atZone(TOKYO)
                .format(DateTimeFormatter.ofPattern("M/d "))); 
        return b.toString().trim();
    }
    static String at(long ms) {
        return Instant.ofEpochMilli(ms).atZone(TOKYO).format(DateTimeFormatter.ofPattern("M/d H:mm"));
    }
    public static void main(String[] a) throws Exception {
        Ics.Event e = read(ev("DTSTART:20261129T050000Z", "DTEND:20261129T060000Z")).get(0);
        check("UTCを日本時間にする", at(e.start).equals("11/29 14:00") && at(e.end).equals("11/29 15:00"));
        e = read(ev("DTSTART;TZID=America/New_York:20261201T090000", "DURATION:PT30M")).get(0);
        check("ほかの地域の時刻と、長さの指定", at(e.start).equals("12/1 23:00") && at(e.end).equals("12/1 23:30"));
        e = read(ev("DTSTART;VALUE=DATE:20261130", "DTEND;VALUE=DATE:20261202")).get(0);
        check("終日の予定", e.allDay && at(e.start).equals("11/30 0:00") && at(e.end).equals("12/2 0:00"));
        e = read("BEGIN:VEVENT\r\nDTSTART:20261129T050000Z\r\nSUMMARY:打ち合\r\n わせ\\, A\\;B\\nC\r\n"
                + "BEGIN:VALARM\r\nSUMMARY:だめ\r\nEND:VALARM\r\nEND:VEVENT\r\n").get(0);
        check("続きの行と記号を直し、通知の題名は使わない", e.title.equals("打ち合わせ, A;B C"));
        check("範囲の外と、取り消した予定は出さない", days("DTSTART:20261001T000000Z").isEmpty()
                && days("DTSTART:20261129T000000Z", "STATUS:CANCELLED").isEmpty());
        check("毎日・間隔・回数", days("DTSTART;VALUE=DATE:20261128", "RRULE:FREQ=DAILY;INTERVAL=2;COUNT=3").equals("11/28 11/30 12/2"));
        check("昔からの繰り返しでも、回数を最初から数える",
                days("DTSTART;VALUE=DATE:20261030", "RRULE:FREQ=DAILY;COUNT=4").equals("11/1 11/2"));
        check("隔週の月・水", days("DTSTART;VALUE=DATE:20261202", "RRULE:FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,WE;COUNT=4").equals("12/2 12/14 12/16 12/28"));
        check("終わりの日も含める", days("DTSTART;TZID=Asia/Tokyo:20261201T200000", "RRULE:FREQ=WEEKLY;UNTIL=20261215").equals("12/1 12/8 12/15"));
        check("第2火曜と、最後の金曜", days("DTSTART;VALUE=DATE:20261110", "RRULE:FREQ=MONTHLY;BYDAY=2TU").equals("11/10 12/8")
                && days("DTSTART;VALUE=DATE:20261127", "RRULE:FREQ=MONTHLY;BYDAY=-1FR").equals("11/27 12/25"));
        check("31日がない月は飛ばし、月末の指定は合わせる", days("DTSTART;VALUE=DATE:20261031", "RRULE:FREQ=MONTHLY").equals("12/31")
                && days("DTSTART;VALUE=DATE:20261031", "RRULE:FREQ=MONTHLY;BYMONTHDAY=-1").equals("11/30 12/31"));
        check("最後の平日", days("DTSTART;VALUE=DATE:20261130", "RRULE:FREQ=MONTHLY;BYDAY=MO,TU,WE,TH,FR;BYSETPOS=-1").equals("11/30 12/31"));
        check("毎年", days("DTSTART;VALUE=DATE:19901224", "RRULE:FREQ=YEARLY").equals("12/24"));
        check("除いた日は出さない", days("DTSTART;TZID=Asia/Tokyo:20261201T090000", "RRULE:FREQ=DAILY;COUNT=3",
                "EXDATE;TZID=Asia/Tokyo:20261202T090000").equals("12/1 12/3"));
        String rule = ev("DTSTART;TZID=Asia/Tokyo:20261201T090000", "RRULE:FREQ=DAILY;COUNT=3");
        List<Ics.Event> v = read(ev("RECURRENCE-ID;TZID=Asia/Tokyo:20261202T090000", "DTSTART;TZID=Asia/Tokyo:20261205T100000") + rule);
        check("1回だけ動かした予定（順番が逆でも）", v.size() == 3 && at(v.get(1).start).equals("12/3 9:00") && at(v.get(2).start).equals("12/5 10:00"));
        v = read(rule + ev("RECURRENCE-ID:20261202T000000Z", "DTSTART:20261202T000000Z", "STATUS:CANCELLED"));
        check("1回だけ取り消した予定", v.size() == 2);
        check("対応していない繰り返しは、最初の1回だけ", days("DTSTART:20261201T000000Z", "RRULE:FREQ=HOURLY").equals("12/1"));
        check("壊れた予定だけを飛ばす", read(ev("DTSTART:abc") + ev("DTSTART:20261201T000000Z", "RRULE:FREQ=DAILY;COUNT=x")
                + ev("DTSTART:20261203T000000Z")).size() == 1);
        boolean html = false, cut = false;
        try { Ics.read(new BufferedReader(new StringReader("<html>")), LocalDate.now(), LocalDate.now(), TOKYO); }
        catch (IOException x) { html = true; }
        try { Ics.read(new BufferedReader(new StringReader("BEGIN:VCALENDAR\r\n" + rule)), LocalDate.now(), LocalDate.now(), TOKYO); }
        catch (IOException x) { cut = true; }
        check("別の形式や、途中で切れたものは使わない", html && cut);
        System.out.println(n + "項目すべて合格");
    }
}
