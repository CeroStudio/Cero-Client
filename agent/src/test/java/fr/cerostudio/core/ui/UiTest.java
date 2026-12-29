package fr.cerostudio.core.ui;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.config.ConfigApi;
import fr.cerostudio.api.draw.Draw;
import fr.cerostudio.api.event.EventBus;
import fr.cerostudio.api.event.client.MouseButtonEvent;
import fr.cerostudio.api.game.GameApi;
import fr.cerostudio.api.game.ItemInfo;
import fr.cerostudio.api.input.Key;
import fr.cerostudio.api.lang.LangApi;
import fr.cerostudio.api.launcher.LauncherSettings;
import fr.cerostudio.api.module.HudModule;
import fr.cerostudio.api.module.Module;
import fr.cerostudio.api.module.ModuleApi;
import fr.cerostudio.core.module.Modules;
import fr.cerostudio.core.social.Social;
import fr.cerostudio.core.social.Worlds;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Uses the interface without the game. The pictures in build/ui show the style without starting Minecraft. */
class UiTest {

    private static final float GAME_SCALE = 2;

    @TempDir
    Path dir;
    private Icons icons;
    private Themes themes;
    private Canvas canvas;
    private Ui ui;
    private UiScreen screen;
    private int width = 1280;
    private int height = 720;
    private int[] mouse = {0, 0};
    private BufferedImage window;
    private int painted;
    private final Map<Integer, int[]> tiles = new HashMap<>();

    private static void set(String field, Object value) throws Exception {
        Field target = CeroApi.class.getDeclaredField(field);
        target.setAccessible(true);
        target.set(null, value);
    }

    @BeforeEach
    void start() throws Exception {
        EventBus events = new EventBus();
        ConfigApi config = new ConfigApi(dir.toString(), events);
        set("eventBus", events);
        set("configApi", config);
        set("langApi", new LangApi("fr"));
        set("launcherSettings", LauncherSettings.read(dir.toString()));
        ModuleApi modules = new ModuleApi(events, config);
        set("moduleApi", modules);
        set("gameApi", Proxy.newProxyInstance(GameApi.class.getClassLoader(), new Class<?>[]{GameApi.class}, (proxy, method, args) -> {
            Class<?> type = method.getReturnType();
            if (method.getName().equals("inWorld")) return true;
            if (type == boolean.class) return false;
            if (type == int.class) return 0;
            if (type == float.class) return 0f;
            if (type == double.class) return 0d;
            if (type == String.class) return "";
            return type == java.util.List.class ? new java.util.ArrayList<>() : null;
        }));
        Modules.registerAll(modules);
        for (String id : new String[]{"cps", "coordinates", "armor"}) modules.get(id).setEnabled(true);
        icons = new Icons();
        themes = Themes.create(icons);
        canvas = new Canvas(icons);
        ui = new Ui(canvas, themes);
        MenuScreen.forget();
        screen = new MenuScreen();
    }

    @AfterEach
    void stop() throws Exception {
        HudModule.setEditing(false);
        Social.connect(null);
        for (String field : new String[]{"eventBus", "configApi", "langApi", "launcherSettings", "moduleApi", "gameApi"}) set(field, null);
    }

    private void frame() {
        window = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = window.createGraphics();
        graphics.setPaint(new java.awt.GradientPaint(0, 0, new Color(0x7FA8D8), 0, height, new Color(0x4A6B35)));
        graphics.fillRect(0, 0, width, height);
        graphics.scale(GAME_SCALE, GAME_SCALE);
        FakeDraw draw = new FakeDraw(graphics);
        canvas.begin(width, height, 1);
        ui.begin(draw, width, height, 1 / GAME_SCALE, mouse[0], mouse[1]);
        screen.render(ui);
        Notices.render(ui);
        ui.end();
        Graphics2D pixels = window.createGraphics();
        painted = canvas.end(new Surface() {
            @Override
            public void upload(int tile, int[] argb) {
                tiles.put(tile, argb.clone());
            }

            @Override
            public void show(int tile, int x, int y) {
                BufferedImage image = new BufferedImage(TILE, TILE, BufferedImage.TYPE_INT_ARGB);
                image.setRGB(0, 0, TILE, TILE, tiles.get(tile), 0, TILE);
                pixels.drawImage(image, x, y, null);
            }
        });
        ui.drawOverlays();
    }

