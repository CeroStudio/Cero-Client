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

    List<EffectInfo> effects();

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
