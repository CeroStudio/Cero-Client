package fr.cerostudio.core.social;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldsTest {

    private static final class FakeGame implements Worlds.Game {
        Object world;
        boolean title;
        String joined;

        @Override
        public Object ownWorld() {
            return world;
        }

        @Override
        public int open(Object world) {
            return 1234;
        }

        @Override
        public boolean canJoin() {
            return world == null;
        }

        @Override
        public boolean join(String address) {
            if (title) joined = address;
            return title;
        }
    }

    private final List<String> sent = new ArrayList<>();
    private final FakeGame game = new FakeGame();

    @BeforeEach
    void start() {
        Social.connect(new Social.Link() {
            @Override
            public boolean isConnected() {
                return true;
            }

            @Override
            public void send(String json) {
                sent.add(json);
            }
        });
        Worlds.start(game, "1.8.9");
        sent.clear();
    }

    @AfterEach
    void stop() {
        Worlds.start(null, "");
        Social.connect(null);
    }

    @Test
    void invitesOnlyFromItsOwnWorld() {
        Worlds.tick();
        assertFalse(Worlds.canInvite());
        Worlds.invite("a");
        Worlds.tick();
        assertTrue(sent.isEmpty());

        game.world = new Object();
        Worlds.tick();
        Worlds.invite("a");
        assertEquals(Worlds.State.SENDING, Worlds.state("a"));
        Worlds.invite("a");
        Worlds.tick();
        assertEquals(1, sent.size());
        assertTrue(sent.get(0).contains("\"port\":1234") && sent.get(0).contains("\"version\":\"1.8.9\""));
        Social.receive("{\"type\":\"invited\",\"uuid\":\"a\",\"error\":\"\"}");
        assertEquals(Worlds.State.INVITED, Worlds.state("a"));

        // Another world: nobody is invited there yet.
        game.world = new Object();
        Worlds.tick();
        assertEquals("{\"type\":\"world_closed\"}", sent.get(1));
        assertEquals(Worlds.State.NONE, Worlds.state("a"));
        Social.receive("{\"type\":\"invited\",\"uuid\":\"a\",\"error\":\"late\"}");
        assertEquals("", Worlds.error("a"));
    }

    @Test
    void aRefusalCanBeTriedAgain() {
        game.world = new Object();
        Worlds.tick();
        Worlds.invite("a");
        Worlds.tick();
        Social.receive("{\"type\":\"invited\",\"uuid\":\"a\",\"error\":\"Offline\"}");
        assertEquals(Worlds.State.NONE, Worlds.state("a"));
        assertEquals("Offline", Worlds.error("a"));
        Worlds.invite("a");
        assertEquals("", Worlds.error("a"));
    }

    @Test
    void joinsWhenTheTitleScreenIsThere() {
        Social.receive("{\"type\":\"invitation\",\"uuid\":\"a\",\"name\":\"Alice\",\"version\":\"1.8.9\"}");
        assertTrue(Worlds.isSameVersion(Worlds.invitation("a")));
        assertEquals(1, Social.notices().size());
        Worlds.join("b");
        assertTrue(sent.isEmpty());
        Worlds.join("a");
        assertEquals(1, sent.size());
        Social.receive("{\"type\":\"connect\",\"uuid\":\"a\",\"address\":\"127.0.0.1:5\"}");
        Worlds.tick();
        assertNull(game.joined);
        game.title = true;
        Worlds.tick();
        assertEquals("127.0.0.1:5", game.joined);
        game.joined = null;
        Worlds.tick();
        assertNull(game.joined);
        Social.receive("{\"type\":\"invitation\",\"uuid\":\"a\",\"name\":\"\",\"version\":\"\"}");
        assertNull(Worlds.invitation("a"));
        assertEquals(1, Social.notices().size());
    }
}
