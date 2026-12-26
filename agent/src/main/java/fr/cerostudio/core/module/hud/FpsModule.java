package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.CeroApi;

import java.util.Collections;
import java.util.List;

public final class FpsModule extends TextHudModule {

    public FpsModule() {
        super("fps", "FPS", true, Corner.TOP_LEFT, 4, 4);
    }

    @Override
    List<String> lines() {
        return Collections.singletonList(CeroApi.game().fps() + " FPS");
    }
}
