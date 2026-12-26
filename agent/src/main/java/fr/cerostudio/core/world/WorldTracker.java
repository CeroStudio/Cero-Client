package fr.cerostudio.core.world;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.event.EventBus;
import fr.cerostudio.api.event.EventPriority;
import fr.cerostudio.api.event.client.GameStopEvent;
import fr.cerostudio.api.event.client.ServerConnectEvent;
import fr.cerostudio.api.event.client.ServerDisconnectEvent;
import fr.cerostudio.api.event.client.WorldJoinEvent;
import fr.cerostudio.api.event.client.WorldLeaveEvent;

import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Posts the world and server events by watching the game state on every tick.
 * The network classes change between versions, this state does not.
 */
public final class WorldTracker {

    private static final Logger LOGGER = Logger.getLogger("CeroClient-World");

    private static WorldTracker instance;
    private static boolean unavailable;

    private final EventBus events;
    private final GameView game;

    private boolean stopped;
    private boolean inSession;
    private boolean multiplayer;
    private Object connection;

    WorldTracker(EventBus events, GameView game) {
        this.events = events;
        this.game = game;
        events.register(GameStopEvent.class, EventPriority.HIGHEST, event -> stop());
    }

    /** Called by the tick mixins, on the game thread. */
    public static void onClientTick(Object minecraft) {
        if (unavailable) {
            return;
        }
        try {
            if (instance == null) {
                instance = new WorldTracker(CeroApi.events(), new ReflectiveGameView(minecraft));
            }
            instance.tick();
        } catch (ReflectiveOperationException | RuntimeException e) {
            unavailable = true;
            LOGGER.log(Level.SEVERE, "Événements monde/serveur désactivés : état du jeu illisible sur cette version", e);
        }
    }

    /** The game can still run a few ticks while it is being stopped: they must not join the world again. */
    private synchronized void stop() {
        stopped = true;
        leave();
    }

    synchronized void tick() {
        if (stopped) {
            return;
        }
        boolean inWorld = game.inWorld();

        if (inSession) {
            if (inWorld) {
                Object current = game.connection();
                if (current == null || current == connection) {
                    return;
                }
            } else if (connection != null && game.isConnected(connection)) {
                // Since 1.20.2 a server can reconfigure the client: the world goes away for a while,
                // but the player has not left.
                return;
            }
            leave();
        }

        if (inWorld) {
            join();
        }
    }

    private void join() {
        String address = game.serverAddress();
        long now = System.currentTimeMillis();
        inSession = true;
        multiplayer = address != null;
        connection = game.connection();
        if (multiplayer) {
            events.post(new ServerConnectEvent(address, now));
        } else {
            events.post(new WorldJoinEvent(now));
        }
    }

    private synchronized void leave() {
        if (!inSession) {
            return;
        }
        long now = System.currentTimeMillis();
        inSession = false;
        connection = null;
        if (multiplayer) {
            events.post(new ServerDisconnectEvent(now));
        } else {
            events.post(new WorldLeaveEvent(now));
        }
    }
}
