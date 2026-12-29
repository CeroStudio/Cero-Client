package fr.cerostudio.core.game;

import fr.cerostudio.api.draw.Draw;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

/** One instance is reused for every frame. */
abstract class BaseDraw implements Draw {

    private static final int MAX_RADIUS = 128;

    private final Map<String, Object> textures = new HashMap<>();
    private final Deque<Float> sizes = new ArrayDeque<>();
    private float size = 1; // everything given to scale()

    /** @param context the drawing object given by the game to its HUD, or null before 1.16 */
    final void begin(Object context) {
        sizes.clear();
        size = 1;
        start(context);
    }

    final void end() {
        // A listener that failed between push and pop must not move the rest of the game screen.
        while (!sizes.isEmpty()) pop();
        stop();
    }

    abstract void start(Object context);

    abstract void stop();

    abstract void pushMatrix();

    abstract void popMatrix();

    /** Real size of the window, and pixels in a unit of the interface of the game. */
    abstract int pixelWidth();

    abstract int pixelHeight();

    abstract double guiScale();

    /** Reads the size of the window again, outside of begin() and end(). */
    void measure() {}

    /** Creates the Minecraft identifier of a texture. */
    abstract Object createTexture(String id);

    /** For what the game draws next. Up to 1.18.2. */
    void bind(String id) {}

    final Object textureId(String id) {
        return textures.computeIfAbsent(id, this::createTexture);
    }

    /**
     * Until pop(), covers what the game has already drawn. From 1.15 to 1.21.5, it puts the text with a
     * shadow a little closer than the rest, so it would show through a background drawn later.
     */
    final void pushFront() {
        push();
        raise();
    }

    /** Moves towards the player. Nothing to do where the last one drawn is always in front. */
    void raise() {}

    @Override
    public final void pushAboveHud() {
        push();
        raiseAboveHud();
    }

    void raiseAboveHud() {
        raise();
    }

    @Override
    public final void push() {
        sizes.push(size);
        pushMatrix();
    }

    @Override
    public final void pop() {
        if (sizes.isEmpty()) throw new IllegalStateException("pop() without push()");
        size = sizes.pop();
        popMatrix();
    }

    @Override
    public final void scale(float factor) {
        size *= factor;
        scaleMatrix(factor);
    }

    abstract void scaleMatrix(float factor);

    /** In real pixels, whatever the size of the interface: four corners of a disc, then three rectangles. */
    @Override
    public final void roundRect(float x, float y, float width, float height, float radius, int argb) {
        if (argb >>> 24 == 0) return;
        float unit = (float) guiScale() * size;
        int left = Math.round(x * unit), top = Math.round(y * unit);
        int right = Math.round((x + width) * unit), bottom = Math.round((y + height) * unit);
        int r = Math.min(MAX_RADIUS, Math.min(Math.round(radius * unit), Math.min(right - left, bottom - top) / 2));
        push();
        scale(1 / unit);
        if (r < 1) {
            rect(left, top, right - left, bottom - top, argb);
        } else {
            String disc = OwnPictures.DISC + r + ".png";
            texture(disc, left, top, 0, 0, r, r, 2 * r, 2 * r, argb);
            texture(disc, right - r, top, r, 0, r, r, 2 * r, 2 * r, argb);
            texture(disc, left, bottom - r, 0, r, r, r, 2 * r, 2 * r, argb);
            texture(disc, right - r, bottom - r, r, r, r, r, 2 * r, 2 * r, argb);
            if (right - left > 2 * r) rect(left + r, top, right - left - 2 * r, bottom - top, argb);
            if (bottom - top > 2 * r) {
                rect(left, top + r, r, bottom - top - 2 * r, argb);
                rect(right - r, top + r, r, bottom - top - 2 * r, argb);
            }
        }
        pop();
    }

    static BaseDraw create(Object minecraft, boolean legacy) throws ReflectiveOperationException {
        ClassLoader loader = minecraft.getClass().getClassLoader();
        if (legacy) return new LegacyDraw(minecraft);
        if (Reflect.findType(loader, GraphicsDraw.CONTEXT) != null) return new GraphicsDraw(minecraft);
        return new ClassicDraw(minecraft);
    }
}
