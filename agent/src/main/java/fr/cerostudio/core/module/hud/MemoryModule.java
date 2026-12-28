package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.module.setting.BooleanSetting;

import java.util.Collections;
import java.util.List;

/** Memory used by the game, out of what the launcher allows. */
public final class MemoryModule extends TextHudModule {

    private static final long MB = 1024 * 1024;

    private final BooleanSetting percent = setting(new BooleanSetting("percent", false));

    public MemoryModule() {
        super("memory", false, Corner.TOP_RIGHT, 4, 38);
    }

    @Override
    List<String> lines() {
        Runtime runtime = Runtime.getRuntime();
        long used = runtime.totalMemory() - runtime.freeMemory();
        long limit = runtime.maxMemory();
        return Collections.singletonList(percent.get() ? 100 * used / limit + "% RAM" : used / MB + " / " + limit / MB + " MB");
    }
}
