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

    private final Map<BodyPart, Mesh> parts = new EnumMap<>(BodyPart.class);

    PlayerModel(int arm) {
        boolean old = "OLD".equals(name());
        for (BodyPart part : BodyPart.values()) parts.put(part, new Mesh(64, old ? 32 : 64));
        mesh(BodyPart.HEAD).box(0, 0, -4, -8, -4, 8, 8, 8, 0).box(32, 0, -4, -8, -4, 8, 8, 8, HAT);
        mesh(BodyPart.BODY).box(16, 16, -4, 0, -2, 8, 12, 4, 0);
        mesh(BodyPart.RIGHT_ARM).box(40, 16, 1 - arm, -2, -2, arm, 12, 4, 0);
        mesh(BodyPart.RIGHT_LEG).box(0, 16, -2, 0, -2, 4, 12, 4, 0);
        if (old) {
            mesh(BodyPart.LEFT_ARM).box(40, 16, -1, -2, -2, arm, 12, 4, 0, true);
            mesh(BodyPart.LEFT_LEG).box(0, 16, -2, 0, -2, 4, 12, 4, 0, true);
            return;
        }
        mesh(BodyPart.LEFT_ARM).box(32, 48, -1, -2, -2, arm, 12, 4, 0).box(48, 48, -1, -2, -2, arm, 12, 4, CLOTHES);
        mesh(BodyPart.LEFT_LEG).box(16, 48, -2, 0, -2, 4, 12, 4, 0).box(0, 48, -2, 0, -2, 4, 12, 4, CLOTHES);
        mesh(BodyPart.BODY).box(16, 32, -4, 0, -2, 8, 12, 4, CLOTHES);
        mesh(BodyPart.RIGHT_ARM).box(40, 32, 1 - arm, -2, -2, arm, 12, 4, CLOTHES);
        mesh(BodyPart.RIGHT_LEG).box(0, 32, -2, 0, -2, 4, 12, 4, CLOTHES);
    }

    public Mesh mesh(BodyPart part) {
        return parts.get(part);
    }
}