    /** Until the animations stop. */
    private void settle() throws Exception {
        for (int i = 0; i < 6; i++) {
            Thread.sleep(40);
            frame();
        }
    }

    private void picture(String name) throws Exception {
        settle();
        File file = new File("build/ui/" + name + ".png");
        file.getParentFile().mkdirs();
        ImageIO.write(window, "png", file);
    }

    private void point(String zone) {
        int[] center = ui.find(zone);
        assertNotNull(center, zone + " is missing");
        mouse = new int[]{(int) (center[0] * GAME_SCALE), (int) (center[1] * GAME_SCALE)};
    }

    private void click(String zone) {
        point(zone);
        ui.button(MouseButtonEvent.LEFT, true);
        frame();
        ui.button(MouseButtonEvent.LEFT, false);
        frame();
    }

    private void type(String text) {
        text.codePoints().forEach(ui::typed);
        frame();
    }

    private static Module module(String id) {
        return CeroApi.modules().get(id);
    }

    @Test
    void menu() throws Exception {
        frame();
        assertEquals("", themes.problem());
        click("module:ping");
        assertTrue(module("ping").isEnabled());
        picture("menu");
        click("page:game");
        click("settings:crosshair");
        picture("crosshair");
        click("settings:zoom");
        picture("settings");
        click("setting:enabled");
        assertFalse(module("zoom").isEnabled());
        click("page:all");
        click("search");
        type("LUMINO");
        assertNotNull(ui.find("module:brightness"));
        assertNull(ui.find("module:fps"));
        for (int i = 0; i < 6; i++) ui.key(Key.BACKSPACE);
        frame();
        click("page:game");
        assertNull(ui.find("module:fps"));
        assertNotNull(ui.find("module:zoom"));
    }

    /** What the player writes in a field, as the screen gives it back. */
    private String[] field(int maxLength) {
        String[] text = {""};
        screen = new UiScreen() {
            @Override
            public void render(Ui ui) {
                text[0] = ui.field("field", text[0], "", 100, 100, 200, maxLength);
            }
        };
        ui.focus("field");
        frame();
        return text;
    }

    private void keys(Key... keys) {
        for (Key key : keys) ui.key(key);
        frame();
    }

    @Test
    void cursorOfAField() {
        String[] text = field(24);
        type("Slut Bruno");
        for (int i = 0; i < 9; i++) ui.key(Key.LEFT);
        type("a"); // in the same frame as the arrows
        assertEquals("Salut Bruno", text[0]);
        keys(Key.HOME, Key.LEFT, Key.DELETE);
        assertEquals("alut Bruno", text[0]);
        keys(Key.END, Key.RIGHT, Key.DELETE, Key.BACKSPACE);
        assertEquals("alut Brun", text[0]);
        keys(Key.LEFT_CONTROL, Key.LEFT);
        type("|");
        assertEquals("alut |Brun", text[0]);
        keys(Key.LEFT, Key.LEFT);
        type("|");
        assertEquals("|alut |Brun", text[0]);
        keys(Key.RIGHT);
        ui.released(Key.LEFT_CONTROL);
        keys(Key.LEFT, Key.BACKSPACE);
        assertEquals("|alu |Brun", text[0]);

        // An emoji is one letter, and a full field refuses more without losing its end.
        keys(Key.HOME);
        type("\uD83D\uDE00");
        keys(Key.LEFT, Key.RIGHT, Key.BACKSPACE);
        assertEquals("|alu |Brun", text[0]);
        type("0123456789012345678901234567890");
        assertEquals("01234567890123|alu |Brun", text[0]);
        type("\uD83D\uDE00");
        assertEquals("01234567890123|alu |Brun", text[0]);

        // The screen empties the field, then fills it again.
        text[0] = "";
        frame();
        type("ab");
        text[0] = "abcd";
        frame();
        type("e");
        assertEquals("abcde", text[0]);
    }

