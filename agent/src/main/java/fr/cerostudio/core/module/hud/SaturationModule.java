package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.draw.Draw;
import fr.cerostudio.api.event.client.RenderHudEvent;
import fr.cerostudio.api.game.FoodInfo;
import fr.cerostudio.api.game.GameApi;
import fr.cerostudio.api.module.Module;
import fr.cerostudio.api.module.ModuleCategory;
import fr.cerostudio.api.module.Sample;
import fr.cerostudio.api.module.setting.BooleanSetting;
import fr.cerostudio.api.module.setting.ColorSetting;

/**
 * Food in reserve, which the game does not show: an outline on its hunger bar, like the AppleSkin mod. The food in the
 * hand flashes what it would give.
 */
public final class SaturationModule extends Module implements Sample {

    private static final int ICONS = 10;
    private static final int SIZE = 9;
    private static final int STEP = 8;
    private static final int WIDTH = (ICONS - 1) * STEP + SIZE;
    private static final int MAX = 20;
    private static final String OUTLINE = "cero:textures/hud/saturation.png";
    private static final long FLASH = 1400; // milliseconds

    private final ColorSetting color = setting(new ColorSetting("color", 0xFFFFC83D));
    private final BooleanSetting heldFood = setting(new BooleanSetting("held-food", true));

    public SaturationModule() {
        super("saturation", ModuleCategory.HUD, false);
        listen(RenderHudEvent.class, event -> {
            GameApi game = CeroApi.game();
            if (game.isDebugScreenOpen() || !game.showsHunger()) return;
            Draw draw = event.getDraw();
            draw.pushAboveHud();
            draw.translate(draw.screenWidth() / 2 + 91 - WIDTH, draw.screenHeight() - 39);
            bar(draw, game.hunger(), game.saturation(), heldFood.get() ? game.heldFood() : null);
            draw.pop();
        });
    }

    @Override
    public void renderSample(Draw draw, int left, int top, int areaWidth, int areaHeight) {
        int factor = Math.max(1, Math.min(2, areaWidth / (WIDTH + 8)));
        draw.push();
        draw.translate(left + (areaWidth - WIDTH * factor) / 2, top + (areaHeight - SIZE * factor) / 2);
        draw.scale(factor);
        for (int i = 0; i < ICONS; i++) food(draw, i, "empty", 0xFFFFFFFF);
        hunger(draw, 0, 13, 0xFFFFFFFF);
        bar(draw, 13, 7, heldFood.get() ? new FoodInfo(5, 6) : null);
        draw.pop();
    }

    /** From the top left of the hunger bar. It fills from the right. */
    private void bar(Draw draw, int hunger, float saturation, FoodInfo food) {
        outline(draw, 0, saturation, color.get());
        if (food == null) return;
        float flash = 0.4f - 0.4f * (float) Math.cos(2 * Math.PI * (System.currentTimeMillis() % FLASH) / FLASH);
        if (flash < 0.02f) return;
        int fuller = Math.min(MAX, hunger + food.getHunger());
        hunger(draw, hunger, fuller, Draw.fade(0xFFFFFFFF, flash));
        outline(draw, saturation, after(fuller, saturation, food), Draw.fade(color.get(), flash));
    }

    /** The reserve is never above the hunger. */
    static float after(int hunger, float saturation, FoodInfo food) {
        return Math.min(hunger, saturation + food.getSaturation());
    }

    private static int x(int icon) {
        return (ICONS - 1 - icon) * STEP;
    }

    /** The icons that change between two values. */
    private static void hunger(Draw draw, int from, int to, int argb) {
        for (int i = from / 2; 2 * i < to; i++) food(draw, i, 2 * i + 1 < to ? "full" : "half", argb);
    }

    private static void outline(Draw draw, float from, float to, int argb) {
        for (int i = (int) (from / 2); 2 * i < to; i++) {
            int start = pixels(from / 2 - i);
            int end = pixels(to / 2 - i);
            if (end > start) draw.texture(OUTLINE, x(i) + SIZE - end, 0, SIZE - end, 0, end - start, SIZE, SIZE, SIZE, argb);
        }
    }

    /** A little food in reserve must be visible. */
    static int pixels(float part) {
        return (int) Math.ceil(Math.max(0, Math.min(1, part)) * SIZE);
    }

    /** With the pictures of the game, so those of the resource packs too. They have their own files from 1.20.2. */
    private static void food(Draw draw, int icon, String kind, int argb) {
        if (CeroApi.minecraftVersion().matches("1\\.(\\d|1\\d|20(\\.1)?)(\\..*)?") && !CeroApi.minecraftVersion().matches("1\\.20\\.[2-9]")) {
            int u = kind.equals("empty") ? 16 : kind.equals("full") ? 52 : 61;
            draw.texture("minecraft:textures/gui/icons.png", x(icon), 0, u, 27, SIZE, SIZE, 256, 256, argb);
        } else {
            draw.texture("minecraft:textures/gui/sprites/hud/food_" + kind + ".png", x(icon), 0, 0, 0, SIZE, SIZE, SIZE, SIZE, argb);
        }
    }
}
