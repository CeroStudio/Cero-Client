package fr.cerostudio.core.game;

import fr.cerostudio.api.draw.Draw;

import java.util.HashMap;
import java.util.Map;

/** One instance is reused for every frame. */
abstract class BaseDraw implements Draw {

    private final Map<String, Object> textures = new HashMap<>();
    private int depth;

    /** @param context the drawing object given by the game to its HUD, or null before 1.16 */
    final void begin(Object context) {
        depth = 0;
        start(context);
    }

    final void end() {
        // A listener that failed between push and pop must not move the rest of the game screen.
        while (depth > 0) pop();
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

    /** Creates the Minecraft identifier of a texture. */
    abstract Object createTexture(String id);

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
    public final void push() {
        depth++;
        pushMatrix();
    }

    @Override
    public final void pop() {
        if (depth == 0) throw new IllegalStateException("pop() without push()");
        depth--;
        popMatrix();
    }

    static BaseDraw create(Object minecraft, boolean legacy) throws ReflectiveOperationException {
        ClassLoader loader = minecraft.getClass().getClassLoader();
        if (legacy) return new LegacyDraw(minecraft);
        if (Reflect.findType(loader, GraphicsDraw.CONTEXT) != null) return new GraphicsDraw(minecraft);
        return new ClassicDraw(minecraft);
    }
}
