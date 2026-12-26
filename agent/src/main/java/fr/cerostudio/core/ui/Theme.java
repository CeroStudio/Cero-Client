package fr.cerostudio.core.ui;

import fr.cerostudio.api.CeroApi;
import org.w3c.dom.Element;

/** Colors and shapes of the interface, read from a theme file. */
public final class Theme {

    public final String name;
    public final int background;
    public final int veil;
    public final int panel;
    public final int card;
    public final int raised;
    public final int line;
    public final int text;
    public final int muted;
    public final int accent;
    public final int danger;
    public final float radius;
    public final float cardRadius;
    public final float controlRadius;
    public final float scale;

    private Theme(Element xml, int launcherAccent) {
        if (!xml.getTagName().equals("theme")) throw new IllegalArgumentException("<theme> attendu, pas <" + xml.getTagName() + ">");
        name = xml.getAttribute("name").isEmpty() ? "?" : xml.getAttribute("name");
        background = color(xml, "background");
        veil = color(xml, "veil");
        panel = color(xml, "panel");
        card = color(xml, "card");
        raised = color(xml, "raised");
        line = color(xml, "line");
        text = color(xml, "text");
        muted = color(xml, "muted");
        accent = xml.getAttribute("accent").equals("launcher") ? launcherAccent : color(xml, "accent");
        danger = color(xml, "danger");
        radius = number(xml, "radius", 0, 60);
        cardRadius = number(xml, "card-radius", 0, 60);
        controlRadius = number(xml, "control-radius", 0, 60);
        scale = number(xml, "scale", 0.6f, 2);
    }

    static Theme parse(String xml, int launcherAccent) throws Exception {
        return new Theme(Xml.parse(xml), launcherAccent);
    }

    static Theme parse(String xml) throws Exception {
        return parse(xml, CeroApi.launcherSettings().accentColor());
    }

    /** #RRGGBB or #RRGGBBAA, to ARGB. */
    private static int color(Element xml, String attribute) {
        String text = xml.getAttribute(attribute);
        if (!text.matches("#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})")) {
            throw new IllegalArgumentException(attribute + " : couleur invalide \"" + text + "\"");
        }
        int rgb = Integer.parseInt(text.substring(1, 7), 16);
        int alpha = text.length() == 9 ? Integer.parseInt(text.substring(7), 16) : 0xFF;
        return alpha << 24 | rgb;
    }

    private static float number(Element xml, String attribute, float min, float max) {
        try {
            return Math.max(min, Math.min(max, Float.parseFloat(xml.getAttribute(attribute))));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(attribute + " : nombre invalide \"" + xml.getAttribute(attribute) + "\"");
        }
    }

    /** Text readable on this color. */
    public static int on(int color) {
        int luminance = 299 * (color >> 16 & 0xFF) + 587 * (color >> 8 & 0xFF) + 114 * (color & 0xFF);
        return luminance > 150_000 ? 0xFF0A0A0B : 0xFFFFFFFF;
    }

    /** From a (0) to b (1). */
    public static int mix(int a, int b, float ratio) {
        int result = 0;
        for (int shift = 0; shift < 32; shift += 8) {
            int from = a >>> shift & 0xFF;
            int to = b >>> shift & 0xFF;
            result |= Math.round(from + (to - from) * ratio) << shift;
        }
        return result;
    }
}
