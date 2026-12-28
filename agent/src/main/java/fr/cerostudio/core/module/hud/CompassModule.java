package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.draw.Draw;
import fr.cerostudio.api.lang.LangApi;
import fr.cerostudio.api.module.HudModule;

/** Strip that turns with the player, with the four directions. */
public final class CompassModule extends HudModule {

    private static final int WIDTH = 150;
    private static final int HEIGHT = 18;
    private static final int STEP = 15; // degrees between two marks
    private static final int VISIBLE = 75; // degrees on each side
    private static final int FADE = 25; // last degrees of each side

    private String[] letters;

    public CompassModule() {
        super("compass", false, Corner.TOP_CENTER, 0, 4);
    }

    @Override
    protected int width(Draw draw) {
        return WIDTH;
    }

    @Override
    protected int height(Draw draw) {
        return HEIGHT;
    }

    @Override
    protected void draw(Draw draw, int width, int height) {
        if (letters == null) {
            LangApi lang = CeroApi.lang();
            letters = letters(lang.get("direction.0"), lang.get("direction.2"), lang.get("direction.4"), lang.get("direction.6"));
        }
        draw.rect(0, 0, width, height, backgroundColor.get());
        float yaw = CeroApi.game().yaw();
        for (int angle = 0; angle < 360; angle += STEP) {
            float side = side(angle, yaw);
            if (Math.abs(side) >= VISIBLE) continue;
            int x = Math.round(width / 2f + side * width / 2 / VISIBLE);
            int color = fade(textColor.get(), Math.min(1, (VISIBLE - Math.abs(side)) / FADE));
            if (color >>> 24 < 8) continue; // the game shows an almost invisible text as opaque
            if (angle % 90 == 0) {
                String letter = letters[angle / 90];
                draw.text(letter, x - draw.textWidth(letter) / 2, 5, color, shadow.get());
            } else {
                int size = angle % 45 == 0 ? 6 : 3;
                draw.rect(x, (height - size) / 2, 1, size, color);
            }
        }
        draw.rect(width / 2, 0, 1, 3, textColor.get());
        draw.rect(width / 2, height - 3, 1, 3, textColor.get());
    }

    /** Degrees between the view and an angle, negative on the left. Both follow the yaw of the game: 0 is south. */
    static float side(float angle, float yaw) {
        float turn = (angle - yaw) % 360;
        return turn >= 180 ? turn - 360 : turn < -180 ? turn + 360 : turn;
    }

    private static int fade(int argb, float strength) {
        return Math.round((argb >>> 24) * strength) << 24 | argb & 0xFFFFFF;
    }

    /** Shortest start that no other direction has: usually a letter, but north and south look alike in Polish. */
    static String[] letters(String... directions) {
        String[] letters = new String[directions.length];
        for (int i = 0; i < directions.length; i++) {
            int length = 1;
            while (length < directions[i].length() && isShared(directions, i, length)) length++;
            letters[i] = directions[i].substring(0, length);
        }
        return letters;
    }

    private static boolean isShared(String[] directions, int index, int length) {
        for (int i = 0; i < directions.length; i++) {
            if (i != index && directions[i].startsWith(directions[index].substring(0, length))) return true;
        }
        return false;
    }
}
