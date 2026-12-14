package cn.helpolder.family;

/** Shortcut intents can outlive several edits, failed launcher updates and permission dialogs. */
public final class FamilyContactKeyTest {
    public static void main(String[] args) {
        String legacyToken = new java.util.UUID(0L, 0L).toString();
        FamilyContactKey original = new FamilyContactKey(legacyToken, null);
        if (!legacyToken.equals(original.token) || !"9f89c84a-559f-3736-b6a4-7ff8daed0d33".equals(original.shortcutId))
            throw new AssertionError("legacy shortcut lost its token or launcher ID");

        FamilyContactKey edited = original.edited();
        if (legacyToken.equals(edited.token) || !original.shortcutId.equals(edited.shortcutId))
            throw new AssertionError("edit must revoke the old intent while updating the pinned icon in place");
        FamilyContactKey reloaded = new FamilyContactKey(edited.token, edited.shortcutId);
        FamilyContactKey reverted = reloaded.edited();
        if (legacyToken.equals(reverted.token) || edited.token.equals(reverted.token)
                || !original.shortcutId.equals(reverted.shortcutId))
            throw new AssertionError("saving again revived a previous shortcut or forgot which icon to update");

        FamilyContactKey replacement = edited.forNewShortcut();
        if (original.shortcutId.equals(replacement.shortcutId) || original.token.equals(replacement.token)
                || replacement.token.equals(replacement.shortcutId))
            throw new AssertionError("pin after an update failure reused the stale icon or its launch token");

        String requested = "123456";
        if (!FamilyContactKey.phoneUnchanged(requested, "123456", CallMode.PHONE)
                || FamilyContactKey.phoneUnchanged(requested, "123457", CallMode.PHONE)
                || FamilyContactKey.phoneUnchanged(requested, requested, CallMode.VOICE)
                || FamilyContactKey.phoneUnchanged(requested, requested, CallMode.VIDEO)
                || FamilyContactKey.phoneUnchanged(requested, null, null)
                || FamilyContactKey.phoneUnchanged(null, requested, CallMode.PHONE))
            throw new AssertionError("permission must only resume the phone number that requested it");
        System.out.println("FamilyContactKeyTest passed");
    }
}
