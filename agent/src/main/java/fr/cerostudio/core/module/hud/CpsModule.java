package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.event.client.MouseButtonEvent;
import fr.cerostudio.api.module.setting.BooleanSetting;

import java.util.Collections;
import java.util.List;

public final class CpsModule extends TextHudModule {

    private final BooleanSetting rightClick = setting(new BooleanSetting("right-click", "Afficher le clic droit", true));
    private final ClickCounter left = new ClickCounter();
    private final ClickCounter right = new ClickCounter();

    public CpsModule() {
        super("cps", "Clics par seconde", false, Corner.TOP_LEFT, 4, 21);
        listen(MouseButtonEvent.class, event -> {
            if (!event.isPressed() || CeroApi.game().isScreenOpen()) return;
            if (event.getButton() == MouseButtonEvent.LEFT) left.click(ClickCounter.now());
            if (event.getButton() == MouseButtonEvent.RIGHT) right.click(ClickCounter.now());
        });
    }

    @Override
    protected void onDeactivate() {
        left.clear();
        right.clear();
    }

    @Override
    List<String> lines() {
        long now = ClickCounter.now();
        String text = String.valueOf(left.perSecond(now));
        if (rightClick.get()) text += " | " + right.perSecond(now);
        return Collections.singletonList(text + " CPS");
    }
}
