package at.esoren.vystormcontrol.difficulty;

/** Seconds as a short text: 1790 -> "29m 50s", 45 -> "45s", 7200 -> "2h". */
final class Durations {
    private Durations() {}

    static String format(long seconds) {
        if (seconds <= 0) return "0s";
        long h = seconds / 3600, m = seconds / 60 % 60, s = seconds % 60;
        StringBuilder out = new StringBuilder();
        if (h > 0) out.append(h).append('h');
        if (m > 0) out.append(out.isEmpty() ? "" : " ").append(m).append('m');
        if (s > 0 && h == 0) out.append(out.isEmpty() ? "" : " ").append(s).append('s');
        return out.toString();
    }
}
