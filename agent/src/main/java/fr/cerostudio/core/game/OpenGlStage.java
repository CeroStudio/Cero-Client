package fr.cerostudio.core.game;

import fr.cerostudio.core.game.PictureDecoder.Picture;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.HashMap;
import java.util.Map;

/**
 * Up to 1.16.5: straight to OpenGL, with everything put back at the end. The game remembers the state of OpenGL,
 * and this way what it remembers stays true, even in the middle of its loading.
 */
final class OpenGlStage extends Stage {

    private static final int GL_QUADS = 7;
    private static final int GL_DEPTH_TEST = 0x0B71;
    private static final int GL_CULL_FACE = 0x0B44;
    private static final int GL_LIGHTING = 0x0B50;
    private static final int GL_FOG = 0x0B60;
    private static final int GL_ALPHA_TEST = 0x0BC0;
    private static final int GL_BLEND = 0x0BE2;
    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_MODELVIEW = 0x1700;
    private static final int GL_PROJECTION = 0x1701;
    private static final int GL_RGBA = 0x1908;
    private static final int GL_UNSIGNED_BYTE = 0x1401;
    private static final int GL_LINEAR = 0x2601;
    private static final int GL_MAG_FILTER = 0x2800;
    private static final int GL_MIN_FILTER = 0x2801;
    private static final int GL_WRAP_S = 0x2802;
    private static final int GL_WRAP_T = 0x2803;
    private static final int GL_CLAMP_TO_EDGE = 0x812F;
    private static final int[] UNPACK_ZERO = {0x0CF0, 0x0CF1, 0x0CF2, 0x0CF3, 0x0CF4}; // swap, order, row, rows, pixels
    private static final int GL_UNPACK_ALIGNMENT = 0x0CF5;
    private static final int SRC_ALPHA = 770;
    private static final int ONE_MINUS_SRC_ALPHA = 771;
    private static final int EVERYTHING = -1;

    private final Object minecraft;
    private final Object window;               // from 1.14.4
    private final Method scaledWidth;
    private final Method scaledHeight;
    private final Method windowHeight;         // from 1.14.4
    private final Constructor<?> resolution;   // up to 1.12.2
    private final Field displayWidth;
    private final Field displayHeight;
    private final Method swap;

    private final Method pushAttributes;
    private final Method popAttributes;
    private final Method pushClient;
    private final Method popClient;
    private final Method enable;
    private final Method disable;
    private final Method blend;
    private final Method matrixMode;
    private final Method loadIdentity;
    private final Method ortho;
    private final Method pushMatrix;
    private final Method popMatrix;
    private final Method translate;
    private final Method scale;
    private final Method rotate;
    private final Method color;
    private final Method begin;
    private final Method end;
    private final Method corner;
    private final Method point;
    private final Method viewport;
    private final Method bind;
    private final Method newTexture;
    private final Method setPixels;
    private final Method changePixels;
    private final Method parameter;
    private final Method store;
    private final Method deleteTextures;

    private final Map<String, Integer> textures = new HashMap<>();
    private int width;
    private int height;

