package fr.cerostudio.core.game;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;

import static org.junit.jupiter.api.Assertions.*;

class ScreensTest {

    @Test
    void lettersUseTheClosestSize() {
        int[] guis = {1, 2, 3, 4, 5, 6, 8};
        int[] expected = {2, 2, 3, 4, 4, 3, 4};
        for (int i = 0; i < guis.length; i++) assertEquals(expected[i], MenuFont.SCALES[MenuFont.scale(guis[i])], "gui scale " + guis[i]);
    }

    @Test
    void onlyThePanelsBecomeDark() {
        BufferedImage game = new BufferedImage(20, 10, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 10; y++) for (int x = 0; x < 10; x++) game.setRGB(x, y, 0xFFC6C6C6);
        game.setRGB(0, 0, 0xFFFFFFFF);  // edge of the panel
        game.setRGB(5, 5, 0xFFFF0000);  // icon
        game.setRGB(16, 5, 0xFFFFFFFF); // arrow, elsewhere in the file
        BufferedImage dark = DarkPictures.darker(game, false);
        assertEquals(0xFF161618, dark.getRGB(3, 3));
        assertEquals(0xFF35353B, dark.getRGB(0, 0));
        assertEquals(0xFFFF0000, dark.getRGB(5, 5));
        assertEquals(0xFFFFFFFF, dark.getRGB(16, 5));
        assertEquals(0, dark.getRGB(12, 5));
    }

    @Test
    void onlyInventoriesChange() {
        assertTrue(DarkPictures.changes("minecraft:textures/gui/container/inventory.png"));
        assertTrue(DarkPictures.changes("minecraft:textures/gui/sprites/container/slot.png"));
        assertFalse(DarkPictures.changes("minecraft:textures/gui/container/stats_icons.png"));
        assertFalse(DarkPictures.changes("minecraft:textures/gui/book.png"));
        assertFalse(DarkPictures.changes("other:textures/gui/container/inventory.png"));
    }
}
