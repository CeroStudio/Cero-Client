package fr.cerostudio.core.module;

import fr.cerostudio.api.module.ModuleApi;
import fr.cerostudio.core.module.game.BrightnessModule;
import fr.cerostudio.core.module.game.CrosshairModule;
import fr.cerostudio.core.module.game.ToggleSneakModule;
import fr.cerostudio.core.module.game.ToggleSprintModule;
import fr.cerostudio.core.module.game.ZoomModule;
import fr.cerostudio.core.module.hud.ArmorModule;
import fr.cerostudio.core.module.hud.ClockModule;
import fr.cerostudio.core.module.hud.ComboModule;
import fr.cerostudio.core.module.hud.CompassModule;
import fr.cerostudio.core.module.hud.CoordinatesModule;
import fr.cerostudio.core.module.hud.CpsModule;
import fr.cerostudio.core.module.hud.EffectsModule;
import fr.cerostudio.core.module.hud.FpsModule;
import fr.cerostudio.core.module.hud.HotbarModule;
import fr.cerostudio.core.module.hud.ItemCountModule;
import fr.cerostudio.core.module.hud.KeystrokesModule;
import fr.cerostudio.core.module.hud.MemoryModule;
import fr.cerostudio.core.module.hud.PingModule;
import fr.cerostudio.core.module.hud.ReachModule;
import fr.cerostudio.core.module.hud.SaturationModule;
import fr.cerostudio.core.module.hud.SessionModule;
import fr.cerostudio.core.module.hud.SpeedModule;
import fr.cerostudio.core.module.hud.WailaModule;
import fr.cerostudio.core.module.hud.WorldTimeModule;

/** The modules of CeroClient, in the order of the menu. */
public final class Modules {

    private Modules() {}

    public static void registerAll(ModuleApi modules) {
        modules.register(new FpsModule());
        modules.register(new CpsModule());
        modules.register(new PingModule());
        modules.register(new CoordinatesModule());
        modules.register(new CompassModule());
        modules.register(new WailaModule());
        modules.register(new KeystrokesModule());
        modules.register(new ArmorModule());
        modules.register(new EffectsModule());
        modules.register(new ItemCountModule());
        modules.register(new SaturationModule());
        modules.register(new ReachModule());
        modules.register(new ComboModule());
        modules.register(new SpeedModule());
        modules.register(new ClockModule());
        modules.register(new WorldTimeModule());
        modules.register(new SessionModule());
        modules.register(new MemoryModule());
        modules.register(new HotbarModule());
        modules.register(new CrosshairModule());
        modules.register(new ZoomModule());
        modules.register(new ToggleSprintModule());
        modules.register(new ToggleSneakModule());
        modules.register(new BrightnessModule());
    }
}
