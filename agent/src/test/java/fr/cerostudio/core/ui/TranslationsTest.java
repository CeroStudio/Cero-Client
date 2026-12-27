package fr.cerostudio.core.ui;

import fr.cerostudio.api.config.ConfigApi;
import fr.cerostudio.api.event.EventBus;
import fr.cerostudio.api.lang.LangApi;
import fr.cerostudio.api.module.Module;
import fr.cerostudio.api.module.ModuleApi;
import fr.cerostudio.api.module.setting.ChoiceSetting;
import fr.cerostudio.api.module.setting.Setting;
import fr.cerostudio.core.module.Modules;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TranslationsTest {

    @TempDir
    Path dir;

    private static Set<String> keys(String language) throws Exception {
        Properties texts = new Properties();
        texts.load(new InputStreamReader(TranslationsTest.class.getResourceAsStream("/cero/lang/" + language + ".properties"), StandardCharsets.UTF_8));
        return new TreeSet<>(texts.stringPropertyNames());
    }

    @Test
    void everyLanguageHasTheSameTexts() throws Exception {
        for (String language : LangApi.LANGUAGES) assertEquals(keys("fr"), keys(language), language);
    }

    @Test
    void everyModuleAndSettingHasAName() throws Exception {
        Set<String> keys = keys("fr");
        EventBus events = new EventBus();
        ModuleApi modules = new ModuleApi(events, new ConfigApi(dir.toString(), events));
        Modules.registerAll(modules);
        for (Module module : modules.all()) {
            assertTrue(keys.contains("module." + module.id()), module.id());
            for (Setting<?> setting : module.settings()) {
                assertTrue(keys.contains("setting." + setting.id()), setting.id());
                if (!(setting instanceof ChoiceSetting)) continue;
                for (Enum<?> choice : ((ChoiceSetting<?>) setting).choices()) {
                    assertTrue(keys.contains("choice." + choice.name().toLowerCase(Locale.ROOT)), choice.name());
                }
            }
        }
    }

    @Test
    void unknownLanguageFallsBackToEnglish() {
        assertEquals("Armor", new LangApi("xx").get("module.armor"));
        assertEquals("Rüstung", new LangApi("de").get("module.armor"));
        assertEquals("absent", new LangApi("de").get("absent"));
    }

    @Test
    void searchIgnoresCaseAndAccents() {
        assertTrue(MenuScreen.matches("Luminosité", " LUMINOSITE"));
        assertTrue(MenuScreen.matches("Zoom", ""));
        assertTrue(!MenuScreen.matches("Zoom", "fps"));
    }
}
