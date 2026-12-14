package cn.helpolder.family;

public final class AdReturnModeTest {
    public static void main(String[] args) {
        check(AdReturnMode.fromPreferences(false, false) == AdReturnMode.OFF, "off");
        check(AdReturnMode.fromPreferences(true, false) == AdReturnMode.AUTO, "legacy prompt now returns automatically");
        check(AdReturnMode.fromPreferences(false, true) == AdReturnMode.AUTO, "automatic");
        check(AdReturnMode.fromPreferences(true, true) == AdReturnMode.AUTO, "legacy dual-enabled mode");
        check(AdReturnMode.values().length == 2, "only Off and automatic return are selectable");
        System.out.println("AdReturnModeTest passed");
    }

    private static void check(boolean condition, String name) {
        if (!condition) throw new AssertionError(name);
    }
}
