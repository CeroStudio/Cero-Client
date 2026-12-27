package fr.cerostudio.api.launcher;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LauncherSettingsTest {

    @TempDir
    Path dir;

    private LauncherSettings read(String json) throws Exception {
        Files.write(dir.resolve("settings.json"), json.getBytes("UTF-8"));
        return LauncherSettings.read(dir.toString());
    }

    @Test
    void readsTheChoicesOfThePlayer() throws Exception {
        LauncherSettings settings = read("{\"lang\":\"de-de\",\"accentColor\":\"#12ab34\",\"ram\":4}");
        assertEquals("de", settings.language());
        assertEquals(0xFF12AB34, settings.accentColor());
        assertEquals("zh", read("{\"lang\":\"zh-cn\"}").language());
    }

    @Test
    void badFilesGiveTheDefaults() throws Exception {
        for (String json : new String[]{"{}", "", "[]", "{\"accentColor\":\"red\"}", "{\"accentColor\":{}}"}) {
            assertEquals(0xFF8B5CF6, read(json).accentColor(), json);
        }
        assertEquals(0xFF8B5CF6, LauncherSettings.read(dir.resolve("absent").toString()).accentColor());
    }
}
