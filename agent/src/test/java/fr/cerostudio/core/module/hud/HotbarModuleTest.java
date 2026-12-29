package fr.cerostudio.core.module.hud;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HotbarModuleTest {

    @Test
    void theSelectionSlides() {
        float next = HotbarModule.slide(2, 3, 16);
        assertTrue(next > 2 && next < 3);
        assertEquals(3, HotbarModule.slide(2, 3, 400));
    }

    @Test
    void itJumpsWhenThereIsNothingToFollow() {
        assertEquals(4, HotbarModule.slide(-1, 4, 16));
        assertEquals(0, HotbarModule.slide(8, 0, 16));  // the wheel goes round
        assertEquals(3, HotbarModule.slide(2, 3, 5000)); // the HUD was hidden
    }
}
