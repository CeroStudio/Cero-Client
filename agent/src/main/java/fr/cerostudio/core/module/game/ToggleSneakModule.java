package fr.cerostudio.core.module.game;

import fr.cerostudio.api.game.GameKey;

/** One press on the sneak key keeps sneaking, a second one stops. */
public final class ToggleSneakModule extends ToggleKeyModule {

    public ToggleSneakModule() {
        super("toggle-sneak", GameKey.SNEAK);
    }
}
