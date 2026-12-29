package fr.cerostudio.core.game;

import fr.cerostudio.api.CeroApi;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

/** Up to 1.12.2, where the game has no other fonts than its own: the letters of ours, one by one. */
final class LegacyMenuFont {

    private static final char CODE = '\u00a7';
    private static final int COLUMNS = 16;
    private static final long MEASURE_DELAY_MS = 200;
    private static final int GL_TRIANGLE_STRIP = 5;
    private static final int GL_BLEND = 0xBE2;
    private static final int GL_SRC_ALPHA = 0x302;
    private static final int GL_ONE_MINUS_SRC_ALPHA = 0x303;
    private static final float CELL = 1.6f;      // for a letter of 1
    private static final float BASELINE = 1.15f; // from the top of its cell
    private static final float LEFT = 0.2f;      // some letters start before their place
    private static final FontRenderContext METRICS = new FontRenderContext(null, true, true);

    private final BaseDraw draw;
    private final ClassLoader loader;
    private final Object mainFont;
    private final Field x;
    private final Field y;
    private final Method begin;
    private final Method end;
    private final Method corner;
    private final Method point;
    private final Font font;
    private final Map<String, Boolean> pages = new HashMap<>();
    private final Map<Character, Float> widths = new HashMap<>();
    private final Field bold;
    private final Method isEnabled;
    private final Method enable;
    private final Method disable;
    private final Method blendFunction;
    private boolean blending;
    private boolean restore;
    private long nextMeasure;
    private Method gameWidth;

