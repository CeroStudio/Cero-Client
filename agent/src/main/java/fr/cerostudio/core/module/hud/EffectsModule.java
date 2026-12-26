package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.game.EffectInfo;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

public final class EffectsModule extends TextHudModule {

    private static final int TICKS_PER_SECOND = 20;
    /** Effects given for longer are shown as endless, like the game does before 1.19.4. */
    private static final int ENDLESS_TICKS = 32147;

    public EffectsModule() {
        super("effects", false, Corner.TOP_RIGHT, 4, 30);
    }

    @Override
    List<String> lines() {
        List<String> lines = new ArrayList<>();
        for (EffectInfo effect : CeroApi.game().effects()) {
            String level = effect.getLevel() > 1 ? " " + effect.getLevel() : "";
            lines.add(effect.getName() + level + " " + duration(effect.getDurationTicks()));
        }
        return lines;
    }

    @Override
    List<String> sample() {
        return Arrays.asList("Speed 2 1:30", "Strength 0:45");
    }

    static String duration(int ticks) {
        if (ticks < 0 || ticks >= ENDLESS_TICKS) return "**:**";
        int seconds = ticks / TICKS_PER_SECOND;
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }
}
