package fr.cerostudio.core.ui;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.draw.Draw;
import fr.cerostudio.api.event.client.MouseButtonEvent;
import fr.cerostudio.api.input.Key;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Controls drawn and handled at the same time: a screen calls them on every frame, and each one returns what
 * the player did with it. The input received between two frames waits for the next one.
 */
public final class Ui {

    public static final int CONTROL_HEIGHT = 34;
    static final float TEXT_SIZE = 13;
    private static final int SWITCH_WIDTH = 36;
    private static final int SWITCH_HEIGHT = 20;
    private static final float ANIMATION_MS = 130;
    private static final char ERASE = '\b';
    private static final int ANIMATION_STEPS = 8; // each step paints the control again

    public enum Style {
        PRIMARY, OUTLINED, PLAIN
    }

    private final Canvas canvas;
    private final Themes themes;
    private Draw draw;
    private int width;
    private int height;
    private float gameScale; // units of the game in a unit of the interface
    private int mouseX;
    private int mouseY;
    private boolean leftDown;
    private boolean leftPressed;
    private boolean rightPressed;
    private double scroll;
    private final StringBuilder typed = new StringBuilder();
    private final List<Key> keys = new ArrayList<>();
    private int[] clip;

    private Object dragged;   // control being dragged
    private Object focused;   // text field being written
    private Object capturing; // key button waiting for a key
    private final Map<Object, Float> animations = new HashMap<>();
    private final Map<Object, Float> scrolls = new HashMap<>();
    private final Map<String, int[]> zones = new HashMap<>();
    private final List<Consumer<Draw>> overlays = new ArrayList<>();
    private long lastFrame;
    private float elapsed;

    public Ui(Canvas canvas, Themes themes) {
        this.canvas = canvas;
        this.themes = themes;
    }

    // --- Input ---

    public void reset() {
        leftDown = false;
        dragged = focused = capturing = null;
        animations.clear();
        scrolls.clear();
        clearInput();
    }

    public void button(int button, boolean pressed) {
        if (button == MouseButtonEvent.LEFT) {
            leftDown = pressed;
            if (pressed) leftPressed = true;
        } else if (button == MouseButtonEvent.RIGHT && pressed) {
            rightPressed = true;
        }
    }

    public void scroll(double amount) {
        scroll += amount;
    }

    public void key(Key key) {
        keys.add(key);
        if (key == Key.BACKSPACE) typed.append(ERASE); // in order with the letters
    }

    public void typed(int codePoint) {
        if (codePoint >= ' ' && codePoint != 127) typed.appendCodePoint(codePoint);
    }

    public boolean isWriting() {
        return focused != null;
    }

    public boolean isCapturingKey() {
        return capturing != null;
    }

    /** Sizes and mouse in units of the interface. */
    public void begin(Draw draw, int width, int height, float gameScale, int mouseX, int mouseY) {
        this.draw = draw;
        this.width = width;
        this.height = height;
        this.gameScale = gameScale;
        this.mouseX = mouseX;
        this.mouseY = mouseY;
        long now = System.nanoTime();
        elapsed = Math.min(100, (now - lastFrame) / 1e6f);
        lastFrame = now;
        zones.clear();
        overlays.clear();
    }

    public void end() {
        // A click that no control used takes the focus away.
        if (leftPressed) focused = capturing = null;
        if (!leftDown) dragged = null;
        clip = null;
        clearInput();
    }

    private void clearInput() {
        leftPressed = rightPressed = false;
        scroll = 0;
        typed.setLength(0);
        keys.clear();
    }

    /** Drawing of the game, under the interface. */
    public Draw draw() {
        return draw;
    }

    public Canvas canvas() {
        return canvas;
    }

    public Theme theme() {
        return themes.theme();
    }

