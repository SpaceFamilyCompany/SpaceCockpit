package dev.navi.dash;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Debug;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FilenameFilter;
import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

/**
 * 重くなった原因と、落ちた原因を調べるための記録。ナビの中だけに残し、送信しない。
 * 位置、速度、通話の状態、映像は記録しない。
 */
final class Health {
    private static final long PING_MS = 2000, REPORT_MS = 30000;
    private static final long MAX_LOG = 1 << 20;
    private static final int MAX_TRACE = 256 << 10, KEEP_TRACES = 5;

    private static Health instance;

    private final Context context;
    private final File dir;
    private final FlightLog log;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Handler worker;
    private final int cores = Runtime.getRuntime().availableProcessors();

    /** 画面のスレッドが書き、記録用のスレッドが読む。 */
    private volatile long answered;
    private volatile long maxLag;
    private volatile String state = "";
    private volatile Supplier<String> source;

    // ここから下は、記録用のスレッドだけで使う。
    private long asked, reported, cpuBefore;
    private boolean stuck;
    private boolean tempSearched;
    private String tempPath;
    private final CpuLoad load = new CpuLoad();

    /** カメラのHUDと、熱の判断に使う値。読めない値は -1。 */
    static final class Vitals {
        static final Vitals NONE = new Vitals(-1, -1, 0);
        /** 本体全体のCPU使用率（%）。 */
        final int cpu;
        /** 本体のチップの温度（度）。 */
        final int temp;
        final long at;

        Vitals(int cpu, int temp, long at) {
            this.cpu = cpu;
            this.temp = temp;
            this.at = at;
        }
    }

    private volatile Vitals vitals = Vitals.NONE;

    /** アプリが始まるときに1回だけ呼ぶ。 */
    static synchronized void start(Context context) {
        if (instance != null) return;
        instance = new Health(context.getApplicationContext());
        instance.begin();
    }

    /** できごとを残す。書き込みは別のスレッドで行い、画面を待たせない。 */
    static void event(String text) {
        final Health h = instance;
        if (h == null) return;
        final String line = stamp() + " " + text;
        h.worker.post(new Runnable() {
            @Override public void run() { h.log.write(line); }
        });
    }

    static void error(String where, Throwable e) {
        event("ERROR " + where + "\n" + Log.getStackTraceString(e));
    }

    /** 今の状態を返すもの。画面のスレッドで呼ぶ。使い終わったら null にする。 */
    static void source(Supplier<String> source) {
        Health h = instance;
        if (h == null) return;
        h.source = source;
        if (source == null) h.state = "";
    }

    /**
     * 2秒ごとに測った値。古くなった値は、今の値として返さない。
     * 本体のアクセス制限（SELinux）が有効な機種では、読めずに -1 になる。
     */
    static Vitals vitals() {
        Health h = instance;
        if (h == null) return Vitals.NONE;
        Vitals v = h.vitals;
        return SystemClock.elapsedRealtime() - v.at > 10000 ? Vitals.NONE : v;
    }

    private int clock() {
        long sum = 0;
        int count = 0;
        for (int i = 0; i < cores; i++) {
            String base = "/sys/devices/system/cpu/cpu" + i + "/cpufreq/";
            long cur = number(first(base + "scaling_cur_freq"));
            long max = number(first(base + "cpuinfo_max_freq"));
            if (cur < 0 || max <= 0) continue;
            sum += cur * 100 / max;
            count++;
        }
        return count == 0 ? -1 : (int) (sum / count);
    }

