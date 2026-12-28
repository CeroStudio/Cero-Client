package fr.cerostudio.core.player;

import java.awt.Graphics;
import java.awt.image.BufferedImage;

/** The image of a skin, as the players send it. */
public final class Skins {

    private static final int SIZE = 64;
    /** Where the first layer is: x, y, width, height. */
    private static final int[][] FIRST_LAYER = {{0, 0, 32, 16}, {0, 16, 64, 16}, {16, 48, 32, 16}};

    private Skins() {}

    /** The whole skin, or null if it only has the old format, which the game already draws right. */
    public static BufferedImage whole(BufferedImage sent) {
        if (sent == null || sent.getWidth() != SIZE || sent.getHeight() != SIZE) return null;
        BufferedImage skin = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
        Graphics graphics = skin.getGraphics();
        graphics.drawImage(sent, 0, 0, null);
        graphics.dispose();
        // Like the game: nobody can be invisible thanks to a skin.
        for (int[] area : FIRST_LAYER) {
            for (int y = area[1]; y < area[1] + area[3]; y++) {
                for (int x = area[0]; x < area[0] + area[2]; x++) skin.setRGB(x, y, skin.getRGB(x, y) | 0xFF000000);
            }
        }
        return skin;
    }
}
