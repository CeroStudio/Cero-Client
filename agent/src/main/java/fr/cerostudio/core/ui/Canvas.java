package fr.cerostudio.core.ui;

import fr.cerostudio.api.CeroApi;

import javax.imageio.ImageIO;
import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.TexturePaint;
import java.awt.font.FontRenderContext;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Draws the interface in a picture, at the real size of the window: rounded corners, fonts and icons are the same in
 * every version of the game, which only has to show the picture. The drawings of a frame are first
 * listed, then compared with those of the previous frame: only the tiles that changed are painted again.
 */
public final class Canvas {

    private static final int TILE = Surface.TILE;
    private static final int MAX_CACHED_WIDTHS = 2000;
    private static final FontRenderContext METRICS = new FontRenderContext(null, true, true);

    private enum Kind {
        FILL, OUTLINE, TEXT, ICON, LOGO, PICTURE, IMAGE
    }

    /** One drawing, in real pixels. */
    private static final class Shape {
        final Kind kind;
        final int x;
        final int y;
        final int width;
        final int height;
        final float size; // radius of the corners, or size of the text
        final int argb;
        final String text;
        final boolean strong;
        final int[] clip;

        Shape(Kind kind, int x, int y, int width, int height, float size, int argb, String text, boolean strong, int[] clip) {
            this.kind = kind;
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
            this.size = size;
            this.argb = argb;
            this.text = text;
            this.strong = strong;
            this.clip = clip;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Shape)) return false;
            Shape o = (Shape) other;
            return kind == o.kind && x == o.x && y == o.y && width == o.width && height == o.height && size == o.size
                    && argb == o.argb && strong == o.strong && Objects.equals(text, o.text) && Arrays.equals(clip, o.clip);
        }

        @Override
        public int hashCode() {
            return Objects.hash(kind, x, y, argb, text);
        }

        boolean touches(int left, int top) {
            return x < left + TILE && y < top + TILE && x + width > left && y + height > top
                    && (clip == null || clip[0] < left + TILE && clip[1] < top + TILE && clip[2] > left && clip[3] > top);
        }
    }

    private final Icons icons;
    private final BufferedImage tile = new BufferedImage(TILE, TILE, BufferedImage.TYPE_INT_ARGB);
    private final int[] tilePixels = ((DataBufferInt) tile.getRaster().getDataBuffer()).getData();
    private final Map<String, Float> widths = new HashMap<>();
    private final Map<String, Font> sized = new HashMap<>();
    private Font regular;
    private Font strong;
    private final Map<String, BufferedImage> pictures = new HashMap<>();

    private final Map<String, BufferedImage> images = new HashMap<>(); // of this frame

    private int pixelWidth;
    private int pixelHeight;
    private float scale = 1;
    private int[] clip;
    private List<Shape> shapes = new ArrayList<>();
    private List<Shape> shown = new ArrayList<>();
    private int shownWidth;
    private int shownHeight;
    private int shownIcons;
    private final BitSet filled = new BitSet();

    public Canvas(Icons icons) {
        this.icons = icons;
    }

    /** @param scale real pixels in a unit of the interface */
    public void begin(int pixelWidth, int pixelHeight, float scale) {
        this.pixelWidth = pixelWidth;
        this.pixelHeight = pixelHeight;
        this.scale = scale;
        clip = null;
        images.clear();
        shapes.clear();
    }

    /** Real pixels in a unit. */
    public float scale() {
        return scale;
    }

    /** Paints what changed, then shows everything. Returns how many tiles were painted. */
    public int end(Surface surface) {
        int columns = (pixelWidth + TILE - 1) / TILE;
        int rows = (pixelHeight + TILE - 1) / TILE;
        boolean repaint = pixelWidth != shownWidth || pixelHeight != shownHeight || icons.version() != shownIcons;
        BitSet dirty = changedTiles(columns, rows, repaint);
        for (int i = dirty.nextSetBit(0); i >= 0; i = dirty.nextSetBit(i + 1)) {
            boolean used = paint(i % columns * TILE, i / columns * TILE);
            filled.set(i, used);
            if (used) surface.upload(i, tilePixels);
        }
        for (int i = filled.nextSetBit(0); i >= 0 && i < columns * rows; i = filled.nextSetBit(i + 1)) {
            surface.show(i, i % columns * TILE, i / columns * TILE);
        }
        List<Shape> previous = shown;
        shown = shapes;
        shapes = previous;
        shownWidth = pixelWidth;
        shownHeight = pixelHeight;
        shownIcons = icons.version();
        return dirty.cardinality();
    }

    private BitSet changedTiles(int columns, int rows, boolean repaint) {
        BitSet dirty = new BitSet();
        if (repaint) {
            dirty.set(0, columns * rows);
            return dirty;
        }
        int start = 0;
        int common = Math.min(shapes.size(), shown.size());
        while (start < common && shapes.get(start).equals(shown.get(start))) start++;
        int end = 0;
        while (end < common - start && shapes.get(shapes.size() - 1 - end).equals(shown.get(shown.size() - 1 - end))) end++;
        // With as many shapes as before, only those that differ matter: two far controls can change together.
        boolean paired = shapes.size() == shown.size();
        for (int i = start; i < shapes.size() - end; i++) {
            if (!paired || !shapes.get(i).equals(shown.get(i))) mark(dirty, shapes.get(i), columns, rows);
        }
        for (int i = start; i < shown.size() - end; i++) {
            if (!paired || !shown.get(i).equals(shapes.get(i))) mark(dirty, shown.get(i), columns, rows);
        }
        return dirty;
    }

    private static void mark(BitSet dirty, Shape shape, int columns, int rows) {
        for (int row = Math.max(0, shape.y / TILE); row < rows && row * TILE < shape.y + shape.height; row++) {
            for (int column = Math.max(0, shape.x / TILE); column < columns && column * TILE < shape.x + shape.width; column++) {
                if (shape.touches(column * TILE, row * TILE)) dirty.set(row * columns + column);
            }
        }
    }

    /** Returns false if the tile is empty. */
    private boolean paint(int left, int top) {
        Graphics2D graphics = null;
        for (Shape shape : shapes) {
            if (!shape.touches(left, top)) continue;
            if (graphics == null) graphics = clear(left, top);
            graphics.setClip(null);
            if (shape.clip != null) {
                graphics.setClip(shape.clip[0], shape.clip[1], shape.clip[2] - shape.clip[0], shape.clip[3] - shape.clip[1]);
            }
            graphics.setColor(new Color(shape.argb, true));
            paint(graphics, shape);
        }
        if (graphics == null) return false;
        graphics.dispose();
        return true;
    }

    private Graphics2D clear(int left, int top) {
        Arrays.fill(tilePixels, 0);
        Graphics2D graphics = tile.createGraphics();
        graphics.setComposite(AlphaComposite.SrcOver);
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        graphics.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        graphics.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        graphics.translate(-left, -top);
        return graphics;
    }

    private void paint(Graphics2D graphics, Shape shape) {
        switch (shape.kind) {
            case FILL:
                if (shape.size <= 0) {
                    graphics.fillRect(shape.x, shape.y, shape.width, shape.height);
                } else {
                    graphics.fill(new RoundRectangle2D.Float(shape.x, shape.y, shape.width, shape.height, 2 * shape.size, 2 * shape.size));
                }
                break;
            case OUTLINE:
                float line = Float.parseFloat(shape.text);
                graphics.setStroke(new BasicStroke(line));
                float arc = Math.max(0, 2 * shape.size - line);
                graphics.draw(new RoundRectangle2D.Float(shape.x + line / 2, shape.y + line / 2, shape.width - line, shape.height - line, arc, arc));
                break;
            case TEXT:
                // drawString moves each letter to a whole pixel, which closes the spaces of small texts.
                Font font = font(shape.text, shape.size, shape.strong);
                graphics.fill(font.createGlyphVector(METRICS, shape.text).getOutline(shape.x, shape.y + Math.round(shape.size)));
                break;
            case ICON:
                Path2D icon = icons.get(shape.text, shape.strong);
                AffineTransform place = AffineTransform.getTranslateInstance(shape.x, shape.y);
                place.scale(shape.width, shape.height);
                graphics.fill(place.createTransformedShape(icon));
                break;
            case PICTURE:
                BufferedImage picture = picture(shape.text);
                // Fills the area without stretching: what is too much is cut on both sides.
                double ratio = Math.max((double) shape.width / picture.getWidth(), (double) shape.height / picture.getHeight());
                double width = picture.getWidth() * ratio;
                double height = picture.getHeight() * ratio;
                graphics.setPaint(new TexturePaint(picture, new Rectangle2D.Double(shape.x + (shape.width - width) / 2,
                        shape.y + (shape.height - height) / 2, width, height)));
                graphics.fill(new RoundRectangle2D.Float(shape.x, shape.y, shape.width, shape.height, 2 * shape.size, 2 * shape.size));
                break;
            case IMAGE:
                BufferedImage image = images.get(shape.text);
                if (image.getWidth() < shape.width) graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
                if (shape.size <= 0) {
                    graphics.drawImage(image, shape.x, shape.y, shape.width, shape.height, null);
                } else {
                    graphics.setPaint(new TexturePaint(image, new Rectangle2D.Float(shape.x, shape.y, shape.width, shape.height)));
                    graphics.fill(new RoundRectangle2D.Float(shape.x, shape.y, shape.width, shape.height, 2 * shape.size, 2 * shape.size));
                }
                graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                break;
            default:
                graphics.drawImage(picture("logo.png"), shape.x, shape.y, shape.width, shape.height, null);
        }
    }

    // --- Drawings, in units of the interface ---

    private int pixel(float value) {
        return Math.round(value * scale);
    }

    private void add(Kind kind, float x, float y, float width, float height, float size, int argb, String text, boolean strong) {
        int left = pixel(x);
        int top = pixel(y);
        Shape shape = new Shape(kind, left, top, pixel(x + width) - left, pixel(y + height) - top, size, argb, text, strong, clip);
        if (shape.width > 0 && shape.height > 0 && argb >>> 24 != 0) shapes.add(shape);
    }

    public void fill(float x, float y, float width, float height, float radius, int argb) {
        float limit = Math.min(width, height) / 2;
        add(Kind.FILL, x, y, width, height, Math.min(radius, limit) * scale, argb, null, false);
    }

    public void outline(float x, float y, float width, float height, float radius, float line, int argb) {
        add(Kind.OUTLINE, x, y, width, height, radius * scale, argb, String.valueOf(Math.max(1, Math.round(line * scale))), false);
    }

    /** The text is about as high as its size, from y. */
    public void text(String text, float x, float y, float size, boolean strong, int argb) {
        if (text.isEmpty()) return;
        add(Kind.TEXT, x, y, textWidth(text, size, strong) + 2, size * 1.4f, size * scale, argb, text, strong);
    }

    public void icon(String name, boolean filled, float x, float y, float size, int argb) {
        add(Kind.ICON, x, y, size, size, 0, argb, name, filled);
    }

    public void logo(float x, float y, float size) {
        add(Kind.LOGO, x, y, size, size, 0, 0xFFFFFFFF, null, false);
    }

    /** @param file picture of the folder cero/ui, which fills the area */
    public void picture(String file, float x, float y, float width, float height, float radius) {
        add(Kind.PICTURE, x, y, width, height, radius * scale, 0xFFFFFFFF, file, false);
    }

    /** Made while the game runs. A new picture must be another object. */
    public void image(String name, BufferedImage image, float x, float y, float width, float height) {
        image(name, image, x, y, width, height, 0);
    }

    public void image(String name, BufferedImage image, float x, float y, float width, float height, float radius) {
        String key = name + "@" + System.identityHashCode(image.getRaster().getDataBuffer());
        images.put(key, image);
        add(Kind.IMAGE, x, y, width, height, radius * scale, 0xFFFFFFFF, key, false);
    }

    /** Hides what is outside this area until {@link #unclip}. */
    public void clip(float x, float y, float width, float height) {
        clip = new int[]{pixel(x), pixel(y), pixel(x + width), pixel(y + height)};
    }

    public void unclip() {
        clip = null;
    }

    public float textWidth(String text, float size, boolean strong) {
        if (text.isEmpty()) return 0;
        String key = size + (strong ? "+" : "-") + text;
        Float width = widths.get(key);
        if (width == null) {
            if (widths.size() > MAX_CACHED_WIDTHS) widths.clear();
            width = (float) font(text, 100, strong).getStringBounds(text, METRICS).getWidth() * size / 100;
            widths.put(key, width);
        }
        return width;
    }

    /** The font has no Cyrillic or Asian letters: a text that needs them uses the one of the system. */
    private Font font(String text, float size, boolean isStrong) {
        if (regular == null) {
            regular = load("SemiBold");
            strong = load("ExtraBold");
        }
        Font font = isStrong ? strong : regular;
        boolean known = font.canDisplayUpTo(text) < 0;
        String key = size + (isStrong ? "+" : "-") + known;
        return sized.computeIfAbsent(key, k -> known ? font.deriveFont(size) : new Font(Font.SANS_SERIF, Font.BOLD, 1).deriveFont(size));
    }

    private static Font load(String weight) {
        try (InputStream in = CeroApi.class.getResourceAsStream("/cero/fonts/PlusJakartaSans-" + weight + ".ttf")) {
            return Font.createFont(Font.TRUETYPE_FONT, in);
        } catch (Exception e) {
            System.err.println("[CeroClient] Unreadable font: " + e);
            return new Font(Font.SANS_SERIF, Font.BOLD, 1);
        }
    }

    private BufferedImage picture(String file) {
        return pictures.computeIfAbsent(file, name -> {
            try (InputStream in = CeroApi.class.getResourceAsStream("/cero/ui/" + name)) {
                return ImageIO.read(in);
            } catch (IOException | IllegalArgumentException e) {
                System.err.println("[CeroClient] Unreadable picture " + name + ": " + e);
                return new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
            }
        });
    }
}
