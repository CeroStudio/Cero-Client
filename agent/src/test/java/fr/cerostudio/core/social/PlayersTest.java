package fr.cerostudio.core.social;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlayersTest {

    private final List<List<String>> questions = new ArrayList<>();

    @BeforeEach
    void start() {
        Players.clear();
    }

    private void ask(long now) {
        Players.ask(now, questions::add);
    }

    @Test
    void asksOnceThenEveryMinute() {
        assertFalse(Players.usesClient("a", 0));
        ask(0);
        ask(100);
        assertEquals(Collections.singletonList(Collections.singletonList("a")), questions);
        Players.answer(Arrays.asList("a", "stranger"), Collections.singletonList("a"), Collections.emptyMap());
        assertTrue(Players.usesClient("a", 200));
        Players.usesClient("b", 200);
        ask(200);
        assertEquals(Collections.singletonList("b"), questions.get(1));

        // The logo stays during the next question, and leaves with its answer.
        ask(60_000);
        assertEquals(Collections.singletonList("a"), questions.get(2));
        assertTrue(Players.usesClient("a", 60_000));
        Players.answer(Collections.singletonList("a"), Collections.emptyList(), Collections.emptyMap());
        assertFalse(Players.usesClient("a", 60_000));
    }

    @Test
    void capes() {
        assertNull(Players.cape("a"));
        Players.answer(Arrays.asList("a", "b"), Collections.singletonList("a"), Collections.singletonMap("a", "ceroclient"));
        assertEquals("ceroclient", Players.cape("a"));
        assertNull(Players.cape("b"));
        Players.answer(Collections.singletonList("a"), Collections.singletonList("a"), Collections.emptyMap());
        assertNull(Players.cape("a"), "taken off");
    }

    @Test
    void asksAgainWithoutLauncher() {
        Players.usesClient("a", 0);
        Players.ask(0, players -> false);
        ask(50);
        assertEquals(1, questions.size());
    }

    @Test
    void bigServers() {
        for (int i = 0; i < 250; i++) Players.usesClient("player" + i, 0);
        for (int i = 0; i < 4; i++) ask(i);
        assertEquals(3, questions.size());
        assertEquals(100, questions.get(0).size());
        assertEquals(50, questions.get(2).size());
        ask(400_000); // nobody was seen for a long time
        assertEquals(3, questions.size());
    }
}
