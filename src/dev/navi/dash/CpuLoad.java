package dev.navi.dash;

/** /proc/stat の1行目を前回と比べて、本体全体のCPU使用率を出す。 */
class CpuLoad {
    private long busy = -1, total = -1;

    /** 読めないときと、最初の1回は -1。 */
    int next(String line) {
        long[] v = parse(line);
        if (v == null) {
            busy = total = -1;
            return -1;
        }
        long b = v[0] - busy, t = v[1] - total;
        boolean first = total < 0;
        busy = v[0];
        total = v[1];
        if (first || t <= 0 || b < 0) return -1;
        return (int) Math.min(100, b * 100 / t);
    }

    private static long[] parse(String line) {
        if (line == null || !line.startsWith("cpu ")) return null;
        String[] part = line.trim().split("\\s+");
        if (part.length < 5) return null;
        long sum = 0, idle = 0;
        try {
            // user nice system idle iowait irq softirq steal。この後の guest は user に含まれる。
            for (int i = 1; i < Math.min(part.length, 9); i++) {
                long n = Long.parseLong(part[i]);
                sum += n;
                if (i == 4 || i == 5) idle += n;
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return new long[] {sum - idle, sum};
    }
}