    OpenGlStage(Object minecraft) throws ReflectiveOperationException {
        super(minecraft.getClass().getClassLoader());
        this.minecraft = minecraft;
        Class<?> game = minecraft.getClass();
        ClassLoader loader = game.getClassLoader();
        Class<?> scaled = Reflect.findType(loader, "net.minecraft.client.gui.ScaledResolution");
        if (scaled == null) {
            window = Reflect.get(Reflect.field(game, "window"), minecraft);
            scaledWidth = Reflect.method(window.getClass(), "getGuiScaledWidth");
            scaledHeight = Reflect.method(window.getClass(), "getGuiScaledHeight");
            windowHeight = Reflect.method(window.getClass(), "getHeight");
            resolution = null;
            displayWidth = null;
            displayHeight = null;
            swap = null;
        } else {
            window = null;
            windowHeight = null;
            resolution = scaled.getConstructors()[0]; // (Minecraft), or (Minecraft, int, int) in 1.7.10
            scaledWidth = Reflect.method(scaled, "func_78326_a");
            scaledHeight = Reflect.method(scaled, "func_78328_b");
            displayWidth = Reflect.field(game, "field_71443_c");
            displayHeight = Reflect.field(game, "field_71440_d");
            // Without reading the events: a new size of the window must wait for the game.
            swap = Reflect.method(Reflect.type(loader, "org.lwjgl.opengl.Display"), new Class<?>[]{boolean.class}, "update");
        }

        Class<?> gl = Reflect.type(loader, "org.lwjgl.opengl.GL11");
        Class<?> i = int.class;
        Class<?> d = double.class;
        Class<?>[] one = {i};
        pushAttributes = Reflect.method(gl, one, "glPushAttrib");
        popAttributes = Reflect.method(gl, "glPopAttrib");
        pushClient = Reflect.method(gl, one, "glPushClientAttrib");
        popClient = Reflect.method(gl, "glPopClientAttrib");
        enable = Reflect.method(gl, one, "glEnable");
        disable = Reflect.method(gl, one, "glDisable");
        blend = Reflect.method(gl, new Class<?>[]{i, i}, "glBlendFunc");
        matrixMode = Reflect.method(gl, one, "glMatrixMode");
        loadIdentity = Reflect.method(gl, "glLoadIdentity");
        ortho = Reflect.method(gl, new Class<?>[]{d, d, d, d, d, d}, "glOrtho");
        pushMatrix = Reflect.method(gl, "glPushMatrix");
        popMatrix = Reflect.method(gl, "glPopMatrix");
        translate = Reflect.method(gl, GlState.floats(3), "glTranslatef");
        scale = Reflect.method(gl, GlState.floats(3), "glScalef");
        rotate = Reflect.method(gl, GlState.floats(4), "glRotatef");
        color = Reflect.method(gl, GlState.floats(4), "glColor4f");
        begin = Reflect.method(gl, one, "glBegin");
        end = Reflect.method(gl, "glEnd");
        corner = Reflect.method(gl, GlState.floats(2), "glTexCoord2f");
        point = Reflect.method(gl, GlState.floats(2), "glVertex2f");
        viewport = Reflect.method(gl, new Class<?>[]{i, i, i, i}, "glViewport");
        bind = Reflect.method(gl, new Class<?>[]{i, i}, "glBindTexture");
        newTexture = Reflect.method(gl, "glGenTextures");
        setPixels = Reflect.method(gl, new Class<?>[]{i, i, i, i, i, i, i, i, ByteBuffer.class}, "glTexImage2D");
        changePixels = Reflect.method(gl, new Class<?>[]{i, i, i, i, i, i, i, i, ByteBuffer.class}, "glTexSubImage2D");
        parameter = Reflect.method(gl, new Class<?>[]{i, i, i}, "glTexParameteri");
        store = Reflect.method(gl, new Class<?>[]{i, i}, "glPixelStorei");
        deleteTextures = Reflect.method(gl, new Class<?>[]{IntBuffer.class}, "glDeleteTextures");
    }

