package cn.helpolder.family;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** The private contact key is also the capability carried by one version of a shortcut. */
final class FamilyContactKey {
    final String token, shortcutId;

    FamilyContactKey(String token, String shortcutId) {
        this.token = token;
        // Four- and five-field contacts derived the public launcher ID from their original token.
        this.shortcutId = shortcutId != null ? shortcutId
                : UUID.nameUUIDFromBytes(token.getBytes(StandardCharsets.UTF_8)).toString();
    }

    FamilyContactKey edited() {
        return new FamilyContactKey(UUID.randomUUID().toString(), shortcutId);
    }

    FamilyContactKey forNewShortcut() {
        // A pin request for the failed ID could reuse the launcher's stale intent.
        return new FamilyContactKey(token, null);
    }

    static boolean phoneUnchanged(String requested, String current, CallMode mode) {
        return mode == CallMode.PHONE && requested != null && requested.equals(current);
    }
}
