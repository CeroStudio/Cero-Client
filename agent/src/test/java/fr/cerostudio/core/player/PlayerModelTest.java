package fr.cerostudio.core.player;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlayerModelTest {

    /** Six parts with two layers of six faces. The old skins only have a second layer on the head. */
    @Test
    void hasEveryLayer() {
        for (BodyPart part : BodyPart.values()) {
            for (Layer layer : Layer.values()) {
                assertEquals(6, PlayerModel.WIDE.mesh(part, layer).quads().size());
                assertEquals(6, PlayerModel.SLIM.mesh(part, layer).quads().size());
            }
            assertEquals(6, PlayerModel.OLD.mesh(part, Layer.BODY).quads().size());
            assertEquals(part == BodyPart.HEAD ? 6 : 0, PlayerModel.OLD.mesh(part, Layer.CLOTHES).quads().size());
        }
    }

    /** Two faces with the same pixels would mean a layer read at the wrong place. */
    @Test
    void neverUsesAPixelTwice() {
        for (PlayerModel model : new PlayerModel[]{PlayerModel.WIDE, PlayerModel.SLIM}) {
            boolean[][] used = new boolean[64][64];
            int count = 0;
            for (BodyPart part : BodyPart.values()) {
                for (Quad quad : quads(model, part)) {
                    int[] area = area(quad);
                    for (int x = area[0]; x < area[2]; x++) {
                        for (int y = area[1]; y < area[3]; y++) {
                            assertTrue(!used[x][y], model + " " + part + " " + x + "," + y);
                            used[x][y] = true;
                            count++;
                        }
                    }
                }
            }
            int arm = model == PlayerModel.SLIM ? 2 * (3 * 4 + 3 * 12 + 4 * 12) : 2 * (4 * 4 + 4 * 12 + 4 * 12);
            int leg = 2 * (4 * 4 + 4 * 12 + 4 * 12);
            int body = 2 * (8 * 4 + 8 * 12 + 4 * 12);
            assertEquals(2 * (6 * 64 + body + 2 * arm + 2 * leg), count);
        }
    }

    private static List<Quad> quads(PlayerModel model, BodyPart part) {
        List<Quad> quads = new ArrayList<>(model.mesh(part, Layer.BODY).quads());
        quads.addAll(model.mesh(part, Layer.CLOTHES).quads());
        return quads;
    }

    private static int[] area(Quad quad) {
        float[] area = {1, 1, 0, 0};
        for (float[] corner : quad.corners) {
            area[0] = Math.min(area[0], corner[3]);
            area[1] = Math.min(area[1], corner[4]);
            area[2] = Math.max(area[2], corner[3]);
            area[3] = Math.max(area[3], corner[4]);
        }
        int[] pixels = new int[4];
        for (int i = 0; i < 4; i++) pixels[i] = Math.round(area[i] * 64);
        return pixels;
    }

    @Test
    void slimArmsTouchTheBody() {
        for (PlayerModel model : new PlayerModel[]{PlayerModel.WIDE, PlayerModel.SLIM}) {
            assertEquals(1, bounds(model, BodyPart.RIGHT_ARM)[1]); // joint at -5, body until -4
            assertEquals(-1, bounds(model, BodyPart.LEFT_ARM)[0]);
        }
        assertEquals(-2, bounds(PlayerModel.SLIM, BodyPart.RIGHT_ARM)[0]);
        assertEquals(-3, bounds(PlayerModel.WIDE, BodyPart.RIGHT_ARM)[0]);
    }

    /** Left and right of the first layer. */
    private static float[] bounds(PlayerModel model, BodyPart part) {
        float[] bounds = {99, -99};
        for (Quad quad : model.mesh(part, Layer.BODY).quads()) {
            for (float[] corner : quad.corners) {
                bounds[0] = Math.min(bounds[0], corner[0]);
                bounds[1] = Math.max(bounds[1], corner[0]);
            }
        }
        return bounds;
    }

    @Test
    void keepsTheSecondLayerOfASkin() {
        BufferedImage skin = Skins.whole(new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB));
        assertEquals(0xFF, skin.getRGB(20, 20) >>> 24, "body");
        assertEquals(0xFF, skin.getRGB(40, 52) >>> 24, "left arm");
        assertEquals(0, skin.getRGB(20, 36) >>> 24, "jacket");
        assertEquals(0, skin.getRGB(52, 52) >>> 24, "left sleeve");
        assertEquals(0, skin.getRGB(40, 8) >>> 24, "hat");
        assertNull(Skins.whole(new BufferedImage(64, 32, BufferedImage.TYPE_INT_ARGB)));
        assertNull(Skins.whole(null));
    }
}
