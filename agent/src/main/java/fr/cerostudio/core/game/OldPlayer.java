package fr.cerostudio.core.game;

import fr.cerostudio.core.player.BodyPart;
import fr.cerostudio.core.player.Layer;
import fr.cerostudio.core.player.PlayerModel;
import fr.cerostudio.core.player.Quad;
import fr.cerostudio.core.player.SkinHolder;
import fr.cerostudio.core.player.Skins;
import fr.cerostudio.core.social.Wardrobe;

import java.awt.image.BufferedImage;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Draws the players of 1.7.10 with our model. The game keeps the pose, the light and the colors.
 * It also keeps its own texture, cut to the old format: the heads placed in the world need it.
 */
final class OldPlayer {

    /** Whole image of a skin, by the image that the game made from it. Filled by the threads that download. */
    private static final Map<BufferedImage, BufferedImage> WHOLE = Collections.synchronizedMap(new WeakHashMap<>());

    private static final int GL_COMPILE = 4864;
    private static final int GL_QUADS = 7;
    private static final float SCALE = 1 / 16f;

    private final Object model; // of the only renderer of players
    private final Map<BodyPart, Object> poses = new EnumMap<>(BodyPart.class);
    private final Map<PlayerModel, Map<BodyPart, Integer>> lists = new EnumMap<>(PlayerModel.class);
    private final Map<Object, Object> textures = new WeakHashMap<>(); // ours, by the one of the game
    private final Field isChild;
    private final Field shown;
    private final Field hidden;
    private final Method applyPose;
    private final Method skin;
    private final Object manager;
    private final Method textureOf;
    private final Method textureId;
    private final Class<?> downloaded;
    private final Field image;
    private final Constructor<?> newTexture;
    private final Method bind;
    private final Method push;
    private final Method pop;
    private final Method call;
    private final Class<?> gl;

    OldPlayer(ClassLoader loader, Object renderer) throws ReflectiveOperationException {
        model = Reflect.get(Reflect.field(renderer.getClass(), "field_77109_a"), renderer);
        pose(BodyPart.HEAD, "field_78116_c");
        pose(BodyPart.BODY, "field_78115_e");
        pose(BodyPart.RIGHT_ARM, "field_78112_f");
        pose(BodyPart.LEFT_ARM, "field_78113_g");
        pose(BodyPart.RIGHT_LEG, "field_78123_h");
        pose(BodyPart.LEFT_LEG, "field_78124_i");
        isChild = Reflect.field(model.getClass(), "field_78091_s");
        Class<?> part = Reflect.type(loader, "net.minecraft.client.model.ModelRenderer");
        shown = Reflect.field(part, "field_78806_j");
        hidden = Reflect.field(part, "field_78807_k");
        applyPose = Reflect.method(part, new Class<?>[]{float.class}, "func_78794_c");

        skin = Reflect.method(Reflect.type(loader, "net.minecraft.client.entity.AbstractClientPlayer"), "func_110306_p");
        Class<?> game = Reflect.type(loader, "net.minecraft.client.Minecraft");
        manager = Reflect.call(Reflect.method(game, "func_110434_K"), Reflect.call(Reflect.method(game, "func_71410_x"), null));
        textureOf = Reflect.method(manager.getClass(), new Class<?>[]{Reflect.type(loader, "net.minecraft.util.ResourceLocation")}, "func_110581_b");
        textureId = Reflect.method(Reflect.type(loader, "net.minecraft.client.renderer.texture.ITextureObject"), "func_110552_b");
        downloaded = Reflect.type(loader, "net.minecraft.client.renderer.ThreadDownloadImageData");
        image = Reflect.field(downloaded, "field_110560_d");
        newTexture = Reflect.type(loader, "net.minecraft.client.renderer.texture.DynamicTexture").getConstructor(BufferedImage.class);

        gl = Reflect.type(loader, "org.lwjgl.opengl.GL11");
        bind = Reflect.method(gl, new Class<?>[]{int.class, int.class}, "glBindTexture");
        push = Reflect.method(gl, "glPushMatrix");
        pop = Reflect.method(gl, "glPopMatrix");
        call = Reflect.method(gl, new Class<?>[]{int.class}, "glCallList");
    }

