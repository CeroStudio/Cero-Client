package fr.cerostudio.api.game;

public final class EffectInfo {

    private final String name;
    private final int level;
    private final int durationTicks;
    private final Icon icon;

    /** Part of a texture, 18 pixels wide and high. */
    public static final class Icon {
        public static final int SIZE = 18;

        public final String texture;
        public final int u;
        public final int v;
        public final int textureSize;

        public Icon(String texture, int u, int v, int textureSize) {
            this.texture = texture;
            this.u = u;
            this.v = v;
            this.textureSize = textureSize;
        }
    }

    public EffectInfo(String name, int level, int durationTicks, Icon icon) {
        this.name = name;
        this.level = level;
        this.durationTicks = durationTicks;
        this.icon = icon;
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

    /** Null if the game has none. */
    public Icon getIcon() {
        return icon;
    }
}
