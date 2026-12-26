package fr.cerostudio.core.module.game;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.event.client.FovEvent;
import fr.cerostudio.api.event.client.KeyEvent;
import fr.cerostudio.api.event.client.ScreenOpenEvent;
import fr.cerostudio.api.input.Key;
import fr.cerostudio.api.module.Module;
import fr.cerostudio.api.module.ModuleCategory;
import fr.cerostudio.api.module.setting.BooleanSetting;
import fr.cerostudio.api.module.setting.KeySetting;
import fr.cerostudio.api.module.setting.NumberSetting;

/** Zooms while a key is held. */
public final class ZoomModule extends Module {

    private static final double SMOOTH_MS = 60;

    private final KeySetting zoomKey = setting(new KeySetting("zoom-key", "Touche de zoom", Key.C));
    private final NumberSetting factor = setting(new NumberSetting("factor", "Grossissement", 4, 1.5, 10, 0.5));
    private final BooleanSetting smooth = setting(new BooleanSetting("smooth", "Zoom progressif", true));

    private boolean held;
    private double current = 1;
    private long lastFrame;

    public ZoomModule() {
        super("zoom", "Zoom", ModuleCategory.GAME, true);
        listen(KeyEvent.class, event -> {
            if (!zoomKey.matches(event.getKey())) return;
            if (event.getAction() == KeyEvent.Action.RELEASE) held = false;
            else if (event.getAction() == KeyEvent.Action.PRESS && !CeroApi.game().isScreenOpen()) held = true;
        });
        listen(ScreenOpenEvent.class, event -> held = false);
        listen(FovEvent.class, event -> {
            long now = System.nanoTime();
            current = next(current, held ? factor.get() : 1, smooth.get() ? (now - lastFrame) / 1e6 : Double.MAX_VALUE);
            lastFrame = now;
            // The fov is an angle: dividing it would not enlarge the picture by the same factor.
            if (current != 1) event.setFov(zoomed(event.getFov(), current));
        });
    }

    @Override
    protected void onDeactivate() {
        held = false;
        current = 1;
    }

    static double next(double current, double target, double elapsedMs) {
        double result = target + (current - target) * Math.exp(-elapsedMs / SMOOTH_MS);
        return Math.abs(result - target) < 0.01 ? target : result;
    }

    static double zoomed(double fov, double factor) {
        return Math.toDegrees(2 * Math.atan(Math.tan(Math.toRadians(fov) / 2) / factor));
    }
}
