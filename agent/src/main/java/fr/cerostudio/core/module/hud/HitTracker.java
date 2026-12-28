package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.event.Event;
import fr.cerostudio.api.event.client.ClientTickEvent;
import fr.cerostudio.api.event.client.MouseButtonEvent;
import fr.cerostudio.api.game.GameApi;
import fr.cerostudio.api.game.TargetInfo;

import java.util.function.Consumer;

/** Tells when the player hits an entity or is hit. The server decides: a click that does no harm does not count. */
final class HitTracker {

    interface Listening {
        <T extends Event> void to(Class<T> type, Consumer<T> action);
    }

    /** The answer of the server takes the time of the ping. */
    private static final int MAX_WAIT = 20;

    private final Consumer<TargetInfo> onHit;
    private final Runnable onHurt;
    private TargetInfo target;
    private int targetHurt;
    private int waited;
    private int playerHurt;

    HitTracker(Consumer<TargetInfo> onHit, Runnable onHurt) {
        this.onHit = onHit;
        this.onHurt = onHurt;
    }

    void listen(Listening listening) {
        listening.to(ClientTickEvent.class, event -> {
            if (!CeroApi.isGameReady()) return;
            GameApi game = CeroApi.game();
            if (event.getPhase() == ClientTickEvent.Phase.END) tick(game.inWorld() ? game.hurtTime() : 0);
        });
        listening.to(MouseButtonEvent.class, event -> {
            GameApi game = CeroApi.game();
            if (event.isPressed() && event.getButton() == MouseButtonEvent.LEFT && game.inWorld() && !game.isScreenOpen()) attack(game.target());
        });
    }

    void attack(TargetInfo aimed) {
        if (aimed == null || aimed.getKind() != TargetInfo.Kind.ENTITY) return;
        target = aimed;
        targetHurt = aimed.hurtTime();
        waited = 0;
    }

    /** The time since a hit goes down at each tick: when it goes up, there was a new one. */
    void tick(int hurt) {
        if (hurt > playerHurt) onHurt.run();
        playerHurt = hurt;
        if (target == null) return;
        int now = target.hurtTime();
        if (now > targetHurt) {
            TargetInfo hit = target;
            target = null;
            onHit.accept(hit);
        } else if (++waited > MAX_WAIT) {
            target = null;
        } else {
            targetHurt = now;
        }
    }
}
