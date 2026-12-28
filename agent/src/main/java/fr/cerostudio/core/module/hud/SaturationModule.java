package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.CeroApi;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Food in reserve, which the game does not show. */
public final class SaturationModule extends TextHudModule {

    public SaturationModule() {
        super("saturation", false, Corner.BOTTOM_RIGHT, 4, 4);
    }

    @Override
    List<String> lines() {
        return Collections.singletonList(CeroApi.lang().get("module.saturation") + " "
                + String.format(Locale.ROOT, "%.1f", CeroApi.game().saturation()));
    }
}