    @Test
    void cursorWithTheMouse() {
        String[] text = field(500);
        type("Hello");
        mouse = new int[]{100 + 13 + ui.textWidth("He"), 110};
        ui.button(MouseButtonEvent.LEFT, true);
        frame();
        ui.button(MouseButtonEvent.LEFT, false);
        type("|");
        assertEquals("He|llo", text[0]);

        // A text longer than the field: the click counts from the first letter that is shown.
        StringBuilder all = new StringBuilder();
        for (int i = 0; i < 100; i++) all.append((char) ('a' + i % 26));
        keys(Key.END);
        text[0] = "";
        frame();
        type(all.toString());
        mouse = new int[]{100 + 199, 110};
        ui.button(MouseButtonEvent.LEFT, true);
        frame();
        ui.button(MouseButtonEvent.LEFT, false);
        type("!");
        assertEquals(all + "!", text[0]);
        keys(Key.HOME);
        mouse = new int[]{100 + 13 + ui.textWidth("abc"), 110};
        ui.button(MouseButtonEvent.LEFT, true);
        frame();
        type("!");
        assertTrue(text[0].startsWith("abc!def"), text[0]);
    }

    @Test
    void colors() throws Exception {
        frame();
        click("settings:fps");
        click("setting:text-color");
        picture("color");
        click("color-text");
        ui.key(Key.END); // the click put the cursor in the middle
        for (int i = 0; i < 9; i++) ui.key(Key.BACKSPACE);
        type("#112233");
        assertEquals(0xFF112233, ((HudModule) module("fps")).textColor.get());
        click("back");
        assertNotNull(ui.find("setting:text-color"));
    }

    /** A launcher that only notes what the game asks. */
    private static List<String> launcher() {
        List<String> asked = new ArrayList<>();
        Social.connect(new Social.Link() {
            @Override
            public boolean isConnected() {
                return true;
            }

            @Override
            public void send(String json) {
                asked.add(json);
            }
        });
        return asked;
    }

    private static void friends(int unread) {
        Social.receive("{\"type\":\"friends\",\"reachable\":true,\"loaded\":true,\"friends\":["
                + "{\"uuid\":\"a\",\"name\":\"Alice\",\"status\":\"ingame\",\"unread\":" + unread + "},"
                + "{\"uuid\":\"b\",\"name\":\"Bruno\",\"status\":\"online\",\"unread\":0},"
                + "{\"uuid\":\"c\",\"name\":\"Chloe\",\"status\":\"offline\",\"unread\":0}]}");
    }

    private static void conversation(int first, int last, boolean complete) {
        StringBuilder messages = new StringBuilder();
        for (int id = first; id <= last; id++) {
            String text = id % 5 == 0 ? "A much longer message, to see how it is cut when it does not fit on a single line of the menu" : "Message " + id;
            messages.append(id == first ? "" : ",").append("{\"id\":").append(id).append(",\"sent\":").append(1798300000000L + id * 60000L)
                    .append(",\"mine\":").append(id % 3 == 0).append(",\"edited\":").append(id == last).append(",\"text\":\"").append(text)
                    .append("\",\"files\":[").append(id == last ? "\"capture.png\"" : "").append("]}");
        }
        Social.receive("{\"type\":\"conversation\",\"uuid\":\"a\",\"loaded\":true,\"complete\":" + complete + ",\"sending\":false,\"messages\":[" + messages + "]}");
    }

