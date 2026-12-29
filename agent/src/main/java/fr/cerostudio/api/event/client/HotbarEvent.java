package fr.cerostudio.api.event.client;

import fr.cerostudio.api.draw.Draw;
import fr.cerostudio.api.event.Event;

/**
 * Posted when the game is about to draw its hotbar: 182 units wide, in the middle of the last 22 units of the screen.
 * Cancel it to draw another one under the items, which the game always draws itself.
 */
public final class HotbarEvent extends Event {

    private final Draw draw;
    private final int selected;
    private final int offHand;

    public HotbarEvent(Draw draw, int selected, int offHand) {
        this.draw = draw;
        this.selected = selected;
        this.offHand = offHand;
    }

    public Draw getDraw() {
        return draw;
    }

    /** From 0 to 8. */
    public int getSelected() {
        return selected;
    }

    /** Side of the item of the other hand: -1 at the left, 1 at the right, 0 without this item. */
    public int getOffHand() {
        return offHand;
    }

    @Override
    public boolean isCancelable() {
        return true;
    }
}
