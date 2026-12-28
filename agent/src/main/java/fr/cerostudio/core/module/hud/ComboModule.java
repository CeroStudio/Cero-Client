package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.event.client.WorldLeaveEvent;

import java.util.Collections;
import java.util.List;

/** Hits given in a row without receiving one. */
public final class ComboModule extends TextHudModule {

    private static final long END_MS = 3000;

    private int count;
    private long last;

    public ComboModule() {
        super("combo", false, Corner.BOTTOM_LEFT, 4, 21);
        HitTracker hits = new HitTracker(target -> {
            count = current() + 1;
            last = ClickCounter.now();
        }, () -> count = 0);
        hits.listen(this::listen);
        listen(WorldLeaveEvent.class, event -> count = 0);
    }

    private int current() {
        return ClickCounter.now() - last > END_MS ? 0 : count;
    }

    @Override
    protected void onDeactivate() {
        count = 0;
    }

    @Override
    List<String> lines() {
        return Collections.singletonList(CeroApi.lang().get("module.combo") + " " + current());
    }
}
