package fr.cerostudio.core.game;

import fr.cerostudio.api.game.ItemInfo;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.function.Function;

/** Families D, E and F: 1.20 and later. The context is a GuiGraphics, renamed GuiGraphicsExtractor in 26.1. */
final class GraphicsDraw extends BaseDraw {

    static final String[] CONTEXT = {
            "net.minecraft.client.gui.GuiGraphics", "net.minecraft.client.gui.GuiGraphicsExtractor"
    };

    private final Object font;
    private final Object window;
    private final Method screenWidth;
    private final Method screenHeight;
    private final Method pixelWidth;
    private final Method pixelHeight;
    private final Method guiScale;
    private final Method textWidth;
    private final Method text;
    private final Method rect;
    private final Method blit;
    private final Method item;
    private final Object blitMode; // null up to 1.21.1
    private final GlState gl;      // only up to 1.21.1
    private final Method parseId;  // null up to 1.20.6
    private final Constructor<?> newId;
    private final Method pose;
    private final Method push;
    private final Method pop;
    private final Method translate;
    private final Method scale;
    private final boolean flatPose; // two-dimensional from 1.21.6
    private final boolean layered;  // from 1.20.5 to 1.21.5, each part of the HUD is 200 in front of the one before
    private Object graphics;

    GraphicsDraw(Object minecraft) throws ReflectiveOperationException {
        Class<?> game = minecraft.getClass();
        ClassLoader loader = game.getClassLoader();
        font = Reflect.get(Reflect.field(game, "font"), minecraft);
        window = Reflect.get(Reflect.field(game, "window"), minecraft);
        screenWidth = Reflect.method(window.getClass(), "getGuiScaledWidth");
        screenHeight = Reflect.method(window.getClass(), "getGuiScaledHeight");
        pixelWidth = Reflect.method(window.getClass(), "getWidth");
        pixelHeight = Reflect.method(window.getClass(), "getHeight");
        guiScale = Reflect.method(window.getClass(), "getGuiScale");
        textWidth = Reflect.method(font.getClass(), new Class<?>[]{String.class}, "width");

        Class<?> context = Reflect.type(loader, CONTEXT);
        Class<?> resource = Reflect.type(loader, "net.minecraft.resources.Identifier", "net.minecraft.resources.ResourceLocation");
        Class<?> i = int.class;
        Class<?> f = float.class;
        text = Reflect.method(context, new Class<?>[]{font.getClass(), String.class, i, i, i, boolean.class}, "drawString", "text");
        rect = Reflect.method(context, new Class<?>[]{i, i, i, i, i}, "fill");

        item = Reflect.method(context, new Class<?>[]{Reflect.type(loader, "net.minecraft.world.item.ItemStack"), i, i}, "renderItem", "item");

        Method simpleBlit = Reflect.findMethod(context, new Class<?>[]{resource, i, i, f, f, i, i, i, i}, "blit");
        if (simpleBlit != null) {
            blit = simpleBlit;
            blitMode = null;
            gl = new GlState(loader);
        } else {
            blitMode = findBlitMode(loader, resource);
            gl = null;
            Class<?> modeType = blitMode instanceof Function ? Function.class : blitMode.getClass();
            blit = Reflect.method(context, new Class<?>[]{modeType, resource, i, i, f, f, i, i, i, i, i}, "blit");
        }

        parseId = Reflect.findMethod(resource, new Class<?>[]{String.class}, "parse");
        newId = parseId != null ? null : resource.getConstructor(String.class);

        pose = Reflect.method(context, "pose");
        Class<?> poseType = pose.getReturnType();
        Method flatPush = Reflect.findMethod(poseType, new Class<?>[0], "pushMatrix");
        flatPose = flatPush != null;
        layered = Reflect.findType(loader, "net.minecraft.client.gui.LayeredDraw") != null;
        push = flatPose ? flatPush : Reflect.method(poseType, "pushPose");
        pop = Reflect.method(poseType, "popMatrix", "popPose");
        translate = Reflect.method(poseType, GlState.floats(flatPose ? 2 : 3), "translate");
        scale = Reflect.method(poseType, GlState.floats(flatPose ? 2 : 3), "scale");
    }

    /** How to draw a texture: a RenderType factory in 1.21.4, then a pipeline object. */
    static Object findBlitMode(ClassLoader loader, Class<?> resource) throws ReflectiveOperationException {
        Class<?> guiPipeline = Reflect.findType(loader, "net.minecraft.client.gui.GuiPipeline");
        if (guiPipeline != null) return Reflect.get(Reflect.field(guiPipeline, "TEXTURED"), null);

        Class<?> pipelines = Reflect.findType(loader, "net.minecraft.client.renderer.RenderPipelines");
        Field pipeline = pipelines == null ? null : Reflect.findField(pipelines, "GUI_TEXTURED");
        if (pipeline != null) return Reflect.get(pipeline, null);

        Method renderType = Reflect.method(Reflect.type(loader, "net.minecraft.client.renderer.RenderType"),
                new Class<?>[]{resource}, "guiTextured");
        return (Function<Object, Object>) id -> Reflect.call(renderType, null, id);
    }

    @Override
    void start(Object context) {
        graphics = context;
        if (gl != null) gl.begin();
    }

    @Override
    void stop() {
        if (gl != null) gl.end();
        graphics = null;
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
        Reflect.call(text, graphics, font, value, x, y, argb, shadow);
    }

    @Override
    public void rect(int x, int y, int width, int height, int argb) {
        Reflect.call(rect, graphics, x, y, x + width, y + height, argb);
    }

    @Override
    public void texture(String id, int x, int y, float u, float v, int width, int height, int textureWidth, int textureHeight, int argb) {
        if (blitMode == null) {
            gl.prepare();
            gl.tint(argb);
            Reflect.call(blit, graphics, textureId(id), x, y, u, v, width, height, textureWidth, textureHeight);
            gl.tint(0xFFFFFFFF);
        } else {
            Reflect.call(blit, graphics, blitMode, textureId(id), x, y, u, v, width, height, textureWidth, textureHeight, argb);
        }
    }

    @Override
    public void item(ItemInfo value, int x, int y) {
        Reflect.call(item, graphics, value.getStack(), x, y);
    }

    @Override
    Object createTexture(String id) {
        OwnPictures.serve(id);
        if (parseId != null) return Reflect.call(parseId, null, id);
        try {
            return newId.newInstance(id);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    void pushMatrix() {
        Reflect.call(push, Reflect.call(pose, graphics));
    }

    @Override
    void popMatrix() {
        Reflect.call(pop, Reflect.call(pose, graphics));
    }

    @Override
    public void translate(float x, float y) {
        if (flatPose) Reflect.call(translate, Reflect.call(pose, graphics), x, y);
        else Reflect.call(translate, Reflect.call(pose, graphics), x, y, 0f);
    }

    @Override
    void raise() {
        if (!flatPose) Reflect.call(translate, Reflect.call(pose, graphics), 0f, 0f, 1f);
    }

    @Override
    void raiseAboveHud() {
        if (!flatPose) Reflect.call(translate, Reflect.call(pose, graphics), 0f, 0f, layered ? 1000f : 1f);
    }

    @Override
    void scaleMatrix(float factor) {
        if (flatPose) Reflect.call(scale, Reflect.call(pose, graphics), factor, factor);
        else Reflect.call(scale, Reflect.call(pose, graphics), factor, factor, 1f);
    }
}
