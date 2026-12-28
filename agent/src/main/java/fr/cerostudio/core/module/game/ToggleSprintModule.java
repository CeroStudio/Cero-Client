package fr.cerostudio.core.module.game;

import fr.cerostudio.api.game.GameKey;
import fr.cerostudio.api.module.setting.BooleanSetting;

/** One press on the sprint key keeps sprinting, a second one stops. */
public final class ToggleSprintModule extends ToggleKeyModule {

    private final BooleanSetting always = setting(new BooleanSetting("always", false));

    public ToggleSprintModule() {
        super("toggle-sprint", GameKey.SPRINT);
    }

    @Override
    boolean isAlways() {
        return always.get();
    }
}
