package fr.cerostudio.core.player;

import java.awt.Graphics;
import java.awt.image.BufferedImage;

/** The image of a skin, as the players send it. */
public final class Skins {

    private static final int SIZE = 64;
    /** Where the first layer is: x, y, width, height. */
    private static final int[][] FIRST_LAYER = {{0, 0, 32, 16}, {0, 16, 64, 16}, {16, 48, 32, 16}};

    private Skins() {}

    /** In the format of today, whatever the one it was sent in. Null if it is not a skin. */
    public static BufferedImage normal(BufferedImage sent) {
        if (sent == null || sent.getWidth() != SIZE || sent.getHeight() != SIZE && sent.getHeight() != SIZE / 2) return null;
        if (sent.getHeight() == SIZE) return whole(sent);
        BufferedImage skin = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
        Graphics graphics = skin.getGraphics();
        graphics.drawImage(sent, 0, 0, null);
        graphics.dispose();
        // The left side is the right one in a mirror.
        mirror(skin, 0, 16, 16, 48);
        mirror(skin, 40, 16, 32, 48);
        // The first skins had no transparency: such a hat is not one.
        boolean hat = false;
        for (int i = 0; i < 32 * 16; i++) hat |= skin.getRGB(32 + i % 32, i / 32) >>> 24 < 128;
        if (!hat) for (int i = 0; i < 32 * 16; i++) skin.setRGB(32 + i % 32, i / 32, 0);
        return whole(skin);
    }

    /** The arms of three pixels leave this column empty. Only true of the skin as it was sent: normal() fills it. */
    public static boolean isSlim(BufferedImage sent) {
        return sent != null && sent.getWidth() == SIZE && sent.getHeight() == SIZE && sent.getRGB(54, 20) >>> 24 == 0;
    }

    /** An arm or a leg: two squares at the top, then four sides. */
    private static void mirror(BufferedImage skin, int fromX, int fromY, int toX, int toY) {
        int[][] faces = {{4, 0, 4, 4}, {8, 0, 8, 4}, {0, 4, 8, 12}, {4, 4, 4, 12}, {8, 4, 0, 12}, {12, 4, 12, 12}}; // x, y, new x, height
        for (int[] face : faces) {
            for (int y = 0; y < face[3]; y++) {
                for (int x = 0; x < 4; x++) skin.setRGB(toX + face[2] + 3 - x, toY + face[1] + y, skin.getRGB(fromX + face[0] + x, fromY + face[1] + y));
            }
        }
    }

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
