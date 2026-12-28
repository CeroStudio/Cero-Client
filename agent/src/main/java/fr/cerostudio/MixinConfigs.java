package fr.cerostudio;

import fr.cerostudio.api.capability.CapabilitySet;
import fr.cerostudio.api.capability.GameCapability;
import fr.cerostudio.api.capability.GameFamily;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Chooses the mixin configs of a version: shared by all, by family, then by window library. */
final class MixinConfigs {

    private MixinConfigs() {}

    static List<String> resolve(CapabilitySet capabilities) {
        List<String> configs = new ArrayList<>();
        configs.add("mixins.cero.json");
        configs.add("mixins.cero.family_" + capabilities.family().name().toLowerCase(Locale.ROOT) + ".json");
        configs.add("mixins.cero.window_" + window(capabilities) + ".json");
        if (capabilities.family() == GameFamily.F) {
            configs.add("mixins.cero.hud_" + (capabilities.has(GameCapability.HUD_CLASS) ? "hud" : "gui") + ".json");
        }
        if (capabilities.has(GameCapability.OLD_SKINS)) configs.add("mixins.cero.player_old.json");
        else if (capabilities.family() == GameFamily.A) configs.add("mixins.cero.player_legacy.json");
        return configs;
    }

    private static String window(CapabilitySet capabilities) {
        if (capabilities.has(GameCapability.LWJGL2_DISPLAY)) return "lwjgl2";
        if (capabilities.has(GameCapability.LWJGL3_SDL)) return "sdl";
        return capabilities.family() == GameFamily.F ? "glfw_static" : "glfw";
    }
}