    LegacyMenuFont(ClassLoader loader, BaseDraw draw, Object minecraft) throws ReflectiveOperationException {
        this.draw = draw;
        this.loader = loader;
        mainFont = Reflect.get(Reflect.field(minecraft.getClass(), "field_71466_p"), minecraft);
        x = Reflect.field(mainFont.getClass(), "field_78295_j");
        y = Reflect.field(mainFont.getClass(), "field_78296_k");
        Class<?> gl = Reflect.type(loader, "org.lwjgl.opengl.GL11");
        begin = Reflect.method(gl, new Class<?>[]{int.class}, "glBegin");
        end = Reflect.method(gl, "glEnd");
        bold = Reflect.field(mainFont.getClass(), "field_78302_t");
        isEnabled = Reflect.method(gl, new Class<?>[]{int.class}, "glIsEnabled");
        enable = Reflect.method(gl, new Class<?>[]{int.class}, "glEnable");
        disable = Reflect.method(gl, new Class<?>[]{int.class}, "glDisable");
        blendFunction = Reflect.method(gl, new Class<?>[]{int.class, int.class}, "glBlendFunc");
        corner = Reflect.method(gl, new Class<?>[]{float.class, float.class}, "glTexCoord2f");
        point = Reflect.method(gl, new Class<?>[]{float.class, float.class, float.class}, "glVertex3f");
        try (InputStream in = CeroApi.class.getResourceAsStream("/cero/fonts/PlusJakartaSans-SemiBold.ttf")) {
            font = Font.createFont(Font.TRUETYPE_FONT, in);
        } catch (IOException | java.awt.FontFormatException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The enchanting table has its own letters, and ours are not in every language. */
    boolean has(Object asked, char letter) {
        return asked == mainFont && letter >= ' ' && font.canDisplay(letter);
    }

    float width(char letter) {
        return widths.computeIfAbsent(letter, c -> (float) font.deriveFont(100f).createGlyphVector(METRICS, new char[]{c}).getGlyphMetrics(0).getAdvanceX() * MenuFont.SIZE / 100);
    }

    /** Of a text with its color codes, or -1 for another font. */
    int width(Object asked, String text) throws ReflectiveOperationException {
        if (asked != mainFont) return -1;
        if (gameWidth == null) gameWidth = Reflect.method(mainFont.getClass(), new Class<?>[]{char.class}, "func_78263_a");
        float width = 0;
        boolean bold = false;
        for (int i = 0; i < text.length(); i++) {
            char letter = text.charAt(i);
            if (letter == CODE && i + 1 < text.length()) {
                char code = Character.toLowerCase(text.charAt(++i));
                if (code == 'l') bold = true;
                else if (code <= 'f' || code == 'r') bold = false;
                continue;
            }
            width += has(asked, letter) ? width(letter) : Math.max(0, Reflect.callInt(gameWidth, mainFont, letter));
            if (bold) width++;
        }
        return (int) Math.ceil(width);
    }

    /** With the current color, like the other letters. */
    float draw(char letter) throws ReflectiveOperationException {
        if (letter == ' ') return advance(letter);
        long now = System.currentTimeMillis();
        if (now >= nextMeasure) {
            nextMeasure = now + MEASURE_DELAY_MS;
            draw.measure();
        }
        double scale = draw.guiScale();
        int cell = (int) Math.ceil(CELL * MenuFont.SIZE * scale);
        String page = "cero:letters/" + cell + "/" + (letter >> 8);
        if (pages.putIfAbsent(page, true) == null) Capes.register(loader, page, page(letter >> 8, cell, scale));
        draw.bind(page);
        blend();
        float size = (float) (cell / scale);
        float left = (Float) Reflect.get(x, mainFont) - LEFT * MenuFont.SIZE;
        // The letters of the game stand on the bottom of their seventh pixel.
        float top = (float) (Math.round(((Float) Reflect.get(y, mainFont) + 7) * scale - Math.round(BASELINE * MenuFont.SIZE * scale)) / scale);
        left = (float) (Math.round(left * scale) / scale);
        float u = (letter & 0xF) / (float) COLUMNS, v = (letter >> 4 & 0xF) / (float) COLUMNS;
        Reflect.call(begin, null, GL_TRIANGLE_STRIP);
        for (int i = 0; i < 4; i++) {
            float right = i / 2, bottom = i % 2;
            Reflect.call(corner, null, u + right / COLUMNS, v + bottom / COLUMNS);
            Reflect.call(point, null, left + right * size, top + bottom * size, 0f);
        }
        Reflect.call(end, null);
        return advance(letter);
    }

    /** The game only keeps the whole part of what is returned, so the rest is added here. A bold letter is drawn twice. */
    private float advance(char letter) {
        float width = width(letter);
        float rest = width - (int) width;
        Reflect.set(x, mainFont, (Float) Reflect.get(x, mainFont) + ((Boolean) Reflect.get(bold, mainFont) ? rest / 2 : rest));
        return width;
    }

    /** The edges of our letters are translucent, and the game does not always blend its texts. */
    private void blend() {
        if (blending) return;
        blending = true;
        restore = !(Boolean) Reflect.call(isEnabled, null, GL_BLEND);
        if (!restore) return;
        Reflect.call(enable, null, GL_BLEND);
        Reflect.call(blendFunction, null, GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
    }

    /** After a text. */
    void end() {
        if (restore) Reflect.call(disable, null, GL_BLEND);
        blending = restore = false;
    }

    private BufferedImage page(int page, int cell, double scale) {
        BufferedImage image = new BufferedImage(COLUMNS * cell, COLUMNS * cell, BufferedImage.TYPE_INT_ARGB);
        // The transparent pixels around the letters must be white too.
        for (int py = 0; py < image.getHeight(); py++) for (int px = 0; px < image.getWidth(); px++) image.setRGB(px, py, 0x00FFFFFF);
        Graphics2D graphics = image.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        graphics.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        graphics.setColor(Color.WHITE);
        float size = (float) (MenuFont.SIZE * scale);
        Font sized = font.deriveFont(size);
        for (int i = 0; i < 256; i++) {
            char letter = (char) (page << 8 | i);
            if (letter <= ' ' || !sized.canDisplay(letter)) continue;
            graphics.fill(sized.createGlyphVector(METRICS, new char[]{letter})
                    .getOutline(i % COLUMNS * cell + Math.round(LEFT * size), i / COLUMNS * cell + Math.round(BASELINE * size)));
        }
        graphics.dispose();
        return image;
    }
}
