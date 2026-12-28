package fr.cerostudio.core.game;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.event.client.MouseButtonEvent;
import fr.cerostudio.core.game.PictureDecoder.Picture;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The start of the game. While it loads, the letters of the logo of Mojang turn on a dark screen; when it is ready
 * they form the logo, the camera moves back from this screen as if it were a wall at the end of a cave, and the
 * title falls into place. The pictures are transparent where the wall is. It takes about the time of the fade of
 * the game, and a click goes straight to the title. All on the game thread, except the decoding of the pictures.
 */
final class Intro {

    private static final Logger LOGGER = Logger.getLogger("CeroClient-Game");
    private static final String FOLDER = "/cero/intro/";
    private static final String PICTURES = FOLDER + "sequence.mjpeg"; // JPEG files, one after the other
    private static final int FPS = 60;

    /** How much is seen of the first pictures, in shades of gray. Black shows the loading screen. */
    private static final String HOLES = FOLDER + "holes.mjpeg";

    /**
     * What moves in the last picture, again and again: sheets with a few pieces of it, one JPEG file each.
     * The list has the rate, the size of the last picture, that of a sheet, then for each piece its place
     * in the sheet, its place in the picture and its size.
     */
    private static final String LOOP = FOLDER + "loop.mjpeg";
    private static final String LOOP_PIECES = FOLDER + "loop.txt";
    private static final int PIECE = 6;

    // The logo of the game: 1024 x 256, its right half under the left one in the texture.
    private static final int LOGO_HALF = 512;
    private static final int LOGO_HEIGHT = 256;
    private static final int[][] LOGO_LETTERS = {{0, 172}, {188, 345}, {360, 512}, {530, 683}, {702, 855}, {871, 1024}};
    private static final int LETTERS_TOP = 8;
    private static final int LETTERS_BOTTOM = 165;
    private static final int STUDIOS_TOP = 190;
    private static final int TURN_TIME = 260;
    private static final int TURN_EVERY = 620;
    private static final int TURN_STEP = 75;   // from a letter to the next one
    private static final int LAST_TURN_STEP = 40;
    private static final int STUDIOS_FROM = 320;
    private static final int STUDIOS_FADE = 150;

    /** Widths of the letters of "CeroClient" for a size of 1, in the order of letters.png. */
    private static final float[] LETTERS = {0.772f, 0.611f, 0.386f, 0.651f, 0.772f, 0.26f, 0.26f, 0.611f, 0.599f, 0.421f};
    private static final int CELL = 192;           // pixels in letters.png, five in a row
    private static final float CELL_SIZE = 150;    // size of the letters there
    private static final float BASELINE = 0.78f;   // in a cell
    private static final float BASELINE_BELOW = 0.36f; // of the middle of the name

    // In ms since the game is ready.
    private static final int MOVE_FROM = 600;
    private static final int TITLE_FROM = MOVE_FROM + 1400;
    private static final int FALL_FROM = MOVE_FROM + 970;
    private static final int FALL_STEP = 65;
    private static final int FALL_TIME = 330;
    private static final int BUTTONS_FADE = 300;

    /** The game stops for a moment here and there: the sequence then waits for it, up to a limit. */
    private static final int LONGEST_FRAME = 50;
    private static final int LONGEST_WAIT = 600;

    private static final int ABOVE_TITLE = 20;
    private static final int WALL = 0xFF000000; // the dark loading screen of the game

    // Names of the textures.
    private static final String LOGO = "logo";
    private static final String NAME = "letters";
    private static final String SEQUENCE = "picture";
    private static final String LAST = "last";
    private static final String MOVING = "loop";

    // All our pictures have the same shape, whatever their size.
    private static final int WIDTH = 1280;
    private static final int HEIGHT = 720;

    private static final class Frame {
        final int index;
        final Picture picture;

        Frame(int index, Picture picture) {
            this.index = index;
            this.picture = picture;
        }
    }

    private final Stage stage;
    private final BlockingQueue<Frame> decoded = new ArrayBlockingQueue<>(8);
    private volatile int wanted;   // picture of the current time
    private volatile Picture logoDecoded;
    private volatile Picture lettersDecoded;
    private volatile Picture lastDecoded;
    private volatile boolean over;
    private volatile int count = Integer.MAX_VALUE;

