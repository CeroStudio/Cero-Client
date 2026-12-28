package fr.cerostudio.api.game;

public final class ItemInfo {

    private final String name;
    private final int count;
    private final int damage;
    private final int maxDamage;
    private final Object stack;

    /** @param stack the item of the game, to draw it */
    public ItemInfo(String name, int count, int damage, int maxDamage, Object stack) {
        this.name = name;
        this.count = count;
        this.damage = damage;
        this.maxDamage = maxDamage;
        this.stack = stack;
    }

    public String getName() {
        return name;
    }

    /** Item of the game, whose class depends on the version. */
    public Object getStack() {
        return stack;
    }

    public int getCount() {
        return count;
    }

    /** 0 for an item that cannot be damaged. */
    public int getMaxDurability() {
        return maxDamage;
    }

    public int getDurability() {
        return maxDamage - damage;
    }
}
