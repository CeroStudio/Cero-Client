package fr.cerostudio.api.module;

import fr.cerostudio.api.draw.Draw;

/** A module that shows what it looks like in the menu. */
public interface Sample {

    /** Draws an example in the middle of an area, reduced if there is not enough room. */
    void renderSample(Draw draw, int left, int top, int areaWidth, int areaHeight);
}
