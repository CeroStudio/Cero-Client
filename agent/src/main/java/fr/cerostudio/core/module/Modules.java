package fr.cerostudio.core.module;

import fr.cerostudio.api.module.ModuleApi;
import fr.cerostudio.core.module.game.BrightnessModule;
import fr.cerostudio.core.module.game.TitleScreenModule;
import fr.cerostudio.core.module.game.ToggleSprintModule;
import fr.cerostudio.core.module.game.ZoomModule;
import fr.cerostudio.core.module.hud.ArmorModule;
import fr.cerostudio.core.module.hud.CoordinatesModule;
import fr.cerostudio.core.module.hud.CpsModule;
import fr.cerostudio.core.module.hud.EffectsModule;
import fr.cerostudio.core.module.hud.FpsModule;
import fr.cerostudio.core.module.hud.KeystrokesModule;
import fr.cerostudio.core.module.hud.PingModule;

/** The modules of CeroClient. */
public final class Modules {

    private Modules() {}

    public static void registerAll(ModuleApi modules) {
        modules.register(new FpsModule());
        modules.register(new CpsModule());
        modules.register(new PingModule());
        modules.register(new CoordinatesModule());
        modules.register(new KeystrokesModule());
        modules.register(new ArmorModule());
        modules.register(new EffectsModule());
        modules.register(new ZoomModule());
        modules.register(new ToggleSprintModule());
        modules.register(new BrightnessModule());
        modules.register(new TitleScreenModule());
    }
}
