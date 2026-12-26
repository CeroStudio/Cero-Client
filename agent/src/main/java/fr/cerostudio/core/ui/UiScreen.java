package fr.cerostudio.core.ui;

import fr.cerostudio.core.game.ScreenHost;

public abstract class UiScreen {

    /** Draws the screen and handles its input, once per frame. */
    public abstract void render(Ui ui);

    /** Escape, or the key of the menu. */
    public void onEscape() {
        ScreenHost.close();
    }

    /** The screen is closed or replaced. */
    public void onClose() {}
}