    @Test
    void friendsAndMessages() throws Exception {
        frame();
        click("page:friends"); // without the launcher
        assertNull(ui.find("friend:a"));
        List<String> asked = launcher();
        assertEquals("{\"type\":\"hello\"}", asked.get(0));
        friends(2);
        frame();
        picture("friends");
        click("friend:a");
        assertEquals("{\"type\":\"open\",\"uuid\":\"a\"}", asked.get(1));
        friends(0);
        conversation(21, 70, false);
        picture("conversation");
        assertNotNull(ui.find("message:70"), "the last message is not shown");

        // The list opened the field: the player can write at once.
        type("Hello é");
        ui.key(Key.ENTER);
        frame();
        assertEquals("{\"type\":\"send\",\"text\":\"Hello é\"}", asked.get(2));
        type("again");
        ui.key(Key.ENTER);
        frame();
        assertEquals(3, asked.size(), "two messages sent at the same time");
        conversation(21, 71, false);
        settle();
        assertNotNull(ui.find("message:71"));
        ui.key(Key.ENTER);
        frame();
        assertEquals("{\"type\":\"send\",\"text\":\"again\"}", asked.get(3));
        Social.receive("{\"type\":\"failed\",\"uuid\":\"a\",\"text\":\"again\",\"error\":\"Refused\"}");
        picture("refused");
        ui.key(Key.ENTER); // it is still there
        frame();
        assertEquals(5, asked.size());

        // Older messages arrive without moving those on the screen.
        point("message:71");
        ui.scroll(1000);
        settle();
        assertEquals("{\"type\":\"older\"}", asked.get(5));
        int[] before = ui.find("message:21");
        conversation(1, 71, true);
        frame();
        assertTrue(Arrays.equals(before, ui.find("message:21")), "the reading position jumps");
        settle();
        assertEquals(6, asked.size());

        click("page:all");
        assertEquals("{\"type\":\"close\"}", asked.get(6));
        Social.receive("{\"type\":\"message\",\"uuid\":\"b\",\"name\":\"Bruno\",\"text\":\"On joue ?\"}");
        frame();
        picture("notice");
        assertNotNull(ui.find("notice"));
    }

