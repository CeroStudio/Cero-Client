package fr.cerostudio.core.game;

import fr.cerostudio.core.player.BodyPart;
import fr.cerostudio.core.player.Layer;
import fr.cerostudio.core.player.PlayerModel;
import fr.cerostudio.core.player.Quad;

import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.List;

/**
 * Puts our model in the one of the game, from 1.8: the faces are replaced once, when the renderer is made.
 * The game then draws them as its own, with the layers that the player has chosen: nothing is added to a frame.
 */
final class PlayerShape {

    /** In the order of {@link BodyPart}: name of the body, then of the clothes. */
    private static final String[][] LEGACY = {
            {"field_78116_c", "field_178720_f"}, {"field_78115_e", "field_178730_v"},
            {"field_178723_h", "field_178732_b"}, {"field_178724_i", "field_178734_a"},
            {"field_178721_j", "field_178731_d"}, {"field_178722_k", "field_178733_c"}};
    private static final String[][] MODERN = {
            {"head", "hat"}, {"body", "jacket"}, {"rightArm", "rightSleeve"}, {"leftArm", "leftSleeve"},
            {"rightLeg", "rightPants"}, {"leftLeg", "leftPants"}};

    private final boolean legacy;
    private final Field boxes;
    private final Field faces;
    private final Constructor<?> newCorner;
    private final Constructor<?> newFace;
    private final Constructor<?> newNormal; // before, the game computes it from the corners

    PlayerShape(ClassLoader loader, boolean legacy) throws ReflectiveOperationException {
        this.legacy = legacy;
        Class<?> corner;
        Class<?> face;
        if (legacy) {
            boxes = Reflect.field(Reflect.type(loader, "net.minecraft.client.model.ModelRenderer"), "field_78804_l");
            faces = Reflect.field(Reflect.type(loader, "net.minecraft.client.model.ModelBox"), "field_78254_i");
            corner = Reflect.type(loader, "net.minecraft.client.model.PositionTextureVertex");
            face = Reflect.type(loader, "net.minecraft.client.model.TexturedQuad");
            newNormal = null;
        } else {
            String part = "net.minecraft.client.model.geom.ModelPart";
            boxes = Reflect.field(Reflect.type(loader, part), "cubes");
            faces = Reflect.field(Reflect.type(loader, part + "$Cube"), "polygons");
            corner = Reflect.type(loader, part + "$Vertex");
            face = Reflect.type(loader, part + "$Polygon");
            newNormal = Reflect.type(loader, "org.joml.Vector3f").getConstructor(GlState.floats(3));
        }
        newCorner = corner.getDeclaredConstructor(GlState.floats(5));
        Class<?> corners = Array.newInstance(corner, 0).getClass();
        newFace = legacy ? face.getDeclaredConstructor(corners)
                : face.getDeclaredConstructor(corners, Reflect.type(loader, "org.joml.Vector3fc"));
        newCorner.setAccessible(true);
        newFace.setAccessible(true);
    }

    /** @param model of a renderer of players */
    void fill(Object model, boolean slim) throws ReflectiveOperationException {
        PlayerModel shape = slim ? PlayerModel.SLIM : PlayerModel.WIDE;
        String[][] names = legacy ? LEGACY : MODERN;
        Object[][][] ready = new Object[names.length][Layer.values().length][];
        Object[][][] places = new Object[names.length][Layer.values().length][];
        for (BodyPart part : BodyPart.values()) {
            for (Layer layer : Layer.values()) {
                List<Quad> quads = shape.mesh(part, layer).quads();
                Object place = Reflect.get(Reflect.field(model.getClass(), names[part.ordinal()][layer.ordinal()]), model);
                List<?> found = (List<?>) Reflect.get(boxes, place);
                Object[] old = found.size() == 1 ? (Object[]) Reflect.get(faces, found.get(0)) : new Object[0];
                if (old.length != quads.size()) throw new IllegalStateException("Unknown shape for " + part + " " + layer);
                places[part.ordinal()][layer.ordinal()] = old;
                ready[part.ordinal()][layer.ordinal()] = faces(quads);
            }
        }
        // All or nothing: an error above leaves the player of the game.
        for (int i = 0; i < places.length; i++) {
            for (int j = 0; j < places[i].length; j++) System.arraycopy(ready[i][j], 0, places[i][j], 0, ready[i][j].length);
        }
    }

    private Object[] faces(List<Quad> quads) throws ReflectiveOperationException {
        Object[] made = new Object[quads.size()];
        for (int i = 0; i < made.length; i++) {
            Quad quad = quads.get(i);
            Object corners = Array.newInstance(newCorner.getDeclaringClass(), quad.corners.length);
            for (int j = 0; j < quad.corners.length; j++) {
                float[] c = quad.corners[j];
                Array.set(corners, j, newCorner.newInstance(c[0], c[1], c[2], c[3], c[4]));
            }
            made[i] = legacy ? newFace.newInstance(corners)
                    : newFace.newInstance(corners, newNormal.newInstance(quad.normal[0], quad.normal[1], quad.normal[2]));
        }
        return made;
    }
}
