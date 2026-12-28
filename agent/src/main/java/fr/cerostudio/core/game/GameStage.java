package fr.cerostudio.core.game;

import fr.cerostudio.core.game.PictureDecoder.Picture;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

/** From 1.17.1: with the drawing methods and the textures of the game. */
final class GameStage extends Stage {

    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_LINEAR = 0x2601;
    private static final int GL_MAG_FILTER = 0x2800;
    private static final int GL_MIN_FILTER = 0x2801;
    private static final int GL_WRAP_S = 0x2802;
    private static final int GL_WRAP_T = 0x2803;
    private static final int GL_CLAMP_TO_EDGE = 0x812F;

    /** A texture that already has a picture. */
    private interface Texture {
        void change(Object image) throws ReflectiveOperationException;
    }

    private interface Factory {
        Texture create(String name, Object id, Object image) throws ReflectiveOperationException;
    }

    private interface Blit {
        void draw(Object id, int x, int y, int width, int height, float u, float v,
                  int partWidth, int partHeight, int textureWidth, int textureHeight, int argb);
    }

    private final Object window;
    private final Method guiWidth;
    private final Method guiHeight;
    private final Method windowHeight;
    private final Class<?> matrix;
    private final boolean graphics;    // from 1.20: a GuiGraphics, else a PoseStack
    private final Method pose;
    private final Method fill;
    private final Blit blit;
    private final Method flush;        // 1.21.4
    private final Method nextStratum;  // from 1.21.6
    private final Method resetColor;   // up to 1.21.1
    private final Method push;
    private final Method pop;
    private final Method translate;
    private final Method scale;
    private final Method rotate;
    private final Constructor<?> quaternion; // null from 1.21.6, where the matrices have two dimensions

    private final Constructor<?> newImage;
    private final Object rgba;
    private final Object manager;
    private final Method release;
    private final Method parseId;      // null up to 1.20.6
    private final Constructor<?> newId;
    private final Factory factory;

    private final Map<String, Object> ids = new HashMap<>();
    private final Map<String, Texture> textures = new HashMap<>();
    private Object context;

