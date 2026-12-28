package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.event.client.ClientTickEvent;
import fr.cerostudio.api.game.GameApi;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Horizontal speed, in blocks per second. */
public final class SpeedModule extends TextHudModule {

    private static final int TICKS_PER_SECOND = 20;
    private static final double SMOOTHING = 0.25;
    private static final double TELEPORT = 20; // blocks in a tick

    private double lastX = Double.NaN;
    private double lastZ;
    private double speed;

    public SpeedModule() {
        super("speed", false, Corner.TOP_LEFT, 4, 92);
        listen(ClientTickEvent.class, event -> {
            if (event.getPhase() == ClientTickEvent.Phase.END && CeroApi.isGameReady()) tick(CeroApi.game());
        });
    }

    private void tick(GameApi game) {
        if (!game.inWorld()) {
            onDeactivate();
            return;
        }
        double distance = Math.hypot(game.x() - lastX, game.z() - lastZ);
        lastX = game.x();
        lastZ = game.z();
        if (!Double.isNaN(distance) && distance < TELEPORT) speed = next(speed, distance);
    }

    @Override
    protected void onDeactivate() {
        lastX = Double.NaN;
        speed = 0;
    }

    /** The position moves by jerks: the speed follows it gently. */
    static double next(double speed, double distance) {
        double result = speed + (distance * TICKS_PER_SECOND - speed) * SMOOTHING;
        return result < 0.005 ? 0 : result;
    }

    @Override
    List<String> lines() {
        return Collections.singletonList(String.format(Locale.ROOT, "%.1f m/s", speed));
    }
}
