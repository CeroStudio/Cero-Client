package fr.cerostudio.core.module.hud;

import java.util.ArrayDeque;
import java.util.Deque;

/** Counts the clicks of the last second. */
final class ClickCounter {

    private static final long WINDOW_MS = 1000;

    private final Deque<Long> clicks = new ArrayDeque<>();

    void click(long nowMs) {
        clicks.addLast(nowMs);
    }

    int perSecond(long nowMs) {
        while (!clicks.isEmpty() && nowMs - clicks.peekFirst() >= WINDOW_MS) clicks.removeFirst();
        return clicks.size();
    }

    void clear() {
        clicks.clear();
    }

    /** Clock that never goes back, unlike the system time. */
    static long now() {
        return System.nanoTime() / 1_000_000;
    }
}
