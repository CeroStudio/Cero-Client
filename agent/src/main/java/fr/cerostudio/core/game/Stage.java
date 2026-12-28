package fr.cerostudio.core.game;

import fr.cerostudio.core.game.PictureDecoder.Picture;

/**
 * Where the introduction and the background of the title are drawn: textures of any size, smooth, that can turn and
 * be transparent. Sizes are in units of the interface of the game. All on the game thread.
 */
abstract class Stage {

    final PictureDecoder decoder;

    Stage(ClassLoader loader) throws ReflectiveOperationException {
        decoder = new PictureDecoder(loader);
    }

    /** @param context the drawing object of the game, or null if it has none: always before 1.16 */
    abstract void begin(Object context);

    abstract void end();

    abstract int width();

    abstract int height();

    /** Height of the window, in pixels. */
    abstract int windowHeight();

    /** What comes next covers what is already drawn, up to this height: the game puts some things closer than others. */
    abstract void raise(int height);

    final void fill(int argb) {
        fill(0, 0, width(), height(), argb);
    }

    abstract void fill(int left, int top, int right, int bottom, int argb);

    /** Creates a texture or changes its content, always with the same size. Takes the picture. */
    abstract void upload(String texture, Picture picture) throws ReflectiveOperationException;

    abstract void remove(String texture);

    /** Draws a part of a texture. Its place is in pixels of a texture of the given size, whatever the real one. */
    abstract void draw(String texture, int x, int y, int width, int height, float u, float v,
                       int partWidth, int partHeight, int textureWidth, int textureHeight, int argb);

    abstract void push();

    abstract void pop();

    abstract void translate(float x, float y);

    abstract void scale(float factor);

    abstract void rotate(float degrees);

    static Stage create(Object minecraft) throws ReflectiveOperationException {
        ClassLoader loader = minecraft.getClass().getClassLoader();
        // The matrices of OpenGL were removed from the game in 1.17, with the class of the old textures.
        boolean old = Reflect.findMethod(Reflect.type(loader, "net.minecraft.client.renderer.texture.TextureManager"),
                new Class<?>[]{Reflect.type(loader, "net.minecraft.resources.Identifier", "net.minecraft.resources.ResourceLocation",
                        "net.minecraft.util.ResourceLocation")}, "bind", "func_110577_a") != null;
        return old ? new OpenGlStage(minecraft) : new GameStage(minecraft);
    }
}
