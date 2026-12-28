package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.event.client.ClientTickEvent;
import fr.cerostudio.api.game.GameApi;
import fr.cerostudio.api.module.setting.BooleanSetting;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class CoordinatesModule extends TextHudModule {

    private final BooleanSetting decimals = setting(new BooleanSetting("decimals", false));
    private final BooleanSetting direction = setting(new BooleanSetting("direction", true));
    private final BooleanSetting angles = setting(new BooleanSetting("angles", false));
    private final BooleanSetting biome = setting(new BooleanSetting("biome", true));
    private String biomeName = "";

    public CoordinatesModule() {
        super("coordinates", false, Corner.TOP_LEFT, 4, 55);
        listen(ClientTickEvent.class, event -> {
            if (event.getPhase() == ClientTickEvent.Phase.END && CeroApi.isGameReady()) biomeName = biome.get() ? CeroApi.game().biome() : "";
        });
    }

    @Override
    List<String> lines() {
        GameApi game = CeroApi.game();
        List<String> lines = new ArrayList<>();
        lines.add("X " + format(game.x()) + "  Y " + format(game.y()) + "  Z " + format(game.z()));
        if (direction.get()) lines.add(CeroApi.lang().get("direction." + direction(game.yaw())));
        if (angles.get()) lines.add(String.format(Locale.ROOT, "%.1f / %.1f", turn(game.yaw()), game.pitch()));
        if (!biomeName.isEmpty()) lines.add(biomeName);
        return lines;
    }

    private String format(double value) {
        return decimals.get() ? String.format(Locale.ROOT, "%.1f", value) : String.valueOf((long) Math.floor(value));
    }

    /** From 0 (south, a yaw of 0) to 7, clockwise. The yaw is not limited to one turn. */
    static int direction(float yaw) {
        return Math.floorMod(Math.round(yaw / 45), 8);
    }

    /** Between -180 and 180, like F3. */
    static float turn(float yaw) {
        return CompassModule.side(yaw, 0);
    }
}
