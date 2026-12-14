package cn.helpolder.family;

public final class RemoteSessionTest {
    public static void main(String[] args) {
        RemoteSession session = new RemoteSession();
        String first = "0123456789abcdef0123456789abcdef";
        String second = "fedcba9876543210fedcba9876543210";
        check(session.request(first, "phone", 100));
        String old = session.label(101);
        check(!session.cancel(second));
        check(!session.request(second, "other", 102));
        check(session.cancel(first));
        check(!session.request(first, "phone", 103));
        check(!session.approve(old, 103));
        check(session.request(second, "other", 104));
        check(!session.approve(old, 105));
        check(session.approve(session.label(105), 106));
        check(!session.cancel(second));
        check(!session.poll(first, 110));
        check(session.poll(second, 10000));
        check(session.remaining(15106) > 0);
        check(!session.poll(second, 25000));
        check(session.remaining(25000) <= 0);
        check(RemoteSession.fresh(12, 12, 100, 500));
        check(!RemoteSession.fresh(12, 11, 100, 500));
        check(!RemoteSession.fresh(12, 12, 100, 5100));
        System.out.println("RemoteSessionTest passed");
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }
}
