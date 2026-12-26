package fr.cerostudio.core.module.game;

import fr.cerostudio.api.module.Module;
import fr.cerostudio.api.module.ModuleCategory;

/** Title screen in the colors of CeroClient. The drawing is in TitlePainter. */
public final class TitleScreenModule extends Module {

    public static final String ID = "title-screen";

    public TitleScreenModule() {
        super(ID, ModuleCategory.GAME, true);
    }
}
