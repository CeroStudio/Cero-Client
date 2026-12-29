package fr.cerostudio.core.game;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * The inventories of the game in the colors of our menu. They are made from the pictures of the game: only its greys
 * change, so the slots stay at the same place in every version. A pack that has its own inventories is left alone.
 */
final class DarkPictures {

    /** If a pack has one of them, it also expects its own colors. */
    static final String[] WITNESSES = {"minecraft:textures/gui/container/inventory.png", "minecraft:textures/gui/container/generic_54.png"};

    private static final String GUI = "minecraft:textures/gui/";
    private static final String[] CHANGED = {"container/", "sprites/container/", "recipe_b", "sprites/recipe_book/",
            "advancements/window", "advancements/tabs", "sprites/advancements/tab_"};
    private static final String[] KEPT = {"stats_icons", "gamemode_switcher", "bundle", "effect_background"};

    /** From the grey of the game to ours. */
    private static final int[][] GREYS = {{0x00, 0x000000}, {0x37, 0x0E0E10}, {0x55, 0x0B0B0C}, {0x8B, 0x29292E}, {0xC6, 0x161618}, {0xFF, 0x35353B}};
    private static final int PANEL = 0xC6, SLOT = 0x8B;

    private static volatile boolean active;

    private DarkPictures() {}

    /** The panels are dark: a text on them must be light. */
    static boolean isActive() {
        return active;
    }

    static void use(boolean dark) {
        active = dark;
    }

    static boolean changes(String id) {
        if (!id.startsWith(GUI)) return false;
        for (String kept : KEPT) if (id.contains(kept)) return false;
        for (String changed : CHANGED) if (id.startsWith(changed, GUI.length())) return true;
        return false;
    }

    /** Null if the game has no such file. */
    static byte[] file(String id) {
        String path = "assets/" + id.replace(':', '/');
        try (InputStream in = DarkPictures.class.getClassLoader().getResourceAsStream(path)) {
            return in == null ? null : id.endsWith(".png") ? darker(in, id.contains("button")) : LogoPack.read(in);
        } catch (IOException e) {
            System.err.println("[CeroClient] Unreadable picture " + id + ": " + e);
            return null;
        }
    }

    static InputStream stream(String id) {
        byte[] file = file(id);
        return file == null ? null : new ByteArrayInputStream(file);
    }

    private static byte[] darker(InputStream in, boolean button) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(darker(ImageIO.read(in), button), "png", out);
        return out.toByteArray();
    }

    /** @param button its edges touch its colored icon */
    static BufferedImage darker(BufferedImage game, boolean button) {
        int width = game.getWidth(), height = game.getHeight();
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int argb = game.getRGB(x, y);
                image.setRGB(x, y, isPanel(game, x, y, button) ? argb & 0xFF000000 | dark(argb & 0xFF) : argb);
            }
        }
        return image;
    }

    /** A grey of the panel, not of an icon or of a white arrow: those are not next to the panel, or have other colors around. */
    private static boolean isPanel(BufferedImage image, int x, int y, boolean button) {
        int argb = image.getRGB(x, y);
        if (argb >>> 24 == 0 || !isGrey(argb)) return false;
        int grey = argb & 0xFF;
        if (grey == PANEL || grey == SLOT) return true;
        if (button && (grey == 0xFF || grey == 0x55)) return true;
        boolean near = false;
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                int px = x + dx, py = y + dy;
                if (px < 0 || py < 0 || px >= image.getWidth() || py >= image.getHeight()) continue;
                int other = image.getRGB(px, py);
                if (other >>> 24 == 0) continue;
                if (!isGrey(other) && Math.abs(dx) + Math.abs(dy) == 1) return false;
                near |= (other & 0xFFFFFF) == PANEL * 0x010101 || (other & 0xFFFFFF) == SLOT * 0x010101;
            }
        }
        return near;
    }

    private static boolean isGrey(int argb) {
        int r = argb >> 16 & 0xFF, g = argb >> 8 & 0xFF, b = argb & 0xFF;
        return Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)) <= 2;
    }

    static int dark(int grey) {
        int i = 1;
        while (grey > GREYS[i][0]) i++;
        float part = (grey - GREYS[i - 1][0]) / (float) (GREYS[i][0] - GREYS[i - 1][0]);
        return fr.cerostudio.core.ui.Theme.mix(GREYS[i - 1][1], GREYS[i][1], part);
    }
}
