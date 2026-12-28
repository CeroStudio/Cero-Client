package fr.cerostudio.core.module.game;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.event.client.ClientTickEvent;
import fr.cerostudio.api.event.client.ServerConnectEvent;
import fr.cerostudio.api.event.client.WorldJoinEvent;
import fr.cerostudio.api.game.GameApi;
import fr.cerostudio.api.game.GameKey;
import fr.cerostudio.api.module.Module;
import fr.cerostudio.api.module.ModuleCategory;

/** One press on a key of the game keeps it down, a second one releases it. */
abstract class ToggleKeyModule extends Module {

    private final GameKey key;
    private final KeyLatch latch = new KeyLatch();

    ToggleKeyModule(String id, GameKey key) {
        super(id, ModuleCategory.GAME, false);
        this.key = key;
        listen(ClientTickEvent.class, event -> {
            if (event.getPhase() == ClientTickEvent.Phase.START && CeroApi.isGameReady()) tick(CeroApi.game());
        });
        listen(WorldJoinEvent.class, event -> latch.reset());
        listen(ServerConnectEvent.class, event -> latch.reset());
    }

    /** True to hold the key down without any press. */
    boolean isAlways() {
        return false;
    }

    private void tick(GameApi game) {
        if (!game.inWorld()) return;
        if (game.isScreenOpen()) {
            latch.pause();
        } else if (latch.update(game.isDown(key)) || isAlways()) {
            game.setDown(key, true);
        }
    }

    @Override
    protected void onDeactivate() {
        boolean held = latch.isOn() || isAlways();
        latch.reset();
        if (held && CeroApi.isGameReady()) CeroApi.game().setDown(key, false);
    }
}