    private final BlockingQueue<Frame> loopDecoded = new ArrayBlockingQueue<>(3);
    private volatile boolean loopStopped;
    private int[] pieces;
    private boolean loopShown;
    private long loopStart = -1;

    private final long start = now();
    private boolean logoShown;
    private boolean nameShown;
    private boolean lastShown;
    private boolean sequenceShown;
    private long ready = -1;
    private long lastFrame;
    private int waited;
    private boolean skipped;

    Intro(Stage stage) {
        this.stage = stage;
        // Only a click made while the camera moves: not a button held since the game was loading.
        CeroApi.events().register(MouseButtonEvent.class, event -> {
            if (ready >= 0 && !over && event.getButton() == MouseButtonEvent.LEFT && event.isPressed()) skipped = true;
        });
        Thread thread = new Thread(this::decodeAll, "CeroClient-Intro");
        thread.setDaemon(true);
        thread.start();
    }

    // --- Pictures ---

    private void decodeAll() {
        try {
            logoDecoded = stage.decoder.decode(read(FOLDER + "logo.png"));
            lettersDecoded = stage.decoder.decode(read(FOLDER + "letters.png"));
            lastDecoded = stage.decoder.decode(read(FOLDER + "end.jpg"));
            byte[] all = read(PICTURES);
            List<int[]> parts = split(all);
            byte[] allHoles = read(HOLES);
            List<int[]> holes = split(allHoles);
            count = parts.size();
            if (count == 0) throw new IllegalStateException("No picture in " + PICTURES);
            for (int index = 0; index < count && !over; index++) {
                index = Math.min(count - 1, Math.max(index, wanted)); // late: skips pictures
                Picture picture = stage.decoder.decode(part(all, parts.get(index)));
                if (index < holes.size()) {
                    Picture hole = stage.decoder.decode(part(allHoles, holes.get(index)));
                    picture.cut(hole);
                    stage.decoder.free(hole);
                }
                Frame next = new Frame(index, picture);
                while (!decoded.offer(next, 100, TimeUnit.MILLISECONDS)) {
                    if (!over) continue;
                    stage.decoder.free(next.picture);
                    return;
                }
            }
        } catch (Exception | LinkageError e) {
            LOGGER.log(Level.WARNING, "Introduction stopped", e);
        }
    }

    /** Until the game stops: waits as long as nobody takes the pictures. */
    private void decodeLoop() {
        try {
            byte[] all = read(LOOP);
            List<int[]> parts = split(all);
            for (int index = 0; !loopStopped; index++) {
                Frame next = new Frame(index, stage.decoder.decode(part(all, parts.get(index % parts.size()))));
                while (!loopDecoded.offer(next, 1, TimeUnit.SECONDS)) {
                    if (!loopStopped) continue;
                    stage.decoder.free(next.picture);
                    return;
                }
            }
        } catch (Exception | LinkageError e) {
            LOGGER.log(Level.WARNING, "Animated background stopped", e);
        }
    }

    /** The pieces of the last picture that move. The loop waits while the title is not shown. */
    private void loop(int w, int h) throws ReflectiveOperationException {
        if (pieces == null) {
            pieces = Arrays.stream(new String(read(LOOP_PIECES), StandardCharsets.US_ASCII).trim().split("\\s+"))
                    .mapToInt(Integer::parseInt).toArray();
            Thread thread = new Thread(this::decodeLoop, "CeroClient-Background");
            thread.setDaemon(true);
            thread.start();
        }
        long now = now();
        int every = 1000 / pieces[0];
        if (now - loopStart >= every) {
            Frame next = loopDecoded.poll();
            if (next != null) {
                // After a pause, goes on from where it was.
                loopStart = now - loopStart < every * 2L ? loopStart + every : now;
                stage.upload(MOVING, next.picture);
                loopShown = true;
            }
        }
        if (!loopShown) return;
        float unit = Math.max(w / (float) pieces[1], h / (float) pieces[2]);
        stage.push();
        stage.translate((w - pieces[1] * unit) / 2, (h - pieces[2] * unit) / 2);
        stage.scale(unit);
        for (int i = 5; i + PIECE <= pieces.length; i += PIECE) {
            stage.draw(MOVING, pieces[i + 2], pieces[i + 3], pieces[i + 4], pieces[i + 5], pieces[i], pieces[i + 1],
                    pieces[i + 4], pieces[i + 5], pieces[3], pieces[4], 0xFFFFFFFF);
        }
        stage.pop();
    }

