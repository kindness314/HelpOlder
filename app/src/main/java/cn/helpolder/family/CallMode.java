package cn.helpolder.family;

enum CallMode {
    PHONE("普通电话", "电话"), VOICE("微信语音", "语音通话"), VIDEO("微信视频", "视频通话");

    final String label, action;

    CallMode(String label, String action) {
        this.label = label;
        this.action = action;
    }

    boolean wechat() { return this != PHONE; }

    static CallMode fromFlags(boolean wechat, boolean video) {
        return !wechat ? PHONE : video ? VIDEO : VOICE;
    }

    static boolean menuLabel(String text, String description) {
        return (!text.isEmpty() || !description.isEmpty()) && menuContainer(text, description);
    }

    static boolean menuContainer(String text, String description) {
        return menuOrEmpty(text) && menuOrEmpty(description);
    }

    private static boolean menuOrEmpty(String label) {
        return label.isEmpty() || "音视频通话".equals(label) || "视频或语音通话".equals(label);
    }

    boolean matches(String label) {
        return wechat() && (action.equals(label) || (this == VOICE && "音频通话".equals(label)));
    }

    boolean acceptsContainer(String text, String description) {
        return (text.isEmpty() || matches(text)) && (description.isEmpty() || matches(description));
    }

    boolean acceptsLabel(String text, String description) {
        return (!text.isEmpty() || !description.isEmpty()) && acceptsContainer(text, description);
    }
}