    @Override
    void begin(Object context) {
        Object source = window;
        if (window == null) {
            try {
                source = resolution.getParameterTypes().length == 1 ? resolution.newInstance(minecraft)
                        : resolution.newInstance(minecraft, Reflect.get(displayWidth, minecraft), Reflect.get(displayHeight, minecraft));
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
        width = Reflect.callInt(scaledWidth, source);
        height = Reflect.callInt(scaledHeight, source);

        Reflect.call(pushAttributes, null, EVERYTHING);
        Reflect.call(pushClient, null, EVERYTHING);
        Reflect.call(matrixMode, null, GL_PROJECTION);
        Reflect.call(pushMatrix, null);
        Reflect.call(loadIdentity, null);
        Reflect.call(ortho, null, 0d, (double) width, (double) height, 0d, -1d, 1d);
        Reflect.call(matrixMode, null, GL_MODELVIEW);
        Reflect.call(pushMatrix, null);
        Reflect.call(loadIdentity, null);
        for (int option : new int[]{GL_DEPTH_TEST, GL_CULL_FACE, GL_LIGHTING, GL_FOG, GL_ALPHA_TEST}) Reflect.call(disable, null, option);
        Reflect.call(enable, null, GL_BLEND);
        Reflect.call(blend, null, SRC_ALPHA, ONE_MINUS_SRC_ALPHA);
        Reflect.call(enable, null, GL_TEXTURE_2D);
        for (int option : UNPACK_ZERO) Reflect.call(store, null, option, 0);
        Reflect.call(store, null, GL_UNPACK_ALIGNMENT, 4);
    }

    @Override
    void end() {
        Reflect.call(matrixMode, null, GL_PROJECTION);
        Reflect.call(popMatrix, null);
        Reflect.call(matrixMode, null, GL_MODELVIEW);
        Reflect.call(popMatrix, null);
        Reflect.call(popClient, null);
        Reflect.call(popAttributes, null); // with the kind of matrix and the bound texture
    }

    /** Up to 1.12.2, between begin and end: the whole window, while the game is not drawing. */
    void wholeWindow() {
        Reflect.call(viewport, null, 0, 0, Reflect.get(displayWidth, minecraft), Reflect.get(displayHeight, minecraft));
    }

    /** Up to 1.12.2: shows what is drawn. */
    void show() {
        Reflect.call(swap, null, false);
    }

    @Override
    int width() {
        return width;
    }

    @Override
    int height() {
        return height;
    }

    @Override
    int windowHeight() {
        return window == null ? (Integer) Reflect.get(displayHeight, minecraft) : Reflect.callInt(windowHeight, window);
    }

    @Override
    void raise(int height) {
        // Drawn without looking at the depth.
    }

    @Override
    void fill(int left, int top, int right, int bottom, int argb) {
        Reflect.call(disable, null, GL_TEXTURE_2D);
        rectangle(left, top, right, bottom, 0, 0, 1, 1, argb);
        Reflect.call(enable, null, GL_TEXTURE_2D);
    }

    private void rectangle(float left, float top, float right, float bottom, float u, float v, float u2, float v2, int argb) {
        Reflect.call(color, null, (argb >> 16 & 0xFF) / 255f, (argb >> 8 & 0xFF) / 255f, (argb & 0xFF) / 255f, (argb >>> 24) / 255f);
        Reflect.call(begin, null, GL_QUADS);
        Reflect.call(corner, null, u, v);
        Reflect.call(point, null, left, top);
        Reflect.call(corner, null, u, v2);
        Reflect.call(point, null, left, bottom);
        Reflect.call(corner, null, u2, v2);
        Reflect.call(point, null, right, bottom);
        Reflect.call(corner, null, u2, v);
        Reflect.call(point, null, right, top);
        Reflect.call(end, null);
    }

    @Override
    void upload(String texture, Picture picture) {
        Integer id = textures.get(texture);
        if (id != null) {
            Reflect.call(bind, null, GL_TEXTURE_2D, id);
            Reflect.call(changePixels, null, GL_TEXTURE_2D, 0, 0, 0, picture.width, picture.height, GL_RGBA, GL_UNSIGNED_BYTE, picture.pixels);
        } else {
            id = Reflect.callInt(newTexture, null);
            textures.put(texture, id);
            Reflect.call(bind, null, GL_TEXTURE_2D, id);
            Reflect.call(parameter, null, GL_TEXTURE_2D, GL_MIN_FILTER, GL_LINEAR);
            Reflect.call(parameter, null, GL_TEXTURE_2D, GL_MAG_FILTER, GL_LINEAR);
            Reflect.call(parameter, null, GL_TEXTURE_2D, GL_WRAP_S, GL_CLAMP_TO_EDGE);
            Reflect.call(parameter, null, GL_TEXTURE_2D, GL_WRAP_T, GL_CLAMP_TO_EDGE);
            Reflect.call(setPixels, null, GL_TEXTURE_2D, 0, GL_RGBA, picture.width, picture.height, 0, GL_RGBA, GL_UNSIGNED_BYTE, picture.pixels);
        }
        decoder.free(picture);
    }

    @Override
    void remove(String texture) {
        Integer id = textures.remove(texture);
        if (id == null) return;
        IntBuffer list = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder()).asIntBuffer();
        list.put(0, id);
        Reflect.call(deleteTextures, null, list);
    }

    @Override
    void draw(String texture, int x, int y, int width, int height, float u, float v,
              int partWidth, int partHeight, int textureWidth, int textureHeight, int argb) {
        Reflect.call(bind, null, GL_TEXTURE_2D, textures.get(texture));
        rectangle(x, y, x + width, y + height, u / textureWidth, v / textureHeight,
                (u + partWidth) / textureWidth, (v + partHeight) / textureHeight, argb);
    }

    @Override
    void push() {
        Reflect.call(pushMatrix, null);
    }

    @Override
    void pop() {
        Reflect.call(popMatrix, null);
    }

    @Override
    void translate(float x, float y) {
        Reflect.call(translate, null, x, y, 0f);
    }

    @Override
    void scale(float factor) {
        Reflect.call(scale, null, factor, factor, 1f);
    }

    @Override
    void rotate(float degrees) {
        Reflect.call(rotate, null, degrees, 0f, 0f, 1f);
    }
}
