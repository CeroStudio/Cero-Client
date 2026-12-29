package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.draw.Draw;
import fr.cerostudio.api.event.client.ClientTickEvent;
import fr.cerostudio.api.game.GameApi;
import fr.cerostudio.api.game.ItemInfo;
import fr.cerostudio.api.game.TargetInfo;
import fr.cerostudio.api.module.HudModule;
import fr.cerostudio.api.module.setting.BooleanSetting;

import java.util.Locale;

/** What am I looking at: name of the block or of the entity in front of the player. One melts into the next. */
public final class WailaModule extends HudModule {

    private static final int PADDING_X = 6;
    private static final int PADDING_Y = 3;
    private static final int ITEM_SIZE = 16;
    private static final int ITEM_SPACING = 4;
    private static final float DISSOLVE = 180; // milliseconds
    private static final float RESIZE = 55;    // milliseconds to go through two thirds of the way

    static final class Content {
        final String name;
        final ItemInfo item;
        String text;

        Content(String name, ItemInfo item, String text) {
            this.name = name;
            this.item = item;
            this.text = text;
        }

        boolean isSame(Content other) {
            return other != null && name.equals(other.name) && (item == null) == (other.item == null);
        }

        /** Always even: a centered block does not shake while its size changes. */
        int width(Draw draw) {
            return (2 * PADDING_X + (item == null ? 0 : ITEM_SIZE + ITEM_SPACING) + draw.textWidth(text) + 1) / 2 * 2;
        }

        int height(Draw draw) {
            return 2 * PADDING_Y + (item == null ? draw.textHeight() + 1 : ITEM_SIZE);
        }
    }

    private final BooleanSetting icons = setting(new BooleanSetting("icons", true));
    private final BooleanSetting entities = setting(new BooleanSetting("entities", true));
    private final BooleanSetting distance = setting(new BooleanSetting("distance", false));
    private TargetInfo target;

    private Content shown;
    private Content old;
    private float shownStrength; // from 0 to 1
    private float oldStrength;
    private float visible;
    private float boxWidth;
    private float boxHeight;
    private long lastFrame;

    public WailaModule() {
        super("waila", false, Corner.TOP_CENTER, 0, 26);
        listen(ClientTickEvent.class, event -> {
            if (event.getPhase() != ClientTickEvent.Phase.END || !CeroApi.isGameReady()) return;
            GameApi game = CeroApi.game();
            target = game.inWorld() ? game.target() : null;
        });
    }

    @Override
    protected void onDeactivate() {
        target = null;
        shown = old = null;
        visible = 0;
    }

    private Content wanted() {
        if (target == null || !entities.get() && target.getKind() == TargetInfo.Kind.ENTITY) {
            return isPreview() ? new Content("Diamond Ore", null, "Diamond Ore" + (distance.get() ? "  3.2 m" : "")) : null;
        }
        String text = target.getName() + (distance.get() ? String.format(Locale.ROOT, "  %.1f m", target.getDistance()) : "");
        return new Content(target.getName(), icons.get() ? target.getItem() : null, text);
    }

    /** Once per frame, before the drawing. */
    @Override
    protected int width(Draw draw) {
        long now = System.nanoTime();
        advance(draw, wanted(), Math.min(100, (now - lastFrame) / 1_000_000f));
        lastFrame = now;
        return visible <= 0 ? 0 : (int) Math.ceil(boxWidth / 2) * 2;
    }

    void advance(Draw draw, Content wanted, float elapsed) {
        float step = elapsed / DISSOLVE;
        visible = Math.max(0, Math.min(1, visible + (wanted == null ? -step : step)));
        if (wanted == null) return; // the last one fades with its box
        if (visible <= step || shown == null) { // nothing to melt from
            shown = wanted;
            old = null;
            shownStrength = 1;
            boxWidth = wanted.width(draw);
            boxHeight = wanted.height(draw);
            return;
        }
        if (wanted.isSame(shown)) {
            shown.text = wanted.text;
        } else {
            old = shown;
            oldStrength = shownStrength;
            shown = wanted;
            shownStrength = 0;
        }
        shownStrength = Math.min(1, shownStrength + step);
        oldStrength = Math.max(0, oldStrength - step);
        if (oldStrength == 0) old = null;
        float way = 1 - (float) Math.exp(-elapsed / RESIZE);
        boxWidth = closer(boxWidth, shown.width(draw), way);
        boxHeight = closer(boxHeight, shown.height(draw), way);
    }

    private static float closer(float from, float to, float way) {
        return Math.abs(to - from) < 0.3f ? to : from + (to - from) * way;
    }

    @Override
    protected int height(Draw draw) {
        return (int) Math.ceil(boxHeight);
    }

    @Override
    protected void draw(Draw draw, int width, int height) {
        String side = corner.get().name();
        float left = side.endsWith("LEFT") ? 0 : side.endsWith("RIGHT") ? width - boxWidth : (width - boxWidth) / 2;
        draw.roundRect(left, 0, boxWidth, boxHeight, radius.asFloat(), Draw.fade(backgroundColor.get(), visible));
        draw.push();
        draw.translate(left, 0);
        if (old != null) content(draw, old, oldStrength * visible);
        content(draw, shown, shownStrength * visible);
        draw.pop();
    }

    private void content(Draw draw, Content content, float strength) {
        float smooth = strength * strength * (3 - 2 * strength);
        int x = PADDING_X;
        if (content.item != null) {
            // The game cannot draw a transparent item: this one grows or shrinks.
            if (smooth > 0.05f) {
                draw.push();
                draw.translate(x + ITEM_SIZE / 2f * (1 - smooth), (boxHeight - ITEM_SIZE * smooth) / 2);
                draw.scale(smooth);
                draw.item(content.item, 0, 0);
                draw.pop();
            }
            x += ITEM_SIZE + ITEM_SPACING;
        }
        int color = Draw.fade(textColor.get(), smooth);
        if (color >>> 24 < 8) return; // the game shows an almost invisible text as opaque
        String text = content.text;
        // Never out of the box, while it grows.
        while (!text.isEmpty() && draw.textWidth(text) > boxWidth - x - PADDING_X + 2) text = text.substring(0, text.length() - 1);
        draw.text(text, x, Math.round((boxHeight - draw.textHeight() + 1) / 2), color, shadow.get());
    }
}
