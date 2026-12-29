package fr.cerostudio.core.game;

import java.lang.reflect.Method;

/** Blending, color and matrices up to 1.21.1, where the HUD still draws directly with OpenGL. */
final class GlState {

    private static final int GL_BLEND = 0x0BE2;
    private static final int GL_RESCALE_NORMAL = 0x803A;
    private static final int SRC_ALPHA = 770;
    private static final int ONE_MINUS_SRC_ALPHA = 771;

    private final Method isEnabled;
    private final Method enableBlend;
    private final Method disableBlend;
    private final Method blendFunc;
    private final Method color;
    private Method pushMatrix;
    private Method popMatrix;
    private Method translate;
    private Method scale;
    private boolean blendWasEnabled;

    GlState(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> gl = Reflect.type(loader, "org.lwjgl.opengl.GL11");
        isEnabled = Reflect.method(gl, new Class<?>[]{int.class}, "glIsEnabled");

        // The game caches the OpenGL state: it must be changed through its own class.
        Class<?> manager = Reflect.findType(loader, "com.mojang.blaze3d.systems.RenderSystem",
                "com.mojang.blaze3d.platform.GlStateManager", "net.minecraft.client.renderer.GlStateManager");
        if (manager != null) {
            Class<?>[] ints = {int.class, int.class, int.class, int.class};
            enableBlend = Reflect.method(manager, "enableBlend", "func_179147_l");
            disableBlend = Reflect.method(manager, "disableBlend", "func_179084_k");
            blendFunc = Reflect.method(manager, ints, "blendFuncSeparate", "func_179120_a");
            color = Reflect.method(manager, floats(4), "setShaderColor", "color4f", "func_179131_c");
        } else {
            enableBlend = null;
            disableBlend = null;
            blendFunc = null;
            color = Reflect.method(gl, floats(4), "glColor4f");
            oldBlendFunc = Reflect.method(gl, new Class<?>[]{int.class, int.class}, "glBlendFunc");
        }
        textureParameter = Reflect.method(gl, new Class<?>[]{int.class, int.class, int.class}, "glTexParameteri");
        oldEnable = Reflect.method(gl, new Class<?>[]{int.class}, "glEnable");
        oldDisable = Reflect.method(gl, new Class<?>[]{int.class}, "glDisable");
        // Removed from the game when it switched to the core profile, in 1.17.
        pushMatrix = Reflect.findMethod(gl, new Class<?>[0], "glPushMatrix");
        popMatrix = Reflect.findMethod(gl, new Class<?>[0], "glPopMatrix");
        translate = Reflect.findMethod(gl, floats(3), "glTranslatef");
        scale = Reflect.findMethod(gl, floats(3), "glScalef");
    }

    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_LINEAR = 0x2601;
    private static final int GL_TEXTURE_MAG_FILTER = 0x2800;
    private static final int GL_TEXTURE_MIN_FILTER = 0x2801;

    private final Method textureParameter;
    private final Method oldEnable;
    private final Method oldDisable;
    // 1.7.10 has no state manager.
    private Method oldBlendFunc;

    static Class<?>[] floats(int count) {
        Class<?>[] types = new Class<?>[count];
        java.util.Arrays.fill(types, float.class);
        return types;
    }

    void begin() {
        blendWasEnabled = (Boolean) Reflect.call(isEnabled, null, GL_BLEND);
    }

    /** Must be called before each text or texture: drawing a rectangle turns blending off. */
    void prepare() {
        if (enableBlend != null) {
            Reflect.call(enableBlend, null);
            Reflect.call(blendFunc, null, SRC_ALPHA, ONE_MINUS_SRC_ALPHA, 1, 0);
        } else {
            Reflect.call(oldEnable, null, GL_BLEND);
            Reflect.call(oldBlendFunc, null, SRC_ALPHA, ONE_MINUS_SRC_ALPHA);
        }
        Reflect.call(color, null, 1f, 1f, 1f, 1f);
    }

    /** For the next textures, until prepare(). */
    void tint(int argb) {
        Reflect.call(color, null, (argb >> 16 & 0xFF) / 255f, (argb >> 8 & 0xFF) / 255f, (argb & 0xFF) / 255f, (argb >>> 24) / 255f);
    }

    /** The current texture has more pixels than the screen. */
    void smoothTexture() {
        for (int filter : new int[]{GL_TEXTURE_MIN_FILTER, GL_TEXTURE_MAG_FILTER}) Reflect.call(textureParameter, null, GL_TEXTURE_2D, filter, GL_LINEAR);
    }

    void end() {
        prepare();
        if (blendWasEnabled) return;
        if (disableBlend != null) Reflect.call(disableBlend, null);
        else Reflect.call(oldDisable, null, GL_BLEND);
    }

    /** Around the items, up to 1.16.5: keeps the light right when their size changes. */
    void rescaleNormals(boolean enabled) {
        if (pushMatrix == null) return;
        Reflect.call(enabled ? oldEnable : oldDisable, null, GL_RESCALE_NORMAL);
    }

    void push() {
        Reflect.call(pushMatrix, null);
    }

    void pop() {
        Reflect.call(popMatrix, null);
    }

    void translate(float x, float y) {
        Reflect.call(translate, null, x, y, 0f);
    }

    void raise() {
        Reflect.call(translate, null, 0f, 0f, 1f);
    }

    void scale(float factor) {
        // In depth too: the light on a block depends on it.
        Reflect.call(scale, null, factor, factor, factor);
    }
}
