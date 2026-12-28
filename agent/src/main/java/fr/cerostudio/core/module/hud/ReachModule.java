package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.event.client.WorldLeaveEvent;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Distance of the last hit. Nothing changes for the reach itself. */
public final class ReachModule extends TextHudModule {

    private double distance;

    public ReachModule() {
        super("reach", false, Corner.BOTTOM_LEFT, 4, 4);
        HitTracker hits = new HitTracker(target -> distance = target.getDistance(), () -> {});
        hits.listen(this::listen);
        listen(WorldLeaveEvent.class, event -> distance = 0);
    }

    @Override
    protected void onDeactivate() {
        distance = 0;
    }

    @Override
    List<String> lines() {
        return Collections.singletonList(String.format(Locale.ROOT, "%.2f m", distance));
    }
}
