package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionLogEntry;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Plain text of log entries for the Log page and {@code /vcontrol log} (pure). Values come from the log, whose format
 * already escapes line breaks and colour codes; they are shown as plain text, never parsed as markup.
 */
final class LogLines {
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.ROOT).withZone(ZoneId.systemDefault());

    private LogLines() {}

    static String when(ActionLogEntry e) { return WHEN.format(e.time()); }

    static String what(ActionLogEntry e) {
        StringBuilder b = new StringBuilder(e.action());
        if (!e.target().isEmpty()) b.append(' ').append(e.target());
        if (!e.before().isEmpty() || !e.after().isEmpty()) b.append(": ").append(e.before()).append(" -> ").append(e.after());
        if (!e.world().isEmpty()) b.append(" (").append(e.world()).append(')');
        return clean(b.toString());
    }

    static String line(ActionLogEntry e) {
        String msg = e.message().isEmpty() ? "" : " - " + e.message();
        return clean(when(e) + "  " + e.actorName() + "  " + what(e) + "  " + e.result() + msg);
    }

    /** C0/C1 controls, DEL, section sign, line/paragraph separators, bidi and zero-width format characters. */
    static boolean unsafe(char c) {
        return c < 0x20 || c == 0x7f || c == 0xa7 || (c >= 0x80 && c < 0xa0) || c == 0x2028 || c == 0x2029
                || (c >= 0x200b && c <= 0x200f) || (c >= 0x202a && c <= 0x202e) || (c >= 0x2066 && c <= 0x2069) || c == 0xfeff;
    }

    /** Drops control characters and section signs, so nothing in a value can colour or break a console line. */
    static String clean(String s) {
        StringBuilder out = new StringBuilder(s.length());
        for (char c : s.toCharArray()) out.append(unsafe(c) ? ' ' : c);
        return out.toString();
    }
}
