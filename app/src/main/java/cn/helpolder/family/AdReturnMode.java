package cn.helpolder.family;

enum AdReturnMode {
    OFF("关"), AUTO("自动返回");

    static final String LEGACY_PROMPT_KEY = "ad_return";
    static final String AUTO_KEY = "ad_auto_return";
    final String label;

    AdReturnMode(String label) { this.label = label; }

    static AdReturnMode fromPreferences(boolean legacyPrompt, boolean auto) {
        return auto || legacyPrompt ? AUTO : OFF;
    }

    boolean automaticEnabled() { return this == AUTO; }
}
