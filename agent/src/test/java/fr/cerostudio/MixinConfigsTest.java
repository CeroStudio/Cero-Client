package fr.cerostudio;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import fr.cerostudio.api.capability.CapabilitySet;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertNotNull;

class MixinConfigsTest {

    @ParameterizedTest
    @ValueSource(strings = {"1.7.10", "1.8.9", "1.12.2", "1.14.4", "1.16.5", "1.20.1", "1.21.11", "26.1", "26.2", "26.4.1"})
    void everySelectedConfigAndMixinExists(String version) throws Exception {
        ClassLoader loader = getClass().getClassLoader();
        for (String name : MixinConfigs.resolve(CapabilitySet.resolve(version))) {
            try (InputStream in = loader.getResourceAsStream(name)) {
                assertNotNull(in, name);
                JsonObject config = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
                String folder = config.get("package").getAsString().replace('.', '/') + "/";
                for (JsonElement mixin : config.getAsJsonArray("mixins")) {
                    assertNotNull(loader.getResource(folder + mixin.getAsString() + ".class"), name + " : " + mixin);
                }
            }
        }
    }
}
