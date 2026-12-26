package fr.cerostudio.core.game;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;

/** Families B and C: 1.14.4 to 1.19.4. The context is a PoseStack from 1.16, nothing before. */
final class ClassicDraw extends BaseDraw {

    private final GlState gl;
    private final Object font;
    private final Object window;
    private final Method screenWidth;
    private final Method screenHeight;
    private final Method pixelWidth;
    private final Method pixelHeight;
    private final Method guiScale;
    private final Method textWidth;
    private final Method text;
    private final Method textShadow;
    private final Method rect;
    private final Method blit;
    private final Constructor<?> identifier;
    private final Object textureManager;
    private final Method bind;          // up to 1.16.5
    private final Method shaderTexture; // 1.17 and later
    private final boolean usesPose;
    private final Method pushPose;
    private final Method popPose;
    private final Method translatePose;
    private final Method scalePose;
    private Object pose;

    ClassicDraw(Object minecraft) throws ReflectiveOperationException {
        Class<?> game = minecraft.getClass();
        ClassLoader loader = game.getClassLoader();
        gl = new GlState(loader);
        font = Reflect.get(Reflect.field(game, "font"), minecraft);
        window = Reflect.get(Reflect.field(game, "window"), minecraft);
        screenWidth = Reflect.method(window.getClass(), "getGuiScaledWidth");
        screenHeight = Reflect.method(window.getClass(), "getGuiScaledHeight");
        pixelWidth = Reflect.method(window.getClass(), "getWidth");
        pixelHeight = Reflect.method(window.getClass(), "getHeight");
        guiScale = Reflect.method(window.getClass(), "getGuiScale");
        textWidth = Reflect.method(font.getClass(), new Class<?>[]{String.class}, "width");

        Class<?> gui = Reflect.type(loader, "net.minecraft.client.gui.GuiComponent");
        Class<?> resource = Reflect.type(loader, "net.minecraft.resources.ResourceLocation");
        Class<?> i = int.class;
        Class<?> f = float.class;
        Class<?> poseType = Reflect.findType(loader, "com.mojang.blaze3d.vertex.PoseStack");
        Method poseRect = poseType == null ? null
                : Reflect.findMethod(gui, new Class<?>[]{poseType, i, i, i, i, i}, "fill");
        usesPose = poseRect != null; // PoseStack exists in 1.15 but the interface does not use it yet
        if (usesPose) {
            rect = poseRect;
            text = Reflect.method(font.getClass(), new Class<?>[]{poseType, String.class, f, f, i}, "draw");
            textShadow = Reflect.method(font.getClass(), new Class<?>[]{poseType, String.class, f, f, i}, "drawShadow");
            blit = Reflect.method(gui, new Class<?>[]{poseType, i, i, f, f, i, i, i, i}, "blit");
            pushPose = Reflect.method(poseType, "pushPose");
            popPose = Reflect.method(poseType, "popPose");
            translatePose = Reflect.method(poseType, new Class<?>[]{double.class, double.class, double.class}, "translate");
            scalePose = Reflect.method(poseType, GlState.floats(3), "scale");
        } else {
            rect = Reflect.method(gui, new Class<?>[]{i, i, i, i, i}, "fill");
            text = Reflect.method(font.getClass(), new Class<?>[]{String.class, f, f, i}, "draw");
            textShadow = Reflect.method(font.getClass(), new Class<?>[]{String.class, f, f, i}, "drawShadow");
            blit = Reflect.method(gui, new Class<?>[]{i, i, f, f, i, i, i, i}, "blit");
            pushPose = null;
            popPose = null;
            translatePose = null;
            scalePose = null;
        }

        identifier = resource.getConstructor(String.class);
        textureManager = Reflect.get(Reflect.field(game, "textureManager"), minecraft);
        bind = Reflect.findMethod(textureManager.getClass(), new Class<?>[]{resource}, "bind");
        shaderTexture = bind != null ? null : Reflect.method(
                Reflect.type(loader, "com.mojang.blaze3d.systems.RenderSystem"), new Class<?>[]{i, resource}, "setShaderTexture");
    }

    @Override
    void start(Object context) {
        pose = context;
        gl.begin();
    }

    @Override
    void stop() {
        gl.end();
        pose = null;
    }

    @Override
    public int screenWidth() {
        return Reflect.callInt(screenWidth, window);
    }

    @Override
    public int screenHeight() {
        return Reflect.callInt(screenHeight, window);
    }

    @Override
    int pixelWidth() {
        return Reflect.callInt(pixelWidth, window);
    }

    @Override
    int pixelHeight() {
        return Reflect.callInt(pixelHeight, window);
    }

    @Override
    double guiScale() {
        return ((Number) Reflect.call(guiScale, window)).doubleValue();
    }

    @Override
    public int textWidth(String value) {
        return Reflect.callInt(textWidth, font, value);
    }

    @Override
    public int textHeight() {
        return 9;
    }

    @Override
    public void text(String value, int x, int y, int argb, boolean shadow) {
        gl.prepare();
        Method method = shadow ? textShadow : text;
        if (usesPose) Reflect.call(method, font, pose, value, (float) x, (float) y, argb);
        else Reflect.call(method, font, value, (float) x, (float) y, argb);
    }

    @Override
    public void rect(int x, int y, int width, int height, int argb) {
        if (usesPose) Reflect.call(rect, null, pose, x, y, x + width, y + height, argb);
        else Reflect.call(rect, null, x, y, x + width, y + height, argb);
    }

    @Override
    public void texture(String id, int x, int y, float u, float v, int width, int height, int textureWidth, int textureHeight) {
        gl.prepare();
        if (bind != null) Reflect.call(bind, textureManager, textureId(id));
        else Reflect.call(shaderTexture, null, 0, textureId(id));
        if (usesPose) Reflect.call(blit, null, pose, x, y, u, v, width, height, textureWidth, textureHeight);
        else Reflect.call(blit, null, x, y, u, v, width, height, textureWidth, textureHeight);
    }

    @Override
    Object createTexture(String id) {
        try {
            return identifier.newInstance(id);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    void pushMatrix() {
        if (usesPose) Reflect.call(pushPose, pose);
        else gl.push();
    }

    @Override
    void popMatrix() {
        if (usesPose) Reflect.call(popPose, pose);
        else gl.pop();
    }

    @Override
    public void translate(float x, float y) {
        if (usesPose) Reflect.call(translatePose, pose, (double) x, (double) y, 0d);
        else gl.translate(x, y);
    }

    @Override
    void raise() {
        if (usesPose) Reflect.call(translatePose, pose, 0d, 0d, 1d);
        else gl.raise();
    }

    @Override
    public void scale(float factor) {
        if (usesPose) Reflect.call(scalePose, pose, factor, factor, 1f);
        else gl.scale(factor);
    }
}
