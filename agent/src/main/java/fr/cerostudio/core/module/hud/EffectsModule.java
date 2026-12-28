package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.game.EffectInfo;
import fr.cerostudio.api.module.setting.BooleanSetting;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

public final class EffectsModule extends RowHudModule {

    private static final int TICKS_PER_SECOND = 20;
    /** Effects given for longer are shown as endless, like the game does before 1.19.4. */
    private static final int ENDLESS_TICKS = 32147;

    private final BooleanSetting icons = setting(new BooleanSetting("icons", true));

    public EffectsModule() {
        super("effects", false, Corner.TOP_RIGHT, 4, 72);
    }

    @Override
    List<Row> rows() {
        List<Row> rows = new ArrayList<>();
        for (EffectInfo effect : CeroApi.game().effects()) {
            String name = effect.getName() + (effect.getLevel() > 1 ? " " + effect.getLevel() : "");
            String duration = duration(effect.getDurationTicks());
            rows.add(icons.get() && effect.getIcon() != null ? new Row(effect.getIcon(), name, duration) : new Row(name + " " + duration));
        }
        return rows;
    }

    @Override
    List<Row> sampleRows() {
        return Arrays.asList(new Row("Speed 2 1:30"), new Row("Strength 0:45"));
    }

    static String duration(int ticks) {
        if (ticks < 0 || ticks >= ENDLESS_TICKS) return "**:**";
        int seconds = ticks / TICKS_PER_SECOND;
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }
}
