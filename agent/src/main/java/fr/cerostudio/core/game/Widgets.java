package fr.cerostudio.core.game;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.core.ui.Theme;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Arc2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The buttons, sliders, boxes, fields and tabs of the game, with the look of our menu. Only their pictures change: every
 * screen of the game keeps its own controls. They are made once, when the game asks for them.
 */
final class Widgets {

    /** Up to 1.20.1, instead of widgets.png for the buttons only: the hotbar is in the same file. */
    static final String BUTTONS = "cero:textures/gui/widgets.png";
    /** Up to 1.18.2, the knob of a slider is made of the two ends of a button. */
    static final String KNOB = "cero:textures/gui/knob.png";

    private static final int SCALE = 4; // pixels in a unit of the game
    private static final float RADIUS = 5;
    private static final int BUTTON_WIDTH = 200, HEIGHT = 20;
    private static final int[] BUTTON_ROWS = {46, 66, 86}; // disabled, normal, pointed at
    private static final String SPRITES = "minecraft:textures/gui/sprites/widget/";
    private static final String META = ".mcmeta";
    private static final String SMOOTH = "{\"texture\":{\"blur\":true}}";

    private enum State {
        DISABLED(0xA60A0A0B, 0x1FFFFFFF), NORMAL(0xCC101012, 0x47FFFFFF), POINTED(0xE62E2E32, 0xB3FFFFFF);

        final int fill;
        final int line;

        State(int fill, int line) {
            this.fill = fill;
            this.line = line;
        }
    }

    private interface Maker {
        BufferedImage make() throws IOException;
    }

    private static final Map<String, Maker> PICTURES = new LinkedHashMap<>();
    private static final Map<String, String> DETAILS = new HashMap<>();
    private static final Map<String, byte[]> MADE = new ConcurrentHashMap<>();

    static {
        picture(BUTTONS, Widgets::buttons);
        picture(KNOB, Widgets::knobs);
        picture("minecraft:textures/gui/slider.png", Widgets::slider);
        picture("minecraft:textures/gui/checkbox.png", Widgets::checkboxes);
        picture("minecraft:textures/gui/tab_button.png", Widgets::tabs);

        // From 1.20.2, one picture for each. The middle is plain: its size does not matter.
        for (State state : State.values()) {
            String end = state == State.POINTED ? "_highlighted" : state == State.DISABLED ? "_disabled" : "";
            sprite("button" + end, 40, HEIGHT, 6, 6, pen -> pen.box(0, 0, 40, HEIGHT, RADIUS, state));
            sprite("locked_button" + end, HEIGHT, HEIGHT, 0, 0, pen -> pen.lock(0, 0, state, true));
            sprite("unlocked_button" + end, HEIGHT, HEIGHT, 0, 0, pen -> pen.lock(0, 0, state, false));
        }
        for (boolean pointed : new boolean[]{false, true}) {
            String end = pointed ? "_highlighted" : "";
            sprite("slider" + end, 40, HEIGHT, 6, 6, pen -> pen.track(0, 0, 40, pointed));
            sprite("slider_handle" + end, 8, HEIGHT, 3, 4, pen -> pen.fill(0, 0, 8, HEIGHT, 3, knob(pointed)));
            sprite("text_field" + end, 40, HEIGHT, 5, 5, pen -> pen.box(0, 0, 40, HEIGHT, 4, 0xCC0A0A0B, pointed ? 0xCCFFFFFF : 0x47FFFFFF));
            sprite("checkbox" + end, HEIGHT, HEIGHT, 0, 0, pen -> pen.checkbox(0, 0, false, pointed));
            sprite("checkbox_selected" + end, HEIGHT, HEIGHT, 0, 0, pen -> pen.checkbox(0, 0, true, pointed));
            sprite("tab" + end, 40, 24, 6, 6, pen -> pen.tab(0, 40, false, pointed));
            sprite("tab_selected" + end, 40, 24, 6, 6, pen -> pen.tab(0, 40, true, pointed));
        }
        sprite("scroller", 6, 32, 2, 4, pen -> pen.fill(1, 0, 4, 32, 2, 0xFF8A8A93));
        sprite("scroller_background", 6, 32, 2, 4, pen -> pen.fill(1, 0, 4, 32, 2, 0x66101012));
    }

