package fr.cerostudio.core.player;

import java.util.EnumMap;
import java.util.Map;

/** The shape of a player and of its skin, the same for all the versions of the game. */
public enum PlayerModel {

    /** Skin of 64 × 64 with arms of 4 pixels. */
    WIDE(4),
    /** Skin of 64 × 64 with arms of 3 pixels. */
    SLIM(3),
    /** Skin of 64 × 32, used before 1.8: the hat is the only second layer, left and right are the same. */
    OLD(4);

    private static final float HAT = 0.5f;
    private static final float CLOTHES = 0.25f;

    private final Map<Layer, Map<BodyPart, Mesh>> layers = new EnumMap<>(Layer.class);

    PlayerModel(int arm) {
        boolean old = "OLD".equals(name());
        for (Layer layer : Layer.values()) {
            layers.put(layer, new EnumMap<>(BodyPart.class));
            for (BodyPart part : BodyPart.values()) layers.get(layer).put(part, new Mesh(64, old ? 32 : 64));
        }
        mesh(BodyPart.HEAD, Layer.BODY).box(0, 0, -4, -8, -4, 8, 8, 8, 0);
        mesh(BodyPart.HEAD, Layer.CLOTHES).box(32, 0, -4, -8, -4, 8, 8, 8, HAT);
        mesh(BodyPart.BODY, Layer.BODY).box(16, 16, -4, 0, -2, 8, 12, 4, 0);
        mesh(BodyPart.RIGHT_ARM, Layer.BODY).box(40, 16, 1 - arm, -2, -2, arm, 12, 4, 0);
        mesh(BodyPart.RIGHT_LEG, Layer.BODY).box(0, 16, -2, 0, -2, 4, 12, 4, 0);
        if (old) {
            mesh(BodyPart.LEFT_ARM, Layer.BODY).box(40, 16, -1, -2, -2, arm, 12, 4, 0, true);
            mesh(BodyPart.LEFT_LEG, Layer.BODY).box(0, 16, -2, 0, -2, 4, 12, 4, 0, true);
            return;
        }
        mesh(BodyPart.LEFT_ARM, Layer.BODY).box(32, 48, -1, -2, -2, arm, 12, 4, 0);
        mesh(BodyPart.LEFT_LEG, Layer.BODY).box(16, 48, -2, 0, -2, 4, 12, 4, 0);
        mesh(BodyPart.BODY, Layer.CLOTHES).box(16, 32, -4, 0, -2, 8, 12, 4, CLOTHES);
        mesh(BodyPart.RIGHT_ARM, Layer.CLOTHES).box(40, 32, 1 - arm, -2, -2, arm, 12, 4, CLOTHES);
        mesh(BodyPart.LEFT_ARM, Layer.CLOTHES).box(48, 48, -1, -2, -2, arm, 12, 4, CLOTHES);
        mesh(BodyPart.RIGHT_LEG, Layer.CLOTHES).box(0, 32, -2, 0, -2, 4, 12, 4, CLOTHES);
        mesh(BodyPart.LEFT_LEG, Layer.CLOTHES).box(0, 48, -2, 0, -2, 4, 12, 4, CLOTHES);
    }

    /** Empty if the skin has nothing there. */
    public Mesh mesh(BodyPart part, Layer layer) {
        return layers.get(layer).get(part);
    }
}
