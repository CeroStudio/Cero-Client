package fr.cerostudio.core.ui;

import java.util.ArrayList;
import java.util.List;

/** Attracts a moved block to nearby lines, on one axis. */
final class Snap {

    static final int DISTANCE = 4;
    static final int SCREEN_MARGIN = 4;

    private final int screen;
    private final List<Integer> lines = new ArrayList<>();

    /** Line the block was attracted to by {@link #apply}, or -1. */
    int guide = -1;
    boolean centered;

    Snap(int screen) {
        this.screen = screen;
        lines.add(SCREEN_MARGIN);
        lines.add(screen - SCREEN_MARGIN);
    }

    /** Edges of another block. */
    void add(int start, int size) {
        lines.add(start);
        lines.add(start + size);
    }

    /** Returns the new start of the block. */
    int apply(int start, int size) {
        int limited = Math.max(0, Math.min(start, screen - size));
        guide = -1;
        centered = Math.abs(2 * limited + size - screen) <= 2 * DISTANCE;
        if (centered) {
            guide = screen / 2;
            return (screen - size) / 2;
        }
        int best = limited;
        int bestDistance = DISTANCE + 1;
        for (int line : lines) {
            for (int candidate : new int[]{line, line - size}) {
                int distance = Math.abs(candidate - limited);
                if (distance < bestDistance && candidate >= 0 && candidate + size <= screen) {
                    best = candidate;
                    bestDistance = distance;
                    guide = line;
                }
            }
        }
        return best;
    }
}