    private static long number(String text) {
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private Health(Context context) {
        this.context = context;
        File base = context.getExternalFilesDir("log");
        dir = base != null ? base : new File(context.getFilesDir(), "log");
        dir.mkdirs();
        log = new FlightLog(dir, MAX_LOG);
        HandlerThread thread = new HandlerThread("health", Process.THREAD_PRIORITY_BACKGROUND);
        thread.start();
        worker = new Handler(thread.getLooper());
    }

    private void begin() {
        final Thread.UncaughtExceptionHandler next = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) {
                try {
                    // すぐに終わるので、ここだけはその場で書く。
                    log.write(stamp() + " CRASH thread=" + t.getName() + " " + state
                            + "\n" + Log.getStackTraceString(e));
                } catch (Throwable ignored) {
                    // メモリ不足などで書けなくても、本来の処理を続ける。
                }
                if (next != null) next.uncaughtException(t, e);
            }
        });
        event("START pid=" + Process.myPid() + " version=" + version());
        worker.post(new Runnable() {
            @Override public void run() {
                try {
                    exits();
                } catch (RuntimeException e) {
                    log.write(stamp() + " exit-info failed " + e);
                }
                cpuBefore = Process.getElapsedCpuTime();
                reported = SystemClock.elapsedRealtime();
                ping();
            }
        });
    }

    private String version() {
        try {
            return context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return "?";
        }
    }

    private static String stamp() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(new Date());
    }

    // ---- 前に終わった理由 ----

    /** Android が覚えている、前に終わった理由。このログを入れる前の分も、残っていれば読める。 */
    private void exits() {
        SharedPreferences prefs = context.getSharedPreferences("health", Context.MODE_PRIVATE);
        long seen = prefs.getLong("exit_seen", 0), latest = seen;
        List<ApplicationExitInfo> list = context.getSystemService(ActivityManager.class)
                .getHistoricalProcessExitReasons(context.getPackageName(), 0, 0);
        // 新しい順に届くので、古い順に書く。
        for (int i = list.size() - 1; i >= 0; i--) {
            ApplicationExitInfo x = list.get(i);
            long at = x.getTimestamp();
            if (at <= seen) continue;
            latest = Math.max(latest, at);
            log.write(stamp() + " EXIT at="
                    + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date(at))
                    + " process=" + x.getProcessName() + " reason=" + x.getReason()
                    + " status=" + x.getStatus() + " importance=" + x.getImportance()
                    + " pssMb=" + (x.getPss() >> 10) + " rssMb=" + (x.getRss() >> 10)
                    + " what=" + x.getDescription());
            if (x.getReason() == ApplicationExitInfo.REASON_ANR) trace(x, ".txt");
            if (x.getReason() == ApplicationExitInfo.REASON_CRASH_NATIVE) trace(x, ".pb");
        }
        prefs.edit().putLong("exit_seen", latest).apply();
        prune();
    }

    private void trace(ApplicationExitInfo x, String type) {
        try (InputStream in = x.getTraceInputStream()) {
            if (in == null) return;
            File file = new File(dir, "exit-" + x.getTimestamp() + type);
            try (FileOutputStream out = new FileOutputStream(file)) {
                byte[] part = new byte[8192];
                int left = MAX_TRACE;
                for (int n; left > 0 && (n = in.read(part, 0, Math.min(part.length, left))) > 0; ) {
                    out.write(part, 0, n);
                    left -= n;
                }
            }
        } catch (IOException e) {
            log.write(stamp() + " trace failed " + e);
        }
    }

    private void prune() {
        File[] files = dir.listFiles(new FilenameFilter() {
            @Override public boolean accept(File d, String name) {
                return name.matches("exit-\\d+\\.(txt|pb)");
            }
        });
        if (files == null) return;
        // 名前に時刻が入っているので、名前の順が古い順になる。
        Arrays.sort(files);
        for (int i = 0; i < files.length - KEEP_TRACES; i++) files[i].delete();
    }

    // ---- 今の様子 ----

    private void ping() {
        long now = SystemClock.elapsedRealtime();
        vitals = new Vitals(load.next(first("/proc/stat")), temperature(), now);
        if (asked != 0 && answered < asked) {
            // 画面のスレッドが、前の確認にまだ答えていない。固まった場所を1回だけ残す。
            if (!stuck) {
                stuck = true;
                StringBuilder text = new StringBuilder(stamp() + " STUCK ms=" + (now - asked)
                        + " " + state);
                for (StackTraceElement e : Looper.getMainLooper().getThread().getStackTrace()) {
                    text.append("\n\tat ").append(e);
                }
                log.write(text.toString());
            }
        } else {
            if (stuck) log.write(stamp() + " UNSTUCK ms=" + (answered - asked));
            stuck = false;
            final long at = now;
            asked = at;
            main.post(new Runnable() {
                @Override public void run() {
                    long done = SystemClock.elapsedRealtime();
                    maxLag = Math.max(maxLag, done - at);
                    Supplier<String> s = source;
                    if (s != null) state = s.get();
                    answered = done;
                }
            });
        }
        if (now - reported >= REPORT_MS) {
            try {
                report(now);
            } catch (RuntimeException e) {
                log.write(stamp() + " report failed " + e);
            }
            reported = now;
        }
        worker.postDelayed(new Runnable() {
            @Override public void run() { ping(); }
        }, PING_MS);
    }

    private void report(long now) {
        long cpu = Process.getElapsedCpuTime();
        long percent = (cpu - cpuBefore) * 100 / Math.max(1, now - reported) / cores;
        cpuBefore = cpu;
        long lag = maxLag;
        maxLag = 0;
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        context.getSystemService(ActivityManager.class).getMemoryInfo(memory);
        PowerManager power = context.getSystemService(PowerManager.class);
        Runtime java = Runtime.getRuntime();
        log.write(stamp() + " HEALTH cpu=" + vitals.cpu + "% app=" + percent + "% lagMs=" + lag
                + " pssMb=" + (Debug.getPss() >> 10)
                + " nativeMb=" + (Debug.getNativeHeapAllocatedSize() >> 20)
                + " javaMb=" + ((java.totalMemory() - java.freeMemory()) >> 20)
                + " threads=" + count("/proc/self/task") + " fds=" + count("/proc/self/fd")
                + " freeMb=" + (memory.availMem >> 20) + " low=" + memory.lowMemory
                + " thermal=" + power.getCurrentThermalStatus()
                + " headroom=" + power.getThermalHeadroom(0)
                + " tempC=" + vitals.temp
                + " clock=" + clock() + "% maxKhz=" + first("/sys/devices/system/cpu/cpu0/cpufreq/scaling_max_freq")
                + "/" + first("/sys/devices/system/cpu/cpu" + (cores - 1)
                        + "/cpufreq/scaling_max_freq")
                + " diskMb=" + (dir.getUsableSpace() >> 20) + " " + state);
    }

    private static int count(String path) {
        String[] names = new File(path).list();
        return names == null ? -1 : names.length;
    }

    /** チップ（soc）の温度。番号は機種で変わるので、名前で探す。読めなければ -1 で、もう探さない。 */
    private int temperature() {
        if (!tempSearched) {
            tempSearched = true;
            for (int i = 0; i < 30 && tempPath == null; i++) {
                String zone = "/sys/class/thermal/thermal_zone" + i;
                if (first(zone + "/type").startsWith("soc")) tempPath = zone + "/temp";
            }
        }
        long value = tempPath == null ? -1 : number(first(tempPath));
        return value < 0 ? -1 : (int) (value / 1000);
    }

    private static String first(String path) {
        try (BufferedReader in = new BufferedReader(new FileReader(path))) {
            String line = in.readLine();
            return line == null ? "-" : line.trim();
        } catch (IOException e) {
            return "-";
        }
    }
}
