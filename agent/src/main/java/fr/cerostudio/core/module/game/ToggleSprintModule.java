package fr.cerostudio.core.module.game;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.event.client.ClientTickEvent;
import fr.cerostudio.api.event.client.WorldJoinEvent;
import fr.cerostudio.api.event.client.ServerConnectEvent;
import fr.cerostudio.api.game.GameApi;
import fr.cerostudio.api.game.GameKey;
import fr.cerostudio.api.module.Module;
import fr.cerostudio.api.module.ModuleCategory;
import fr.cerostudio.api.module.setting.BooleanSetting;

/** One press on the sprint key keeps sprinting, a second one stops. */
public final class ToggleSprintModule extends Module {

    private final BooleanSetting always = setting(new BooleanSetting("always", "Toujours sprinter", false));
    private final SprintLatch latch = new SprintLatch();

    public ToggleSprintModule() {
        super("toggle-sprint", "Sprint continu", ModuleCategory.GAME, false);
        listen(ClientTickEvent.class, event -> {
            if (event.getPhase() == ClientTickEvent.Phase.START && CeroApi.isGameReady()) tick(CeroApi.game());
        });
        listen(WorldJoinEvent.class, event -> latch.reset());
        listen(ServerConnectEvent.class, event -> latch.reset());
    }

    private void tick(GameApi game) {
        if (!game.inWorld()) return;
        if (game.isScreenOpen()) {
            latch.pause();
        } else if (latch.update(game.isDown(GameKey.SPRINT)) || always.get()) {
            game.setDown(GameKey.SPRINT, true);
        }
    }

    @Override
    protected void onDeactivate() {
        boolean held = latch.isOn() || always.get();
        latch.reset();
        if (held && CeroApi.isGameReady()) CeroApi.game().setDown(GameKey.SPRINT, false);
    }
}
