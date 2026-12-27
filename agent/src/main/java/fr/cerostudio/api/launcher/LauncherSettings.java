package fr.cerostudio.api.launcher;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;

/** What the player chose in the launcher and that also applies in the game. Read once, at startup. */
public final class LauncherSettings {

    private static final int DEFAULT_ACCENT = 0xFF8B5CF6;

    private final String language;
    private final int accentColor;

    private LauncherSettings(String language, int accentColor) {
        this.language = language;
        this.accentColor = accentColor;
    }

    public static LauncherSettings read(String gameDir) {
        Path file = Paths.get(gameDir, "settings.json");
        JsonObject json = new JsonObject();
        if (Files.exists(file)) {
            try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                json = JsonParser.parseReader(reader).getAsJsonObject();
            } catch (Exception e) {
                System.err.println("[CeroApi] Unreadable launcher settings: " + e);
            }
        }
        // Until the player chooses, the launcher also follows the language of the system.
        String language = text(json, "lang", Locale.getDefault().getLanguage());
        // The launcher also names the region: "fr-fr".
        String code = language.split("-")[0];
        // Old name of Indonesian, that Java 8 still gives.
        return new LauncherSettings("in".equals(code) ? "id" : code,
                color(text(json, "accentColor", "")));
    }

    private static String text(JsonObject json, String key, String fallback) {
        JsonElement value = json.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : fallback;
    }

    private static int color(String text) {
        return text.matches("#[0-9a-fA-F]{6}") ? 0xFF000000 | Integer.parseInt(text.substring(1), 16) : DEFAULT_ACCENT;
    }

    /** Two letters, such as "fr". */
    public String language() {
        return language;
    }

    /** Opaque ARGB color. */
    public int accentColor() {
        return accentColor;
    }
}
