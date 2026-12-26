package fr.cerostudio.core.world;

/** What {@link WorldTracker} needs to know about the running game. */
interface GameView {

    /** True once both the world and the player exist. */
    boolean inWorld();

    /** Network connection of the current session, or null if there is none. */
    Object connection();

    boolean isConnected(Object connection);

    /** Server address, or null in a singleplayer world. */
    String serverAddress();
}
