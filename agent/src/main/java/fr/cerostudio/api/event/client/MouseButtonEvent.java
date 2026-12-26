package fr.cerostudio.api.event.client;

import fr.cerostudio.api.event.Event;

/** Posted when a mouse button is pressed or released, even while a screen is open. */
public final class MouseButtonEvent extends Event {

    public static final int LEFT = 0;
    public static final int RIGHT = 1;
    public static final int MIDDLE = 2;

    private final int button;
    private final boolean pressed;

    public MouseButtonEvent(int button, boolean pressed) {
        this.button = button;
        this.pressed = pressed;
    }

    /** One of the constants above, or a higher number for the other buttons. */
    public int getButton() {
        return button;
    }

    public boolean isPressed() {
        return pressed;
    }
}