    GameStage(Object minecraft) throws ReflectiveOperationException {
        super(minecraft.getClass().getClassLoader());
        Class<?> game = minecraft.getClass();
        ClassLoader loader = game.getClassLoader();
        Class<?> i = int.class;
        Class<?> f = float.class;
        window = Reflect.get(Reflect.field(game, "window"), minecraft);
        guiWidth = Reflect.method(window.getClass(), "getGuiScaledWidth");
        guiHeight = Reflect.method(window.getClass(), "getGuiScaledHeight");
        windowHeight = Reflect.method(window.getClass(), "getHeight");
        Class<?> resource = Reflect.type(loader, "net.minecraft.resources.Identifier", "net.minecraft.resources.ResourceLocation");
        parseId = Reflect.findMethod(resource, new Class<?>[]{String.class}, "parse");
        newId = parseId != null ? null : resource.getConstructor(String.class);

        Class<?> drawing = Reflect.findType(loader, GraphicsDraw.CONTEXT);
        graphics = drawing != null;
        if (graphics) {
            pose = Reflect.method(drawing, "pose");
            matrix = pose.getReturnType();
            fill = Reflect.method(drawing, new Class<?>[]{i, i, i, i, i}, "fill");
        } else {
            drawing = Reflect.type(loader, "net.minecraft.client.gui.GuiComponent");
            pose = null;
            matrix = Reflect.type(loader, "com.mojang.blaze3d.vertex.PoseStack");
            fill = Reflect.method(drawing, new Class<?>[]{matrix, i, i, i, i, i}, "fill");
        }
        nextStratum = Reflect.findMethod(drawing, new Class<?>[0], "nextStratum");
        flush = nextStratum != null ? null : Reflect.findMethod(drawing, new Class<?>[0], "flush");

        Method plain = Reflect.findMethod(drawing, new Class<?>[]{graphics ? resource : matrix, i, i, i, i, f, f, i, i, i, i}, "blit");
        if (plain != null) {
            Class<?> state = Reflect.type(loader, "com.mojang.blaze3d.systems.RenderSystem");
            resetColor = Reflect.method(state, GlState.floats(4), "setShaderColor");
            blit = plainBlit(plain, state, resource);
        } else {
            resetColor = null;
            blit = coloredBlit(drawing, loader, resource);
        }

        Method flatPush = Reflect.findMethod(matrix, new Class<?>[0], "pushMatrix");
        boolean flat = flatPush != null;
        push = flat ? flatPush : Reflect.method(matrix, "pushPose");
        pop = Reflect.method(matrix, flat ? "popMatrix" : "popPose");
        translate = Reflect.method(matrix, flat ? GlState.floats(2) : new Class<?>[]{double.class, double.class, double.class}, "translate");
        scale = Reflect.method(matrix, GlState.floats(flat ? 2 : 3), "scale");
        if (flat) {
            quaternion = null;
            rotate = Reflect.method(matrix, new Class<?>[]{f}, "rotate");
        } else {
            Class<?> turn = Reflect.type(loader, "org.joml.Quaternionf", "com.mojang.math.Quaternion");
            quaternion = turn.getConstructor(f, f, f, f);
            rotate = Reflect.method(matrix, new Class<?>[]{turn}, "mulPose");
        }

        Class<?> imageType = Reflect.type(loader, "com.mojang.blaze3d.platform.NativeImage");
        Class<?> format = Reflect.type(loader, "com.mojang.blaze3d.platform.NativeImage$Format");
        rgba = Reflect.get(Reflect.field(format, "RGBA"), null);
        newImage = imageType.getDeclaredConstructor(format, i, i, boolean.class, long.class);
        newImage.setAccessible(true);
        manager = Reflect.get(Reflect.field(game, "textureManager"), minecraft);
        release = Reflect.method(manager.getClass(), new Class<?>[]{resource}, "release");
        Class<?> dynamic = Reflect.findType(loader, "net.minecraft.client.renderer.texture.DynamicTexture");
        factory = dynamic != null ? dynamicTextures(loader, dynamic, imageType, resource) : providers(loader, imageType, resource);
    }

    // --- Textures ---

    private static Object linear(ClassLoader loader) throws ReflectiveOperationException {
        Method cache = Reflect.findMethod(Reflect.type(loader, "com.mojang.blaze3d.systems.RenderSystem"), new Class<?>[0], "getSamplerCache");
        if (cache == null) return null;
        Object samplers = Reflect.call(cache, null);
        // Moved in 26.3.
        Class<?> filter = Reflect.type(loader, "com.mojang.blaze3d.textures.FilterMode", "com.mojang.renderpearl.api.textures.FilterMode");
        return Reflect.call(Reflect.method(samplers.getClass(), new Class<?>[]{filter}, "getClampToEdge"), samplers,
                Reflect.get(Reflect.field(filter, "LINEAR"), null));
    }

    /** The texture frees its last image. */
    private Factory dynamicTextures(ClassLoader loader, Class<?> type, Class<?> imageType, Class<?> resource) throws ReflectiveOperationException {
        Constructor<?> named = constructor(type, Supplier.class, imageType);
        Constructor<?> plain = named != null ? null : type.getConstructor(imageType);
        Method setPixels = Reflect.method(type, new Class<?>[]{imageType}, "setPixels");
        Method upload = Reflect.method(type, "upload");
        Method register = Reflect.method(manager.getClass(),
                new Class<?>[]{resource, Reflect.type(loader, "net.minecraft.client.renderer.texture.AbstractTexture")}, "register");
        Field sampler = Reflect.findField(type, "sampler");       // from 1.21.11
        Object linear = sampler == null ? null : linear(loader);
        Field blur = Reflect.findField(type, "defaultBlur");      // 1.21.4: set again by the game before it draws
        Class<?> gl = Reflect.type(loader, "org.lwjgl.opengl.GL11");
        Method parameter = Reflect.method(gl, new Class<?>[]{int.class, int.class, int.class}, "glTexParameteri");
        return (name, id, image) -> {
            Object texture = named != null ? named.newInstance((Supplier<String>) () -> name, image) : plain.newInstance(image);
            if (sampler != null) Reflect.set(sampler, texture, linear);
            if (blur != null) Reflect.set(blur, texture, true);
            Reflect.call(register, manager, id, texture);
            Texture result = next -> {
                if (next != null) Reflect.call(setPixels, texture, next);
                Reflect.call(upload, texture);
                if (sampler != null) return;
                // The texture is still bound. The game forgets this at every upload.
                Reflect.call(parameter, null, GL_TEXTURE_2D, GL_MIN_FILTER, GL_LINEAR);
                Reflect.call(parameter, null, GL_TEXTURE_2D, GL_MAG_FILTER, GL_LINEAR);
                Reflect.call(parameter, null, GL_TEXTURE_2D, GL_WRAP_S, GL_CLAMP_TO_EDGE);
                Reflect.call(parameter, null, GL_TEXTURE_2D, GL_WRAP_T, GL_CLAMP_TO_EDGE);
            };
            if (sampler == null) result.change(null);
            return result;
        };
    }