    private static String encoded(int width, int height, int color) throws Exception {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) image.setRGB(x, y, (x / 8 + y / 8) % 2 == 0 ? color : 0xFFFFFFFF);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return java.util.Base64.getEncoder().encodeToString(out.toByteArray());
    }

    @Test
    void headsAndPictures() throws Exception {
        List<String> asked = launcher();
        friends(0);
        for (String uuid : new String[]{"a", "b"}) Social.receive("{\"type\":\"head\",\"uuid\":\"" + uuid + "\",\"data\":\"" + encoded(32, 32, 0xFF8040C0) + "\"}");
        frame();
        click("page:friends");
        click("friend:a");
        StringBuilder messages = new StringBuilder();
        for (int id = 1; id <= 12; id++) {
            messages.append(id == 1 ? "" : ",").append("{\"id\":").append(id).append(",\"sent\":1798300000000,\"mine\":").append(id % 2 == 0).append(",\"edited\":false,\"text\":\"")
                    .append(id == 12 ? "" : "Message " + id).append("\",\"files\":[").append(id > 9 ? "\"" + id + ".png\"" : "").append("],\"pictures\":[").append(id > 9 ? "\"p" + id + "\"" : "").append("]}");
        }
        Social.receive("{\"type\":\"conversation\",\"uuid\":\"a\",\"loaded\":true,\"complete\":true,\"sending\":false,\"messages\":[" + messages + "]}");
        frame();
        settle();
        // One at a time.
        String first = asked.get(asked.size() - 1);
        assertTrue(first.startsWith("{\"type\":\"file\",\"id\":\"p1") && first.endsWith(",\"size\":480}"), first);
        frame();
        assertEquals(first, asked.get(asked.size() - 1));
        for (int id = 10; id <= 12; id++) {
            Social.receive("{\"type\":\"file\",\"id\":\"p" + id + "\",\"size\":480" + (id == 10 ? "" : ",\"data\":\"" + encoded(480, id == 11 ? 270 : 100, 0xFF308060) + "\"") + "}");
            frame();
        }
        settle();
        picture("conversation-pictures");
        assertNull(ui.find("picture:p10"), "a picture that cannot be shown must be a name");
        assertNotNull(ui.find("message:12"), "the pictures move the end of the conversation");
        click("picture:p12");
        frame();
        assertEquals("{\"type\":\"file\",\"id\":\"p12\",\"size\":1280}", asked.get(asked.size() - 1));
        assertNotNull(ui.find("viewed"));
        assertNull(ui.find("friend:a"));
        Social.receive("{\"type\":\"file\",\"id\":\"p12\",\"size\":1280,\"data\":\"" + encoded(1280, 267, 0xFF308060) + "\"}");
        picture("viewed-picture");
        screen.onEscape();
        frame();
        assertNull(ui.find("viewed"));
        assertNotNull(ui.find("friend:a"));
    }

    @Test
    void worlds() throws Exception {
        List<String> asked = launcher();
        Object[] world = {new Object()};
        Worlds.start(new Worlds.Game() {
            @Override
            public Object ownWorld() {
                return world[0];
            }

            @Override
            public int open(Object opened) {
                return 1;
            }

            @Override
            public boolean canJoin() {
                return world[0] == null;
            }

            @Override
            public boolean join(String address) {
                return true;
            }
        }, "1.8.9");
        try {
            Worlds.tick();
            friends(0);
            frame();
            click("page:friends");
            click("friend:c");
            assertNull(ui.find("world"), "an absent friend can be invited");
            click("friend:b");
            click("world");
            Worlds.tick();
            assertTrue(asked.get(asked.size() - 1).startsWith("{\"type\":\"invite\",\"uuid\":\"b\""));
            Social.receive("{\"type\":\"invited\",\"uuid\":\"b\",\"error\":\"\"}");
            picture("world-invited");

            Social.receive("{\"type\":\"invitation\",\"uuid\":\"a\",\"name\":\"Alice\",\"version\":\"1.21.4\"}");
            click("friend:a");
            int before = asked.size();
            click("world");
            picture("world-version");
            Social.receive("{\"type\":\"invitation\",\"uuid\":\"a\",\"name\":\"Alice\",\"version\":\"1.8.9\"}");
            click("world");
            assertEquals(before, asked.size(), "joins without leaving its world");
            world[0] = null;
            Worlds.tick();
            click("world");
            assertEquals("{\"type\":\"join\",\"uuid\":\"a\"}", asked.get(asked.size() - 1));
        } finally {
            Worlds.start(null, "");
        }
    }

    @Test
    void friendsInASmallWindow() throws Exception {
        width = 480;
        height = 600;
        List<String> asked = launcher();
        friends(0);
        frame();
        click("page:friends");
        click("friend:a");
        conversation(1, 6, true);
        picture("narrow-conversation");
        assertTrue(ui.find("close")[0] * GAME_SCALE < width - 30, "the close button is out of the frame");
        assertNull(ui.find("friend:a"));
        screen.onEscape();
        frame();
        assertNotNull(ui.find("friend:a"));
        assertEquals("{\"type\":\"close\"}", asked.get(2));
        // A friend removed meanwhile.
        click("friend:b");
        Social.receive("{\"type\":\"friends\",\"reachable\":true,\"loaded\":true,\"friends\":[]}");
        frame();
        assertNull(Social.opened());
    }

    private static String png(int width, int height, java.util.function.IntBinaryOperator color) throws Exception {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int i = 0; i < width * height; i++) image.setRGB(i % width, i / width, color.applyAsInt(i % width, i / width));
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image, "png", out);
        return java.util.Base64.getEncoder().encodeToString(out.toByteArray());
    }

    private static void wardrobe(boolean busy, String error) {
        StringBuilder skins = new StringBuilder();
        for (int i = 1; i < 30; i++) skins.append(i == 1 ? "" : ",").append("{\"id\":\"").append(i).append("\",\"name\":\"Skin ").append(i).append("\",\"slim\":").append(i == 2).append(",\"worn\":").append(i == 1).append("}");
        Social.receive("{\"type\":\"wardrobe\",\"loaded\":true,\"previous_loaded\":true,\"busy\":" + busy + ",\"error\":\"" + error + "\",\"skins\":[" + skins
                + "],\"previous\":[{\"id\":\"a1\",\"name\":\"15/12/2022\",\"slim\":false,\"worn\":false}],"
                + "\"capes\":[{\"id\":\"ceroclient\",\"name\":\"CeroClient\",\"slim\":false,\"worn\":false},{\"id\":\"1a-1\",\"name\":\"Migrator\",\"slim\":false,\"worn\":true}]}");
    }

    private static void pictures() throws Exception {
        // Each part of the body has its color, with a checkerboard.
        java.util.function.IntBinaryOperator dressed = (x, y) -> {
            if (y >= 32 && y < 48 || x >= 32 && y < 16 || y >= 48 && (x < 16 || x >= 48)) return 0;
            int color = y < 16 ? 0xFFD8A078 : x >= 16 && x < 40 && y < 32 ? 0xFF3A7ACF : x < 16 || y >= 48 && x < 32 ? 0xFF3B3F70 : 0xFFC05A4A;
            return (x + y) % 2 == 0 ? color : color - 0x101010;
        };
        for (String id : new String[]{"player", "skin-1", "skin-3", "skin-4", "skin-8"}) Social.receive("{\"type\":\"picture\",\"id\":\"" + id + "\",\"data\":\"" + png(64, 64, dressed) + "\"}");
        Social.receive("{\"type\":\"picture\",\"id\":\"old-a1\",\"data\":\"" + png(64, 32, dressed) + "\"}");
        Social.receive("{\"type\":\"picture\",\"id\":\"cape-1a-1\",\"data\":\"" + png(64, 32, (x, y) -> x == 1 || x == 10 || y == 1 || y == 16 ? 0xFFFFFFFF : 0xFFB02030) + "\"}");
        Social.receive("{\"type\":\"picture\",\"id\":\"skin-2\",\"data\":\"" + png(20, 20, (x, y) -> -1) + "\"}"); // not a skin
        Social.receive("{\"type\":\"picture\",\"id\":\"skin-5\",\"data\":\"AAAA\"}");
    }

    @Test
    void skinsAndCapes() throws Exception {
        frame();
        click("page:skins"); // without the launcher
        assertNull(ui.find("skins:capes"));
        click("page:all");
        List<String> asked = launcher();
        click("page:skins");
        assertEquals("{\"type\":\"wardrobe\"}", asked.get(1));
        pictures();
        wardrobe(false, "");
        frame();
        picture("skins");
        click("skin-3");
        assertTrue(fr.cerostudio.core.social.Wardrobe.picture("skin-2") == null && fr.cerostudio.core.social.Wardrobe.picture("skin-5") == null);
        picture("skins-chosen");
        click("wear");
        assertEquals("{\"type\":\"wear_skin\",\"id\":\"3\"}", asked.get(2));
        click("wear");
        assertEquals(3, asked.size(), "asked twice");
        wardrobe(false, "Le serveur est injoignable. R\u00e9essayez plus tard.");
        click("skin-1"); // already worn
        click("wear");
        assertEquals(3, asked.size());

        click("skins:previous");
        assertEquals("{\"type\":\"wardrobe_previous\"}", asked.get(3));
        click("old-a1");
        picture("skins-previous");
        click("wear");
        assertEquals("{\"type\":\"wear_old\",\"id\":\"a1\"}", asked.get(4));
        wardrobe(false, "");
        Social.receive("{\"type\":\"worn_cape\",\"id\":\"ceroclient\"}");
        click("skins:capes");
        picture("skins-capes");
        click("cape-1a-1"); // already worn
        assertEquals(5, asked.size());
        click("cape-ceroclient");
        assertEquals("{\"type\":\"wear_cape\",\"id\":\"ceroclient\"}", asked.get(5));
        wardrobe(false, "");
        click("cape-none");
        assertEquals("{\"type\":\"wear_cape\",\"id\":\"none\"}", asked.get(6));
        width = 480;
        height = 600;
        wardrobe(false, "");
        frame();
        click("skins:skins");
        click("skin-4");
        picture("narrow-skins");
        assertNotNull(ui.find("wear"));
        assertTrue(ui.find("close")[0] * GAME_SCALE < width - 30, "the close button is out of the frame");
    }

    private Object shownModule() throws Exception {
        Field field = MenuScreen.class.getDeclaredField("module");
        field.setAccessible(true);
        return field.get(screen);
    }

    @Test
    void opensWhereItWasClosed() throws Exception {
        frame();
        click("page:hud");
        click("settings:compass");
        screen.onClose();
        ui.reset();
        screen = new MenuScreen();
        frame();
        assertNull(ui.find("module:zoom"), "back on the first page");
        assertEquals(module("compass"), shownModule(), "the settings of another module");
    }

    @Test
    void longTexts() {
        for (String line : ui.wrap("A normal text\nhttps://" + String.join("", java.util.Collections.nCopies(60, "abcdef")), 200)) {
            assertTrue(ui.textWidth(line) <= 200, line);
        }
        assertEquals(Arrays.asList("a", "", "b"), ui.wrap("a\n\nb", 200));
    }

    @Test
    void profiles() throws Exception {
        frame();
        click("new-profile");
        type("p v/p");
        picture("profile");
        click("create-profile");
        assertEquals("pvp", CeroApi.modules().profile());
        assertTrue(module("armor").isEnabled());
        click("profile:default");
        assertEquals("default", CeroApi.modules().profile());
        point("profile:pvp");
        frame();
        frame();
        click("delete:pvp");
        assertTrue(CeroApi.modules().profiles().contains("pvp"));
        click("delete:pvp");
        assertFalse(CeroApi.modules().profiles().contains("pvp"));
    }

    @Test
    void narrowWindowStillReachesEverything() throws Exception {
        width = 640;
        height = 600;
        frame();
        assertNull(ui.find("new-profile"));
        picture("narrow");
        click("settings:fps");
        picture("narrow-settings");
        point("setting:key");
        ui.scroll(-5);
        settle();
        assertNotNull(ui.find("setting:text-color"));
        click("back");
        assertNotNull(ui.find("module:fps"));
        click("page:profiles");
        assertNotNull(ui.find("new-profile"));
        assertNotNull(ui.find("edit-hud"));
    }

    @Test
    void themesOfThePlayer() throws Exception {
        frame();
        click("page:themes");
        picture("themes");
        click("theme:black");
        assertEquals("black", themes.current());
        click("page:all");
        picture("black");
        click("page:themes");
        click("copy-theme");
        assertEquals("theme-1", themes.current());
        Path file = dir.resolve("cero/themes/theme-1/theme.xml");
        assertTrue(Files.isRegularFile(file));
        assertEquals("Theme 1", themes.theme().name);

        // An icon of the theme replaces the one of CeroClient.
        click("page:all");
        settle();
        int[][] old = tiles.values().stream().map(int[]::clone).toArray(int[][]::new);
        Path icon = dir.resolve("cero/themes/theme-1/icons/fill/fps.svg");
        Files.createDirectories(icon.getParent());
        Files.write(icon, "<svg viewBox=\"0 0 10 10\"><path d=\"M0 0H10V10H0Z\"/></svg>".getBytes(StandardCharsets.UTF_8));
        themes.use("theme-1");
        frame();
        assertFalse(Arrays.deepEquals(old, tiles.values().toArray()), "icon of the theme not shown");

        // A mistake never closes the menu.
        Files.write(file, "<theme".getBytes(StandardCharsets.UTF_8));
        Themes reopened = Themes.create(icons);
        assertEquals("cero", reopened.current());
        assertTrue(reopened.problem().contains("theme-1"));
        Files.write(file, "<!DOCTYPE theme [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><theme name=\"&x;\"/>".getBytes(StandardCharsets.UTF_8));
        assertTrue(Themes.create(icons).problem().contains("DOCTYPE"));
    }

    @Test
    void hudEditor() throws Exception {
        screen = new HudEditorScreen();
        frame();
        HudModule fps = (HudModule) module("fps");
        picture("hud");
        click("hud:fps");
        frame();
        picture("hud-settings");
        assertNotNull(ui.find("hud-remove"));
        click("palette:3");
        assertEquals(0xFFF87171, fps.textColor.get());

        point("hud-resize");
        ui.button(MouseButtonEvent.LEFT, true);
        frame();
        mouse[0] += 60;
        frame();
        ui.button(MouseButtonEvent.LEFT, false);
        frame();
        assertTrue(fps.scale.get() > 1.2, "taille " + fps.scale.get());

        point("hud:fps");
        ui.button(MouseButtonEvent.LEFT, true);
        frame();
        mouse = new int[]{width / 2 + 3, 300};
        frame();
        picture("hud-move");
        ui.button(MouseButtonEvent.LEFT, false);
        frame();
        assertEquals(HudModule.Corner.TOP_CENTER, fps.corner.get());
        frame();
        click("hud-remove");
        assertFalse(fps.isEnabled());
        double scale = fps.scale.get();
        assertTrue(scale > 1.2);
        // Everything goes back to what it was when the editor opened.
        click("hud-cancel");
        assertTrue(fps.isEnabled());
        assertEquals(1, fps.scale.get());
        assertEquals(HudModule.Corner.TOP_LEFT, fps.corner.get());
        assertFalse(fps.textColor.get() == 0xFFF87171);
        screen = new HudEditorScreen();
        frame();
        click("hud:fps");
        ui.key(Key.DELETE);
        frame();
        assertFalse(fps.isEnabled());
    }

    @Test
    void onlyPaintsWhatChanges() throws Exception {
        frame();
        settle();
        frame();
        assertEquals(0, painted, "nothing changed");
        point("module:fps");
        frame();
        Thread.sleep(40);
        frame();
        assertTrue(painted > 0 && painted <= 4, painted + " tuiles");
    }

    @Test
    void layoutMistakesAreExplained() {
        for (String xml : new String[]{"<panel/>", "<menu><unknown/></menu>", "<menu><row width=\"big\"/></menu>", "<menu><tab><brand/></tab></menu>"}) {
            try {
                Layout.parse(xml, MenuScreen.PARTS);
            } catch (Exception e) {
                assertTrue(e instanceof IllegalArgumentException, xml);
                continue;
            }
            throw new AssertionError(xml);
        }
    }

    /** Close enough to the font of the game to judge the pictures. */
    private final class FakeDraw implements Draw {
        private final Graphics2D graphics;
        private final Deque<AffineTransform> saved = new ArrayDeque<>(Arrays.asList(new AffineTransform()));

        FakeDraw(Graphics2D graphics) {
            this.graphics = graphics;
            graphics.setFont(new Font(Font.MONOSPACED, Font.BOLD, 9));
        }

        @Override
        public int screenWidth() {
            return (int) (width / GAME_SCALE);
        }

        @Override
        public int screenHeight() {
            return (int) (height / GAME_SCALE);
        }

        @Override
        public int textWidth(String text) {
            return graphics.getFontMetrics().stringWidth(text);
        }

        @Override
        public int textHeight() {
            return 9;
        }

        @Override
        public void text(String text, int x, int y, int argb, boolean shadow) {
            graphics.setColor(new Color(argb, true));
            graphics.drawString(text, x, y + 7);
        }

        @Override
        public void rect(int x, int y, int width, int height, int argb) {
            graphics.setColor(new Color(argb, true));
            graphics.fillRect(x, y, width, height);
        }

        @Override
        public void texture(String id, int x, int y, float u, float v, int width, int height, int textureWidth, int textureHeight, int argb) {}

        @Override
        public void roundRect(float x, float y, float width, float height, float radius, int argb) {
            graphics.setColor(new Color(argb, true));
            graphics.fill(new java.awt.geom.RoundRectangle2D.Float(x, y, width, height, 2 * radius, 2 * radius));
        }

        @Override
        public void item(ItemInfo item, int x, int y) {}

        @Override
        public void pushAboveHud() {
            push();
        }

        @Override
        public void push() {
            saved.push(graphics.getTransform());
        }

        @Override
        public void pop() {
            graphics.setTransform(saved.pop());
        }

        @Override
        public void translate(float x, float y) {
            graphics.translate(x, y);
        }

        @Override
        public void scale(float factor) {
            graphics.scale(factor, factor);
        }
    }
}
