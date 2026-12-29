package fr.cerostudio.api.game;

/** What the player gets back by eating an item. */
public final class FoodInfo {

    private final int hunger;
    private final float saturation;

    public FoodInfo(int hunger, float saturation) {
        this.hunger = hunger;
        this.saturation = saturation;
    }

    /** From 0 to 20: 2 for each icon. */
    public int getHunger() {
        return hunger;
    }

    public float getSaturation() {
        return saturation;
    }
}