    private Widgets() {}

    private static void picture(String id, Maker maker) {
        PICTURES.put(id, maker);
        DETAILS.put(id + META, SMOOTH);
    }

    private interface Drawing {
        void draw(Pen pen);
    }

    /** @param border kept at its size when the control is wider, or 0 for a picture that is only stretched */
    private static void sprite(String name, int width, int height, int border, int borderHeight, Drawing drawing) {
        String id = SPRITES + name + ".png";
        PICTURES.put(id, () -> draw(width, height, drawing));
        DETAILS.put(id + META, border == 0 ? "{}" : "{\"gui\":{\"scaling\":{\"type\":\"nine_slice\",\"width\":" + width + ",\"height\":" + height
                + ",\"stretch_inner\":true,\"border\":{\"left\":" + border + ",\"right\":" + border + ",\"top\":" + borderHeight + ",\"bottom\":" + borderHeight + "}}}}");
    }

    static Iterable<String> names() {
        java.util.List<String> names = new java.util.ArrayList<>(PICTURES.keySet());
        names.addAll(DETAILS.keySet());
        return Collections.unmodifiableList(names);
    }

    /** Null if it is not one of these pictures. */
    static BufferedImage image(String id) {
        Maker maker = PICTURES.get(id);
        try {
            return maker == null ? null : maker.make();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Null if it is not one of these files. */
    static byte[] file(String id) {
        String details = DETAILS.get(id);
        if (details != null) return details.getBytes(StandardCharsets.UTF_8);
        if (!PICTURES.containsKey(id)) return null;
        return MADE.computeIfAbsent(id, name -> {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try {
                ImageIO.write(image(name), "png", out);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            return out.toByteArray();
        });
    }

    private static int knob(boolean pointed) {
        int accent = CeroApi.launcherSettings().accentColor();
        return pointed ? Theme.mix(accent, 0xFFFFFFFF, 0.3f) : accent;
    }

    // --- The big pictures of the older versions ---

    /** The one of the game, with other buttons. */
    private static BufferedImage buttons() throws IOException {
        BufferedImage game;
        try (InputStream in = Widgets.class.getClassLoader().getResourceAsStream("assets/minecraft/textures/gui/widgets.png")) {
            if (in == null) throw new IOException("no widgets.png in the game");
            game = ImageIO.read(in);
        }
        return draw(256, 256, pen -> {
            pen.graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            pen.graphics.drawImage(game, 0, 0, 256, 256, null);
            pen.clear(0, BUTTON_ROWS[0], BUTTON_WIDTH, BUTTON_ROWS.length * HEIGHT);
            for (State state : State.values()) {
                int row = state.ordinal();
                pen.box(0, BUTTON_ROWS[row], BUTTON_WIDTH, HEIGHT, RADIUS, state);
                // Normal, pointed at, disabled.
                int lock = 146 + (row + 2) % 3 * HEIGHT;
                pen.clear(0, lock, 2 * HEIGHT, HEIGHT);
                pen.lock(0, lock, state, true);
                pen.lock(HEIGHT, lock, state, false);
            }
        });
    }

    private static BufferedImage knobs() {
        return draw(256, 256, pen -> {
            for (int row : BUTTON_ROWS) pen.splitKnob(row, row == BUTTON_ROWS[2]);
        });
    }

    /** 1.19.4 and 1.20.1. */
    private static BufferedImage slider() {
        return draw(256, 256, pen -> {
            pen.track(0, 0, BUTTON_WIDTH, false);
            pen.track(0, HEIGHT, BUTTON_WIDTH, true);
            pen.splitKnob(2 * HEIGHT, false);
            pen.splitKnob(3 * HEIGHT, true);
        });
    }

    private static BufferedImage checkboxes() {
        return draw(64, 64, pen -> {
            for (int i = 0; i < 4; i++) pen.checkbox(i % 2 * HEIGHT, i / 2 * HEIGHT, i / 2 == 1, i % 2 == 1);
        });
    }

    private static BufferedImage tabs() {
        return draw(256, 256, pen -> {
            for (int i = 0; i < 4; i++) pen.tab(i * 24, 130, i < 2, i % 2 == 1);
        });
    }

    private static BufferedImage draw(int width, int height, Drawing drawing) {
        BufferedImage image = new BufferedImage(width * SCALE, height * SCALE, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        graphics.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        graphics.scale(SCALE, SCALE);
        drawing.draw(new Pen(graphics));
        graphics.dispose();
        return image;
    }

    /** In units of the game. */
    private static final class Pen {

        private static final float LINE = 0.5f;

        final Graphics2D graphics;

        Pen(Graphics2D graphics) {
            this.graphics = graphics;
        }

        void clear(int x, int y, int width, int height) {
            graphics.setBackground(new Color(0, true));
            graphics.clearRect(x, y, width, height);
        }

        void fill(float x, float y, float width, float height, float radius, int argb) {
            graphics.setColor(new Color(argb, true));
            graphics.fill(new RoundRectangle2D.Float(x, y, width, height, 2 * radius, 2 * radius));
        }

        void box(float x, float y, float width, float height, float radius, State state) {
            box(x, y, width, height, radius, state.fill, state.line);
        }

        void box(float x, float y, float width, float height, float radius, int fill, int line) {
            fill(x, y, width, height, radius, fill);
            graphics.setColor(new Color(line, true));
            graphics.setStroke(new BasicStroke(LINE));
            graphics.draw(new RoundRectangle2D.Float(x + LINE / 2, y + LINE / 2, width - LINE, height - LINE, 2 * radius - LINE, 2 * radius - LINE));
        }

        void track(int x, int y, int width, boolean pointed) {
            box(x, y, width, HEIGHT, RADIUS, State.DISABLED.fill, pointed ? State.POINTED.line : State.NORMAL.line);
        }

        /** A knob of 8 units, cut in two: one half at each end of a button. */
        void splitKnob(int y, boolean pointed) {
            java.awt.Shape before = graphics.getClip();
            graphics.clipRect(0, y, 4, HEIGHT);
            fill(0, y, 8, HEIGHT, 3, knob(pointed));
            graphics.setClip(before);
            graphics.clipRect(BUTTON_WIDTH - 4, y, 4, HEIGHT);
            fill(BUTTON_WIDTH - 8, y, 8, HEIGHT, 3, knob(pointed));
            graphics.setClip(before);
        }

        void checkbox(int x, int y, boolean selected, boolean pointed) {
            State state = pointed ? State.POINTED : State.NORMAL;
            box(x + 1, y + 1, HEIGHT - 2, HEIGHT - 2, RADIUS, selected ? knob(false) : state.fill, state.line);
            if (!selected) return;
            Path2D check = new Path2D.Float();
            check.moveTo(x + 6, y + 10.3);
            check.lineTo(x + 8.9, y + 13.2);
            check.lineTo(x + 14.2, y + 7.2);
            graphics.setColor(new Color(Theme.on(knob(false)), true));
            graphics.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            graphics.draw(check);
        }

        /** Open at the bottom, above the page. */
        void tab(int y, int width, boolean selected, boolean pointed) {
            java.awt.Shape before = graphics.getClip();
            graphics.clipRect(0, y, width, 24);
            box(0, y + (selected ? 0 : 2), width, 40, RADIUS, selected ? 0xE62E2E32 : 0xCC101012, pointed ? State.POINTED.line : State.NORMAL.line);
            graphics.setClip(before);
        }

        void lock(int x, int y, State state, boolean closed) {
            box(x, y, HEIGHT, HEIGHT, RADIUS, state);
            int color = state == State.DISABLED ? 0xFF71717A : 0xFFFFFFFF;
            fill(x + 6, y + 9.5f, 8, 6, 1.2f, color);
            graphics.setStroke(new BasicStroke(1.3f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND));
            float left = closed ? x + 7.6f : x + 11.6f;
            graphics.draw(new Arc2D.Float(left, y + 5, 4.8f, 5.4f, 0, 180, Arc2D.OPEN));
            graphics.draw(new java.awt.geom.Line2D.Float(left, y + 7.6f, left, y + 10));
            if (closed) graphics.draw(new java.awt.geom.Line2D.Float(left + 4.8f, y + 7.6f, left + 4.8f, y + 10));
        }
    }
}
