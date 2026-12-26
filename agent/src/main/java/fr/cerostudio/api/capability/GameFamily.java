package fr.cerostudio.api.capability;

/** Groups of Minecraft versions sharing the same adapters. See ROADMAP.md. */
public enum GameFamily {

    /** Up to 1.12.2. */
    A,

    /** 1.13 to 1.15.2. */
    B,

    /** 1.16 to 1.19.4. */
    C,

    /** 1.20 to 1.21.5. */
    D,

    /** 1.21.6 to 1.21.11. */
    E,

    /** 26.1 and later. */
    F;

    public static GameFamily resolve(String mcVersion) {
        int[] version = parse(mcVersion);
        int major = version[0];
        int minor = version[1];
        int patch = version[2];

        if (major != 1) return F;
        if (minor <= 12) return A;
        if (minor <= 15) return B;
        if (minor <= 19) return C;
        if (minor == 20 || (minor == 21 && patch <= 5)) return D;
        return E;
    }

    /** Returns {major, minor, patch}, with 0 for missing or unreadable parts. */
    static int[] parse(String mcVersion) {
        int[] result = new int[3];
        String[] parts = mcVersion.split("\\.");
        for (int i = 0; i < result.length && i < parts.length; i++) {
            String digits = parts[i].replaceFirst("\\D.*$", "");
            if (!digits.isEmpty()) {
                result[i] = Integer.parseInt(digits);
            }
        }
        return result;
    }
}
