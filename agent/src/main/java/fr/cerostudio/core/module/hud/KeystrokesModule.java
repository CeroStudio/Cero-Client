package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.draw.Draw;
import fr.cerostudio.api.game.GameApi;
import fr.cerostudio.api.game.GameKey;
import fr.cerostudio.api.module.HudModule;
import fr.cerostudio.api.module.setting.BooleanSetting;
import fr.cerostudio.api.module.setting.ColorSetting;

/** Movement keys, with the letters the player really uses. */
public final class KeystrokesModule extends HudModule {

    private static final int KEY = 20;
    private static final int GAP = 2;
    private static final int WIDTH = 3 * KEY + 2 * GAP;
    private static final int SPACE_HEIGHT = 10;

    private final ColorSetting pressedColor = setting(new ColorSetting("pressed-color", "Fond d'une touche enfoncée", 0xC0FFFFFF));
    private final ColorSetting pressedTextColor = setting(new ColorSetting("pressed-text-color", "Texte d'une touche enfoncée", 0xFF000000));
    private final BooleanSetting mouse = setting(new BooleanSetting("mouse", "Boutons de la souris", true));
    private final BooleanSetting jump = setting(new BooleanSetting("jump", "Touche de saut", true));

    public KeystrokesModule() {
        super("keystrokes", "Touches", false, Corner.BOTTOM_LEFT, 4, 60);
    }

    @Override
    protected int width(Draw draw) {
        return WIDTH;
    }

    @Override
    protected int height(Draw draw) {
        int height = 2 * KEY + GAP;
        if (mouse.get()) height += GAP + KEY;
        if (jump.get()) height += GAP + SPACE_HEIGHT;
        return height;
    }

    @Override
    protected void draw(Draw draw, int width, int height) {
        int step = KEY + GAP;
        key(draw, GameKey.FORWARD, null, step, 0, KEY, KEY);
        key(draw, GameKey.LEFT, null, 0, step, KEY, KEY);
        key(draw, GameKey.BACK, null, step, step, KEY, KEY);
        key(draw, GameKey.RIGHT, null, 2 * step, step, KEY, KEY);
        int y = 2 * step;
        if (mouse.get()) {
            int half = (WIDTH - GAP) / 2;
            key(draw, GameKey.ATTACK, "CG", 0, y, half, KEY);
            key(draw, GameKey.USE, "CD", half + GAP, y, half, KEY);
            y += step;
        }
        if (jump.get()) key(draw, GameKey.JUMP, "", 0, y, WIDTH, SPACE_HEIGHT);
    }

    private void key(Draw draw, GameKey key, String label, int x, int y, int width, int height) {
        GameApi game = CeroApi.game();
        boolean pressed = game.isDown(key);
        draw.rect(x, y, width, height, pressed ? pressedColor.get() : backgroundColor.get());
        int color = pressed ? pressedTextColor.get() : textColor.get();
        boolean shadowed = shadow.get() && !pressed;
        if (label == null) label = fit(draw, game.keyName(key), width);
        if (label.isEmpty()) {
            draw.rect(x + width / 4, y + height / 2, width / 2, 1, color);
        } else {
            draw.text(label, x + (width - draw.textWidth(label) + 1) / 2, y + (height - draw.textHeight() + 2) / 2, color, shadowed);
        }
    }

    private static String fit(Draw draw, String name, int width) {
        String result = name;
        while (result.length() > 1 && draw.textWidth(result) > width - 2) result = result.substring(0, result.length() - 1);
        return result;
    }
}
