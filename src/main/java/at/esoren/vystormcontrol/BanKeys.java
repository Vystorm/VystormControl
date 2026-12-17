package at.esoren.vystormcontrol;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Display mask and row key of an IP ban, so neither the screen document nor the log holds the address. Any thread (no state). */
final class BanKeys {
    private BanKeys() {}

    /** {@code 203.0.x.x}, {@code 2001:db8:x:x}: enough to tell two bans apart, not enough to find the person. */
    static String mask(String ip) {
        if (ip == null || ip.isBlank()) return "x";
        if (ip.contains(":")) {
            String[] g = ip.split(":");
            return (g.length > 0 ? g[0] : "x") + ":" + (g.length > 1 ? g[1] : "x") + ":x:x";
        }
        String[] o = ip.split("\\.");
        return o.length == 4 ? o[0] + "." + o[1] + ".x.x" : "x";
    }

    /** Row key of an IP ban: 12 hex digits of SHA-256. */
    static String hash(String ip) {
        try {
            return "ip" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(ip.getBytes(StandardCharsets.UTF_8))).substring(0, 12);
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
