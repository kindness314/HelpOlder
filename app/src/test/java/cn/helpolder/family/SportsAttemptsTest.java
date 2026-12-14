package cn.helpolder.family;

import java.util.HashSet;
import java.util.Set;

public final class SportsAttemptsTest {
    public static void main(String[] args) {
        if (!SportsAttempts.validRemoval(1, 200, 5000) || SportsAttempts.validRemoval(1, 0, 5000)
                || SportsAttempts.validRemoval(1, 5001, 5000) || SportsAttempts.validRemoval(-1, 200, 5000))
            throw new AssertionError("delayed removal must be distinct from an invalid event");
        Set<Integer> released = new HashSet<>();
        SportsAttempts<Integer> attempts = new SportsAttempts<>(node -> node / 1000, node -> {
            if (!released.add(node)) throw new AssertionError("released twice: " + node);
        });
        attempts.add(1001, 100);
        attempts.add(2001, 300);
        attempts.add(1002, 400);
        attempts.add(1003, 200);
        attempts.removed(1, 200);
        if (attempts.contains(1001) || !released.contains(1001))
            throw new AssertionError("newer action blocked removal of old window record");
        if (!attempts.contains(2001) || !attempts.contains(1002) || !attempts.contains(1003))
            throw new AssertionError("lost unrelated, reused or same-timestamp record");
        attempts.removed(1, 200);
        if (released.size() != 1) throw new AssertionError("duplicate removal changed records");
        attempts.clear();
        if (released.size() != 4 || attempts.contains(1002)) throw new AssertionError("incomplete reset");

        for (int i = 0; i < 128; i++) attempts.add(3000 + i, 1000 + i);
        if (!attempts.full()) throw new AssertionError("capacity guard missing");
        attempts.removed(3, 1001);
        if (attempts.full() || attempts.contains(3000) || !attempts.contains(3001))
            throw new AssertionError("no scan capacity recovered after delayed removal");
        attempts.add(4000, 2000);
        attempts.removed(3, 1200);
        if (attempts.full() || !attempts.contains(4000) || released.size() != 132)
            throw new AssertionError("window cleanup affected newer window");
        System.out.println("SportsAttemptsTest passed");
    }
}
