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
    // Keys of a text field, among the letters to keep their order. No letter has these codes.
    private static final char ERASE = '\b', DELETE = 127, LEFT = 1, RIGHT = 2, WORD_LEFT = 3, WORD_RIGHT = 4, START = 5, END = 6;
    private static final int ANIMATION_STEPS = 8; // each step paints the control again

    /** The game already has a picture behind the screen. */
    public void setScene(boolean scene) {
        this.scene = scene;
    }

    boolean hasScene() {
        return scene;
    }

    public enum Style {
        PRIMARY, OUTLINED, PLAIN
    }

    private final Canvas canvas;
    private final Themes themes;
    private Draw draw;
    private boolean scene;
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
    private String written = ""; // its text at the last frame
    private int cursor;          // place of the next letter in it
    private int firstShown;      // a long text does not fit
    private long cursorMoved;
    private boolean byWord;      // Control is held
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
        byWord = false;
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
        switch (key) {
            case BACKSPACE: typed.append(ERASE); break;
            case DELETE: typed.append(DELETE); break;
            case LEFT: typed.append(byWord ? WORD_LEFT : LEFT); break;
            case RIGHT: typed.append(byWord ? WORD_RIGHT : RIGHT); break;
            case HOME: typed.append(START); break;
            case END: typed.append(END); break;
            case LEFT_CONTROL:
            case RIGHT_CONTROL: byWord = true; break;
            default:
        }
    }

    public void released(Key key) {
        if (key == Key.LEFT_CONTROL || key == Key.RIGHT_CONTROL) byWord = false;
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
        int visible = width - 28;
        boolean writing = id.equals(focused); // a click takes the focus away
        if (click(x, y, width, CONTROL_HEIGHT)) {
            if (writing) focused = id;
            else focus(id);
            follow(value);
            cursor = placeAt(value, firstShown(value, visible), mouseX - x - 13);
            cursorMoved = System.currentTimeMillis();
        }
        boolean active = id.equals(focused);
        if (active) {
            follow(value);
            if (typed.length() > 0) {
                value = edit(value, maxLength);
                cursorMoved = System.currentTimeMillis();
            }
            written = value;
        }
        Theme theme = theme();
        canvas.fill(x, y, width, CONTROL_HEIGHT, theme.controlRadius, theme.raised);
        if (active) canvas.outline(x, y, width, CONTROL_HEIGHT, theme.controlRadius, 1.5f, theme.text);
        if (value.isEmpty() && !active) {
            label(placeholder, x + 13, y, width - 26, CONTROL_HEIGHT, theme.muted);
            return value;
        }
        int start = active ? firstShown(value, visible) : lastPart(value, visible);
        int end = value.length();
        while (end > start && textWidth(value.substring(start, end)) > visible) end = value.offsetByCodePoints(end, -1);
        label(value.substring(start, end), x + 13, y, width, CONTROL_HEIGHT, theme.text);
        if (active && (System.currentTimeMillis() - cursorMoved) / 500 % 2 == 0) {
            canvas.fill(x + 13 + textWidth(value.substring(start, cursor)), y + 9, 1.5f, 16, 0, theme.text);
        }
        return value;
    }

    /** The screen can change the text itself: the cursor stays before the same letters. */
    private void follow(String value) {
        if (!value.equals(written)) cursor += value.length() - written.length();
        cursor = Math.max(0, Math.min(value.length(), cursor));
        if (cursor > 0 && cursor < value.length() && Character.isLowSurrogate(value.charAt(cursor)) && Character.isHighSurrogate(value.charAt(cursor - 1))) cursor--;
        written = value;
    }

    /** What the player typed since the last frame, in order. */
    private String edit(String value, int maxLength) {
        StringBuilder text = new StringBuilder(value);
        for (int i = 0; i < typed.length(); ) {
            int c = typed.codePointAt(i);
            i += Character.charCount(c);
            int before = cursor > 0 ? text.offsetByCodePoints(cursor, -1) : 0;
            int after = cursor < text.length() ? text.offsetByCodePoints(cursor, 1) : cursor;
            switch (c) {
                case ERASE:
                    text.delete(before, cursor);
                    cursor = before;
                    break;
                case DELETE: text.delete(cursor, after); break;
                case LEFT: cursor = before; break;
                case RIGHT: cursor = after; break;
                case START: cursor = 0; break;
                case END: cursor = text.length(); break;
                case WORD_LEFT:
                    while (cursor > 0 && text.charAt(cursor - 1) == ' ') cursor--;
                    while (cursor > 0 && text.charAt(cursor - 1) != ' ') cursor--;
                    break;
                case WORD_RIGHT:
                    while (cursor < text.length() && text.charAt(cursor) != ' ') cursor++;
                    while (cursor < text.length() && text.charAt(cursor) == ' ') cursor++;
                    break;
                default:
                    if (text.length() + Character.charCount(c) > maxLength) break;
                    text.insert(cursor, Character.toChars(c));
                    cursor += Character.charCount(c);
            }
        }
        return text.toString();
    }

    /** First letter shown in the field being written: the cursor is always visible. */
    private int firstShown(String value, int width) {
        int start = Math.min(firstShown, cursor);
        if (start > 0 && start < value.length() && Character.isLowSurrogate(value.charAt(start))) start--;
        while (start < cursor && textWidth(value.substring(start, cursor)) > width) start = value.offsetByCodePoints(start, 1);
        return firstShown = Math.min(start, lastPart(value, width)); // no empty place at the end
    }

    /** Start of the longest end of the text that fits. */
    private int lastPart(String value, int width) {
        int start = value.length();
        while (start > 0 && textWidth(value.substring(value.offsetByCodePoints(start, -1))) <= width) start = value.offsetByCodePoints(start, -1);
        return start;
    }

    /** The place between two letters that is the closest to the mouse. */
    private int placeAt(String value, int start, float x) {
        int place = start;
        while (place < value.length()) {
            int next = value.offsetByCodePoints(place, 1);
            if (x < (textWidth(value.substring(start, place)) + textWidth(value.substring(start, next))) / 2f) break;
            place = next;
        }
        return place;
    }

    /** True if the player validates this field. */
    public boolean submitted(String id) {
        return id.equals(focused) && keys.contains(Key.ENTER);
    }

    /** The cursor goes to the end. */
    public void focus(String id) {
        focused = id;
        written = "";
        cursor = firstShown = 0;
        cursorMoved = System.currentTimeMillis();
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
