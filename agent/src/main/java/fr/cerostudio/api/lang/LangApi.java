package fr.cerostudio.api.lang;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Properties;

/** Texts of cero/lang/&lt;language&gt;.properties. */
public final class LangApi {

    /** The same as in the launcher. */
    public static final List<String> LANGUAGES = Collections.unmodifiableList(Arrays.asList("fr", "en", "de", "es"));

    private final String language;
    private final Properties texts = new Properties();

    public LangApi(String language) {
        this.language = LANGUAGES.contains(language) ? language : LANGUAGES.get(0);
        try (InputStream in = LangApi.class.getResourceAsStream("/cero/lang/" + this.language + ".properties")) {
            if (in == null) throw new IOException("fichier absent");
            Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8);
            texts.load(reader);
        } catch (IOException e) {
            System.err.println("[CeroApi] Traduction illisible (" + this.language + ") : " + e);
        }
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
