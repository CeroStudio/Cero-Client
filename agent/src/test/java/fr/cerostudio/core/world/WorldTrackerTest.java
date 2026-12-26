package fr.cerostudio.core.world;

import fr.cerostudio.api.event.EventBus;
import fr.cerostudio.api.event.client.GameStopEvent;
import fr.cerostudio.api.event.client.ServerConnectEvent;
import fr.cerostudio.api.event.client.ServerDisconnectEvent;
import fr.cerostudio.api.event.client.WorldJoinEvent;
import fr.cerostudio.api.event.client.WorldLeaveEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WorldTrackerTest {

    private static final class FakeGame implements GameView {
        boolean inWorld;
        Object connection;
        boolean connected;
        String address;

        @Override public boolean inWorld() { return inWorld; }
        @Override public Object connection() { return connection; }
        @Override public boolean isConnected(Object c) { return c == connection && connected; }
        @Override public String serverAddress() { return address; }

        void enter(String address) {
            this.address = address;
            inWorld = true;
            connection = new Object();
            connected = true;
        }

        void quit() {
            inWorld = false;
            connection = null;
            connected = false;
        }
    }

    private final EventBus bus = new EventBus();
    private final FakeGame game = new FakeGame();
    private final WorldTracker tracker = new WorldTracker(bus, game);
    private final List<String> events = new ArrayList<>();

    @BeforeEach
    void listen() {
        bus.register(WorldJoinEvent.class, e -> events.add("join"));
        bus.register(WorldLeaveEvent.class, e -> events.add("leave"));
        bus.register(ServerConnectEvent.class, e -> events.add("connect " + e.getAddress()));
        bus.register(ServerDisconnectEvent.class, e -> events.add("disconnect"));
    }

    private void ticks(int count) {
        for (int i = 0; i < count; i++) tracker.tick();
    }

    private void assertEvents(String... expected) {
        assertEquals(Arrays.asList(expected), events);
    }

    @Test
    void singleplayer() {
        ticks(3);
        game.enter(null);
        ticks(3);
        game.quit();
        ticks(3);
        assertEvents("join", "leave");
    }

    @Test
    void multiplayer() {
        game.enter("play.example.org");
        ticks(3);
        game.quit();
        ticks(3);
        assertEvents("connect play.example.org", "disconnect");
    }

    @Test
    void serverReconfigurationIsNotADisconnection() {
        game.enter("proxy");
        ticks(1);
        game.inWorld = false;
        ticks(5);
        game.inWorld = true;
        ticks(1);
        assertEvents("connect proxy");

        game.inWorld = false;
        ticks(1);
        game.connected = false;
        ticks(1);
        assertEvents("connect proxy", "disconnect");
    }

    @Test
    void directSwitchToAnotherServer() {
        game.enter("a");
        ticks(1);
        game.enter("b");
        ticks(1);
        assertEvents("connect a", "disconnect", "connect b");
    }

    @Test
    void stoppingTheGameLeavesTheSessionOnce() {
        game.enter(null);
        ticks(1);
        bus.post(new GameStopEvent(0));
        ticks(2); // the game thread is still running
        bus.post(new GameStopEvent(0));
        assertEvents("join", "leave");
    }
}
