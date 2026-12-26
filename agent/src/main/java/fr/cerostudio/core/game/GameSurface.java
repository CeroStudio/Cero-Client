package fr.cerostudio.core.game;

import fr.cerostudio.core.ui.Surface;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Tiles kept in textures of the game. */
final class GameSurface implements Surface {

    private interface Texture {
        void upload(int[] argb);
    }

    private interface Factory {
        Texture create(String id) throws ReflectiveOperationException;
    }

    private static final String ID = "cero:ui/";

    private final BaseDraw draw;
    private final Factory factory;
    private final List<Texture> textures = new ArrayList<>();

    GameSurface(Object minecraft, BaseDraw draw) throws ReflectiveOperationException {
        this.draw = draw;
        ClassLoader loader = minecraft.getClass().getClassLoader();
        factory = Reflect.findType(loader, "com.mojang.blaze3d.platform.NativeImage") == null
                ? legacy(minecraft, loader) : modern(minecraft, loader);
    }

    /** Up to 1.12.2: an array of ARGB colors. */
    private Factory legacy(Object minecraft, ClassLoader loader) throws ReflectiveOperationException {
        Class<?> type = Reflect.type(loader, "net.minecraft.client.renderer.texture.DynamicTexture");
        Constructor<?> constructor = type.getConstructor(int.class, int.class);
        Method data = Reflect.method(type, "func_110565_c");
        Method update = Reflect.method(type, "func_110564_a");
        Object manager = Reflect.call(Reflect.method(minecraft.getClass(), "func_110434_K"), minecraft);
        Method register = Reflect.method(manager.getClass(), new Class<?>[]{Reflect.type(loader, "net.minecraft.util.ResourceLocation"),
                Reflect.type(loader, "net.minecraft.client.renderer.texture.ITextureObject")}, "func_110579_a");
        return id -> {
            Object texture = constructor.newInstance(TILE, TILE);
            Reflect.call(register, manager, draw.textureId(id), texture);
            int[] pixels = (int[]) Reflect.call(data, texture);
            return argb -> {
                System.arraycopy(argb, 0, pixels, 0, argb.length);
                Reflect.call(update, texture);
            };
        };
    }

    /** Later: native memory, with red and blue swapped. */
    private Factory modern(Object minecraft, ClassLoader loader) throws ReflectiveOperationException {
        Class<?> imageType = Reflect.type(loader, "com.mojang.blaze3d.platform.NativeImage");
        Constructor<?> newImage = imageType.getConstructor(int.class, int.class, boolean.class);
        Field pixels = Reflect.field(imageType, "pixels");
        Method buffer = Reflect.method(Reflect.type(loader, "org.lwjgl.system.MemoryUtil"),
                new Class<?>[]{long.class, int.class}, "memIntBuffer");
        Object manager = Reflect.get(Reflect.field(minecraft.getClass(), "textureManager"), minecraft);
        Class<?> resource = Reflect.type(loader, "net.minecraft.resources.Identifier", "net.minecraft.resources.ResourceLocation");
        Class<?> type = Reflect.findType(loader, "net.minecraft.client.renderer.texture.DynamicTexture");
        ImageTextures textures = type == null ? providers(manager, loader, imageType, resource)
                : dynamicTextures(manager, loader, type, imageType, resource);
        return id -> {
            Object image = newImage.newInstance(TILE, TILE, true);
            IntBuffer memory = (IntBuffer) Reflect.call(buffer, null, Reflect.get(pixels, image), TILE * TILE);
            Runnable update = textures.create(id, image);
            int[] swapped = new int[TILE * TILE];
            return argb -> {
                for (int i = 0; i < argb.length; i++) {
                    int c = argb[i];
                    swapped[i] = c & 0xFF00FF00 | c >> 16 & 0xFF | (c & 0xFF) << 16;
                }
                memory.clear();
                memory.put(swapped);
                update.run();
            };
        };
    }

    /** Registers a texture showing an image, and returns how to update it. */
    private interface ImageTextures {
        Runnable create(String id, Object image) throws ReflectiveOperationException;
    }

    private ImageTextures dynamicTextures(Object manager, ClassLoader loader, Class<?> type, Class<?> imageType, Class<?> resource)
            throws ReflectiveOperationException {
        Method upload = Reflect.method(type, "upload");
        // Another type in 1.14.4.
        Class<?> registered = Reflect.type(loader, "net.minecraft.client.renderer.texture.TextureObject",
                "net.minecraft.client.renderer.texture.AbstractTexture");
        Method register = Reflect.method(manager.getClass(), new Class<?>[]{resource, registered}, "register");
        return (id, image) -> {
            Object texture = newTexture(type, imageType, id, image);
            Reflect.call(register, manager, draw.textureId(id), texture);
            return () -> Reflect.call(upload, texture);
        };
    }

    private static Object newTexture(Class<?> type, Class<?> imageType, String id, Object image) throws ReflectiveOperationException {
        try {
            for (Constructor<?> constructor : type.getConstructors()) {
                Class<?>[] params = constructor.getParameterTypes();
                if (params.length == 1 && params[0] == imageType) return constructor.newInstance(image);
                if (params.length == 2 && params[1] == imageType) return constructor.newInstance((Supplier<String>) () -> id, image);
            }
        } catch (InvocationTargetException e) {
            throw new IllegalStateException(e.getCause());
        }
        throw new NoSuchMethodException(type.getName() + ".<init>");
    }

    /** From 26.4. */
    private ImageTextures providers(Object manager, ClassLoader loader, Class<?> imageType, Class<?> resource) throws ReflectiveOperationException {
        String folder = "net.minecraft.client.renderer.texture.";
        Class<?> resources = Reflect.type(loader, folder + "TextureResources");
        Method create = Reflect.method(resources, new Class<?>[]{Supplier.class, imageType}, "from2dImage");
        Method texture = Reflect.method(resources, "texture");
        Constructor<?> provider = Reflect.type(loader, folder + "ExternalTextureProvider").getConstructor(resources);
        Method register = Reflect.method(manager.getClass(),
                new Class<?>[]{resource, Reflect.type(loader, folder + "TextureProvider")}, "registerProvider");
        Method device = Reflect.method(Reflect.type(loader, "com.mojang.blaze3d.systems.RenderSystem"), "getDevice");
        Method encoder = Reflect.method(device.getReturnType(), "createCommandEncoder");
        Method write = Reflect.method(imageType, new Class<?>[]{encoder.getReturnType(), texture.getReturnType()}, "writeToGpuTexture");
        return (id, image) -> {
            Object created = Reflect.call(create, null, (Supplier<String>) () -> id, image);
            Reflect.call(register, manager, draw.textureId(id), provider.newInstance(created));
            Object target = Reflect.call(texture, created);
            return () -> Reflect.call(write, image, Reflect.call(encoder, Reflect.call(device, null)), target);
        };
    }

    @Override
    public void upload(int tile, int[] argb) {
        try {
            while (textures.size() <= tile) textures.add(null);
            if (textures.get(tile) == null) textures.set(tile, factory.create(ID + tile));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        textures.get(tile).upload(argb);
    }

    @Override
    public void show(int tile, int x, int y) {
        draw.texture(ID + tile, x, y, 0, 0, TILE, TILE, TILE, TILE);
    }
}
