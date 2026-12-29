package fr.cerostudio.api.event.client;

import fr.cerostudio.api.event.Event;

/** Posted when the game is about to draw the icons of the effects on its HUD, from 1.9. Cancel it to draw others. */
public final class EffectsHudEvent extends Event {

    @Override
    public boolean isCancelable() {
        return true;
    }
}
