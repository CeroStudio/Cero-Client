package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.CeroApi;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Time since the game started. */
public final class SessionModule extends TextHudModule {

    public SessionModule() {
        super("session", false, Corner.TOP_RIGHT, 4, 21);
    }

    static String format(long ms) {
        long seconds = Math.max(0, ms) / 1000;
        return String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60);
    }

    @Override
    List<String> lines() {
        return Collections.singletonList(format(CeroApi.session().playtimeMs()));
    }
}
