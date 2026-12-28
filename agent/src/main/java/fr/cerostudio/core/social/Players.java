package fr.cerostudio.core.social;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Who uses CeroClient among the players on the screen. The launcher asks the server. */
public final class Players {

    /** Sends the question. False if nobody can answer now. */
    interface Question {
        boolean ask(List<String> players);
    }

    private static final class Player {
        boolean using;
        String cape;
        Long asked; // null: never
        long seen;
    }

    private static final long REFRESH_MS = 60_000;
    private static final long FORGET_MS = 5 * 60_000;
    private static final int MAX_ASKED = 100; // limit of the server
    private static final Map<String, Player> PLAYERS = new HashMap<>();

    private Players() {}

    /** @param id uuid, or name on a server that does not check the accounts */
    public static synchronized boolean usesClient(String id) {
        return usesClient(id, now());
    }

    static synchronized boolean usesClient(String id, long now) {
        return seen(id, now).using;
    }

    /** Name of the cape of CeroClient that this player wears, or null. */
    public static synchronized String cape(String id) {
        return seen(id, now()).cape;
    }

    private static Player seen(String id, long now) {
        Player player = PLAYERS.computeIfAbsent(id, key -> new Player());
        player.seen = now;
        return player;
    }

    /** Asks about the players seen since the last time. */
    public static void tick() {
        ask(now(), Social::askPlayers);
    }

    /** The question is sent without the lock: Social has its own, and gives the answers from another thread. */
    static void ask(long now, Question question) {
        List<String> asked = new ArrayList<>();
        synchronized (Players.class) {
            PLAYERS.values().removeIf(player -> now - player.seen > FORGET_MS);
            for (Map.Entry<String, Player> entry : PLAYERS.entrySet()) {
                Long last = entry.getValue().asked;
                if ((last == null || now - last >= REFRESH_MS) && asked.size() < MAX_ASKED) asked.add(entry.getKey());
            }
        }
        if (asked.isEmpty() || !question.ask(asked)) return;
        synchronized (Players.class) {
            for (String id : asked) {
                Player player = PLAYERS.get(id);
                if (player != null) player.asked = now;
            }
        }
    }

    static synchronized void answer(List<String> asked, List<String> using, Map<String, String> capes) {
        for (String id : asked) {
            Player player = PLAYERS.get(id);
            if (player == null) continue;
            player.using = using.contains(id);
            player.cape = player.using ? capes.get(id) : null;
        }
    }

    static synchronized void clear() {
        PLAYERS.clear();
    }

    private static long now() {
        return System.nanoTime() / 1_000_000;
    }
}
