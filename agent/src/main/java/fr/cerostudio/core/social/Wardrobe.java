package fr.cerostudio.core.social;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import fr.cerostudio.api.CeroApi;
import fr.cerostudio.core.player.Skins;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The skins and the capes of the player. The launcher has the account: it gives the lists and the pictures, and changes
 * what is worn. The game only reads the skin of its own player when it starts, so what changed since is kept here.
 */
public final class Wardrobe {

    public static final class Item {
        /** Also the name of its picture. */
        public final String id;
        public final String name;
        public final boolean slim;
        public final boolean worn;

        private Item(String kind, JsonObject json) {
            id = kind + json.get("id").getAsString();
            name = json.get("name").getAsString();
            slim = json.has("slim") && json.get("slim").getAsBoolean();
            worn = json.get("worn").getAsBoolean();
        }
    }

    /** Something to put on the player of this game. */
    public static final class Worn {
        /** Different for each picture. */
        public final String name;
        /** Null: a cape of the agent, or no cape. */
        public final BufferedImage image;
        public final byte[] png;
        public final boolean slim;

        private Worn(String name, BufferedImage image, boolean slim) throws IOException {
            this.name = name;
            this.image = image;
            this.slim = slim;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (image != null) ImageIO.write(image, "png", out);
            png = out.toByteArray();
        }
    }

    /** The player of the launcher, for the main menu. */
    public static final class Look {
        public final String name;
        public final BufferedImage skin;
        public final boolean slim;
        public final BufferedImage cape; // or null

        private Look(String name, BufferedImage skin, boolean slim, BufferedImage cape) {
            this.name = name;
            this.skin = skin;
            this.slim = slim;
            this.cape = cape;
        }
    }

    private static volatile Look look;
    private static List<Item> skins = Collections.emptyList();
    private static List<Item> previous = Collections.emptyList();
    private static List<Item> capes = Collections.emptyList();
    private static final Map<String, BufferedImage> PICTURES = new HashMap<>();
    private static boolean playerSlim;
    private static boolean loaded;
    private static boolean previousLoaded;
    private static boolean busy;
    private static String error = "";
    private static volatile Worn skin;
    private static volatile Worn cape;
    private static int changes;

    private Wardrobe() {}

    static synchronized void clear() {
        skins = previous = capes = Collections.emptyList();
        PICTURES.clear();
        playerSlim = loaded = previousLoaded = busy = false;
        error = "";
        skin = cape = null;
        look = null;
    }

    /** False if the message is not for the wardrobe. */
    static boolean receive(String type, JsonObject json) {
        try {
            switch (type) {
                case "wardrobe":
                    lists(json);
                    return true;
                case "picture":
                    picture(json.get("id").getAsString(), json);
                    return true;
                case "player":
                    BufferedImage sent = image(json, "skin");
                    BufferedImage own = Skins.normal(sent);
                    BufferedImage cloth = json.has("cape") ? image(json, "cape") : null;
                    if (own != null) look = new Look(json.get("name").getAsString(), own, Skins.isSlim(sent), isCape(cloth) ? cloth : null);
                    return true;
                case "worn_skin":
                    BufferedImage worn = Skins.normal(image(json));
                    if (worn != null) skin = new Worn("skin" + next(), worn, json.get("slim").getAsBoolean());
                    return true;
                case "worn_cape":
                    String name = json.get("id").getAsString();
                    if (!json.has("data")) {
                        cape = new Worn(name, null, false);
                        return true;
                    }
                    BufferedImage picture = image(json);
                    if (isCape(picture)) cape = new Worn("cape" + next(), picture, false);
                    return true;
                default:
                    return false;
            }
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("[CeroClient] Unreadable picture of the wardrobe: " + e);
            return true;
        }
    }

    private static synchronized int next() {
        return ++changes;
    }

    private static synchronized void lists(JsonObject json) {
        skins = items("skin-", json.getAsJsonArray("skins"));
        previous = items("old-", json.getAsJsonArray("previous"));
        capes = items("cape-", json.getAsJsonArray("capes"));
        loaded = json.get("loaded").getAsBoolean();
        previousLoaded = json.get("previous_loaded").getAsBoolean();
        busy = json.get("busy").getAsBoolean();
        error = json.get("error").getAsString();
    }

    private static List<Item> items(String kind, JsonArray list) {
        List<Item> items = new ArrayList<>();
        for (JsonElement item : list) items.add(new Item(kind, item.getAsJsonObject()));
        return Collections.unmodifiableList(items);
    }

    private static void picture(String id, JsonObject json) throws IOException {
        BufferedImage image = image(json);
        boolean slim = Skins.isSlim(image);
        if (!id.startsWith("cape-")) image = Skins.normal(image);
        else if (!isCape(image)) image = null;
        if (image == null) return;
        synchronized (Wardrobe.class) {
            PICTURES.put(id, image);
            if (id.equals("player")) playerSlim = slim;
        }
    }

    private static BufferedImage image(JsonObject json) throws IOException {
        return image(json, "data");
    }

    private static BufferedImage image(JsonObject json, String key) throws IOException {
        return ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(json.get(key).getAsString())));
    }

    private static boolean isCape(BufferedImage image) {
        return image != null && image.getWidth() >= 64 && image.getWidth() == image.getHeight() * 2;
    }

    // --- For the menu ---

    /** The launcher answers with the lists, then with each picture. */
    public static void open() {
        Social.request("wardrobe", null, null);
    }

    public static void openPrevious() {
        Social.request("wardrobe_previous", null, null);
    }

    public static synchronized void wear(Item item) {
        if (busy) return;
        busy = true;
        error = "";
        int cut = item.id.indexOf('-');
        Social.request("wear_" + item.id.substring(0, cut), "id", item.id.substring(cut + 1));
    }

    public static synchronized void removeCape() {
        if (busy) return;
        busy = true;
        error = "";
        Social.request("wear_cape", "id", "none");
    }

    public static synchronized List<Item> skins() {
        return skins;
    }

    /** From the most recent. */
    public static synchronized List<Item> previous() {
        return previous;
    }

    public static synchronized List<Item> capes() {
        return capes;
    }

    /** Null until the launcher gives it. "player" is the current skin. */
    public static synchronized BufferedImage picture(String id) {
        if (id.equals("cape-ceroclient") && !PICTURES.containsKey(id)) {
            try (InputStream in = CeroApi.class.getResourceAsStream("/cero/capes/ceroclient.png")) {
                PICTURES.put(id, ImageIO.read(in));
            } catch (IOException e) {
                System.err.println("[CeroClient] Unreadable cape: " + e);
                PICTURES.put(id, null);
            }
        }
        return PICTURES.get(id);
    }

    /** The arms of the current skin: Mojang knows them, its picture is only a guess. */
    public static synchronized boolean isPlayerSlim() {
        for (Item item : skins) if (item.worn) return item.slim;
        return playerSlim;
    }

    public static synchronized boolean isLoaded() {
        return loaded;
    }

    public static synchronized boolean isPreviousLoaded() {
        return previousLoaded;
    }

    public static synchronized boolean isBusy() {
        return busy;
    }

    public static synchronized String error() {
        return error;
    }

    // --- For the game ---

    /** Null without the launcher, or until it knows the skin. */
    public static Look look() {
        return look;
    }

    /** Skin put on since the game started, or null. */
    public static Worn skin() {
        return skin;
    }

    /** Null if nothing changed since the game started. Without a name, the player took it off. */
    public static Worn cape() {
        return cape;
    }
}
