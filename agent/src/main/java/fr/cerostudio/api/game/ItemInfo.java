package fr.cerostudio.api.game;

public final class ItemInfo {

    private final String name;
    private final int count;
    private final int damage;
    private final int maxDamage;

    public ItemInfo(String name, int count, int damage, int maxDamage) {
        this.name = name;
        this.count = count;
        this.damage = damage;
        this.maxDamage = maxDamage;
    }

    public String getName() {
        return name;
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
