package fr.cerostudio.api.capability;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.EnumSet;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CapabilitySetTest {

    /** The 19 versions of the Play menu, as listed in ROADMAP.md. */
    @ParameterizedTest
    @CsvSource({
            "1.7.10,A,LWJGL2_DISPLAY,MCP_MAPPINGS",
            "1.8.9,A,LWJGL2_DISPLAY,MCP_MAPPINGS",
            "1.12.2,A,LWJGL2_DISPLAY,MCP_MAPPINGS",
            "1.14.4,B,LWJGL3_GLFW,PROGUARD_MAPPINGS",
            "1.15.2,B,LWJGL3_GLFW,PROGUARD_MAPPINGS",
            "1.16.5,C,LWJGL3_GLFW,PROGUARD_MAPPINGS",
            "1.17.1,C,LWJGL3_GLFW,PROGUARD_MAPPINGS",
            "1.18.2,C,LWJGL3_GLFW,PROGUARD_MAPPINGS",
            "1.19.4,C,LWJGL3_GLFW,PROGUARD_MAPPINGS",
            "1.20.1,D,LWJGL3_GLFW,PROGUARD_MAPPINGS",
            "1.20.4,D,LWJGL3_GLFW,PROGUARD_MAPPINGS",
            "1.21.1,D,LWJGL3_GLFW,PROGUARD_MAPPINGS",
            "1.21.4,D,LWJGL3_GLFW,PROGUARD_MAPPINGS",
            "1.21.11,E,LWJGL3_GLFW,PROGUARD_MAPPINGS",
            "26.1,F,LWJGL3_GLFW,UNOBFUSCATED",
            "26.2,F,LWJGL3_GLFW,UNOBFUSCATED",
            "26.3,F,LWJGL3_SDL,UNOBFUSCATED",
            "26.4,F,LWJGL3_SDL,UNOBFUSCATED",
            "26.4.1,F,LWJGL3_SDL,UNOBFUSCATED"
    })
    void resolvesPlayVersions(String version, GameFamily family, GameCapability window, GameCapability names) {
        CapabilitySet capabilities = CapabilitySet.resolve(version);

        EnumSet<GameCapability> expected = EnumSet.of(window, names);
        if (family == GameFamily.F && !version.equals("26.1")) expected.add(GameCapability.HUD_CLASS);
        if (version.equals("1.7.10")) expected.add(GameCapability.OLD_SKINS);

        assertEquals(family, capabilities.family());
        assertEquals(expected, capabilities.all());
        assertEquals(version, capabilities.mcVersion());
    }

    @ParameterizedTest
    @CsvSource({"unknown,F", "1.21,D", "1.21.11-pre1,E", "26.3-rc1,F"})
    void acceptsUnusualVersions(String version, GameFamily family) {
        assertEquals(family, CapabilitySet.resolve(version).family());
    }
}
