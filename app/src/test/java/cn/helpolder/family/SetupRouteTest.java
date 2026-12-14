package cn.helpolder.family;

import static cn.helpolder.family.SetupRoute.*;

public final class SetupRouteTest {
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    public static void main(String[] args) {
        for (int mask = 0; mask < 16; mask++) {
            SetupRoute scan = new SetupRoute(false);
            boolean start = (mask & 1) != 0;
            check(scan.action(DETAIL, start, false) == OPEN_POWER);
            check(scan.action(POWER, (mask & 2) != 0, false) == BACK);
            check(scan.action(DETAIL, start, false) == OPEN_PERMISSIONS);
            check(scan.action(PERMISSIONS, false, false) == OPEN_OTHER);
            check(scan.action(OTHER, (mask & 4) != 0, (mask & 8) != 0) == BACK);
            check(scan.action(PERMISSIONS, false, false) == BACK);
            check(scan.action(DETAIL, start, false) == FINISH);
            check(scan.action(DETAIL, start, false) == STOP);
        }
        SetupRoute route = new SetupRoute(true);
        check(route.action(DETAIL, false, false) == OPEN_POWER);
        check(route.action(POWER, false, false) == WAIT);
        check(route.action(POWER, true, false) == BACK);
        check(route.action(DETAIL, false, false) == OPEN_PERMISSIONS);
        check(route.action(PERMISSIONS, false, false) == OPEN_OTHER);
        check(route.action(OTHER, true, false) == WAIT);
        check(route.action(OTHER, false, true) == WAIT);
        check(route.action(OTHER, true, true) == BACK);
        check(route.action(PERMISSIONS, false, false) == BACK);
        check(route.action(DETAIL, false, false) == WAIT);
        check(route.action(DETAIL, true, false) == FINISH);
        check(route.action(DETAIL, true, false) == STOP);
        route = new SetupRoute(false);
        check(route.action(OTHER, true, true) == STOP);
        check(route.action(DETAIL, true, false) == STOP);
        route = new SetupRoute(false);
        route.action(DETAIL, false, false);
        check(route.action(DETAIL, true, true) == STOP);
        check(route.action(POWER, true, true) == STOP);
        check(permissionState(null) == null);
        check(permissionState("") == null);
        check(permissionState("询问") == Boolean.FALSE);
        check(permissionState("不允许") == Boolean.FALSE);
        check(permissionState(new StringBuilder("始终允许")) == Boolean.TRUE);
        check(permissionState("允许") == Boolean.TRUE);
        check(permissionState("未知状态") == null);
        System.out.println("SetupRouteTest passed");
    }
}
