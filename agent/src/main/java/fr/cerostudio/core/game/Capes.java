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
    private Method body;
    private Method elytra;
    private Method shape;
    private Method secure;
    private Constructor<?> newSkin;

    Capes(ClassLoader loader, NameLogo identity, boolean legacy) throws ReflectiveOperationException {
        this.identity = identity;
        if (legacy) {
            Constructor<?> newId = Reflect.type(loader, "net.minecraft.util.ResourceLocation").getConstructor(String.class);
            for (String name : KNOWN) pictures.put(name, register(loader, newId.newInstance("cero:capes/" + name), name));
            wings = newId.newInstance("textures/entity/elytra.png");
            return;
        }
        // The pictures are in our resource pack.
        Class<?> id = Reflect.type(loader, "net.minecraft.resources.Identifier");
        Method parse = Reflect.method(id, new Class<?>[]{String.class}, "parse");
        Constructor<?> newPicture = Reflect.type(loader, "net.minecraft.core.ClientAsset$ResourceTexture").getConstructor(id, id);
        for (String name : KNOWN) {
            pictures.put(name, newPicture.newInstance(Reflect.call(parse, null, "cero:capes/" + name), Reflect.call(parse, null, "cero:textures/capes/" + name + ".png")));
        }
        wings = newPicture.newInstance(Reflect.call(parse, null, "minecraft:elytra"),
                Reflect.call(parse, null, "minecraft:textures/entity/equipment/wings/elytra.png"));
        Class<?> skin = Reflect.type(loader, "net.minecraft.world.entity.player.PlayerSkin");
        body = Reflect.method(skin, "body");
        elytra = Reflect.method(skin, "elytra");
        shape = Reflect.method(skin, "model");
        secure = Reflect.method(skin, "secure");
        newSkin = skin.getConstructor(body.getReturnType(), body.getReturnType(), body.getReturnType(), shape.getReturnType(), boolean.class);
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

    /** From 1.9 to 1.12.2: without this, the elytra would have the picture of the cape. */
    Object wings(Object player, Object own) throws ReflectiveOperationException {
        return own == null && of(player) != null ? wings : own;
    }

    /** 1.21.9 and later: everything is in one object, asked many times in a frame. */
    Object skin(Object player, Object own) throws ReflectiveOperationException {
        String cape = Players.cape(identity.of(player));
        Object picture = cape == null ? null : pictures.get(cape);
        if (picture == null) return own;
        Map<Object, Object> made = skins.computeIfAbsent(cape, key -> new WeakHashMap<>());
        Object skin = made.get(own);
        if (skin == null) {
            Object ownWings = Reflect.call(elytra, own);
            skin = newSkin.newInstance(Reflect.call(body, own), picture, ownWings == null ? wings : ownWings,
                    Reflect.call(shape, own), Reflect.call(secure, own));
            made.put(own, skin);
        }
        return skin;
    }
}
