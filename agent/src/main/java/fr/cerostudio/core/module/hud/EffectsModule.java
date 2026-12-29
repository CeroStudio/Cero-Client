package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.draw.Draw;
import fr.cerostudio.api.event.client.EffectsHudEvent;
import fr.cerostudio.api.game.EffectInfo;
import fr.cerostudio.api.module.setting.BooleanSetting;
import fr.cerostudio.api.module.setting.ChoiceSetting;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Takes the place of the icons of the game, which cannot be moved: the same ones, or a list with their names. */
public final class EffectsModule extends RowHudModule {

    public enum Style {
        ICONS, LIST
    }

    private static final int TICKS_PER_SECOND = 20;
    /** Effects given for longer are shown as endless, like the game does before 1.19.4. */
    private static final int ENDLESS_TICKS = 32147;
    private static final int ENDING_TICKS = 10 * TICKS_PER_SECOND;
    private static final int TILE = 24;
    private static final int TILE_SPACING = 2;
    private static final int DURATION_HEIGHT = 9;

    private final ChoiceSetting<Style> style = setting(new ChoiceSetting<>("style", Style.ICONS));
    private final BooleanSetting duration = setting(new BooleanSetting("duration", true));
    private final BooleanSetting icons = setting(new BooleanSetting("icons", true));
    private final BooleanSetting hideGame = setting(new BooleanSetting("hide-game", true));
    private List<EffectInfo> tiles = new ArrayList<>();

    public EffectsModule() {
        super("effects", false, Corner.TOP_RIGHT, 4, 72);
        listen(EffectsHudEvent.class, event -> {
            if (hideGame.get() && !CeroApi.game().isDebugScreenOpen()) event.setCancelled(true);
        });
    }

    // --- Icons ---

    @Override
    protected int width(Draw draw) {
        if (style.get() == Style.LIST) return super.width(draw);
        tiles = new ArrayList<>();
        for (EffectInfo effect : CeroApi.game().effects()) if (effect.getIcon() != null) tiles.add(effect);
        if (tiles.isEmpty() && isPreview()) {
            tiles.add(new EffectInfo("Speed", 2, 90 * TICKS_PER_SECOND, sampleIcon("speed", 0)));
            tiles.add(new EffectInfo("Strength", 1, 45 * TICKS_PER_SECOND, sampleIcon("strength", 4)));
        }
        return tiles.isEmpty() ? 0 : tiles.size() * (TILE + TILE_SPACING) - TILE_SPACING;
    }

    @Override
    protected int height(Draw draw) {
        if (style.get() == Style.LIST) return super.height(draw);
        return TILE + (duration.get() ? DURATION_HEIGHT : 0);
    }

    @Override
    protected void draw(Draw draw, int width, int height) {
        if (style.get() == Style.LIST) {
            super.draw(draw, width, height);
            return;
        }
        int x = 0;
        for (EffectInfo effect : tiles) {
            tile(draw, effect, x, height);
            x += TILE + TILE_SPACING;
        }
    }

    /** @param index its place in the picture that has all of them, up to 1.12.2 */
    private static EffectInfo.Icon sampleIcon(String name, int index) {
        int size = EffectInfo.Icon.SIZE;
        if (!CeroApi.minecraftVersion().matches("1\\.([7-9]|1[0-2])(\\..*)?")) return new EffectInfo.Icon("minecraft:textures/mob_effect/" + name + ".png", 0, 0, size);
        return new EffectInfo.Icon("textures/gui/container/inventory.png", index * size, 198, 256);
    }

    private void tile(Draw draw, EffectInfo effect, int x, int height) {
        background(draw, x, 0, TILE, height, backgroundColor.get());
        EffectInfo.Icon icon = effect.getIcon();
        int margin = (TILE - EffectInfo.Icon.SIZE) / 2;
        draw.texture(icon.texture, x + margin, margin, icon.u, icon.v, EffectInfo.Icon.SIZE, EffectInfo.Icon.SIZE,
                icon.textureSize, icon.textureSize, Draw.fade(0xFFFFFFFF, strength(effect.getDurationTicks())));
        if (effect.getLevel() > 1) {
            String level = String.valueOf(effect.getLevel());
            drawText(draw, level, x + TILE - 2 - draw.textWidth(level), TILE - 10);
        }
        if (!duration.get()) return;
        String left = duration(effect.getDurationTicks());
        float factor = Math.min(0.8f, (TILE - 2f) / draw.textWidth(left));
        draw.push();
        draw.translate(x + (TILE - (draw.textWidth(left) - 1) * factor) / 2, TILE + (DURATION_HEIGHT - 1 - 8 * factor) / 2 - 1);
        draw.scale(factor);
        drawText(draw, left, 0, 0);
        draw.pop();
    }

    /** Blinks at the end, like in the game: faster and faster. */
    static float strength(int ticks) {
        if (ticks < 0 || ticks > ENDING_TICKS) return 1;
        int seconds = 10 - ticks / TICKS_PER_SECOND;
        float base = Math.max(0, Math.min(0.5f, ticks / 100f));
        float wave = (float) Math.cos(ticks * Math.PI / 5) * Math.max(0, Math.min(0.25f, seconds / 40f));
        return Math.max(0, Math.min(1, base + wave + (ticks > 100 ? 0.25f : 0)));
    }

    // --- List ---

    @Override
    List<Row> rows() {
        List<Row> rows = new ArrayList<>();
        for (EffectInfo effect : CeroApi.game().effects()) {
            String name = effect.getName() + (effect.getLevel() > 1 ? " " + effect.getLevel() : "");
            String left = duration(effect.getDurationTicks());
            boolean picture = icons.get() && effect.getIcon() != null;
            if (!duration.get()) rows.add(picture ? new Row(effect.getIcon(), name) : new Row(name));
            else rows.add(picture ? new Row(effect.getIcon(), name, left) : new Row(name + " " + left));
        }
        return rows;
    }

    @Override
    List<Row> sampleRows() {
        return duration.get() ? Arrays.asList(new Row("Speed 2 1:30"), new Row("Strength 0:45")) : Arrays.asList(new Row("Speed 2"), new Row("Strength"));
    }

    static String duration(int ticks) {
        if (ticks < 0 || ticks >= ENDLESS_TICKS) return "**:**";
        int seconds = ticks / TICKS_PER_SECOND;
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }
}
