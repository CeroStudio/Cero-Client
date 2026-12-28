package fr.cerostudio.api.capability;

public enum GameCapability {

    LWJGL2_DISPLAY,

    LWJGL3_GLFW,

    LWJGL3_SDL,

    PROGUARD_MAPPINGS,

    MCP_MAPPINGS,

    UNOBFUSCATED,

    /** The HUD has its own class, separate from Gui (26.2 and later). */
    HUD_CLASS,

    /** The game cuts the skins to 64 × 32 and only draws their hat (before 1.8). */
    OLD_SKINS
}
