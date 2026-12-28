package fr.cerostudio.api.event.client;

import fr.cerostudio.api.event.Event;

/** Posted when the game is about to draw its crosshair. Cancel it to draw another one. */
public final class CrosshairEvent extends Event {

    @Override
    public boolean isCancelable() {
        return true;
    }
}
