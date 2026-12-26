package fr.cerostudio.api.event.client;

import fr.cerostudio.api.event.Event;

/** Posted when a screen replaces the game view or another screen, at most one tick later. */
public final class ScreenOpenEvent extends Event {

    public enum Type {
        TITLE,
        PAUSE,
        CHAT,
        INVENTORY,
        OTHER
    }

    private final Type type;
    private final String className;

    public ScreenOpenEvent(Type type, String className) {
        this.type = type;
        this.className = className;
    }

    public Type getType() {
        return type;
    }

    /** Name of the Minecraft class, which depends on the version. */
    public String getClassName() {
        return className;
    }
}
