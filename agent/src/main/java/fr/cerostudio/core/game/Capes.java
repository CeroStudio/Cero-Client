package fr.cerostudio.core.game;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.player.PlayerIdentity;
import fr.cerostudio.core.social.Players;
import fr.cerostudio.core.social.Wardrobe;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Gives our capes to the game, which draws and moves them like its own: under the armor, with the elytra,
 * and hidden by its option. A cape of CeroClient goes before the one of Mojang. The player of this game also gets
 * the skin and the cape chosen since the start: the game only asks Mojang once.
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
    private final int body = 0;
    private int cape;
    private int elytra;
    private int model;
    private final ClassLoader loader;
    private final boolean legacy;

    Capes(ClassLoader loader, NameLogo identity, boolean legacy) throws ReflectiveOperationException {
        this.identity = identity;
        this.loader = loader;
        this.legacy = legacy;
        if (legacy) {
            Constructor<?> newId = Reflect.type(loader, "net.minecraft.util.ResourceLocation").getConstructor(String.class);
            for (String name : KNOWN) {
                try (InputStream in = file(name)) {
                    pictures.put(name, register(loader, "cero:capes/" + name, ImageIO.read(in)));
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            }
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
        model = elytra + 1;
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

    private static Object register(ClassLoader loader, String name, BufferedImage image) throws ReflectiveOperationException {
        Class<?> game = Reflect.type(loader, "net.minecraft.client.Minecraft");
        Object id = Reflect.type(loader, "net.minecraft.util.ResourceLocation").getConstructor(String.class).newInstance(name);
        Object textures = Reflect.call(Reflect.method(game, "func_110434_K"), Reflect.call(Reflect.method(game, "func_71410_x"), null));
        Object texture = Reflect.type(loader, "net.minecraft.client.renderer.texture.DynamicTexture").getConstructor(BufferedImage.class).newInstance(image);
        Reflect.call(Reflect.method(textures.getClass(), new Class<?>[]{id.getClass(),
                Reflect.type(loader, "net.minecraft.client.renderer.texture.ITextureObject")}, "func_110579_a"), textures, id, texture);
        return id;
    }

    // --- What the player of this game chose ---

    private static boolean isSelf(String id) {
        PlayerIdentity self = CeroApi.player();
        return id.equalsIgnoreCase(self.getUsername()) || id.equals(self.getUuid().toString());
    }

    /** Null for the others, and if it is still the one of the start. */
    Wardrobe.Worn skinOf(Object player) throws ReflectiveOperationException {
        Wardrobe.Worn worn = Wardrobe.skin();
        return worn != null && isSelf(identity.of(player)) ? worn : null;
    }

    private Object texture(Wardrobe.Worn worn) throws ReflectiveOperationException {
        Object picture = pictures.get(worn.name);
        if (picture != null || worn.image == null) return picture;
        if (legacy) {
            picture = register(loader, "cero:worn/" + worn.name, worn.image);
        } else {
            String file = "cero:textures/worn/" + worn.name + ".png";
            LogoPack.WORN.put(file, worn.png);
            picture = picture(loader, "cero:worn/" + worn.name, file);
        }
        pictures.put(worn.name, picture);
        return picture;
    }

    // --- Up to 1.20.1 ---

    Object cape(Object player, Object own) throws ReflectiveOperationException {
        String id = identity.of(player);
        Wardrobe.Worn worn = Wardrobe.cape();
        if (worn != null && isSelf(id)) return texture(worn);
        Object ours = ours(id);
        return ours == null ? own : ours;
    }

    private Object ours(String id) {
        String name = Players.cape(id);
        return name == null ? null : pictures.get(name);
    }

    /** From 1.9: without this, the elytra would have the picture of the cape. Those of Mojang also have one for them. */
    Object wings(Object player, Object own) throws ReflectiveOperationException {
        String id = identity.of(player);
        Wardrobe.Worn worn = Wardrobe.cape();
        if (worn != null && isSelf(id)) return worn.image != null ? texture(worn) : wings;
        return own == null && ours(id) != null ? wings : own;
    }

    Object skinTexture(Object player, Object own) throws ReflectiveOperationException {
        Wardrobe.Worn worn = skinOf(player);
        return worn == null ? own : texture(worn);
    }

    String model(Object player, String own) throws ReflectiveOperationException {
        Wardrobe.Worn worn = skinOf(player);
        return worn == null ? own : worn.slim ? "slim" : "default";
    }

    // --- From 1.20.2 ---

    /** Everything is in one object, asked many times in a frame. */
    Object skin(Object player, Object own) throws ReflectiveOperationException {
        String id = identity.of(player);
        boolean self = (Wardrobe.skin() != null || Wardrobe.cape() != null) && isSelf(id);
        Wardrobe.Worn chosen = self ? Wardrobe.cape() : null;
        Wardrobe.Worn dress = self ? Wardrobe.skin() : null;
        String name = chosen != null ? chosen.name : Players.cape(id);
        Object ours = chosen != null ? texture(chosen) : name == null ? null : pictures.get(name);
        if (ours == null && chosen == null && dress == null) return own;
        Map<Object, Object> made = skins.computeIfAbsent(name + "/" + (dress == null ? "" : dress.name), key -> new WeakHashMap<>());
        Object skin = made.get(own);
        if (skin == null) {
            Object[] values = new Object[parts.length];
            for (int i = 0; i < parts.length; i++) values[i] = Reflect.call(parts[i], own);
            if (chosen != null) {
                values[cape] = ours;
                values[elytra] = chosen.image != null ? ours : wings;
            } else if (ours != null) {
                values[cape] = ours;
                if (values[elytra] == null) values[elytra] = wings;
            }
            if (dress != null) {
                values[body] = texture(dress);
                values[model] = Reflect.call(Reflect.method(values[model].getClass(), new Class<?>[]{String.class}, "valueOf"), null, dress.slim ? "SLIM" : "WIDE");
            }
            skin = newSkin.newInstance(values);
            made.put(own, skin);
        }
        return skin;
    }
}
