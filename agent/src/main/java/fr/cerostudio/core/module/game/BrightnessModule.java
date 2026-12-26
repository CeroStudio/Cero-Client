package fr.cerostudio.core.module.game;

import fr.cerostudio.api.event.client.GammaEvent;
import fr.cerostudio.api.module.Module;
import fr.cerostudio.api.module.ModuleCategory;
import fr.cerostudio.api.module.setting.NumberSetting;

/** Lights up dark places. The brightness chosen in the game options is not modified. */
public final class BrightnessModule extends Module {

    private final NumberSetting level = setting(new NumberSetting("level", "Niveau", 10, 1, 15, 1));

    public BrightnessModule() {
        super("brightness", "Luminosité", ModuleCategory.GAME, false);
        listen(GammaEvent.class, event -> event.setGamma(level.get()));
    }
}