    public Themes themes() {
        return themes;
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    /** Draws with the game, above the interface. */
    public void over(Consumer<Draw> overlay) {
        overlays.add(overlay);
    }

    public void drawOverlays() {
        for (Consumer<Draw> overlay : overlays) overlay.accept(draw);
        draw = null;
    }

    public int toGame(float value) {
        return Math.round(value * gameScale);
    }

    public float fromGame(int value) {
        return value / gameScale;
    }

    public int mouseX() {
        return mouseX;
    }

    public int mouseY() {
        return mouseY;
    }

    public boolean isLeftDown() {
        return leftDown;
    }

    public boolean pressed(Key key) {
        return keys.contains(key);
    }

    /** Names an area, to find it from the tests whatever the layout. Ignored if its center is hidden. */
    public void zone(String id, int x, int y, int width, int height) {
        int middleX = x + width / 2;
        int middleY = y + height / 2;
        if (clip != null && (middleX < clip[0] || middleY < clip[1] || middleX >= clip[0] + clip[2] || middleY >= clip[1] + clip[3])) return;
        zones.put(id, new int[]{x, y, width, height});
    }

    /** Center of an area in units of the game, or null if it is not on the screen. */
    public int[] find(String id) {
        int[] zone = zones.get(id);
        return zone == null ? null : new int[]{(int) ((zone[0] + zone[2] / 2f) * gameScale), (int) ((zone[1] + zone[3] / 2f) * gameScale)};
    }

    /** Hides what is outside the area, also for the mouse. */
    public void clip(int x, int y, int width, int height) {
        clip = new int[]{x, y, width, height};
        canvas.clip(x, y, width, height);
    }

    public void unclip() {
        clip = null;
        canvas.unclip();
    }

    public boolean hover(int x, int y, int width, int height) {
        return inside(x, y, width, height) && (clip == null || inside(clip[0], clip[1], clip[2], clip[3]));
    }

    private boolean inside(int x, int y, int width, int height) {
        return mouseX >= x && mouseY >= y && mouseX < x + width && mouseY < y + height;
    }

    /** True once per click in this area. The first control that asks gets the click. */
    public boolean click(int x, int y, int width, int height) {
        if (!leftPressed || !hover(x, y, width, height)) return false;
        leftPressed = false;
        focused = capturing = null;
        return true;
    }

    public boolean rightClick(int x, int y, int width, int height) {
        if (!rightPressed || !hover(x, y, width, height)) return false;
        rightPressed = false;
        return true;
    }

    /** Notches of the wheel in this area, positive upwards. */
    public double scrollIn(int x, int y, int width, int height) {
        return hover(x, y, width, height) ? scroll : 0;
    }

    /** Moves from 0 to 1 while on is true, then back. */
    public float animate(Object id, boolean on) {
        Float value = animations.get(id);
        float target = on ? 1 : 0;
        float next = value == null ? target : value + Math.max(-elapsed / ANIMATION_MS, Math.min(elapsed / ANIMATION_MS, target - value));
        animations.put(id, next);
        float eased = next * next * (3 - 2 * next);
        return Math.round(eased * ANIMATION_STEPS) / (float) ANIMATION_STEPS;
    }

    /** Scrolled area: returns how much its content must go up, and draws the bar. Ends with {@link #unclip}. */
    public int scrollArea(Object id, int x, int y, int width, int height, int contentHeight) {
        float hidden = Math.max(0, contentHeight - height);
        float target = scrolls.getOrDefault(id, 0f) - (float) scrollIn(x, y, width, height) * 48;
        target = Math.max(0, Math.min(hidden, target));
        scrolls.put(id, target);
        float shown = scrolls.getOrDefault(id + "/shown", target);
        shown = Math.abs(target - shown) < 1 ? target : shown + (target - shown) * Math.min(1, elapsed / 60);
        shown = Math.max(0, Math.min(hidden, shown));
        scrolls.put(id + "/shown", shown);
        if (hidden > 0) {
            float bar = Math.max(24, height * (float) height / contentHeight);
            canvas.fill(x + width + 5, y + (height - bar) * shown / hidden, 3, bar, 2, theme().line);
        }
        clip(x, y, width, height);
        return Math.round(shown);
    }

    /** Where the area goes: it may still be moving. */
    float scrolled(Object id) {
        return scrolls.getOrDefault(id, 0f);
    }

    void scrollToEnd(Object id) {
        scrolls.put(id, Float.MAX_VALUE);
        scrolls.put(id + "/shown", Float.MAX_VALUE);
    }

    /** At once: the content above the area changed. */
    void scrollBy(Object id, float distance) {
        scrolls.merge(id, distance, Float::sum);
        scrolls.merge(id + "/shown", distance, Float::sum);
    }

    // --- Text ---

    public static String tr(String key) {
        return CeroApi.lang().get(key);
    }

    public int textWidth(String text) {
        return (int) Math.ceil(canvas.textWidth(text, TEXT_SIZE, false));
    }

    public String fit(String text, float maxWidth, float size, boolean strong) {
        if (canvas.textWidth(text, size, strong) <= maxWidth) return text;
        int length = text.length();
        while (length > 0 && canvas.textWidth(text.substring(0, length) + "…", size, strong) > maxWidth) length--;
        return text.substring(0, length) + "…";
    }

    /** Cuts a text in lines, between the words if possible. */
    List<String> wrap(String text, int maxWidth) {
        List<String> lines = new ArrayList<>();
        for (String paragraph : text.replace("\r", "").split("\n", -1)) {
            StringBuilder line = new StringBuilder();
            for (String word : paragraph.split("(?<= )")) {
                if (line.length() > 0 && textWidth(line + word.trim()) > maxWidth) {
                    lines.add(line.toString().trim());
                    line.setLength(0);
                }
                // A word longer than a line, such as a link.
                for (int i = 0; i < word.length(); ) {
                    int next = word.offsetByCodePoints(i, 1);
                    if (word.length() * TEXT_SIZE * 1.5f > maxWidth && line.length() > 0 && textWidth(line + word.substring(i, next).trim()) > maxWidth) {
                        lines.add(line.toString());
                        line.setLength(0);
                    }
                    line.append(word, i, next);
                    i = next;
                }
            }
            lines.add(line.toString().trim());
        }
        return lines;
    }

    /** Text cut to the width, centered on this height. */
    public void label(String text, int x, int y, int width, int height, int color) {
        label(text, x, y, width, height, TEXT_SIZE, false, color);
    }

    public void label(String text, int x, int y, int width, int height, float size, boolean strong, int color) {
        canvas.text(fit(text, width, size, strong), x, y + (height - size * 1.28f) / 2, size, strong, color);
    }

    // --- Controls ---

    public int buttonWidth(String label) {
        return textWidth(label) + 28;
    }

    public boolean button(String id, String label, int x, int y, int width, int height, Style style) {
        zone(id, x, y, width, height);
        Theme theme = theme();
        float hover = animate("hover " + id, hover(x, y, width, height));
        int color = theme.text;
        if (style == Style.PRIMARY) {
            canvas.fill(x, y, width, height, theme.controlRadius, Theme.mix(theme.text, theme.muted, hover * 0.4f));
            color = Theme.on(theme.text);
        } else {
            canvas.fill(x, y, width, height, theme.controlRadius, Theme.mix(theme.raised & 0xFFFFFF, theme.raised, hover));
            if (style == Style.OUTLINED) canvas.outline(x, y, width, height, theme.controlRadius, 1, theme.line);
        }
        boolean strong = style == Style.PRIMARY;
        String shown = fit(label, width - 12, TEXT_SIZE, strong);
        float textX = x + (width - canvas.textWidth(shown, TEXT_SIZE, strong)) / 2;
        canvas.text(shown, textX, y + (height - TEXT_SIZE * 1.28f) / 2, TEXT_SIZE, strong, color);
        return click(x, y, width, height);
    }

    public boolean iconButton(String id, String icon, int x, int y, int size, boolean selected, int color) {
        zone(id, x, y, size, size);
        Theme theme = theme();
        float hover = animate("hover " + id, selected || hover(x, y, size, size));
        canvas.fill(x, y, size, size, theme.controlRadius, Theme.mix(theme.raised & 0xFFFFFF, theme.raised, hover));
        float margin = size * 0.24f;
        canvas.icon(icon, false, x + margin, y + margin, size - 2 * margin, Theme.mix(color, color == theme.muted ? theme.text : color, hover));
        return click(x, y, size, size);
    }

    /** An entry of a list or a tab. */
    public boolean entry(String id, String label, boolean selected, int x, int y, int width, int height) {
        zone(id, x, y, width, height);
        Theme theme = theme();
        float hover = animate("hover " + id, selected || hover(x, y, width, height));
        if (selected) canvas.fill(x, y, width, height, theme.controlRadius, theme.raised);
        label(label, x + 12, y, width - 18, height, Theme.mix(theme.muted, theme.text, hover));
        return click(x, y, width, height);
    }

    /** Only draws: the whole card or row can be the button. Right-aligned on x. */
    public void drawSwitch(String id, boolean on, int right, int y) {
        Theme theme = theme();
        float position = animate("switch " + id, on);
        int x = right - SWITCH_WIDTH;
        canvas.fill(x, y, SWITCH_WIDTH, SWITCH_HEIGHT, SWITCH_HEIGHT / 2f, Theme.mix(theme.line, theme.accent, position));
        canvas.fill(x + 3 + position * (SWITCH_WIDTH - SWITCH_HEIGHT), y + 3, SWITCH_HEIGHT - 6, SWITCH_HEIGHT - 6, SWITCH_HEIGHT, 0xFFFFFFFF);
    }

    /** A line with a switch. Returns the new state. */
    public boolean toggle(String id, String label, boolean on, int x, int y, int width) {
        zone(id, x, y, width, CONTROL_HEIGHT);
        label(label, x, y, width - SWITCH_WIDTH - 8, CONTROL_HEIGHT, theme().muted);
        drawSwitch(id, on, x + width, y + (CONTROL_HEIGHT - SWITCH_HEIGHT) / 2);
        return click(x, y, width, CONTROL_HEIGHT) != on;
    }

    /** Returns the new position, from 0 to 1. */
    public double slider(String id, double position, int x, int y, int width, int height) {
        zone(id, x, y, width, height);
        if (click(x, y, width, height)) dragged = id;
        boolean active = id.equals(dragged);
        if (active) position = Math.max(0, Math.min(1, (mouseX - x - 7) / (double) (width - 14)));
        Theme theme = theme();
        float middle = y + height / 2f;
        float knob = x + 7 + (float) position * (width - 14);
        canvas.fill(x, middle - 2, width, 4, 2, theme.line);
        canvas.fill(x, middle - 2, knob - x, 4, 2, theme.text);
        float radius = 7 + animate("hover " + id, active || hover(x, y, width, height));
        canvas.fill(knob - radius, middle - radius, 2 * radius, 2 * radius, radius, theme.text);
        return position;
    }

    /** Returns the new text. */
    public String field(String id, String value, String placeholder, int x, int y, int width, int maxLength) {
        zone(id, x, y, width, CONTROL_HEIGHT);
        if (click(x, y, width, CONTROL_HEIGHT)) focused = id;
        boolean active = id.equals(focused);
        if (active) {
            for (int i = 0; i < typed.length(); i++) {
                char c = typed.charAt(i);
                if (c != ERASE) value += c;
                else if (!value.isEmpty()) value = value.substring(0, value.offsetByCodePoints(value.length(), -1));
            }
            if (value.length() > maxLength) value = value.substring(0, maxLength);
        }
        Theme theme = theme();
        canvas.fill(x, y, width, CONTROL_HEIGHT, theme.controlRadius, theme.raised);
        if (active) canvas.outline(x, y, width, CONTROL_HEIGHT, theme.controlRadius, 1.5f, theme.text);
        if (value.isEmpty() && !active) {
            label(placeholder, x + 13, y, width - 26, CONTROL_HEIGHT, theme.muted);
            return value;
        }
        // Shows the end of a long text, where the player writes.
        int start = value.length();
        while (start > 0 && textWidth(value.substring(value.offsetByCodePoints(start, -1))) <= width - 28) start = value.offsetByCodePoints(start, -1);
        String shown = value.substring(start);
        label(shown, x + 13, y, width, CONTROL_HEIGHT, theme.text);
        if (active && System.currentTimeMillis() / 500 % 2 == 0) canvas.fill(x + 14 + textWidth(shown), y + 9, 1.5f, 16, 0, theme.text);
        return value;
    }

    /** True if the player validates this field. */
    public boolean submitted(String id) {
        return id.equals(focused) && keys.contains(Key.ENTER);
    }

    public void focus(String id) {
        focused = id;
    }

    /** Returns the new key. Escape removes it. */
    public Key keyButton(String id, Key value, int x, int y, int width, int height) {
        boolean waiting = id.equals(capturing);
        if (waiting && !keys.isEmpty()) {
            Key key = keys.get(0);
            keys.clear();
            capturing = null;
            return key == Key.ESCAPE ? Key.UNKNOWN : key;
        }
        String label = waiting ? tr("menu.press-key") : value == Key.UNKNOWN ? tr("menu.no-key") : value.name().replace('_', ' ');
        if (button(id, label, x, y, width, height, waiting ? Style.PRIMARY : Style.OUTLINED)) capturing = id;
        return value;
    }
}
