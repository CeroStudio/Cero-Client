package fr.cerostudio.api.module;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.draw.Draw;
import fr.cerostudio.api.event.client.RenderHudEvent;
import fr.cerostudio.api.module.setting.BooleanSetting;
import fr.cerostudio.api.module.setting.ChoiceSetting;
import fr.cerostudio.api.module.setting.ColorSetting;
import fr.cerostudio.api.module.setting.NumberSetting;

/** A module that shows a block on the HUD. Its position is relative to a corner of the screen. */
public abstract class HudModule extends Module implements Sample {

    /** Part of the screen the position is relative to. A centered block ignores its horizontal distance. */
    public enum Corner {
        TOP_LEFT, TOP_CENTER, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_CENTER, BOTTOM_RIGHT;

        /** 0 on the left, 1 in the center, 2 on the right. */
        int column() {
            return ordinal() % 3;
        }

        boolean isBottom() {
            return ordinal() >= 3;
        }

        static Corner of(int column, boolean bottom) {
            return values()[column + (bottom ? 3 : 0)];
        }
    }

    /** Place of a block on the screen, once scaled. */
    public static final class Bounds {
        public final int x;
        public final int y;
        public final int width;
        public final int height;

        public Bounds(int x, int y, int width, int height) {
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
        }

        public boolean contains(int px, int py) {
            return px >= x && py >= y && px < x + width && py < y + height;
        }
    }

    private static final int MAX_OFFSET = 4000;

    private static boolean editing;
    private boolean preview;

    public final ChoiceSetting<Corner> corner;
    public final NumberSetting x;
    public final NumberSetting y;
    public final NumberSetting scale;
    public final ColorSetting textColor;
    public final ColorSetting backgroundColor;
    public final NumberSetting radius;
    public final BooleanSetting shadow;

    protected HudModule(String id, boolean enabledByDefault, Corner corner, int x, int y) {
        super(id, ModuleCategory.HUD, enabledByDefault);
        this.corner = setting(new ChoiceSetting<>("corner", corner));
        this.x = setting(new NumberSetting("x", x, 0, MAX_OFFSET, 1));
        this.y = setting(new NumberSetting("y", y, 0, MAX_OFFSET, 1));
        this.scale = setting(new NumberSetting("scale", 1, 0.5, 4, 0.05));
        this.textColor = setting(new ColorSetting("text-color", 0xFFFFFFFF));
        this.backgroundColor = setting(new ColorSetting("background-color", 0x80000000));
        this.radius = setting(new NumberSetting("radius", 4, 0, 12, 1));
        this.shadow = setting(new BooleanSetting("shadow", true));
        listen(RenderHudEvent.class, event -> {
            if (!editing && !CeroApi.game().isDebugScreenOpen()) render(event.getDraw());
        });
    }

    /** Size in pixels before scaling. 0 hides the block, for example when there is nothing to show. */
    protected abstract int width(Draw draw);

    protected abstract int height(Draw draw);

    /** Draws from (0, 0) to (width, height). */
    protected abstract void draw(Draw draw, int width, int height);

    /** While the HUD editor is open, it draws the modules itself. */
    public static void setEditing(boolean value) {
        editing = value;
    }

    /** Draws the module in the HUD editor, with an example if it has nothing to show. Null if it stays empty. */
    public final Bounds renderPreview(Draw draw) {
        preview = true;
        try {
            return render(draw);
        } finally {
            preview = false;
        }
    }

    @Override
    public final void renderSample(Draw draw, int left, int top, int areaWidth, int areaHeight) {
        preview = true;
        try {
            int width = width(draw);
            int height = height(draw);
            if (width <= 0 || height <= 0) return;
            float factor = Math.min(scale.asFloat(), Math.min(0.9f * areaWidth / width, 0.9f * areaHeight / height));
            draw.push();
            draw.translate(Math.round(left + (areaWidth - width * factor) / 2), Math.round(top + (areaHeight - height * factor) / 2));
            draw.scale(factor);
            draw(draw, width, height);
            draw.pop();
        } finally {
            preview = false;
        }
    }

    protected final boolean isPreview() {
        return preview;
    }

    private Bounds render(Draw draw) {
        int width = width(draw);
        int height = height(draw);
        if (width <= 0 || height <= 0) return null;

        float factor = scale.asFloat();
        Bounds bounds = new Bounds(
                position(corner.get().column(), x.asInt(), width * factor, draw.screenWidth()),
                position(corner.get().isBottom() ? 2 : 0, y.asInt(), height * factor, draw.screenHeight()),
                Math.round(width * factor), Math.round(height * factor));
        draw.push();
        draw.translate(bounds.x, bounds.y);
        draw.scale(factor);
        draw(draw, width, height);
        draw.pop();
        return bounds;
    }

    /** Moves the block, relative to the nearest corner so that it stays there when the window changes. */
    public final void moveTo(Bounds bounds, boolean centered, int screenWidth, int screenHeight) {
        int column = centered ? 1 : 2 * bounds.x + bounds.width > screenWidth ? 2 : 0;
        boolean bottom = 2 * bounds.y + bounds.height > screenHeight;
        corner.set(Corner.of(column, bottom));
        x.set((double) (column == 1 ? 0 : column == 2 ? screenWidth - bounds.x - bounds.width : bounds.x));
        y.set((double) (bottom ? screenHeight - bounds.y - bounds.height : bounds.y));
    }

    /** Keeps the block on the screen, whatever the size of the window. */
    static int position(int side, int offset, float size, int screen) {
        float position = side == 0 ? offset : side == 1 ? (screen - size) / 2 : screen - offset - size;
        return Math.round(Math.max(0, Math.min(position, screen - size)));
    }

    /** With the rounded corners chosen by the player. */
    protected final void background(Draw draw, int x, int y, int width, int height, int argb) {
        draw.roundRect(x, y, width, height, radius.asFloat(), argb);
    }

    protected final void drawText(Draw draw, String text, int x, int y) {
        draw.text(text, x, y, textColor.get(), shadow.get());
    }
}
