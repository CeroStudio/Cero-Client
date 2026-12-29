package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.draw.Draw;
import fr.cerostudio.api.event.client.HotbarEvent;
import fr.cerostudio.api.module.Module;
import fr.cerostudio.api.module.ModuleCategory;
import fr.cerostudio.api.module.Sample;
import fr.cerostudio.api.module.setting.BooleanSetting;
import fr.cerostudio.api.module.setting.ColorSetting;
import fr.cerostudio.api.module.setting.NumberSetting;

/** Another background for the hotbar, with a selection that slides. The game draws the items above it. */
public final class HotbarModule extends Module implements Sample {

    private static final int SLOTS = 9;
    private static final int SLOT = 20;
    private static final int WIDTH = SLOTS * SLOT + 2;
    private static final int HEIGHT = 22;
    private static final int OTHER_HAND = 7; // from the hotbar
    private static final double SPEED = 0.02; // part of the way, for a millisecond

    private final ColorSetting background = setting(new ColorSetting("background-color", 0xB30A0A0B));
    private final ColorSetting color = setting(new ColorSetting("color", 0x38FFFFFF));
    private final NumberSetting radius = setting(new NumberSetting("radius", 6, 0, 11, 1));
    private final BooleanSetting sliding = setting(new BooleanSetting("sliding", true));
    private float shown = -1; // place of the selection
    private long last;

    public HotbarModule() {
        super("hotbar", ModuleCategory.HUD, true);
        listen(HotbarEvent.class, event -> {
            event.setCancelled(true);
            Draw draw = event.getDraw();
            long now = System.currentTimeMillis();
            shown = sliding.get() ? slide(shown, event.getSelected(), now - last) : event.getSelected();
            last = now;
            bar(draw, draw.screenWidth() / 2 - WIDTH / 2, draw.screenHeight() - HEIGHT, shown, event.getOffHand());
        });
    }

    /** It follows the wheel, but does not cross the whole bar from the last slot to the first one. */
    static float slide(float from, int to, long milliseconds) {
        if (from < 0 || Math.abs(to - from) > SLOTS / 2f || milliseconds > 500) return to;
        float next = to + (from - to) * (float) Math.exp(-SPEED * milliseconds);
        return Math.abs(next - to) < 0.01f ? to : next;
    }

    @Override
    public void renderSample(Draw draw, int left, int top, int areaWidth, int areaHeight) {
        float factor = Math.min(1.5f, areaWidth / (WIDTH + 12f));
        draw.push();
        draw.translate(left + (areaWidth - WIDTH * factor) / 2, top + (areaHeight - HEIGHT * factor) / 2);
        draw.scale(factor);
        bar(draw, 0, 0, 2, 0);
        draw.pop();
    }

    private void bar(Draw draw, int x, int y, float selected, int otherHand) {
        float corner = radius.asInt();
        draw.roundRect(x, y, WIDTH, HEIGHT, corner, background.get());
        draw.roundRect(x + 2 + selected * SLOT, y + 2, SLOT - 2, HEIGHT - 4, Math.max(0, corner - 2), color.get());
        if (otherHand == 0) return;
        draw.roundRect(otherHand < 0 ? x - OTHER_HAND - HEIGHT : x + WIDTH + OTHER_HAND, y, HEIGHT, HEIGHT, corner, background.get());
    }
}
