package fr.cerostudio.api.game;

public final class EffectInfo {

    private final String name;
    private final int level;
    private final int durationTicks;

    public EffectInfo(String name, int level, int durationTicks) {
        this.name = name;
        this.level = level;
        this.durationTicks = durationTicks;
    }

    /** Name in the language of the game. */
    public String getName() {
        return name;
    }

    /** Starts at 1. */
    public int getLevel() {
        return level;
    }

    /** Negative for an endless effect. */
    public int getDurationTicks() {
        return durationTicks;
    }
}
