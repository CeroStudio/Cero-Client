package fr.cerostudio.core.game;

import fr.cerostudio.api.game.ItemInfo;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.Deque;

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
    private final Object itemRenderer;
    private final Method item;
    private final boolean itemUsesPose;  // 1.19.4
    private final Method light;          // 1.14.4
    private final Method noLight;
    private final Method modelPose;      // 1.17 to 1.19.3
    private final Method applyModelPose;
    private final Deque<float[]> places = new ArrayDeque<>();
    private float[] place = {0, 0, 1}; // x, y, scale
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

        itemRenderer = Reflect.call(Reflect.method(game, "getItemRenderer"), minecraft);
        Class<?> stack = Reflect.type(loader, "net.minecraft.world.item.ItemStack");
        Method poseItem = !usesPose ? null : Reflect.findMethod(itemRenderer.getClass(), new Class<?>[]{poseType, stack, i, i}, "renderGuiItem");
        itemUsesPose = poseItem != null;
        item = itemUsesPose ? poseItem : Reflect.method(itemRenderer.getClass(), new Class<?>[]{stack, i, i}, "renderGuiItem");
        Class<?> lights = Reflect.findType(loader, "com.mojang.blaze3d.platform.Lighting");
        light = lights == null ? null : Reflect.findMethod(lights, new Class<?>[0], "turnOnGui");
        noLight = light == null ? null : Reflect.method(lights, "turnOff");
        Class<?> system = Reflect.findType(loader, "com.mojang.blaze3d.systems.RenderSystem");
        modelPose = system == null ? null : Reflect.findMethod(system, new Class<?>[0], "getModelViewStack");
        applyModelPose = modelPose == null ? null : Reflect.method(system, "applyModelViewMatrix");

        identifier = resource.getConstructor(String.class);
        textureManager = Reflect.get(Reflect.field(game, "textureManager"), minecraft);
        bind = Reflect.findMethod(textureManager.getClass(), new Class<?>[]{resource}, "bind");
        shaderTexture = bind != null ? null : Reflect.method(
                Reflect.type(loader, "com.mojang.blaze3d.systems.RenderSystem"), new Class<?>[]{i, resource}, "setShaderTexture");
    }

    @Override
    void start(Object context) {
        pose = context;
        places.clear();
        place = new float[]{0, 0, 1};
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
        gl.tint(0xFFFFFFFF); // 1.19.4 would keep the one of the last texture
        if (usesPose) Reflect.call(rect, null, pose, x, y, x + width, y + height, argb);
        else Reflect.call(rect, null, x, y, x + width, y + height, argb);
    }

    @Override
    public void texture(String id, int x, int y, float u, float v, int width, int height, int textureWidth, int textureHeight, int argb) {
        gl.prepare();
        gl.tint(argb);
        bind(id);
        if (usesPose) Reflect.call(blit, null, pose, x, y, u, v, width, height, textureWidth, textureHeight);
        else Reflect.call(blit, null, x, y, u, v, width, height, textureWidth, textureHeight);
    }

    @Override
    public void item(ItemInfo value, int x, int y) {
        gl.prepare();
        if (itemUsesPose) {
            Reflect.call(item, itemRenderer, pose, value.getStack(), x, y);
        } else if (!usesPose) {
            gl.rescaleNormals(true);
            if (light != null) Reflect.call(light, null);
            Reflect.call(item, itemRenderer, value.getStack(), x, y);
            if (light != null) Reflect.call(noLight, null);
            gl.rescaleNormals(false);
        } else if (modelPose == null) {
            // From 1.16 to 1.19.3, the items do not follow the place given to the rest.
            gl.push();
            gl.translate(place[0], place[1]);
            gl.scale(place[2]);
            gl.rescaleNormals(true);
            Reflect.call(item, itemRenderer, value.getStack(), x, y);
            gl.rescaleNormals(false);
            gl.pop();
        } else {
            Object model = Reflect.call(modelPose, null);
            Reflect.call(pushPose, model);
            Reflect.call(translatePose, model, (double) place[0], (double) place[1], 0d);
            Reflect.call(scalePose, model, place[2], place[2], 1f);
            Reflect.call(item, itemRenderer, value.getStack(), x, y);
            Reflect.call(popPose, model);
            Reflect.call(applyModelPose, null);
        }
        gl.prepare();
    }

    @Override
    void bind(String id) {
        if (bind != null) Reflect.call(bind, textureManager, textureId(id));
        else Reflect.call(shaderTexture, null, 0, textureId(id));
    }

    @Override
    Object createTexture(String id) {
        OwnPictures.serve(id);
        try {
            return identifier.newInstance(id);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    void pushMatrix() {
        places.push(place.clone());
        if (usesPose) Reflect.call(pushPose, pose);
        else gl.push();
    }

    @Override
    void popMatrix() {
        place = places.pop();
        if (usesPose) Reflect.call(popPose, pose);
        else gl.pop();
    }

    @Override
    public void translate(float x, float y) {
        place[0] += x * place[2];
        place[1] += y * place[2];
        if (usesPose) Reflect.call(translatePose, pose, (double) x, (double) y, 0d);
        else gl.translate(x, y);
    }

    @Override
    void raise() {
        if (usesPose) Reflect.call(translatePose, pose, 0d, 0d, 1d);
        else gl.raise();
    }

    @Override
    void scaleMatrix(float factor) {
        place[2] *= factor;
        if (usesPose) Reflect.call(scalePose, pose, factor, factor, 1f);
        else gl.scale(factor);
    }
}
