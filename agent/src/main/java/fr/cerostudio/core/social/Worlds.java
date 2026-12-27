package fr.cerostudio.core.social;

import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Invitations to a singleplayer world. The launchers carry the connection between both games: this one only
 * opens a port of the computer, or connects to one. Messages arrive on the thread of the launcher connection,
 * and the game is only touched by {@link #tick}.
 */
public final class Worlds {

    /** The running game. */
    public interface Game {
        /** The singleplayer world of the player, or null. */
        Object ownWorld();

        /** Lets other players come in through this computer only. Returns the port, always the same for a world. */
        int open(Object world);

        /** In the menus: nothing to leave before joining. */
        boolean canJoin();

        /** False if it must be tried again later, for example while the game starts. */
        boolean join(String address);
    }

    public static final class Invitation {
        public final String name;
        public final String version;

        private Invitation(String name, String version) {
            this.name = name;
            this.version = version;
        }
    }

    public enum State {
        NONE, SENDING, INVITED
    }

    private static final long CONNECT_MS = 5 * 60_000; // the game may still be starting

    private static Game game;
    private static Object world;
    private static boolean opened;
    private static boolean canJoin;
    private static String address;
    private static long addressTime;
    private static String version = "";
    private static final Map<String, Invitation> INVITATIONS = new LinkedHashMap<>();
    private static final Map<String, State> INVITED = new HashMap<>();
    private static final Map<String, String> ERRORS = new HashMap<>();
    private static final List<String> TO_INVITE = new ArrayList<>();

    private Worlds() {}

    public static synchronized void start(Game running, String minecraftVersion) {
        game = running;
        version = minecraftVersion;
        clear();
    }

    static synchronized void clear() {
        INVITATIONS.clear();
        address = null;
        leave();
    }

    private static void leave() {
        world = null;
        opened = false;
        INVITED.clear();
        ERRORS.clear();
        TO_INVITE.clear();
    }

    /** On the thread of the game. */
    public static synchronized void tick() {
        if (game == null) return;
        Object current = game.ownWorld();
        if (current != world) {
            boolean told = opened;
            leave();
            world = current;
            if (told) Social.request("world_closed", null, null);
        }
        canJoin = game.canJoin();
        if (world != null && !TO_INVITE.isEmpty()) {
            int port = game.open(world);
            opened = true;
            for (String uuid : TO_INVITE) {
                JsonObject json = new JsonObject();
                json.addProperty("type", "invite");
                json.addProperty("uuid", uuid);
                json.addProperty("version", version);
                json.addProperty("port", port);
                if (!Social.send(json)) INVITED.remove(uuid);
            }
            TO_INVITE.clear();
        }
        if (address != null) {
            if (System.currentTimeMillis() - addressTime > CONNECT_MS) address = null;
            else if (canJoin && game.join(address)) address = null;
        }
    }

    /** False if the message is not about a world. */
    static synchronized boolean receive(String type, JsonObject json) {
        switch (type) {
            case "invitation":
                String uuid = json.get("uuid").getAsString();
                Invitation invitation = new Invitation(json.get("name").getAsString(), json.get("version").getAsString());
                ERRORS.remove(uuid);
                if (invitation.version.isEmpty()) INVITATIONS.remove(uuid);
                else INVITATIONS.put(uuid, invitation);
                return true;
            case "invited":
                String error = json.get("error").getAsString();
                String friend = json.get("uuid").getAsString();
                if (!INVITED.containsKey(friend)) return true; // the world was left
                INVITED.put(friend, error.isEmpty() ? State.INVITED : State.NONE);
                if (!error.isEmpty()) ERRORS.put(friend, error);
                return true;
            case "connect":
                address = json.get("address").getAsString();
                addressTime = System.currentTimeMillis();
                return true;
            default:
                return false;
        }
    }

    public static synchronized boolean canInvite() {
        return world != null && Social.isConnected() && Social.isReachable();
    }

    public static synchronized State state(String uuid) {
        return INVITED.getOrDefault(uuid, State.NONE);
    }

    public static synchronized void invite(String uuid) {
        if (!canInvite() || state(uuid) == State.SENDING) return;
        ERRORS.remove(uuid);
        INVITED.put(uuid, State.SENDING);
        TO_INVITE.add(uuid);
    }

    /** From this friend, or null. */
    public static synchronized Invitation invitation(String uuid) {
        return INVITATIONS.get(uuid);
    }

    public static synchronized int invitations() {
        return INVITATIONS.size();
    }

    public static synchronized boolean canJoin() {
        return canJoin;
    }

    public static synchronized boolean isSameVersion(Invitation invitation) {
        return invitation.version.equals(version);
    }

    public static synchronized void join(String uuid) {
        if (INVITATIONS.containsKey(uuid)) Social.request("join", "uuid", uuid);
    }

    /** Why the last invitation of this friend was refused, or an empty text. */
    public static synchronized String error(String uuid) {
        return ERRORS.getOrDefault(uuid, "");
    }
}
