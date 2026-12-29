package fr.cerostudio.core.game;

import fr.cerostudio.api.CeroApi;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** The textures of CeroClient that the HUD draws. They are white: the drawing gives the color. */
final class OwnPictures {

    static final String DISC = "cero:textures/disc/";
    private static final String FILES = "cero:textures/hud/";
    private static final int SAMPLES = 8;

    private OwnPictures() {}

    /** Null if the texture belongs to the game. */
    static BufferedImage image(String id) {
        if (id.startsWith(DISC)) return disc(Integer.parseInt(id.substring(DISC.length(), id.lastIndexOf('.'))));
        if (!id.startsWith(FILES)) return null;
        try (InputStream in = CeroApi.class.getResourceAsStream("/cero/hud/" + id.substring(FILES.length()))) {
            return ImageIO.read(in);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** From 1.14, the game asks our resource pack for it. */
    static void serve(String id) {
        BufferedImage image = image(id);
        if (image == null) return;
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, "png", out);
            LogoPack.MADE.put(id, out.toByteArray());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Each pixel is as opaque as the part of it that the disc covers. */
    static BufferedImage disc(int radius) {
        BufferedImage image = new BufferedImage(2 * radius, 2 * radius, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 2 * radius; y++) {
            for (int x = 0; x < 2 * radius; x++) {
                int inside = 0;
                for (int i = 0; i < SAMPLES * SAMPLES; i++) {
                    double dx = x + (i % SAMPLES + 0.5) / SAMPLES - radius, dy = y + (i / SAMPLES + 0.5) / SAMPLES - radius;
                    if (dx * dx + dy * dy <= radius * radius) inside++;
                }
                image.setRGB(x, y, inside * 255 / (SAMPLES * SAMPLES) << 24 | 0xFFFFFF);
            }
        }
        return image;
    }
}
