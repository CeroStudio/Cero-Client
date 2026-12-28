package fr.cerostudio.core.game;

import java.lang.reflect.Field;

/**
 * Up to 1.12.2, the game draws one picture, then loads everything before the next one. We draw ours each time it
 * opens a file, which happens thousands of times.
 */
final class LegacyLoading {

    private static final long EVERY = 1_000_000_000L / 30;

    private final Thread thread = Thread.currentThread();
    private final Object minecraft;
    private final Field screen;
    private final OpenGlStage stage;
    private final Intro intro;
    private long last;

    LegacyLoading() throws ReflectiveOperationException {
        Class<?> game = Reflect.type(LegacyLoading.class.getClassLoader(), "net.minecraft.client.Minecraft");
        minecraft = Reflect.call(Reflect.method(game, "func_71410_x"), null);
        screen = Reflect.field(game, "field_71462_r");
        stage = new OpenGlStage(minecraft);
        intro = new Intro(stage);
    }

    Intro intro() {
        return intro;
    }

    /** Files are also read by other threads, and by a screen of the game while it draws. */
    boolean isTime() {
        return Thread.currentThread() == thread && System.nanoTime() - last >= EVERY && Reflect.get(screen, minecraft) == null;
    }

    void draw() throws ReflectiveOperationException {
        intro.renderAlone(stage);
        last = System.nanoTime();
    }
}