    private static Constructor<?> constructor(Class<?> type, Class<?>... params) {
        try {
            return type.getConstructor(params);
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    /** From 26.4. The images are ours to free. */
    private Factory providers(ClassLoader loader, Class<?> imageType, Class<?> resource) throws ReflectiveOperationException {
        String folder = "net.minecraft.client.renderer.texture.";
        Object linear = linear(loader);
        Class<?> resources = Reflect.type(loader, folder + "TextureResources");
        Method texture = Reflect.method(resources, "texture");
        Method create = null;
        for (Method method : resources.getDeclaredMethods()) {
            if (method.getName().equals("from2dImage") && method.getParameterTypes().length == 3) create = method;
        }
        if (create == null) throw new NoSuchMethodException(resources.getName() + ".from2dImage");
        Method newTexture = create;
        Constructor<?> provider = Reflect.type(loader, folder + "ExternalTextureProvider").getConstructor(resources);
        Method register = Reflect.method(manager.getClass(),
                new Class<?>[]{resource, Reflect.type(loader, folder + "TextureProvider")}, "registerProvider");
        Method device = Reflect.method(Reflect.type(loader, "com.mojang.blaze3d.systems.RenderSystem"), "getDevice");
        Method encoder = Reflect.method(device.getReturnType(), "createCommandEncoder");
        Method write = Reflect.method(imageType, new Class<?>[]{encoder.getReturnType(), texture.getReturnType()}, "writeToGpuTexture");
        Method close = Reflect.method(imageType, "close");
        return (name, id, image) -> {
            Object created = Reflect.call(newTexture, null, (Supplier<String>) () -> name, image, linear);
            Reflect.call(close, image);
            Reflect.call(register, manager, id, provider.newInstance(created));
            Object target = Reflect.call(texture, created);
            return next -> {
                Reflect.call(write, next, Reflect.call(encoder, Reflect.call(device, null)), target);
                Reflect.call(close, next);
            };
        };
    }

    private Object id(String texture) {
        return ids.computeIfAbsent(texture, name -> {
            if (parseId != null) return Reflect.call(parseId, null, "cero:intro/" + name);
            try {
                return newId.newInstance("cero:intro/" + name);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    @Override
    void upload(String texture, Picture picture) throws ReflectiveOperationException {
        Object image = newImage.newInstance(rgba, picture.width, picture.height, true, picture.address);
        Texture existing = textures.get(texture);
        if (existing != null) existing.change(image);
        else textures.put(texture, factory.create(texture, id(texture), image));
    }

    @Override
    void remove(String texture) {
        if (textures.remove(texture) != null) Reflect.call(release, manager, id(texture));
    }

    // --- Drawing ---

    /** Up to 1.21.1: the color is a state. */
    private Blit plainBlit(Method blit, Class<?> state, Class<?> resource) throws ReflectiveOperationException {
        Method enableBlend = Reflect.method(state, "enableBlend");
        Method blendFunc = Reflect.method(state, "defaultBlendFunc");
        Method shaderTexture = graphics ? null : Reflect.method(state, new Class<?>[]{int.class, resource}, "setShaderTexture");
        return (id, x, y, width, height, u, v, partWidth, partHeight, textureWidth, textureHeight, argb) -> {
            Reflect.call(enableBlend, null); // a filled rectangle turns it off
            Reflect.call(blendFunc, null);
            Reflect.call(resetColor, null, (argb >> 16 & 0xFF) / 255f, (argb >> 8 & 0xFF) / 255f, (argb & 0xFF) / 255f, (argb >>> 24) / 255f);
            if (graphics) {
                Reflect.call(blit, context, id, x, y, width, height, u, v, partWidth, partHeight, textureWidth, textureHeight);
            } else {
                Reflect.call(shaderTexture, null, 0, id);
                Reflect.call(blit, null, context, x, y, width, height, u, v, partWidth, partHeight, textureWidth, textureHeight);
            }
        };
    }

    private Blit coloredBlit(Class<?> drawing, ClassLoader loader, Class<?> resource) throws ReflectiveOperationException {
        Object mode = GraphicsDraw.findBlitMode(loader, resource);
        Class<?> i = int.class;
        Class<?> f = float.class;
        Method blit = Reflect.method(drawing, new Class<?>[]{mode instanceof Function ? Function.class : mode.getClass(),
                resource, i, i, f, f, i, i, i, i, i, i, i}, "blit");
        return (id, x, y, width, height, u, v, partWidth, partHeight, textureWidth, textureHeight, argb) ->
                Reflect.call(blit, context, mode, id, x, y, u, v, width, height, partWidth, partHeight, textureWidth, textureHeight, argb);
    }

    private Object matrix() {
        return graphics ? Reflect.call(pose, context) : context;
    }

    @Override
    void begin(Object context) {
        this.context = context;
        if (context == null) { // some screens of 1.17.1 and 1.18.2 do not give it
            try {
                this.context = matrix.getConstructor().newInstance();
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
        push();
    }

    @Override
    void end() {
        pop();
        if (flush != null) Reflect.call(flush, context);
        if (resetColor != null) Reflect.call(resetColor, null, 1f, 1f, 1f, 1f);
        context = null;
    }

    @Override
    void raise(int height) {
        if (nextStratum != null) Reflect.call(nextStratum, context);
        else if (flush != null) Reflect.call(flush, context);
        if (quaternion != null) Reflect.call(translate, matrix(), 0d, 0d, (double) height);
    }

    @Override
    int width() {
        return Reflect.callInt(guiWidth, window);
    }

    @Override
    int height() {
        return Reflect.callInt(guiHeight, window);
    }

    @Override
    int windowHeight() {
        return Reflect.callInt(windowHeight, window);
    }

    @Override
    void fill(int left, int top, int right, int bottom, int argb) {
        if (graphics) Reflect.call(fill, context, left, top, right, bottom, argb);
        else Reflect.call(fill, null, context, left, top, right, bottom, argb);
    }

    @Override
    void draw(String texture, int x, int y, int width, int height, float u, float v,
              int partWidth, int partHeight, int textureWidth, int textureHeight, int argb) {
        blit.draw(id(texture), x, y, width, height, u, v, partWidth, partHeight, textureWidth, textureHeight, argb);
    }

    @Override
    void push() {
        Reflect.call(push, matrix());
    }

    @Override
    void pop() {
        Reflect.call(pop, matrix());
    }

    @Override
    void translate(float x, float y) {
        if (quaternion == null) Reflect.call(translate, matrix(), x, y);
        else Reflect.call(translate, matrix(), (double) x, (double) y, 0d);
    }

    @Override
    void scale(float factor) {
        if (quaternion == null) Reflect.call(scale, matrix(), factor, factor);
        else Reflect.call(scale, matrix(), factor, factor, 1f);
    }

    @Override
    void rotate(float degrees) {
        double angle = Math.toRadians(degrees);
        try {
            Reflect.call(rotate, matrix(), quaternion == null ? (Object) (float) angle
                    : quaternion.newInstance(0f, 0f, (float) Math.sin(angle / 2), (float) Math.cos(angle / 2)));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
