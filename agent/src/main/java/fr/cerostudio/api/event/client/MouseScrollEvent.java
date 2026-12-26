package fr.cerostudio.api.event.client;

import fr.cerostudio.api.event.Event;

/** Posted when the mouse wheel turns, even while a screen is open. */
public final class MouseScrollEvent extends Event {

    private final double amount;

    public MouseScrollEvent(double amount) {
        this.amount = amount;
    }

    /** Positive when scrolling up. */
    public double getAmount() {
        return amount;
    }
}