    private void pose(BodyPart part, String field) throws NoSuchFieldException {
        poses.put(part, Reflect.get(Reflect.field(model.getClass(), field), model));
    }

    static void received(BufferedImage sent, BufferedImage kept) {
        BufferedImage whole = Skins.whole(sent);
        if (whole != null && kept != null) WHOLE.put(kept, whole);
    }

    /** The zombies and the armors have the same kind of model: only the one of the players is ours. */
    boolean draws(Object model) {
        return model == this.model && !(Boolean) Reflect.get(isChild, model);
    }

    /**
     * @param only   the part to draw, or null for all of them
     * @param chosen skin put on while the game runs, or null
     */
    void draw(Object player, BodyPart only, Wardrobe.Worn chosen) throws ReflectiveOperationException {
        Object kept = Reflect.call(textureOf, manager, Reflect.call(skin, player));
        Object whole = chosen == null ? whole(kept) : textures.get(chosen);
        if (chosen != null && whole == null) textures.put(chosen, whole = newTexture.newInstance(chosen.image));
        PlayerModel shape = whole == null ? PlayerModel.OLD
                : (chosen == null ? ((SkinHolder) player).cero$isSlim() : chosen.slim) ? PlayerModel.SLIM : PlayerModel.WIDE;
        Map<BodyPart, Integer> compiled = lists.get(shape);
        if (compiled == null) lists.put(shape, compiled = compile(shape));

        if (whole != null) bind(whole);
        if (only != null) {
            draw(only, compiled);
        } else {
            for (BodyPart part : poses.keySet()) draw(part, compiled);
        }
        if (whole != null) bind(kept);
    }

    private void draw(BodyPart part, Map<BodyPart, Integer> compiled) {
        Object pose = poses.get(part);
        if ((Boolean) Reflect.get(hidden, pose) || !(Boolean) Reflect.get(shown, pose)) return;
        Reflect.call(push, null);
        Reflect.call(applyPose, pose, SCALE);
        Reflect.call(call, null, compiled.get(part));
        Reflect.call(pop, null);
    }

    private Object whole(Object kept) throws ReflectiveOperationException {
        if (!downloaded.isInstance(kept)) return null;
        Object texture = textures.get(kept);
        if (texture != null) return texture;
        Object cut = Reflect.get(image, kept);
        BufferedImage whole = cut == null ? null : WHOLE.remove(cut);
        if (whole == null) return null;
        texture = newTexture.newInstance(whole);
        textures.put(kept, texture);
        return texture;
    }

    private void bind(Object texture) {
        Reflect.call(bind, null, 0x0DE1, Reflect.call(textureId, texture)); // GL_TEXTURE_2D
    }

    private Map<BodyPart, Integer> compile(PlayerModel shape) throws ReflectiveOperationException {
        Method create = Reflect.method(gl, new Class<?>[]{int.class}, "glGenLists");
        Method start = Reflect.method(gl, new Class<?>[]{int.class, int.class}, "glNewList");
        Method finish = Reflect.method(gl, "glEndList");
        Method begin = Reflect.method(gl, new Class<?>[]{int.class}, "glBegin");
        Method end = Reflect.method(gl, "glEnd");
        Method normal = Reflect.method(gl, GlState.floats(3), "glNormal3f");
        Method corner = Reflect.method(gl, GlState.floats(2), "glTexCoord2f");
        Method point = Reflect.method(gl, GlState.floats(3), "glVertex3f");

        Map<BodyPart, Integer> compiled = new EnumMap<>(BodyPart.class);
        for (BodyPart part : BodyPart.values()) {
            int list = Reflect.callInt(create, null, 1);
            Reflect.call(start, null, list, GL_COMPILE);
            Reflect.call(begin, null, GL_QUADS);
            for (Layer layer : Layer.values()) {
                for (Quad quad : shape.mesh(part, layer).quads()) {
                    Reflect.call(normal, null, quad.normal[0], quad.normal[1], quad.normal[2]);
                    for (float[] c : quad.corners) {
                        Reflect.call(corner, null, c[3], c[4]);
                        Reflect.call(point, null, c[0] * SCALE, c[1] * SCALE, c[2] * SCALE);
                    }
                }
            }
            Reflect.call(end, null);
            Reflect.call(finish, null);
            compiled.put(part, list);
        }
        return compiled;
    }
}
