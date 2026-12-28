package fr.cerostudio.core.game;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.core.social.Players;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Gives our capes to the game, which draws and moves them like its own: under the armor, with the elytra,
 * and hidden by its option. A cape of CeroClient goes before the one of Mojang.
 */
final class Capes {

    /** One that the server knows and not this version of the agent is not shown. */
    static final String[] KNOWN = {"ceroclient"};

    private final NameLogo identity;
    private final Map<String, Object> pictures = new HashMap<>();
    private final Map<String, Map<Object, Object>> skins = new HashMap<>(); // changed ones, by cape then by the one of the game
    private final Object wings; // the usual ones: a cape has no drawing for them
    private Constructor<?> newSkin;
    private Method[] parts; // of a skin, in the order of its constructor
    private int cape;
    private int elytra;

    Capes(ClassLoader loader, NameLogo identity, boolean legacy) throws ReflectiveOperationException {
        this.identity = identity;
        if (legacy) {
            Constructor<?> newId = Reflect.type(loader, "net.minecraft.util.ResourceLocation").getConstructor(String.class);
            for (String name : KNOWN) pictures.put(name, register(loader, newId.newInstance("cero:capes/" + name), name));
            wings = newId.newInstance("textures/entity/elytra.png");
            return;
        }
        // The pictures are in our resource pack.
        for (String name : KNOWN) pictures.put(name, picture(loader, "cero:capes/" + name, "cero:textures/capes/" + name + ".png"));
        boolean moved = Reflect.findType(loader, "net.minecraft.client.renderer.entity.layers.WingsLayer") != null; // 1.21.2
        wings = picture(loader, "minecraft:elytra", "minecraft:textures/entity/" + (moved ? "equipment/wings/" : "") + "elytra.png");

        Class<?> skin = Reflect.findType(loader, "net.minecraft.world.entity.player.PlayerSkin", "net.minecraft.client.resources.PlayerSkin");
        if (skin == null) return;
        boolean old = Reflect.findMethod(skin, new Class<?>[0], "capeTexture") != null; // from 1.20.2 to 1.21.8
        String[] names = old ? new String[]{"texture", "textureUrl", "capeTexture", "elytraTexture", "model", "secure"}
                : new String[]{"body", "cape", "elytra", "model", "secure"};
        cape = old ? 2 : 1;
        elytra = cape + 1;
        parts = new Method[names.length];
        Class<?>[] types = new Class<?>[names.length];
        for (int i = 0; i < names.length; i++) {
            parts[i] = Reflect.method(skin, names[i]);
            types[i] = parts[i].getReturnType();
        }
        newSkin = skin.getConstructor(types);
    }

    /** What the game expects: the place of the file, inside another object from 1.21.9. */
    private static Object picture(ClassLoader loader, String name, String file) throws ReflectiveOperationException {
        Class<?> id = Reflect.type(loader, "net.minecraft.resources.Identifier", "net.minecraft.resources.ResourceLocation");
        Class<?> asset = Reflect.findType(loader, "net.minecraft.core.ClientAsset$ResourceTexture");
        return asset == null ? LogoPack.id(id, file) : asset.getConstructor(id, id).newInstance(LogoPack.id(id, name), LogoPack.id(id, file));
    }

    static InputStream file(String name) {
        return CeroApi.class.getResourceAsStream("/cero/capes/" + name + ".png");
    }

    private static Object register(ClassLoader loader, Object id, String name) throws ReflectiveOperationException {
        Class<?> game = Reflect.type(loader, "net.minecraft.client.Minecraft");
        Object textures = Reflect.call(Reflect.method(game, "func_110434_K"), Reflect.call(Reflect.method(game, "func_71410_x"), null));
        try (InputStream in = file(name)) {
            Object texture = Reflect.type(loader, "net.minecraft.client.renderer.texture.DynamicTexture")
                    .getConstructor(java.awt.image.BufferedImage.class).newInstance(ImageIO.read(in));
            Reflect.call(Reflect.method(textures.getClass(), new Class<?>[]{id.getClass(),
                    Reflect.type(loader, "net.minecraft.client.renderer.texture.ITextureObject")}, "func_110579_a"), textures, id, texture);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return id;
    }

    /** Picture of the cape of this player, or null. */
    Object of(Object player) throws ReflectiveOperationException {
        String cape = Players.cape(identity.of(player));
        return cape == null ? null : pictures.get(cape);
    }

    /** From 1.9 to 1.20.1: without this, the elytra would have the picture of the cape. */
    Object wings(Object player, Object own) throws ReflectiveOperationException {
        return own == null && of(player) != null ? wings : own;
    }

    /** From 1.20.2: everything is in one object, asked many times in a frame. */
    Object skin(Object player, Object own) throws ReflectiveOperationException {
        String name = Players.cape(identity.of(player));
        Object picture = name == null ? null : pictures.get(name);
        if (picture == null) return own;
        Map<Object, Object> made = skins.computeIfAbsent(name, key -> new WeakHashMap<>());
        Object skin = made.get(own);
        if (skin == null) {
            Object[] values = new Object[parts.length];
            for (int i = 0; i < parts.length; i++) values[i] = Reflect.call(parts[i], own);
            values[cape] = picture;
            if (values[elytra] == null) values[elytra] = wings;
            skin = newSkin.newInstance(values);
            made.put(own, skin);
        }
        return skin;
    }
}
