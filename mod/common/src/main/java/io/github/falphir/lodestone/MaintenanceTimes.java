package io.github.falphir.lodestone;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** When /maintenance starts. Plain Java, so it's testable without a server. */
public final class MaintenanceTimes {

    /** At most what the dashboard offers. */
    static final long MAX_SECONDS = 48 * 3600;

    private static final Pattern WHEN = Pattern.compile("(\\d{1,6})([smh]?)");

    private MaintenanceTimes() {}

    /** "now", "30s", "5m", "2h", or a bare number of minutes, as seconds; null when it's none of those or over 48h. */
    public static Long parse(String when) {
        if (when.equalsIgnoreCase("now")) return 0L;
        Matcher m = WHEN.matcher(when.toLowerCase());
        if (!m.matches()) return null;
        long n = Long.parseLong(m.group(1));
        long seconds = switch (m.group(2)) {
            case "s" -> n;
            case "h" -> n * 3600;
            default -> n * 60;
        };
        return seconds <= MAX_SECONDS ? seconds : null;
    }
}
