package fr.cerostudio.api.lang;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

/** Texts of cero/lang/&lt;language&gt;.properties. */
public final class LangApi {

    /** The same as in the launcher. The first one replaces an unknown language. */
    public static final List<String> LANGUAGES = Collections.unmodifiableList(Arrays.asList(
            "en", "cs", "de", "es", "fr", "hu", "id", "it", "ja", "ko", "nl", "pl", "pt", "ro", "ru", "sv",
            "tr", "uk", "vi", "zh"));

    private final String language;
    private final Properties texts = new Properties();

    public LangApi(String language) {
        this.language = LANGUAGES.contains(language) ? language : LANGUAGES.get(0);
        try (InputStream in = LangApi.class.getResourceAsStream("/cero/lang/" + this.language + ".properties")) {
            if (in == null) throw new IOException("missing file");
            Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8);
            texts.load(reader);
        } catch (IOException e) {
            System.err.println("[CeroApi] Unreadable translation (" + this.language + "): " + e);
        }
    }

    /** From the code of Minecraft ("fr_fr", "fr_FR" up to 1.10) to ours ("fr"). */
    public static String fromGame(String code) {
        String language = code.toLowerCase(Locale.ROOT).split("[_-]")[0];
        return LANGUAGES.contains(language) ? language : LANGUAGES.get(0);
    }

    public String language() {
        return language;
    }

    /** Returns the key itself if it has no translation. */
    public String get(String key) {
        return get(key, key);
    }

    public String get(String key, String fallback) {
        return texts.getProperty(key, fallback);
    }
}
