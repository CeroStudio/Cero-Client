package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.game.GameApi;
import fr.cerostudio.api.module.setting.BooleanSetting;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class CoordinatesModule extends TextHudModule {

    private static final String[] DIRECTIONS = {"Sud", "Sud-Ouest", "Ouest", "Nord-Ouest", "Nord", "Nord-Est", "Est", "Sud-Est"};

    private final BooleanSetting decimals = setting(new BooleanSetting("decimals", "Décimales", false));
    private final BooleanSetting direction = setting(new BooleanSetting("direction", "Direction", true));

    public CoordinatesModule() {
        super("coordinates", "Coordonnées", false, Corner.TOP_LEFT, 4, 55);
    }

    @Override
    List<String> lines() {
        GameApi game = CeroApi.game();
        List<String> lines = new ArrayList<>();
        lines.add("X " + format(game.x()) + "  Y " + format(game.y()) + "  Z " + format(game.z()));
        if (direction.get()) lines.add(direction(game.yaw()));
        return lines;
    }

    private String format(double value) {
        return decimals.get() ? String.format(Locale.ROOT, "%.1f", value) : String.valueOf((long) Math.floor(value));
    }

    /** A yaw of 0 looks south, and it is not limited to one turn. */
    static String direction(float yaw) {
        return DIRECTIONS[Math.floorMod(Math.round(yaw / 45), 8)];
    }
}
