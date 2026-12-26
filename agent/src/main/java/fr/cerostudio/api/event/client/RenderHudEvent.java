package fr.cerostudio.api.event.client;

import fr.cerostudio.api.draw.Draw;
import fr.cerostudio.api.event.Event;

/** Posted on every frame once the game has drawn its HUD, in a world and unless the HUD is hidden (F1). */
public final class RenderHudEvent extends Event {

    private final Draw draw;

    public RenderHudEvent(Draw draw) {
        this.draw = draw;
    }

    public Draw getDraw() {
        return draw;
    }
}
