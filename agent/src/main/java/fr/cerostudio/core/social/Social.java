package fr.cerostudio.core.social;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.launcher.LauncherApi;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Friends and messages. The launcher keeps the connection to the server and the account: the game only shows
 * what it receives, and asks. Messages arrive on the thread of the launcher connection.
 */
public final class Social {

    /** Connection to the launcher. */
    public interface Link {
        boolean isConnected();

        void send(String json);
    }

    public static final class Friend {
        public final String uuid;
        public final String name;
        public final String status; // ingame, online or offline
        public final int unread;

        private Friend(JsonObject json) {
            uuid = json.get("uuid").getAsString();
            name = json.get("name").getAsString();
            status = json.get("status").getAsString();
            unread = json.get("unread").getAsInt();
        }
    }

    public static final class Message {
        public final long id;
        public final long sent;
        public final boolean mine;
        public final boolean edited;
        public final String text;
        public final List<String> files;
        /** One for each file: what to ask to {@link Pictures}, or nothing if it is not a picture. */
        public final List<String> pictures;

        private Message(JsonObject json) {
            id = json.get("id").getAsLong();
            sent = json.get("sent").getAsLong();
            mine = json.get("mine").getAsBoolean();
            edited = json.get("edited").getAsBoolean();
            text = json.get("text").getAsString();
            List<String> names = new ArrayList<>();
            for (JsonElement file : json.getAsJsonArray("files")) names.add(file.getAsString());
            files = Collections.unmodifiableList(names);
            // Not with an older launcher.
            List<String> ids = json.has("pictures") ? strings(json, "pictures") : new ArrayList<>();
            while (ids.size() < names.size()) ids.add("");
            pictures = Collections.unmodifiableList(ids);
        }
    }

    public static final class Conversation {
        public final String uuid;
        public final boolean loaded;
        public final boolean complete; // nothing older
        public final List<Message> messages; // the oldest first

        private Conversation(JsonObject json) {
            uuid = json.get("uuid").getAsString();
            loaded = json.get("loaded").getAsBoolean();
            complete = json.get("complete").getAsBoolean();
            List<Message> all = new ArrayList<>();
            for (JsonElement message : json.getAsJsonArray("messages")) all.add(new Message(message.getAsJsonObject()));
            messages = Collections.unmodifiableList(all);
        }
    }

    /** A message that arrived while its conversation was not on the screen, or an invitation to a world. */
    public static final class Notice {
        public final String name;
        public final String text; // null: invitation
        public final long time = System.currentTimeMillis();

        private Notice(JsonObject json) {
            name = json.get("name").getAsString();
            text = json.has("text") ? json.get("text").getAsString() : null;
        }
    }

    public static final class Failure {
        public final String uuid;
        public final String text; // what was not sent, or nothing
        public final String error;

        private Failure(JsonObject json) {
            uuid = json.get("uuid").getAsString();
            text = json.get("text").getAsString();
            error = json.get("error").getAsString();
        }
    }

    public static final long NOTICE_MS = 6000;
    private static final int MAX_NOTICES = 3;

    private static Link link;
    private static List<Friend> friends = Collections.emptyList();
    private static boolean reachable = true;
    private static boolean loaded;
    private static String opened;
    private static boolean sending;
    private static Conversation conversation;
    private static Failure failure;
    private static final List<Notice> NOTICES = new ArrayList<>();

    private Social() {}

    /**
     * To the launcher that started the game. Called from the classes of the game: CeroClientMod is in another
     * class loader, with its own copy of this class.
     */
    public static void start() {
        LauncherApi launcher = CeroApi.launcher();
        if (!launcher.isConnected() || System.getenv("CEROCLIENT_KEY") == null) return;
        launcher.onMessage(Social::receive);
        connect(new Link() {
            @Override
            public boolean isConnected() {
                return launcher.isConnected();
            }

            @Override
            public void send(String json) {
                launcher.send("SOCIAL;" + json);
            }
        });
    }

    public static synchronized void connect(Link launcher) {
        link = launcher;
        friends = Collections.emptyList();
        reachable = true;
        loaded = sending = false;
        opened = null;
        conversation = null;
        failure = null;
        NOTICES.clear();
        Wardrobe.clear();
        Pictures.clear();
        if (launcher != null) request("hello", null, null);
    }

    public static void receive(String line) {
        if (!line.startsWith("{")) return;
        JsonObject json = new JsonParser().parse(line).getAsJsonObject();
        String type = json.get("type").getAsString();
        if (Wardrobe.receive(type, json) || Pictures.receive(type, json)) return;
        // Without the lock: Worlds has its own, and asks here while it holds it.
        if (!Worlds.receive(type, json)) read(type, json);
        else if (type.equals("invitation") && !json.get("version").getAsString().isEmpty()) announce(new Notice(json));
    }

