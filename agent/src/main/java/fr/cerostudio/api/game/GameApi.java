package fr.cerostudio.api.game;

import java.util.List;

/** Reads the running game. Player values are only meaningful when {@link #inWorld()} is true. */
public interface GameApi {

    /** True once both the world and the player exist. */
    boolean inWorld();

    int fps();

    /** Latency in milliseconds given by the server, or -1 if unknown. */
    int ping();

    double x();

    double y();

    double z();

    float yaw();

    float pitch();

    float health();

    float maxHealth();

    /** Worn pieces from head to feet, without the empty slots. */
    List<ItemInfo> armor();

    /** Item in the main hand, or null if it is empty. */
    ItemInfo heldItem();

    /** Same items as the one in the main hand, in the whole inventory. */
    int heldItemTotal();

    List<EffectInfo> effects();

    /** Food kept in reserve, used before the hunger bar goes down. */
    float saturation();

    /** From 0 to 20: 2 for each icon of the bar. */
    int hunger();

    /** False in creative, and on a horse: its health takes the place of the bar. */
    boolean showsHunger();

    /** What the item in the main hand gives when it is eaten, or null. */
    FoodInfo heldFood();

    /** Ticks left since the last hit received by the player. */
    int hurtTime();

    /** Block or entity in front of the player, or null. An invisible entity is never given. */
    TargetInfo target();

    /** Time of the world in ticks: 24000 for a day, which starts at 6 in the morning. */
    long worldTime();

    /** Name of the biome around the player, in the language of the game. */
    String biome();

    boolean isFirstPerson();

    /** True while the key assigned to this action is held. */
    boolean isDown(GameKey key);

    /** Presses or releases an action for the player, until the key itself is used or a screen opens. */
    void setDown(GameKey key, boolean down);

    /** Name of the key assigned to this action, as shown by the game. */
    String keyName(GameKey key);

    boolean isScreenOpen();

    /** True while F3 covers the HUD. */
    boolean isDebugScreenOpen();
}
