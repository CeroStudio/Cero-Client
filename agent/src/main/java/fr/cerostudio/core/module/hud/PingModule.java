package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.CeroApi;

import java.util.Collections;
import java.util.List;

public final class PingModule extends TextHudModule {

    public PingModule() {
        super("ping", "Ping", false, Corner.TOP_LEFT, 4, 38);
    }

    @Override
    List<String> lines() {
        int ping = CeroApi.game().ping();
        return Collections.singletonList((ping < 0 ? "?" : ping) + " ms");
    }
}
