package fr.cerostudio.core.game;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The start of 1.21.11. While the game loads, the letters of its own logo turn on its dark screen; when it is ready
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

    /** A decoded picture, in native memory until a texture takes it. */
    private static final class Picture {
        final int index;
        final Object image;

        Picture(int index, Object image) {
            this.index = index;
            this.image = image;
        }
    }

    private final Object minecraft;
    private final BlockingQueue<Picture> decoded = new ArrayBlockingQueue<>(8);
    private volatile int wanted;   // picture of the current time
    private volatile Object lastDecoded;
    private volatile boolean over;
    private volatile int count = Integer.MAX_VALUE;

    private final BlockingQueue<Picture> loopDecoded = new ArrayBlockingQueue<>(3);
    private volatile boolean loopStopped;
    private int[] pieces;
    private Object loop;
    private long loopStart = -1;

    private final Method guiWidth;
    private final Method guiHeight;
    private final Method blit;
    private final Method nextStratum;
    private final Method fill;
    private final Object pipeline;
    private final Object logoPipeline;
    private final Object logoId;
    private final int wallColor;
    private final long start;
    private final Method renderScreen;
    private final Field screen;
    private final Method setOverlay;
    private final Field fadeOutStart;
    private final Method millis;
    private final Object mouse;
    private final Method leftPressed;
    private final Method pose;
    private final Method push;
    private final Method pop;
    private final Method translate;
    private final Method scale;
    private final Method rotate;

    private final Class<?> imageType;
    private final Constructor<?> imageOf;
    private final Object rgba;
    private final Method address;
    private final Method intAddress;
    private final Method intBuffer;
    private final Field pixels;
    private final Method decode;
    private final Method freeDecoded;
    private final Method closeImage;
    private final Method imageWidth;
    private final Method imageHeight;
    private final Constructor<?> newTexture;
    private final Method setPixels;
    private final Method upload;
    private final Field sampler;
    private final Object linear;
    private final Method register;
    private final Method release;
    private final Object textures;

    private final Object pictureId;
    private final Object lastId;
    private final Object loopId;
    private final Object lettersId;
    private final Class<?> titleScreen;
    private Object picture;
    private Object last;
    private int width = 16;
    private int height = 9;
    private long ready = -1;
    private long lastFrame;
    private int waited;
    private boolean skipped;

    Intro(Object minecraft, Object overlay) throws ReflectiveOperationException {
        this.minecraft = minecraft;
        ClassLoader loader = minecraft.getClass().getClassLoader();
        Class<?> i = int.class;
        Class<?> f = float.class;
        Class<?> graphics = Reflect.type(loader, "net.minecraft.client.gui.GuiGraphics");
        Class<?> resource = Reflect.type(loader, "net.minecraft.resources.Identifier");
        pipeline = Reflect.get(Reflect.field(Reflect.type(loader, "net.minecraft.client.renderer.RenderPipelines"), "GUI_TEXTURED"), null);
        logoPipeline = Reflect.get(Reflect.field(Reflect.type(loader, "net.minecraft.client.renderer.RenderPipelines"), "MOJANG_LOGO"), null);
        logoId = Reflect.get(Reflect.field(overlay.getClass(), "MOJANG_STUDIOS_LOGO_LOCATION"), null);
        wallColor = (Integer) Reflect.get(Reflect.field(overlay.getClass(), "LOGO_BACKGROUND_COLOR_DARK"), null) | 0xFF000000;
        fill = Reflect.method(graphics, new Class<?>[]{i, i, i, i, i}, "fill");
        guiWidth = Reflect.method(graphics, "guiWidth");
        guiHeight = Reflect.method(graphics, "guiHeight");
        blit = Reflect.method(graphics, new Class<?>[]{pipeline.getClass(), resource, i, i, f, f, i, i, i, i, i, i, i}, "blit");
        nextStratum = Reflect.method(graphics, "nextStratum");
        screen = Reflect.field(minecraft.getClass(), "screen");
        renderScreen = Reflect.method(screen.getType(), new Class<?>[]{graphics, i, i, f}, "renderWithTooltipAndSubtitles");
        setOverlay = Reflect.method(minecraft.getClass(), new Class<?>[]{Reflect.type(loader, "net.minecraft.client.gui.screens.Overlay")}, "setOverlay");
        fadeOutStart = Reflect.field(overlay.getClass(), "fadeOutStart");
        millis = Reflect.method(Reflect.type(loader, "net.minecraft.util.Util"), "getMillis");
        mouse = Reflect.get(Reflect.field(minecraft.getClass(), "mouseHandler"), minecraft);
        leftPressed = Reflect.method(mouse.getClass(), "isLeftPressed");
        pose = Reflect.method(graphics, "pose");
        Class<?> matrix = pose.getReturnType();
        push = Reflect.method(matrix, "pushMatrix");
        pop = Reflect.method(matrix, "popMatrix");
        translate = Reflect.method(matrix, new Class<?>[]{f, f}, "translate");
        scale = Reflect.method(matrix, new Class<?>[]{f, f}, "scale");
        rotate = Reflect.method(matrix, new Class<?>[]{f}, "rotate");

        imageType = Reflect.type(loader, "com.mojang.blaze3d.platform.NativeImage");
        Class<?> format = Reflect.type(loader, "com.mojang.blaze3d.platform.NativeImage$Format");
        rgba = Reflect.get(Reflect.field(format, "RGBA"), null);
        imageOf = imageType.getDeclaredConstructor(format, i, i, boolean.class, long.class);
        imageOf.setAccessible(true);
        closeImage = Reflect.method(imageType, "close");
        imageWidth = Reflect.method(imageType, "getWidth");
        imageHeight = Reflect.method(imageType, "getHeight");
        Class<?> stb = Reflect.type(loader, "org.lwjgl.stb.STBImage");
        // The game only reads PNG files.
        decode = Reflect.method(stb, new Class<?>[]{long.class, i, long.class, long.class, long.class, i}, "nstbi_load_from_memory");
        freeDecoded = Reflect.method(stb, new Class<?>[]{long.class}, "nstbi_image_free");
        Class<?> memory = Reflect.type(loader, "org.lwjgl.system.MemoryUtil");
        address = Reflect.method(memory, new Class<?>[]{ByteBuffer.class}, "memAddress");
        intBuffer = Reflect.method(memory, new Class<?>[]{long.class, i}, "memIntBuffer");
        pixels = Reflect.field(imageType, "pixels");
        intAddress = Reflect.method(memory, new Class<?>[]{IntBuffer.class}, "memAddress");

        Class<?> texture = Reflect.type(loader, "net.minecraft.client.renderer.texture.DynamicTexture");
        newTexture = texture.getConstructor(Supplier.class, imageType);
        setPixels = Reflect.method(texture, new Class<?>[]{imageType}, "setPixels");
        upload = Reflect.method(texture, "upload");
        sampler = Reflect.field(texture, "sampler");
        Class<?> filter = Reflect.type(loader, "com.mojang.blaze3d.textures.FilterMode");
        Object samplers = Reflect.call(Reflect.method(Reflect.type(loader, "com.mojang.blaze3d.systems.RenderSystem"), "getSamplerCache"), null);
        linear = Reflect.call(Reflect.method(samplers.getClass(), new Class<?>[]{filter}, "getClampToEdge"), samplers,
                Reflect.get(Reflect.field(filter, "LINEAR"), null));
        textures = Reflect.get(Reflect.field(minecraft.getClass(), "textureManager"), minecraft);
        register = Reflect.method(textures.getClass(), new Class<?>[]{resource,
                Reflect.type(loader, "net.minecraft.client.renderer.texture.AbstractTexture")}, "register");
        release = Reflect.method(textures.getClass(), new Class<?>[]{resource}, "release");
        Method parseId = Reflect.method(resource, new Class<?>[]{String.class}, "parse");
        pictureId = Reflect.call(parseId, null, "cero:intro/picture");
        lastId = Reflect.call(parseId, null, "cero:intro/last");
        loopId = Reflect.call(parseId, null, "cero:intro/loop");
        lettersId = Reflect.call(parseId, null, "cero:intro/letters");
        titleScreen = Reflect.type(loader, "net.minecraft.client.gui.screens.TitleScreen");
        show(lettersId, decode(read(FOLDER + "letters.png")));
        start = now();
        Thread thread = new Thread(this::decodeAll, "CeroClient-Intro");
        thread.setDaemon(true);
        thread.start();
    }

    // --- Pictures ---

    private void decodeAll() {
        try {
            lastDecoded = decode(read(FOLDER + "end.jpg"));
            byte[] all = read(PICTURES);
            List<int[]> parts = split(all);
            byte[] allHoles = read(HOLES);
            List<int[]> holes = split(allHoles);
            count = parts.size();
            if (count == 0) throw new IllegalStateException("No picture in " + PICTURES);
            for (int index = 0; index < count && !over; index++) {
                index = Math.min(count - 1, Math.max(index, wanted)); // late: skips pictures
                Object image = decode(part(all, parts.get(index)));
                if (index < holes.size()) cut(image, decode(part(allHoles, holes.get(index))));
                Picture next = new Picture(index, image);
                while (!decoded.offer(next, 100, TimeUnit.MILLISECONDS)) {
                    if (!over) continue;
                    Reflect.call(closeImage, next.image);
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
                Picture next = new Picture(index, decode(part(all, parts.get(index % parts.size()))));
                while (!loopDecoded.offer(next, 1, TimeUnit.SECONDS)) {
                    if (!loopStopped) continue;
                    Reflect.call(closeImage, next.image);
                    return;
                }
            }
        } catch (Exception | LinkageError e) {
            LOGGER.log(Level.WARNING, "Animated background stopped", e);
        }
    }

    /** The pieces of the last picture that move. The loop waits while the title is not shown. */
    private void loop(Object graphics, int w, int h) throws ReflectiveOperationException {
        if (pieces == null) {
            pieces = Arrays.stream(new String(read(LOOP_PIECES), java.nio.charset.StandardCharsets.US_ASCII).trim().split("\\s+"))
                    .mapToInt(Integer::parseInt).toArray();
            Thread thread = new Thread(this::decodeLoop, "CeroClient-Background");
            thread.setDaemon(true);
            thread.start();
        }
        long now = now();
        Picture next = loopDecoded.peek();
        int every = 1000 / pieces[0];
        if (next != null && now - loopStart >= every) {
            // After a pause, goes on from where it was.
            loopStart = now - loopStart < every * 2L ? loopStart + every : now;
            loopDecoded.poll();
            if (loop == null) {
                loop = show(loopId, next.image);
            } else {
                Reflect.call(setPixels, loop, next.image);
                Reflect.call(upload, loop);
            }
        }
        if (loop == null) return;
        float unit = Math.max(w / (float) pieces[1], h / (float) pieces[2]);
        Object matrix = Reflect.call(pose, graphics);
        Reflect.call(push, matrix);
        Reflect.call(translate, matrix, (w - pieces[1] * unit) / 2, (h - pieces[2] * unit) / 2);
        Reflect.call(scale, matrix, unit, unit);
        for (int i = 5; i + PIECE <= pieces.length; i += PIECE) {
            Reflect.call(blit, graphics, pipeline, loopId, pieces[i + 2], pieces[i + 3], (float) pieces[i], (float) pieces[i + 1],
                    pieces[i + 4], pieces[i + 5], pieces[i + 4], pieces[i + 5], pieces[3], pieces[4], 0xFFFFFFFF);
        }
        Reflect.call(pop, matrix);
    }

    private static byte[] part(byte[] all, int[] limits) {
        return Arrays.copyOfRange(all, limits[0], limits[1]);
    }

    /** Makes a picture transparent where the other one is dark, and frees the other one. */
    private void cut(Object image, Object holes) {
        int size = Reflect.callInt(imageWidth, image) * Reflect.callInt(imageHeight, image);
        IntBuffer colors = (IntBuffer) Reflect.call(intBuffer, null, Reflect.get(pixels, image), size);
        IntBuffer shades = (IntBuffer) Reflect.call(intBuffer, null, Reflect.get(pixels, holes), size);
        for (int i = 0; i < size; i++) colors.put(i, colors.get(i) & 0xFFFFFF | shades.get(i) << 24);
        Reflect.call(closeImage, holes);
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

    private Object decode(byte[] file) throws ReflectiveOperationException {
        ByteBuffer data = ByteBuffer.allocateDirect(file.length);
        data.put(file).flip();
        IntBuffer size = ByteBuffer.allocateDirect(12).order(java.nio.ByteOrder.nativeOrder()).asIntBuffer();
        long sizes = (Long) Reflect.call(intAddress, null, size);
        long memory = (Long) Reflect.call(decode, null, Reflect.call(address, null, data), file.length, sizes, sizes + 4, sizes + 8, 4);
        if (memory == 0) throw new IllegalStateException("Unreadable picture");
        try {
            return imageOf.newInstance(rgba, size.get(0), size.get(1), true, memory);
        } catch (ReflectiveOperationException e) {
            Reflect.call(freeDecoded, null, memory);
            throw e;
        }
    }

    private Object show(Object id, Object image) throws ReflectiveOperationException {
        Object texture = newTexture.newInstance((Supplier<String>) id::toString, image);
        Reflect.set(sampler, texture, linear);
        Reflect.call(register, textures, id, texture);
        return texture;
    }

    private void nextPicture() throws ReflectiveOperationException {
        Picture last = null;
        for (Picture next = decoded.peek(); next != null && next.index <= wanted; next = decoded.peek()) {
            if (last != null) Reflect.call(closeImage, last.image);
            last = decoded.poll();
        }
        if (last == null) return;
        if (picture == null) {
            picture = show(pictureId, last.image);
            width = Reflect.callInt(imageWidth, last.image);
            height = Reflect.callInt(imageHeight, last.image);
        } else {
            Reflect.call(setPixels, picture, last.image); // frees the one before
            Reflect.call(upload, picture);
        }
    }

    // --- Screen ---

    private long now() {
        return (Long) Reflect.call(millis, null);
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

    /** In the place of the loading screen. Returns false to leave it to the game. */
    boolean render(Object overlay, Object graphics, int mouseX, int mouseY, float partialTick) throws ReflectiveOperationException {
        if (over) return false;
        if ((Long) Reflect.get(fadeOutStart, overlay) >= 0) {
            Object shown = Reflect.get(screen, minecraft);
            if (!titleScreen.isInstance(shown)) { // the fade of the game
                close();
                return false;
            }
            if (ready < 0) {
                // Draws the title once behind: its first picture takes a moment.
                Reflect.call(renderScreen, shown, graphics, -1, -1, partialTick);
                Reflect.call(nextStratum, graphics);
                ready = now();
            } else if ((Boolean) Reflect.call(leftPressed, mouse)) {
                skipped = true;
            }
            waitForGame();
            if (sinceReady() >= TITLE_FROM) {
                Reflect.call(setOverlay, minecraft, (Object) null);
                close();
                Reflect.call(renderScreen, shown, graphics, mouseX, mouseY, partialTick);
                return true;
            }
        }
        long time = sinceReady();
        int w = Reflect.callInt(guiWidth, graphics);
        int h = Reflect.callInt(guiHeight, graphics);
        Reflect.call(fill, graphics, 0, 0, w, h, wallColor);
        logo(graphics, w, h, time);
        if (time < MOVE_FROM) return true;
        wanted = (int) Math.min(count - 1, (time - MOVE_FROM) * FPS / 1000);
        nextPicture();
        if (picture == null) return true;
        Reflect.call(nextStratum, graphics);
        cover(graphics, pictureId, w, h, 0xFFFFFFFF);
        fallingName(graphics, w, h, time);
        return true;
    }

    /** Where the game draws it. Until the game is ready, every letter becomes another one, lying or upside down. */
    private void logo(Object graphics, int w, int h, long time) {
        float unit = (float) (Math.min(w * 0.75, h) * 0.25 / LOGO_HEIGHT);
        Object matrix = Reflect.call(pose, graphics);
        Reflect.call(push, matrix);
        Reflect.call(translate, matrix, w / 2f, h / 2f);
        Reflect.call(scale, matrix, unit, unit);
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
            Reflect.call(push, matrix);
            Reflect.call(translate, matrix, (place[0] + place[1]) / 2f - LOGO_HALF, (LETTERS_TOP + LETTERS_BOTTOM - LOGO_HEIGHT) / 2f);
            Reflect.call(rotate, matrix, (float) Math.toRadians(angle));
            Reflect.call(translate, matrix, (letter[0] - letter[1]) / 2f, (LETTERS_TOP - LETTERS_BOTTOM) / 2f);
            logoPart(graphics, 0, 0, letter[0], letter[1], LETTERS_TOP, LETTERS_BOTTOM, 0xFF000000 | shade << 16 | shade << 8 | shade);
            Reflect.call(pop, matrix);
        }
        float studios = Math.max(0, Math.min(1, (time - STUDIOS_FROM) / (float) STUDIOS_FADE));
        if (studios > 0) {
            int color = Math.round(studios * 255) << 24 | 0xFFFFFF;
            logoPart(graphics, -LOGO_HALF, STUDIOS_TOP - LOGO_HEIGHT / 2, 0, LOGO_HALF, STUDIOS_TOP, LOGO_HEIGHT, color);
            logoPart(graphics, 0, STUDIOS_TOP - LOGO_HEIGHT / 2, LOGO_HALF, LOGO_HALF * 2, STUDIOS_TOP, LOGO_HEIGHT, color);
        }
        Reflect.call(pop, matrix);
    }

    /** A part of the logo that is in one of its halves. */
    private void logoPart(Object graphics, int x, int y, int left, int right, int top, int bottom, int color) {
        int half = left / LOGO_HALF;
        Reflect.call(blit, graphics, logoPipeline, logoId, x, y, (float) (left - half * LOGO_HALF), (float) (top + half * LOGO_HEIGHT),
                right - left, bottom - top, right - left, bottom - top, LOGO_HALF, LOGO_HEIGHT * 2, color);
    }

    /** A letter, plus the number of letters times a number of quarter turns. */
    private static int shape(int place, int turn) {
        int mixed = (place * 31 + turn * 17 + 7) * 0x9E3779B1 >>> 8;
        return mixed % LOGO_LETTERS.length + LOGO_LETTERS.length * (1 + mixed / LOGO_LETTERS.length % 3);
    }

    /** The background of the title. Returns false if there is none. */
    boolean background(Object graphics) throws ReflectiveOperationException {
        if (last == null) {
            if (lastDecoded == null) return false;
            last = show(lastId, lastDecoded);
        }
        int w = Reflect.callInt(guiWidth, graphics);
        int h = Reflect.callInt(guiHeight, graphics);
        cover(graphics, lastId, w, h, 0xFFFFFFFF);
        loop(graphics, w, h);
        return true;
    }

    /** Above the title: hides the buttons while they appear, then draws the name. */
    void foreground(Object graphics) {
        int w = Reflect.callInt(guiWidth, graphics);
        int h = Reflect.callInt(guiHeight, graphics);
        long time = sinceReady();
        if (time >= 0 && time < TITLE_FROM + BUTTONS_FADE) {
            float hidden = 1 - Math.max(0, time - TITLE_FROM) / (float) BUTTONS_FADE;
            cover(graphics, lastId, w, h, Math.round(hidden * 255) << 24 | 0xFFFFFF);
        }
        fallingName(graphics, w, h, time < 0 ? Integer.MAX_VALUE : time);
    }

    /** Fills the window without stretching the picture. */
    private void cover(Object graphics, Object id, int w, int h, int color) {
        // All our pictures have the same shape, whatever their size.
        int shownWidth = Math.min(width, Math.round((float) height * w / h));
        int shownHeight = Math.min(height, Math.round((float) width * h / w));
        Reflect.call(blit, graphics, pipeline, id, 0, 0, (width - shownWidth) / 2f, (height - shownHeight) / 2f,
                w, h, shownWidth, shownHeight, width, height, color);
    }

    private static float nameWidth() {
        float sum = 0;
        for (float letter : LETTERS) sum += letter;
        return sum;
    }

    /** The title: the letters fall one after the other. */
    private void fallingName(Object graphics, int w, int h, long time) {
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
                    letter(graphics, i, centerX, centerY + layer * depth, size, angle, layer == 6 ? 0xFF120A1C : 0xFF6B6080);
                }
                letter(graphics, i, centerX, centerY, size, angle, 0xFFFFFFFF);
            }
            x += LETTERS[i] * size;
        }
    }

    /** @param x middle of the letter, and y the middle of the line */
    private void letter(Object graphics, int letter, float x, float y, float size, float degrees, int color) {
        Object matrix = Reflect.call(pose, graphics);
        float unit = size / CELL_SIZE;
        Reflect.call(push, matrix);
        Reflect.call(translate, matrix, x, y);
        Reflect.call(rotate, matrix, (float) Math.toRadians(degrees));
        Reflect.call(scale, matrix, unit, unit);
        Reflect.call(translate, matrix, -CELL / 2f, BASELINE_BELOW * CELL_SIZE - BASELINE * CELL);
        Reflect.call(blit, graphics, pipeline, lettersId, 0, 0, (float) (letter % 5 * CELL), (float) (letter / 5 * CELL),
                CELL, CELL, CELL, CELL, CELL * 5, CELL * 2, color);
        Reflect.call(pop, matrix);
    }

    /** Gives the pictures of the sequence back. The last one stays for the title. */
    private void close() {
        over = true;
        for (Picture next = decoded.poll(); next != null; next = decoded.poll()) Reflect.call(closeImage, next.image);
        if (picture != null) Reflect.call(release, textures, pictureId);
    }

    /** After a failure. */
    void stop() {
        over = true;
        loopStopped = true;
    }
}
