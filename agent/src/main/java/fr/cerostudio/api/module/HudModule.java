package fr.cerostudio.api.module;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.draw.Draw;
import fr.cerostudio.api.event.client.RenderHudEvent;
import fr.cerostudio.api.module.setting.BooleanSetting;
import fr.cerostudio.api.module.setting.ChoiceSetting;
import fr.cerostudio.api.module.setting.ColorSetting;
import fr.cerostudio.api.module.setting.NumberSetting;

/** A module that shows a block on the HUD. Its position is relative to a corner of the screen. */
public abstract class HudModule extends Module {

    public enum Corner {
        TOP_LEFT(false, false),
        TOP_RIGHT(true, false),
        BOTTOM_LEFT(false, true),
        BOTTOM_RIGHT(true, true);

        private final boolean right;
        private final boolean bottom;

        Corner(boolean right, boolean bottom) {
            this.right = right;
            this.bottom = bottom;
        }
    }

    private static final int MAX_OFFSET = 4000;

    public final ChoiceSetting<Corner> corner;
    public final NumberSetting x;
    public final NumberSetting y;
    public final NumberSetting scale;
    public final ColorSetting textColor;
    public final ColorSetting backgroundColor;
    public final BooleanSetting shadow;

    protected HudModule(String id, String name, boolean enabledByDefault, Corner corner, int x, int y) {
        super(id, name, ModuleCategory.HUD, enabledByDefault);
        this.corner = setting(new ChoiceSetting<>("corner", "Coin", corner));
        this.x = setting(new NumberSetting("x", "Distance horizontale", x, 0, MAX_OFFSET, 1));
        this.y = setting(new NumberSetting("y", "Distance verticale", y, 0, MAX_OFFSET, 1));
        this.scale = setting(new NumberSetting("scale", "Taille", 1, 0.5, 4, 0.05));
        this.textColor = setting(new ColorSetting("text-color", "Couleur du texte", 0xFFFFFFFF));
        this.backgroundColor = setting(new ColorSetting("background-color", "Couleur du fond", 0x80000000));
        this.shadow = setting(new BooleanSetting("shadow", "Ombre du texte", true));
        listen(RenderHudEvent.class, event -> render(event.getDraw()));
    }

    /** Size in pixels before scaling. 0 hides the block, for example when there is nothing to show. */
    protected abstract int width(Draw draw);

    protected abstract int height(Draw draw);

    /** Draws from (0, 0) to (width, height). */
    protected abstract void draw(Draw draw, int width, int height);

    private void render(Draw draw) {
        if (CeroApi.game().isDebugScreenOpen()) return;
        int width = width(draw);
        int height = height(draw);
        if (width <= 0 || height <= 0) return;

        float factor = scale.asFloat();
        draw.push();
        draw.translate(position(corner.get().right, x.asInt(), width * factor, draw.screenWidth()),
                position(corner.get().bottom, y.asInt(), height * factor, draw.screenHeight()));
        draw.scale(factor);
        draw(draw, width, height);
        draw.pop();
    }

    /** Keeps the block on the screen, whatever the size of the window. */
    static int position(boolean fromEnd, int offset, float size, int screen) {
        float position = fromEnd ? screen - offset - size : offset;
        return Math.round(Math.max(0, Math.min(position, screen - size)));
    }

    protected final void drawText(Draw draw, String text, int x, int y) {
        draw.text(text, x, y, textColor.get(), shadow.get());
    }
}
