package fr.cerostudio.core.module.game;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.draw.Draw;
import fr.cerostudio.api.event.client.CrosshairEvent;
import fr.cerostudio.api.event.client.RenderHudEvent;
import fr.cerostudio.api.module.Module;
import fr.cerostudio.api.module.ModuleCategory;
import fr.cerostudio.api.module.Sample;
import fr.cerostudio.api.module.setting.BooleanSetting;
import fr.cerostudio.api.module.setting.ChoiceSetting;
import fr.cerostudio.api.module.setting.ColorSetting;
import fr.cerostudio.api.module.setting.NumberSetting;

/** Replaces the crosshair of the game. */
public final class CrosshairModule extends Module implements Sample {

    public enum Shape {
        CROSS, T, SQUARE, DOT
    }

    private final ChoiceSetting<Shape> shape = setting(new ChoiceSetting<>("shape", Shape.CROSS));
    private final NumberSetting size = setting(new NumberSetting("size", 4, 1, 12, 1));
    private final NumberSetting gap = setting(new NumberSetting("gap", 2, 0, 10, 1));
    private final NumberSetting thickness = setting(new NumberSetting("thickness", 1, 1, 4, 1));
    private final ColorSetting color = setting(new ColorSetting("color", 0xFFFFFFFF));
    private final BooleanSetting centerDot = setting(new BooleanSetting("center-dot", false));
    private final BooleanSetting outline = setting(new BooleanSetting("outline", true));

    public CrosshairModule() {
        super("crosshair", ModuleCategory.GAME, false);
        listen(CrosshairEvent.class, event -> {
            if (!isLeftToGame()) event.setCancelled(true);
        });
        listen(RenderHudEvent.class, event -> {
            Draw draw = event.getDraw();
            if (!isLeftToGame()) draw(draw, draw.screenWidth() / 2f, draw.screenHeight() / 2f);
        });
    }

    /** F3 shows the axes instead, and there is no crosshair in third person. */
    private static boolean isLeftToGame() {
        return CeroApi.game().isDebugScreenOpen() || !CeroApi.game().isFirstPerson();
    }

    @Override
    public void renderSample(Draw draw, int left, int top, int areaWidth, int areaHeight) {
        draw(draw, left + areaWidth / 2f, top + areaHeight / 2f);
    }

    private void draw(Draw draw, float centerX, float centerY) {
        int width = thickness.asInt();
        draw.push();
        draw.translate((float) Math.floor(centerX - width / 2f), (float) Math.floor(centerY - width / 2f));
        if (outline.get()) parts(draw, width, 1, color.get() & 0xFF000000);
        parts(draw, width, 0, color.get());
        draw.pop();
    }

    /** From the top left of the center. @param margin pixels added around each part */
    private void parts(Draw draw, int width, int margin, int argb) {
        int length = size.asInt();
        int space = gap.asInt();
        Shape shown = shape.get();
        if (shown == Shape.DOT || centerDot.get()) part(draw, 0, 0, width, width, margin, argb);
        if (shown == Shape.CROSS || shown == Shape.T) {
            part(draw, -space - length, 0, length, width, margin, argb);
            part(draw, width + space, 0, length, width, margin, argb);
            part(draw, 0, width + space, width, length, margin, argb);
            if (shown == Shape.CROSS) part(draw, 0, -space - length, width, length, margin, argb);
        } else if (shown == Shape.SQUARE) {
            int side = width + 2 * length;
            part(draw, -length, -length, side, width, margin, argb);
            part(draw, -length, length, side, width, margin, argb);
            part(draw, -length, width - length, width, side - 2 * width, margin, argb);
            part(draw, length, width - length, width, side - 2 * width, margin, argb);
        }
    }

    private static void part(Draw draw, int x, int y, int width, int height, int margin, int argb) {
        if (width > 0 && height > 0) draw.rect(x - margin, y - margin, width + 2 * margin, height + 2 * margin, argb);
    }
}
