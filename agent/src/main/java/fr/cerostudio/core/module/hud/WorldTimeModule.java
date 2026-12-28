package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.CeroApi;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Day and hour of the world. */
public final class WorldTimeModule extends TextHudModule {

    private static final int DAY = 24000;
    private static final int HOUR = 1000;
    private static final int SUNRISE = 6; // hour when a day of the game starts

    public WorldTimeModule() {
        super("world-time", false, Corner.TOP_RIGHT, 4, 55);
    }

    /** The first day is number 1. */
    static long day(long ticks) {
        return Math.floorDiv(ticks, (long) DAY) + 1;
    }

    static String hour(long ticks) {
        int time = (int) Math.floorMod(ticks + SUNRISE * HOUR, (long) DAY);
        return String.format(Locale.ROOT, "%02d:%02d", time / HOUR, time % HOUR * 60 / HOUR);
    }

    @Override
    List<String> lines() {
        long time = CeroApi.game().worldTime();
        return Collections.singletonList(CeroApi.lang().get("hud.day") + " " + day(time) + "  " + hour(time));
    }
}
