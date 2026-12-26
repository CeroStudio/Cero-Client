package fr.cerostudio.core.game;

import fr.cerostudio.api.event.client.MouseButtonEvent;
import fr.cerostudio.api.event.client.ScreenOpenEvent;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GameHooksTest {

    @Test
    void sdlButtonsUseTheCommonNumbers() {
        assertEquals(MouseButtonEvent.LEFT, GameHooks.fromSdlButton(1));
        assertEquals(MouseButtonEvent.MIDDLE, GameHooks.fromSdlButton(2));
        assertEquals(MouseButtonEvent.RIGHT, GameHooks.fromSdlButton(3));
        assertEquals(3, GameHooks.fromSdlButton(4));
    }

    @Test
    void screensHaveTheSameTypeInEveryVersion() {
        assertEquals(ScreenOpenEvent.Type.TITLE, GameHooks.screenType("GuiMainMenu"));
        assertEquals(ScreenOpenEvent.Type.TITLE, GameHooks.screenType("TitleScreen"));
        assertEquals(ScreenOpenEvent.Type.INVENTORY, GameHooks.screenType("GuiContainerCreative"));
        assertEquals(ScreenOpenEvent.Type.OTHER, GameHooks.screenType("OptionsScreen"));
    }
}
