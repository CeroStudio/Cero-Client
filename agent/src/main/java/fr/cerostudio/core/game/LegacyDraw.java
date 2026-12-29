package fr.cerostudio.core.game;

import fr.cerostudio.api.game.ItemInfo;

import java.awt.image.BufferedImage;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Family A: 1.7.10 to 1.12.2, SRG names. */
final class LegacyDraw extends BaseDraw {

    private final Object minecraft;
    private final GlState gl;
    private final Field font;
    private final Method textWidth;
    private final Method text;
    private final boolean intText; // 1.7.10
    private final Method rect;
    private final Method blit;
    private final Method textureManager;
    private final Method bind;
    private final Constructor<?> identifier;
    private final Constructor<?> resolution;
    private final Field displayWidth;
    private final Field displayHeight;
    private final Method scaledWidth;
    private final Method scaledHeight;
    private final Method scaleFactor;
    private final Object itemRenderer;
    private final Method item;
    private final Method light;
    private final Method noLight;
    private int width;
    private int height;
    private int factor;

    LegacyDraw(Object minecraft) throws ReflectiveOperationException {
        this.minecraft = minecraft;
        Class<?> game = minecraft.getClass();
        ClassLoader loader = game.getClassLoader();
        gl = new GlState(loader);
        font = Reflect.field(game, "field_71466_p");
        textWidth = Reflect.method(font.getType(), new Class<?>[]{String.class}, "func_78256_a");
        Method floatText = Reflect.findMethod(font.getType(),
                new Class<?>[]{String.class, float.class, float.class, int.class, boolean.class}, "func_175065_a");
        intText = floatText == null;
        text = !intText ? floatText : Reflect.method(font.getType(),
                new Class<?>[]{String.class, int.class, int.class, int.class, boolean.class}, "func_85187_a");

        Class<?> gui = Reflect.type(loader, "net.minecraft.client.gui.Gui");
        rect = Reflect.method(gui, new Class<?>[]{int.class, int.class, int.class, int.class, int.class}, "func_73734_a");
        blit = Reflect.method(gui, new Class<?>[]{int.class, int.class, float.class, float.class,
                int.class, int.class, float.class, float.class}, "func_146110_a");
        Class<?> resource = Reflect.type(loader, "net.minecraft.util.ResourceLocation");
        identifier = resource.getConstructor(String.class);
        textureManager = Reflect.method(game, "func_110434_K");
        bind = Reflect.method(textureManager.getReturnType(), new Class<?>[]{resource}, "func_110577_a");

        Method renderer = Reflect.findMethod(game, new Class<?>[0], "func_175599_af");
        Class<?> stack = Reflect.type(loader, "net.minecraft.item.ItemStack");
        if (renderer != null) {
            itemRenderer = Reflect.call(renderer, minecraft);
            item = Reflect.method(renderer.getReturnType(), new Class<?>[]{stack, int.class, int.class}, "func_180450_b");
        } else {
            Class<?> type = Reflect.type(loader, "net.minecraft.client.renderer.entity.RenderItem"); // 1.7.10
            itemRenderer = type.getConstructor().newInstance();
            item = Reflect.method(type, new Class<?>[]{font.getType(), textureManager.getReturnType(), stack, int.class, int.class}, "func_82406_b");
        }
        Class<?> lights = Reflect.type(loader, "net.minecraft.client.renderer.RenderHelper");
        light = Reflect.method(lights, "func_74520_c");
        noLight = Reflect.method(lights, "func_74518_a");

        Class<?> scaled = Reflect.type(loader, "net.minecraft.client.gui.ScaledResolution");
        resolution = scaled.getConstructors()[0]; // (Minecraft), or (Minecraft, int, int) in 1.7.10
        displayWidth = Reflect.field(game, "field_71443_c");
        displayHeight = Reflect.field(game, "field_71440_d");
        scaledWidth = Reflect.method(scaled, "func_78326_a");
        scaleFactor = Reflect.method(scaled, "func_78325_e");
        scaledHeight = Reflect.method(scaled, "func_78328_b");
    }

    @Override
    void start(Object context) {
        measure();
        gl.begin();
    }

    @Override
    void measure() {
        try {
            Object scaled = resolution.getParameterTypes().length == 1
                    ? resolution.newInstance(minecraft)
                    : resolution.newInstance(minecraft, Reflect.get(displayWidth, minecraft), Reflect.get(displayHeight, minecraft));
            width = Reflect.callInt(scaledWidth, scaled);
            height = Reflect.callInt(scaledHeight, scaled);
            factor = Reflect.callInt(scaleFactor, scaled);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    void stop() {
        gl.end();
    }

    @Override
    public int screenWidth() {
        return width;
    }

    @Override
    public int screenHeight() {
        return height;
    }

    @Override
    int pixelWidth() {
        return (Integer) Reflect.get(displayWidth, minecraft);
    }

    @Override
    int pixelHeight() {
        return (Integer) Reflect.get(displayHeight, minecraft);
    }

    @Override
    double guiScale() {
        return factor;
    }

    @Override
    public int textWidth(String value) {
        return Reflect.callInt(textWidth, Reflect.get(font, minecraft), value);
    }

    @Override
    public int textHeight() {
        return 9;
    }

    @Override
    public void text(String value, int x, int y, int argb, boolean shadow) {
        gl.prepare();
        Object target = Reflect.get(font, minecraft);
        if (intText) Reflect.call(text, target, value, x, y, argb, shadow);
        else Reflect.call(text, target, value, (float) x, (float) y, argb, shadow);
    }

    @Override
    public void rect(int x, int y, int width, int height, int argb) {
        Reflect.call(rect, null, x, y, x + width, y + height, argb);
    }

    @Override
    public void texture(String id, int x, int y, float u, float v, int width, int height, int textureWidth, int textureHeight, int argb) {
        gl.prepare();
        gl.tint(argb);
        Reflect.call(bind, Reflect.call(textureManager, minecraft), textureId(id));
        Reflect.call(blit, null, x, y, u, v, width, height, (float) textureWidth, (float) textureHeight);
    }

    @Override
    public void item(ItemInfo value, int x, int y) {
        gl.prepare();
        gl.rescaleNormals(true);
        Reflect.call(light, null);
        if (intText) Reflect.call(item, itemRenderer, Reflect.get(font, minecraft), Reflect.call(textureManager, minecraft), value.getStack(), x, y);
        else Reflect.call(item, itemRenderer, value.getStack(), x, y);
        Reflect.call(noLight, null);
        gl.rescaleNormals(false);
        gl.prepare();
    }

    @Override
    Object createTexture(String id) {
        try {
            BufferedImage own = Widgets.image(id);
            if (own != null) {
                Object texture = Capes.register(minecraft.getClass().getClassLoader(), id, own);
                Reflect.call(bind, Reflect.call(textureManager, minecraft), texture);
                gl.smoothTexture();
                return texture;
            }
            own = OwnPictures.image(id);
            if (own != null) return Capes.register(minecraft.getClass().getClassLoader(), id, own);
            return identifier.newInstance(id);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    void bind(String id) {
        Reflect.call(bind, Reflect.call(textureManager, minecraft), textureId(id));
    }

    @Override
    void pushMatrix() {
        gl.push();
    }

    @Override
    void popMatrix() {
        gl.pop();
    }

    @Override
    public void translate(float x, float y) {
        gl.translate(x, y);
    }

    @Override
    void scaleMatrix(float factor) {
        gl.scale(factor);
    }
}