    private static byte[] part(byte[] all, int[] limits) {
        return Arrays.copyOfRange(all, limits[0], limits[1]);
    }

    /** Start and end of every JPEG file. The mark of the end cannot be inside the data of a picture. */
    static List<int[]> split(byte[] all) {
        List<int[]> parts = new ArrayList<>();
        int from = 0;
        for (int at = 1; at < all.length; at++) {
            if (all[at - 1] != (byte) 0xFF || all[at] != (byte) 0xD9) continue;
            parts.add(new int[]{from, at + 1});
            from = at + 1;
        }
        return parts;
    }

    private static byte[] read(String name) {
        try (InputStream in = Intro.class.getResourceAsStream(name)) {
            if (in == null) throw new IllegalStateException(name + " is missing");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] part = new byte[1 << 16];
            for (int n = in.read(part); n > 0; n = in.read(part)) out.write(part, 0, n);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private void nextPicture() throws ReflectiveOperationException {
        Frame last = null;
        for (Frame next = decoded.peek(); next != null && next.index <= wanted; next = decoded.peek()) {
            if (last != null) stage.decoder.free(last.picture);
            last = decoded.poll();
        }
        if (last == null) return;
        stage.upload(SEQUENCE, last.picture);
        sequenceShown = true;
    }

    /** Small pictures decoded at the start. */
    private void takePictures() throws ReflectiveOperationException {
        if (logoDecoded != null && !over) {
            stage.upload(LOGO, logoDecoded);
            logoDecoded = null;
            logoShown = true;
        }
        if (lettersDecoded != null) {
            stage.upload(NAME, lettersDecoded);
            lettersDecoded = null;
            nameShown = true;
        }
    }

    // --- Screen ---

    private static long now() {
        return System.nanoTime() / 1_000_000;
    }

    /** ms since the game is ready, or -1. */
    private long sinceReady() {
        if (ready < 0) return -1;
        return skipped ? Integer.MAX_VALUE : now() - ready;
    }

    private void waitForGame() {
        long now = now();
        if (ready >= 0 && lastFrame > 0) {
            int late = (int) Math.max(0, Math.min(LONGEST_WAIT - waited, now - Math.max(lastFrame, ready) - LONGEST_FRAME));
            waited += late;
            ready += late;
        }
        lastFrame = now;
    }

    /** The loading is over and the title was drawn once: its first picture takes a moment. */
    void ready() {
        if (ready < 0) ready = now();
    }

    boolean isReady() {
        return ready >= 0;
    }

    /** From now on, only the background of the title. */
    boolean isOver() {
        return over;
    }

    /** Above everything. Returns false when it is time for the title: nothing was drawn. */
    boolean render(Object context) throws ReflectiveOperationException {
        if (over) return false;
        waitForGame();
        long time = sinceReady();
        if (time >= TITLE_FROM) {
            stage.begin(context);
            close();
            stage.end();
            return false;
        }
        stage.begin(context);
        stage.raise(ABOVE_TITLE);
        draw(time);
        stage.end();
        return true;
    }

    /** Up to 1.12.2, while the game loads: in the window, outside of the pictures of the game. */
    void renderAlone(OpenGlStage window) throws ReflectiveOperationException {
        if (over) return;
        window.begin(null);
        window.wholeWindow();
        draw(-1);
        window.end();
        window.show();
    }

    private void draw(long time) throws ReflectiveOperationException {
        takePictures();
        int w = stage.width();
        int h = stage.height();
        stage.fill(WALL);
        if (logoShown) logo(w, h, time);
        if (time < MOVE_FROM) return;
        wanted = (int) Math.min(count - 1, (time - MOVE_FROM) * FPS / 1000);
        nextPicture();
        if (!sequenceShown) return;
        stage.raise(1);
        cover(SEQUENCE, w, h, 0xFFFFFFFF);
        fallingName(w, h, time);
    }

    /** Where the game draws it. Until the game is ready, every letter becomes another one, lying or upside down. */
    private void logo(int w, int h, long time) {
        float unit = (float) (Math.min(w * 0.75, h) * 0.25 / LOGO_HEIGHT);
        stage.push();
        stage.translate(w / 2f, h / 2f);
        stage.scale(unit);
        long clock = (time < 0 ? now() : ready) - start;
        for (int i = 0; i < LOGO_LETTERS.length; i++) {
            long shifted = clock + TURN_EVERY * 2 - i * TURN_STEP;
            int turn = (int) (shifted / TURN_EVERY);
            float done = Math.min(1, shifted % TURN_EVERY / (float) TURN_TIME);
            int from = shape(i, turn - 1);
            int to = shape(i, turn);
            if (time >= i * LAST_TURN_STEP) {
                from = to;
                to = i;
                done = Math.min(1, (time - i * LAST_TURN_STEP) / (float) TURN_TIME);
            }
            done = done * done * (3 - 2 * done);
            int shown = done < 0.5f ? from : to;
            float angle = shown / LOGO_LETTERS.length * 90 + (done < 0.5f ? done : done - 1) * 90;
            int shade = 255 - Math.round(90 * (1 - Math.abs(done * 2 - 1)));
            int[] place = LOGO_LETTERS[i];
            int[] letter = LOGO_LETTERS[shown % LOGO_LETTERS.length];
            stage.push();
            stage.translate((place[0] + place[1]) / 2f - LOGO_HALF, (LETTERS_TOP + LETTERS_BOTTOM - LOGO_HEIGHT) / 2f);
            stage.rotate(angle);
            stage.translate((letter[0] - letter[1]) / 2f, (LETTERS_TOP - LETTERS_BOTTOM) / 2f);
            logoPart(0, 0, letter[0], letter[1], LETTERS_TOP, LETTERS_BOTTOM, 0xFF000000 | shade << 16 | shade << 8 | shade);
            stage.pop();
        }
        float studios = Math.max(0, Math.min(1, (time - STUDIOS_FROM) / (float) STUDIOS_FADE));
        if (studios > 0) {
            int color = Math.round(studios * 255) << 24 | 0xFFFFFF;
            logoPart(-LOGO_HALF, STUDIOS_TOP - LOGO_HEIGHT / 2, 0, LOGO_HALF, STUDIOS_TOP, LOGO_HEIGHT, color);
            logoPart(0, STUDIOS_TOP - LOGO_HEIGHT / 2, LOGO_HALF, LOGO_HALF * 2, STUDIOS_TOP, LOGO_HEIGHT, color);
        }
        stage.pop();
    }

    /** A part of the logo that is in one of its halves. */
    private void logoPart(int x, int y, int left, int right, int top, int bottom, int color) {
        int half = left / LOGO_HALF;
        stage.draw(LOGO, x, y, right - left, bottom - top, left - half * LOGO_HALF, top + half * LOGO_HEIGHT,
                right - left, bottom - top, LOGO_HALF, LOGO_HEIGHT * 2, color);
    }

    /** A letter, plus the number of letters times a number of quarter turns. */
    private static int shape(int place, int turn) {
        int mixed = (place * 31 + turn * 17 + 7) * 0x9E3779B1 >>> 8;
        return mixed % LOGO_LETTERS.length + LOGO_LETTERS.length * (1 + mixed / LOGO_LETTERS.length % 3);
    }

    boolean hasBackground() {
        return lastShown || lastDecoded != null;
    }

    int height(Object context) {
        stage.begin(context);
        int height = stage.height();
        stage.end();
        return height;
    }

    /** From the units of the interface to those of OpenGL, which counts from the bottom: x, y, width and height. */
    int[] toPixels(Object context, int[] box) {
        stage.begin(context);
        int window = stage.windowHeight();
        int scale = Math.max(1, Math.round(window / (float) stage.height()));
        stage.end();
        return new int[]{box[0] * scale, window - box[3] * scale, Math.max(0, box[2] - box[0]) * scale, Math.max(0, box[3] - box[1]) * scale};
    }

    /** Darkens a part of the screen: left, top, right and bottom. */
    void shade(Object context, int[] box, int argb) {
        stage.begin(context);
        stage.fill(box[0], box[1], box[2], box[3], argb);
        stage.end();
    }

    /**
     * The background of the title and of the screens opened from it. Returns false if there is none.
     *
     * @param shade drawn above, or 0
     */
    boolean background(Object context, int shade) throws ReflectiveOperationException {
        if (!hasBackground()) return false;
        stage.begin(context);
        takePictures();
        if (!lastShown) {
            stage.upload(LAST, lastDecoded);
            lastDecoded = null;
            lastShown = true;
        }
        int w = stage.width();
        int h = stage.height();
        cover(LAST, w, h, 0xFFFFFFFF);
        loop(w, h);
        if (shade != 0) stage.fill(shade);
        stage.end();
        return true;
    }

    /** Above the title: hides the buttons while they appear, then draws the name. */
    void foreground(Object context) {
        stage.begin(context);
        stage.raise(1);
        int w = stage.width();
        int h = stage.height();
        long time = sinceReady();
        if (time >= 0 && time < TITLE_FROM + BUTTONS_FADE) {
            float hidden = 1 - Math.max(0, time - TITLE_FROM) / (float) BUTTONS_FADE;
            cover(LAST, w, h, Math.round(hidden * 255) << 24 | 0xFFFFFF);
        }
        fallingName(w, h, time < 0 ? Integer.MAX_VALUE : time);
        stage.end();
    }

    /** Fills the window without stretching the picture. */
    private void cover(String texture, int w, int h, int color) {
        int shownWidth = Math.min(WIDTH, Math.round((float) HEIGHT * w / h));
        int shownHeight = Math.min(HEIGHT, Math.round((float) WIDTH * h / w));
        stage.draw(texture, 0, 0, w, h, (WIDTH - shownWidth) / 2f, (HEIGHT - shownHeight) / 2f,
                shownWidth, shownHeight, WIDTH, HEIGHT, color);
    }

    private static float nameWidth() {
        float sum = 0;
        for (float letter : LETTERS) sum += letter;
        return sum;
    }

    /** The title: the letters fall one after the other. */
    private void fallingName(int w, int h, long time) {
        if (!nameShown) return;
        // Above the buttons of the title.
        float size = Math.min((h / 4f + 48) * 0.5f, w * 0.7f / nameWidth());
        float x = (w - size * nameWidth()) / 2;
        float middle = (h / 4f + 48) * 0.52f;
        for (int i = 0; i < LETTERS.length; i++) {
            float done = Math.min(1, (time - FALL_FROM - i * FALL_STEP) / (float) FALL_TIME);
            if (done > 0) {
                float left = (1 - done) * (1 - done);
                float centerX = x + LETTERS[i] * size / 2 + left * size * 1.4f;
                float centerY = middle - left * h * 0.45f;
                float angle = left * 130;
                float depth = size * 0.022f;
                for (int layer = 6; layer > 0; layer--) {
                    letter(i, centerX, centerY + layer * depth, size, angle, layer == 6 ? 0xFF120A1C : 0xFF6B6080);
                }
                letter(i, centerX, centerY, size, angle, 0xFFFFFFFF);
            }
            x += LETTERS[i] * size;
        }
    }

    /** @param x middle of the letter, and y the middle of the line */
    private void letter(int letter, float x, float y, float size, float degrees, int color) {
        float unit = size / CELL_SIZE;
        stage.push();
        stage.translate(x, y);
        stage.rotate(degrees);
        stage.scale(unit);
        stage.translate(-CELL / 2f, BASELINE_BELOW * CELL_SIZE - BASELINE * CELL);
        stage.draw(NAME, 0, 0, CELL, CELL, letter % 5 * CELL, letter / 5 * CELL, CELL, CELL, CELL * 5, CELL * 2, color);
        stage.pop();
    }

    /** Gives the pictures of the sequence back. The last one stays for the title. */
    void close() {
        over = true;
        for (Frame next = decoded.poll(); next != null; next = decoded.poll()) stage.decoder.free(next.picture);
        stage.remove(SEQUENCE);
        stage.remove(LOGO);
    }

    /** After a failure. */
    void stop() {
        over = true;
        loopStopped = true;
    }
}
