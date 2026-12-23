package app.mpvnova.player;

/** Pure policy, shared across every entry point into RZ Player. */
final class RzUpdatePolicy {
    static final long HOUR_MS = 60L * 60L * 1000L;
    static final long DAY_MS = 24L * HOUR_MS;

    static boolean checkDue(long now, long lastAttempt) {
        return lastAttempt <= 0 || now < lastAttempt || now - lastAttempt >= HOUR_MS;
    }

    static boolean offerDue(String tag, long now, String skippedTag, String snoozedTag, long snoozeUntil) {
        if (tag.equals(skippedTag)) return false;
        // A new release must not inherit suppression of an older version.
        return !tag.equals(snoozedTag) || now >= snoozeUntil || snoozeUntil - now > DAY_MS;
    }

    private RzUpdatePolicy() {}
}
