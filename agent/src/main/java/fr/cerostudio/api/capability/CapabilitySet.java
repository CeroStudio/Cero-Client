package fr.cerostudio.api.capability;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

public final class CapabilitySet {

    private final String mcVersion;
    private final GameFamily family;
    private final Set<GameCapability> capabilities;

    private CapabilitySet(String mcVersion, GameFamily family, Set<GameCapability> capabilities) {
        this.mcVersion = mcVersion;
        this.family = family;
        this.capabilities = Collections.unmodifiableSet(capabilities);
    }

    public boolean has(GameCapability capability) {
        return capabilities.contains(capability);
    }

    public String mcVersion() {
        return mcVersion;
    }

    public GameFamily family() {
        return family;
    }

    public Set<GameCapability> all() {
        return capabilities;
    }

    public static CapabilitySet resolve(String mcVersion) {
        GameFamily family = GameFamily.resolve(mcVersion);
        EnumSet<GameCapability> caps = EnumSet.noneOf(GameCapability.class);

        switch (family) {
            case A:
                caps.add(GameCapability.LWJGL2_DISPLAY);
                caps.add(GameCapability.MCP_MAPPINGS);
                if (GameFamily.parse(mcVersion)[1] < 8) caps.add(GameCapability.OLD_SKINS);
                break;
            case F:
                // Minecraft replaced GLFW with SDL in 26.3.
                caps.add(isAtLeast26(mcVersion, 3) ? GameCapability.LWJGL3_SDL : GameCapability.LWJGL3_GLFW);
                caps.add(GameCapability.UNOBFUSCATED);
                if (isAtLeast26(mcVersion, 2)) caps.add(GameCapability.HUD_CLASS);
                break;
            default:
                caps.add(GameCapability.LWJGL3_GLFW);
                caps.add(GameCapability.PROGUARD_MAPPINGS);
        }

        return new CapabilitySet(mcVersion, family, caps);
    }

    private static boolean isAtLeast26(String mcVersion, int minor) {
        int[] version = GameFamily.parse(mcVersion);
        return version[0] > 26 || (version[0] == 26 && version[1] >= minor);
    }
}
