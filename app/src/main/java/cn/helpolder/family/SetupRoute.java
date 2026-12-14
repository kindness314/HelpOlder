package cn.helpolder.family;

final class SetupRoute {
    static final int DETAIL = 1, POWER = 2, PERMISSIONS = 3, OTHER = 4;
    static final int STOP = -1, WAIT = 0, OPEN_POWER = 1, OPEN_PERMISSIONS = 2, OPEN_OTHER = 3, BACK = 4, FINISH = 5;
    private static final int[] PAGES = {DETAIL, POWER, DETAIL, PERMISSIONS, OTHER, PERMISSIONS, DETAIL};
    private static final int[] ACTIONS = {OPEN_POWER, BACK, OPEN_PERMISSIONS, OPEN_OTHER, BACK, BACK, FINISH};
    private final boolean guideUser;
    private int step;

    SetupRoute(boolean guideUser) { this.guideUser = guideUser; }

    int expected() { return step < PAGES.length ? PAGES[step] : -1; }

    static Boolean permissionState(CharSequence description) {
        if (description == null) return null;
        switch (description.toString()) {
            case "始终允许": case "允许": return true;
            case "拒绝": case "不允许": case "禁止": case "询问": case "每次询问": return false;
            default: return null;
        }
    }

    int action(int page, boolean granted, boolean background) {
        if (step >= PAGES.length || page != expected()) {
            step = PAGES.length;
            return STOP;
        }
        if (guideUser && ((page == POWER && !granted) || (page == OTHER && (!granted || !background))
                || (page == DETAIL && ACTIONS[step] == FINISH && !granted))) return WAIT;
        return ACTIONS[step++];
    }
}
