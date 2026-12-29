package fr.cerostudio.core.game;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;

import static org.junit.jupiter.api.Assertions.*;

class OwnPicturesTest {

    @Test
    void discHasSmoothEdges() {
        BufferedImage disc = OwnPictures.image(OwnPictures.DISC + "12.png");
        assertEquals(24, disc.getWidth());
        assertEquals(0xFFFFFF, disc.getRGB(0, 0));
        assertEquals(0xFFFFFFFF, disc.getRGB(12, 12));
        boolean smooth = false;
        for (int x = 0; x < 24; x++) {
            int alpha = disc.getRGB(x, 2) >>> 24;
            smooth |= alpha > 0 && alpha < 255;
            assertEquals(disc.getRGB(x, 2), disc.getRGB(23 - x, 21));
        }
        assertTrue(smooth);
    }

    @Test
    void onlyOurs() {
        assertEquals(9, OwnPictures.image("cero:textures/hud/saturation.png").getWidth());
        assertNull(OwnPictures.image("minecraft:textures/gui/icons.png"));
        assertNull(OwnPictures.image("cero:textures/capes/ceroclient.png"));
    }
}
