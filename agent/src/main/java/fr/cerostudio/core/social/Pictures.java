package fr.cerostudio.core.social;

import com.google.gson.JsonObject;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Heads of the friends, and pictures of their messages. The launcher downloads them, one at a time. */
public final class Pictures {

    public static final int SMALL = 480;
    public static final int LARGE = 1280;
    private static final int MAX_KEPT = 24;
    private static final long PATIENCE_MS = 30_000;

    private static final Map<String, BufferedImage> HEADS = new HashMap<>();
    /** A null picture cannot be shown. The last used is at the end. */
    private static final Map<String, BufferedImage> FILES = new LinkedHashMap<>(16, 0.75f, true);
    private static String waited;
    private static long since;
    private static int version;

    private Pictures() {}

    static synchronized void clear() {
        HEADS.clear();
        FILES.clear();
        waited = null;
        version++;
    }

    /** What failed may work now. */
    static synchronized void retry() {
        if (FILES.values().removeIf(picture -> picture == null)) version++;
    }

    /** False if the message is not a picture. */
    static boolean receive(String type, JsonObject json) {
        boolean head = type.equals("head");
        if (!head && !type.equals("file")) return false;
        BufferedImage picture = null;
        try {
            if (json.has("data")) picture = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(json.get("data").getAsString())));
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("[CeroClient] Unreadable picture: " + e);
        }
        synchronized (Pictures.class) {
            if (head) {
                if (picture != null) HEADS.put(json.get("uuid").getAsString(), picture);
                return true;
            }
            String key = key(json.get("id").getAsString(), json.get("size").getAsInt());
            FILES.put(key, picture);
            if (key.equals(waited)) waited = null;
            if (FILES.size() > MAX_KEPT) FILES.remove(FILES.keySet().iterator().next());
            version++;
        }
        return true;
    }

    private static String key(String id, int size) {
        return size + " " + id;
    }

    /** Null until it arrives. */
    public static synchronized BufferedImage head(String uuid) {
        return HEADS.get(uuid);
    }

    /** Asks for the picture if it is not there: null until it arrives. */
    public static BufferedImage get(String id, int size) {
        String key = key(id, size);
        synchronized (Pictures.class) {
            if (FILES.containsKey(key)) return FILES.get(key);
            long now = System.currentTimeMillis();
            if (waited != null && now - since < PATIENCE_MS) return null;
            waited = key;
            since = now;
        }
        // Without the lock: Social has its own, and comes here while it holds it.
        JsonObject json = new JsonObject();
        json.addProperty("type", "file");
        json.addProperty("id", id);
        json.addProperty("size", size);
        Social.send(json);
        return null;
    }

    /** Without asking for it. */
    public static synchronized BufferedImage known(String id, int size) {
        return FILES.get(key(id, size));
    }

    public static synchronized boolean isMissing(String id, int size) {
        String key = key(id, size);
        return FILES.containsKey(key) && FILES.get(key) == null;
    }

    /** Another number when something arrived. */
    public static synchronized int version() {
        return version;
    }
}