    private static synchronized void read(String type, JsonObject json) {
        switch (type) {
            case "friends":
                List<Friend> all = new ArrayList<>();
                JsonArray list = json.getAsJsonArray("friends");
                for (JsonElement friend : list) all.add(new Friend(friend.getAsJsonObject()));
                friends = Collections.unmodifiableList(all);
                reachable = json.get("reachable").getAsBoolean();
                loaded = json.get("loaded").getAsBoolean();
                if (opened != null && friend(opened) == null) forget();
                break;
            case "conversation":
                Conversation received = new Conversation(json);
                if (!received.uuid.equals(opened)) break;
                conversation = received;
                sending = json.get("sending").getAsBoolean();
                break;
            case "failed":
                Failure refused = new Failure(json);
                if (!refused.uuid.equals(opened)) break;
                failure = refused;
                sending = false;
                break;
            case "players":
                Map<String, String> capes = new HashMap<>();
                // Not with an older launcher or server.
                if (json.has("capes")) {
                    for (Map.Entry<String, JsonElement> cape : json.getAsJsonObject("capes").entrySet()) capes.put(cape.getKey(), cape.getValue().getAsString());
                }
                Players.answer(strings(json, "asked"), strings(json, "players"), capes);
                break;
            case "message":
                announce(new Notice(json));
                break;
            default: // from a more recent launcher
        }
    }

    private static synchronized void announce(Notice notice) {
        NOTICES.add(notice);
        if (NOTICES.size() > MAX_NOTICES) NOTICES.remove(0);
    }

    private static List<String> strings(JsonObject json, String key) {
        List<String> all = new ArrayList<>();
        for (JsonElement value : json.getAsJsonArray(key)) all.add(value.getAsString());
        return all;
    }

    /** False without the launcher or its server. */
    static synchronized boolean askPlayers(List<String> players) {
        if (link == null || !link.isConnected() || !loaded || !reachable) return false;
        JsonObject json = new JsonObject();
        json.addProperty("type", "players");
        JsonArray list = new JsonArray();
        for (String player : players) list.add(player);
        json.add("players", list);
        link.send(json.toString());
        return true;
    }

    static synchronized void request(String type, String key, String value) {
        JsonObject json = new JsonObject();
        json.addProperty("type", type);
        if (key != null) json.addProperty(key, value);
        send(json);
    }

    static synchronized boolean send(JsonObject json) {
        if (link == null || !link.isConnected()) return false;
        link.send(json.toString());
        return true;
    }

    private static void forget() {
        opened = null;
        conversation = null;
        failure = null;
        sending = false;
    }

    public static synchronized boolean isConnected() {
        return link != null && link.isConnected();
    }

    /** False when the launcher cannot reach the server. */
    public static synchronized boolean isReachable() {
        return reachable;
    }

    public static synchronized boolean isLoaded() {
        return loaded;
    }

    /** Those in game first, then online. */
    public static synchronized List<Friend> friends() {
        return friends;
    }

    public static synchronized Friend friend(String uuid) {
        for (Friend friend : friends) if (friend.uuid.equals(uuid)) return friend;
        return null;
    }

    public static synchronized int unread() {
        int total = 0;
        for (Friend friend : friends) total += friend.unread;
        return total;
    }

    /** Friend whose conversation is shown, or null. */
    public static synchronized String opened() {
        return opened;
    }

    public static synchronized void open(String uuid) {
        if (uuid.equals(opened)) return;
        forget();
        opened = uuid;
        Pictures.retry();
        request("open", "uuid", uuid);
    }

    /** The messages that arrive are not read anymore. */
    public static synchronized void close() {
        if (opened == null) return;
        forget();
        request("close", null, null);
    }

    /** Null until the launcher answers. */
    public static synchronized Conversation conversation() {
        return conversation;
    }

    public static synchronized void loadOlder() {
        request("older", null, null);
    }

    public static synchronized boolean isSending() {
        return sending;
    }

    public static synchronized void send(String text) {
        if (opened == null || sending || !isConnected()) return;
        sending = true;
        failure = null;
        request("send", "text", text);
    }

    /** Last refusal, given once. */
    public static synchronized Failure takeFailure() {
        Failure last = failure;
        failure = null;
        return last;
    }

    /** Recent messages to announce. */
    public static synchronized List<Notice> notices() {
        long now = System.currentTimeMillis();
        NOTICES.removeIf(notice -> now - notice.time > NOTICE_MS);
        return NOTICES.isEmpty() ? Collections.emptyList() : new ArrayList<>(NOTICES);
    }
}
