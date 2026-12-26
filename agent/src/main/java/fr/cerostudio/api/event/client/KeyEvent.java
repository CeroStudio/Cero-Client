package fr.cerostudio.api.event.client;

import fr.cerostudio.api.event.Event;
import fr.cerostudio.api.input.Key;

/** Posted when a key is pressed, held or released, even while a screen is open. */
public final class KeyEvent extends Event {

    public enum Action {
        PRESS,
        REPEAT,
        RELEASE
    }

    private final Key key;
    private final Action action;

    public KeyEvent(Key key, Action action) {
        this.key = key;
        this.action = action;
    }

    public Key getKey() {
        return key;
    }

    public Action getAction() {
        return action;
    }
}
