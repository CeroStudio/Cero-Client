package fr.cerostudio.api.game;

import java.util.function.IntSupplier;

/** Block or entity the player looks at. */
public final class TargetInfo {

    public enum Kind {
        BLOCK,
        ENTITY
    }

    private final Kind kind;
    private final String name;
    private final double distance;
    private final IntSupplier hurtTime;
    private final ItemInfo item;

    public TargetInfo(Kind kind, String name, double distance, IntSupplier hurtTime, ItemInfo item) {
        this.kind = kind;
        this.name = name;
        this.distance = distance;
        this.hurtTime = hurtTime;
        this.item = item;
    }

    public Kind getKind() {
        return kind;
    }

    /** Name in the language of the game. */
    public String getName() {
        return name;
    }

    /** What the block gives in the inventory, or null. */
    public ItemInfo getItem() {
        return item;
    }

    /** From the eyes of the player, in blocks. */
    public double getDistance() {
        return distance;
    }

    /** Ticks left since the last hit received by this entity, up to date even later. Always 0 for a block. */
    public int hurtTime() {
        return hurtTime.getAsInt();
    }
}
