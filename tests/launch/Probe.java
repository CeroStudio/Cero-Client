import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.capability.GameCapability;
import fr.cerostudio.api.game.GameApi;
import fr.cerostudio.api.game.GameKey;
import fr.cerostudio.api.game.TargetInfo;
import fr.cerostudio.api.module.Module;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.function.Consumer;

/**
 * Java agent driving the game for run.py, from the CeroClient tick event (so on the game thread).
 * Roles: "menu" stops at the title screen, "host" plays a world and opens it, "join" connects to it twice,
 * "restart" checks the settings kept by "host". "invite" and "visit" are the two sides of an invitation to a world,
 * with run.py in the place of the other game. "player" compares our player with the one of the game.
 * "modules" checks what the modules read from the game. "screens" takes pictures of the screens of the game and of the hotbar.
 */
public class Probe {

    private static final int PORT = 25599;
    private static final String[] EVENTS = {"GameStart", "WorldJoin", "WorldLeave", "ServerConnect", "ServerDisconnect"};

    private static String role;
    private static File shared;
    private static PrintStream report;
    private static final List<String> events = new ArrayList<>();
    private static ClassLoader gameLoader;
    private static Object mc;
    private static int tick, wait, step;
    private static String lastScreen = "";
    private static GameCheck check;
    private static ModuleCheck modules;
    private static MenuCheck menu;
    private static int titleStep, titleWait, menuStep;
    private static boolean quick; // only the title screen and the menu
    private static volatile boolean shooting;
    private static int crosshairs;
    private static int effectsAsked;

    /** The same key for LWJGL 2, GLFW and SDL. */
    private static final int[] KEY_K = {37, 75, 14};
    private static final int[] TAB = {15, 258, 43};
    private static final int[] ZOOM = {46, 67, 6}; // C

    public static void premain(String args) {
        if (!System.getProperty("sun.java.command", "").startsWith("fr.cerostudio.Main")) return;
        Thread thread = new Thread(() -> {
            try {
                start(args.split(",", 2));
            } catch (Throwable t) {
                t.printStackTrace();
            }
        }, "cero-probe");
        thread.setDaemon(true);
        thread.start();
    }

    private static void start(String[] args) throws Exception {
        role = args[0];
        quick = role.equals("quick");
        shared = new File(args[1]);
        report = new PrintStream(new FileOutputStream(new File(shared, role + ".txt")), true, "UTF-8");
        ClassLoader app = ClassLoader.getSystemClassLoader();
        Class<?> api = Class.forName("fr.cerostudio.api.CeroApi", false, app);
        Object bus = null;
        while (bus == null) {
            Thread.sleep(20);
            Field field = api.getDeclaredField("eventBus");
            field.setAccessible(true);
            bus = field.get(null);
        }
        Method register = bus.getClass().getMethod("register", Class.class, Consumer.class);
        for (String name : EVENTS) {
            register.invoke(bus, event(app, name), (Consumer<Object>) e -> {
                Object address = call(e, "getAddress");
                String line = name + (address == null ? "" : " " + address);
                events.add(line);
                report.println("EVENT " + line);
            });
        }
        register.invoke(bus, event(app, "ClientTick"), (Consumer<Object>) e -> {
            if (!"END".equals(String.valueOf(call(e, "getPhase")))) return;
            try {
                tick++;
                if (wait > 0) wait--; else onTick();
            } catch (Throwable t) {
                t.printStackTrace(report);
                finish("FAIL " + t);
            }
        });
        register.invoke(bus, event(app, "Crosshair"), (Consumer<Object>) e -> crosshairs++);
        CeroApi.events().register(fr.cerostudio.api.event.client.EffectsHudEvent.class, fr.cerostudio.api.event.EventPriority.HIGHEST, e -> effectsAsked++);
    }

    private static Class<?> event(ClassLoader loader, String name) throws ClassNotFoundException {
        return Class.forName("fr.cerostudio.api.event.client." + name + "Event", true, loader);
    }

    private static void onTick() throws Exception {
        if (mc == null) findGame();
        Object overlay = first(get(mc, "overlay"), get(get(mc, "gui"), "overlay"));
        if (overlay != null) return;
        Object screen = screen();
        String name = screen == null ? "none" : screen.getClass().getSimpleName();
        if (!name.equals(lastScreen)) {
            lastScreen = name;
            report.println("SCREEN " + name + " tick=" + tick);
        }
        if (titleStep == 3 && shooting) return;
        if (titleStep == 3 && titleWait == 10) {
            titleWait--;
            screenshot("title-menu");
            return;
        }
        if (titleStep == 3 && titleWait-- <= 0) {
            if (!name.equals("GeneratedScreen")) report.println("PROBLEM menu: not opened from the title screen, screen " + name);
            pressKey(MenuCheck.ESCAPE);
            titleStep = 4;
            wait = 10;
            return;
        }
        if (titleStep == 3) return;
        if (titleStep == 4) {
            if (!name.equals("TitleScreen") && !name.equals("GuiMainMenu")) report.println("PROBLEM menu: Escape does not go back to the title screen");
            titleStep = 5;
        }
        wait = 10;
        boolean title = name.equals("TitleScreen") || name.equals("GuiMainMenu");

        if (role.equals("menu")) {
            if (title) finish("OK");
        } else if (role.equals("restart")) {
            if (!title) return;
            problems(ModuleCheck.restarted());
            finish("OK");
        } else if (role.equals("invite")) {
            invite(screen, title);
        } else if (role.equals("visit")) {
            visit(screen, title);
        } else if (role.equals("player")) {
            if (CeroApi.minecraftVersion().equals("1.7.10")) player(screen); else shape(screen);
        } else if (role.equals("modules")) {
            modules(screen);
        } else if (role.equals("screens")) {
            screens(screen);
        } else if (role.equals("host") || quick) {
            host(screen, title);
        } else {
            join(screen, title);
        }
    }

    private static void host(Object screen, boolean title) throws Exception {
        if (check == null) {
            check = new GameCheck();
            modules = new ModuleCheck();
            menu = new MenuCheck(new Hands());
        }
        switch (step) {
            case 0:
                if (count("WorldJoin") == 0) {
                    if (title && titleStep < 5) {
                        checkTitle(screen);
                        break;
                    }
                    if (quick && !checkMenus(screen)) break;
                    click(screen, "Create New World", "Singleplayer");
                } else {
                    next(40);
                }
                break;
            case 1:
                if (screen != null) break; // the loading screen stays open for a while
                if (quick) {
                    problems(modules.defaults());
                    modules.enableAll();
                    step = 9;
                    next(20);
                    break;
                }
                problems(modules.defaults());
                check.clearInput();
                sendInput();
                runCommands();
                next(80);
                break;
            case 2:
                problems(check.verify());
                screenshot("screen");
                next(0);
                break;
            case 3:
                if (shooting) break;
                check.stopDrawing();
                modules.enableAll();
                command("time set 18000", "gamemode " + (isOld() ? "1 " : "creative ") + GameCheck.PLAYER); // it once drowned
                CeroApi.game().setDown(GameKey.SPRINT, true);
                next(5);
                break;
            case 4:
                CeroApi.game().setDown(GameKey.SPRINT, false);
                next(20);
                break;
            case 5:
                problems(modules.sprintStarted());
                click();
                screenshot("modules");
                next(3);
                break;
            case 6:
                click(); // for the clicks per second of the picture
                wait = 3;
                if (shooting) break;
                CeroApi.game().setDown(GameKey.FORWARD, false);
                CeroApi.game().setDown(GameKey.SPRINT, false);
                sendKey(ZOOM, true);
                next(40);
                break;
            case 7:
                problems(modules.zoomed());
                screenshot("zoom");
                next(0);
                break;
            case 8:
                if (shooting) break;
                sendKey(ZOOM, false);
                next(40);
                break;
            case 9:
                problems(modules.zoomReleased());
                next(0);
                break;
            case 10:
                if (shooting) break;
                if (!menu.next()) {
                    wait = 4;
                    break;
                }
                problems(menu.problems);
                if (quick) {
                    finish("OK");
                    break;
                }
                Object server = first(get(mc, "singleplayerServer"), get(mc, "field_71437_Z"));
                invoke(server, new String[]{"setUsesAuthentication", "func_71229_d"}, new Class<?>[]{boolean.class}, false);
                Object network = invoke(server, new String[]{"getConnection", "func_147137_ag"}, new Class<?>[0]);
                invoke(network, new String[]{"startTcpServerListener", "func_151265_a"},
                        new Class<?>[]{InetAddress.class, int.class}, InetAddress.getByName("127.0.0.1"), PORT);
                flag("hosting");
                next(0);
                break;
            case 11:
                if (hasFlag("joined")) next(0);
                break;
            case 12:
                // Face to face in the sky, both with CeroClient.
                if (screen != null) {
                    click(screen, "Respawn");
                    break;
                }
                int x = (int) Math.floor(CeroApi.game().x()), z = (int) Math.floor(CeroApi.game().z());
                String turn = CeroApi.minecraftVersion().equals("1.7.10") ? "" : " 0 0";
                command("time set 6000", "setblock " + x + " 199 " + z + " minecraft:stone", "setblock " + x + " 199 " + (z + 3) + " minecraft:stone",
                        "tp Cerohost " + (x + 0.5) + " 201 " + (z + 0.5) + turn, "tp Cerojoin " + (x + 0.5) + " 201 " + (z + 3.5) + turn);
                next(60);
                break;
            case 13:
                holdTab(true);
                next(20);
                break;
            case 14:
                bothUseClient(); // the names were on the screen: the game knows about whom it asks
                next(5);
                break;
            case 15:
                screenshot("logo");
                next(0);
                break;
            case 16:
                if (shooting) break;
                holdTab(false);
                next(5);
                break;
            case 17:
                if (screen == null) pause(); else click(screen, "Save and Quit to Title", "Respawn");
                if (count("WorldLeave") > 0) next(20);
                break;
            default:
                if (title) finish("OK");
        }
    }

    // --- Invitation to a world ---

    private static final String BRUNO = "11111111-1111-4111-1111-111111111111";
    private static final Hands hands = new Hands();
    private static final List<String> sent = java.util.Collections.synchronizedList(new ArrayList<>());
    private static int serverTicks;

    /** Takes the place of the launcher, with one friend. */
    private static void fakeLauncher() throws Exception {
        Class<?> link = Class.forName("fr.cerostudio.core.social.Social$Link", true, gameLoader);
        Object fake = java.lang.reflect.Proxy.newProxyInstance(gameLoader, new Class<?>[]{link}, (proxy, method, args) -> {
            if (method.getName().equals("isConnected")) return true;
            if (method.getName().equals("send")) sent.add((String) args[0]);
            return null;
        });
        Class.forName("fr.cerostudio.core.social.Social", true, gameLoader).getMethod("connect", link).invoke(null, fake);
        hands.launcher("{\"type\":\"friends\",\"reachable\":true,\"loaded\":true,\"friends\":["
                + "{\"uuid\":\"" + BRUNO + "\",\"name\":\"Bruno\",\"status\":\"ingame\",\"unread\":0}]}");
    }

    /** Opens the conversation, then uses the button of the world. True at the end. */
    private static boolean useWorldButton(int part, String picture) throws Exception {
        String[] ids = {"page:friends", "friend:" + BRUNO, "world"};
        if (part == 0) {
            pressKey(MenuCheck.MENU);
        } else if (part <= 6) {
            int[] center = hands.find(ids[(part - 1) / 2]);
            if (center == null) report.println("PROBLEM world: " + ids[(part - 1) / 2] + " not found");
            else if (part % 2 == 1) hands.move(center[0], center[1]);
            else {
                hands.press(true);
                hands.press(false);
            }
        } else if (part == 7) {
            screenshot(picture);
        }
        return part >= 7;
    }

    private static String lastSent(String type) {
        for (int i = sent.size() - 1; i >= 0; i--) if (sent.get(i).contains("\"type\":\"" + type + "\"")) return sent.get(i);
        return null;
    }

    private static int ticks() {
        Object server = first(get(mc, "singleplayerServer"), get(mc, "field_71437_Z"));
        return (Integer) first(get(server, "tickCount"), get(server, "field_71315_w"));
    }

    private static void invite(Object screen, boolean title) throws Exception {
        if (shooting) return;
        if (step == 0) {
            if (count("WorldJoin") == 0) click(screen, "Create New World", "Singleplayer");
            else next(40);
        } else if (step == 1) {
            if (screen != null) return;
            fakeLauncher();
            next(20);
        } else if (step < 10) {
            useWorldButton(step - 2, "world-invite");
            next(10);
        } else if (step == 10) {
            String request = lastSent("invite");
            if (request == null) {
                finish("FAIL nothing asked to the launcher");
                return;
            }
            try (PrintStream out = new PrintStream(new File(shared, "port.tmp"))) {
                out.print(request.replaceAll(".*\"port\":(\\d+).*", "$1"));
            }
            new File(shared, "port.tmp").renameTo(new File(shared, "port"));
            hands.launcher("{\"type\":\"invited\",\"uuid\":\"" + BRUNO + "\",\"error\":\"\"}");
            pressKey(MenuCheck.ESCAPE);
            next(10);
        } else if (step == 11) {
            if (screen == null) {
                pause();
                return;
            }
            serverTicks = ticks();
            next(40);
        } else if (step == 12) {
            if (ticks() - serverTicks < 20) report.println("PROBLEM world: frozen by the pause menu, " + (ticks() - serverTicks) + " ticks");
            next(0);
        } else if (step == 13) {
            if (hasFlag("visited")) next(0);
        } else if (count("WorldLeave") == 0) {
            click(screen, "Save and Quit to Title", "Respawn");
        } else if (title) {
            if (lastSent("world_closed") == null) report.println("PROBLEM world: the launcher does not know that it is closed");
            finish("OK");
        }
    }

    private static void visit(Object screen, boolean title) throws Exception {
        if (shooting) return;
        if (step == 0) {
            if (!title) return;
            fakeLauncher();
            hands.launcher("{\"type\":\"invitation\",\"uuid\":\"" + BRUNO + "\",\"name\":\"Bruno\",\"version\":\"" + CeroApi.minecraftVersion() + "\"}");
            next(20);
        } else if (step == 1) {
            pressKey(MenuCheck.MENU);
            next(10);
        } else if (step == 2) {
            screenshot("world-notice");
            next(0);
        } else if (step < 11) {
            if (step > 3) useWorldButton(step - 3, "world-join");
            next(10);
        } else if (step == 11) {
            if (lastSent("join") == null) {
                finish("FAIL nothing asked to the launcher");
                return;
            }
            String address = new String(java.nio.file.Files.readAllBytes(new File(shared, "address").toPath()), "UTF-8");
            hands.launcher("{\"type\":\"connect\",\"uuid\":\"" + BRUNO + "\",\"address\":\"" + address + "\"}");
            next(0);
        } else if (hasFlag("arrived")) {
            finish("OK");
        }
    }

    // --- Player of 1.7.10 ---

    /** Name of the picture, camera (0: first person, 1: from behind, 2: from the front), skin if there is one. */
    private static final String[][] VIEWS = {
            {"player-game-back", "1"}, {"player-back", "1"}, {"player-game-front", "2"}, {"player-front", "2"},
            {"player-game-hand", "0"}, {"player-hand", "0"},
            {"player-game-hurt", "2"}, {"player-hurt", "2"}, {"player-wide-hurt", "2", "wide"},
            {"player-wide-front", "2", "wide"}, {"player-wide-back", "1", "wide"}, {"player-wide-hand", "0", "wide"},
            {"player-slim-front", "2", "slim"}, {"player-slim-back", "1", "slim"}, {"player-slim-hand", "0", "slim"},
            {"player-cape", "1", "slim"}};
    private static Object playerRenderer;

    private static void player(Object screen) throws Exception {
        if (shooting) return;
        Class<?> hooks = Class.forName("fr.cerostudio.core.game.GameHooks", true, gameLoader);
        Field renderer = hooks.getDeclaredField("playerRenderer");
        renderer.setAccessible(true);
        Object self = get(mc, "field_71439_g");
        Object options = get(mc, "field_71474_y");
        int part = step - 3;
        if (step == 0) {
            if (count("WorldJoin") == 0) click(screen, "Create New World", "Singleplayer");
            else next(40);
        } else if (step == 1) {
            if (screen != null) return;
            int x = (int) Math.floor(CeroApi.game().x()), z = (int) Math.floor(CeroApi.game().z());
            command("difficulty peaceful", "gamemode 1 Cerohost", "gamemode 1 Ceroplayer", "time set 6000",
                    "setblock " + x + " 199 " + z + " minecraft:stone", "tp Ceroplayer " + (x + 0.5) + " 200 " + (z + 0.5));
            next(60);
        } else if (step == 2) {
            // Any screen stops the time: two pictures have the same pose.
            Object still = Class.forName("net.minecraft.client.gui.GuiScreen", true, gameLoader).getConstructor().newInstance();
            invoke(mc, new String[]{"func_147108_a"}, new Class<?>[]{still.getClass()}, still);
            playerRenderer = renderer.get(null);
            if (playerRenderer == null) report.println("PROBLEM player: its renderer is unknown");
            set(options, "field_74334_X", 40f);
            set(self, "field_70125_A", 12f);
            set(self, "field_70127_C", 12f);
            next(20);
        } else if (part / 3 < VIEWS.length) {
            String[] view = VIEWS[part / 3];
            if (part % 3 == 0) {
                set(options, "field_74319_N", view[1].equals("0") ? false : true);
                set(options, "field_74320_O", Integer.parseInt(view[1]));
                renderer.set(null, view[0].contains("-game-") ? null : playerRenderer);
                if (view.length > 2) wear(self, view[2]);
                if (view[0].equals("player-cape")) wearCape("ceroclient");
                boolean hurt = view[0].endsWith("-hurt"); // drawn a second time in red, and sneaking
                set(self, "field_70737_aN", hurt ? 8 : 0);
                invoke(self, new String[]{"func_70095_a"}, new Class<?>[]{boolean.class}, hurt);
                next(10);
            } else if (part % 3 == 1) {
                screenshot(view[0]);
                next(0);
            } else {
                if (view.length == 2 && !view[0].contains("-game-")) {
                    int different = different(view[0], view[0].replace("player-", "player-game-"));
                    report.println("DIFFERENT " + view[0] + " " + different);
                    // The game sometimes draws its red over an arm with holes: about 1700 pixels of 40000.
                    if (different > (view[0].equals("player-hurt") ? 3000 : 0)) report.println("PROBLEM " + view[0] + ": " + different + " pixels are not like the game");
                }
                next(0);
            }
        } else if (part - 3 * VIEWS.length < WORN_STEPS) {
            worn(options, part - 3 * VIEWS.length);
        } else {
            Object model = get(playerRenderer, "field_77109_a");
            renderer.set(null, null);
            double game = drawingTime(model, self);
            renderer.set(null, playerRenderer);
            report.println(String.format("COST of a player: %.1f us, %.1f us for the game", drawingTime(model, self), game));
            finish("OK");
        }
    }

    /** In microseconds. The next frame erases what it draws. */
    private static double drawingTime(Object model, Object self) throws Exception {
        Method draw = find(model.getClass(), "func_78088_a", Class.forName("net.minecraft.entity.Entity", true, gameLoader),
                float.class, float.class, float.class, float.class, float.class, float.class);
        long start = 0;
        for (int i = 0; i < 30000; i++) {
            if (i == 20000) start = System.nanoTime(); // the first ones are slower, until Java compiles them
            draw.invoke(model, self, 0f, 0f, 0f, 0f, 0f, 1 / 16f);
        }
        return (System.nanoTime() - start) / 10000 / 1000.0;
    }

    /** Through the game, which finds the image in its cache instead of the servers of Mojang. */
    private static void wear(Object self, String shape) throws Exception {
        Object skins = call(mc, "func_152342_ad");
        File file = new File((File) get(skins, "field_152796_d"), "ce/cero" + shape);
        file.getParentFile().mkdirs();
        java.nio.file.Files.copy(new File(shared, shape + ".png").toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Class<?> texture = Class.forName("com.mojang.authlib.minecraft.MinecraftProfileTexture", true, gameLoader);
        Class<?> type = Class.forName("com.mojang.authlib.minecraft.MinecraftProfileTexture$Type", true, gameLoader);
        Object sent = texture.getConstructor(String.class, java.util.Map.class).newInstance("http://127.0.0.1:1/cero" + shape,
                shape.equals("slim") ? java.util.Collections.singletonMap("model", "slim") : null);
        invoke(skins, new String[]{"func_152789_a"}, new Class<?>[]{texture, type,
                Class.forName("net.minecraft.client.resources.SkinManager$SkinAvailableCallback", true, gameLoader)}, sent, type.getField("SKIN").get(null), self);
    }

    /** Only around the player: the rest of the interface moves. The light of the sky goes on changing a little. */
    private static int different(String one, String other) throws Exception {
        java.awt.image.BufferedImage a = javax.imageio.ImageIO.read(new File(shared, one + ".png"));
        java.awt.image.BufferedImage b = javax.imageio.ImageIO.read(new File(shared, other + ".png"));
        int count = 0;
        for (int y = 240; y < 630; y++) {
            for (int x = 500; x < 1060; x++) {
                java.awt.Color c = new java.awt.Color(a.getRGB(x, y)), d = new java.awt.Color(b.getRGB(x, y));
                if (Math.abs(c.getRed() - d.getRed()) + Math.abs(c.getGreen() - d.getGreen()) + Math.abs(c.getBlue() - d.getBlue()) > 30) count++;
            }
        }
        return count;
    }

    // --- Shape of the player, from 1.8 ---

    private static void shape(Object screen) throws Exception {
        if (shooting) return;
        Object options = first(get(mc, "options"), get(mc, "field_71474_y"));
        if (step == 0) {
            if (count("WorldJoin") == 0) click(screen, "Create New World", "Singleplayer");
            else next(40);
        } else if (step == 1) {
            if (screen != null) return;
            int x = (int) Math.floor(CeroApi.game().x()), z = (int) Math.floor(CeroApi.game().z());
            command("time set 6000", "setblock " + x + " 199 " + z + " minecraft:stone", "tp Ceroplayer " + (x + 0.5) + " 200 " + (z + 0.5) + " 0 10");
            next(60);
        } else if (step == 2) {
            if (java.util.Arrays.asList("1.8.9", "1.12.2", "1.21.11").contains(CeroApi.minecraftVersion())) {
                Field shape = Class.forName("fr.cerostudio.core.game.GameHooks", true, gameLoader).getDeclaredField("playerShape");
                shape.setAccessible(true);
                if (shape.get(null) == null) report.println("PROBLEM player: still the one of the game");
                compareShapes(false);
                compareShapes(true);
            }
            look(options, 2);
            next(20);
        } else if (step == 3) {
            screenshot("player-front");
            next(0);
        } else if (step == 4) {
            look(options, 1);
            wearCape("ceroclient");
            next(20);
        } else if (step == 5) {
            screenshot("player-cape");
            next(0);
        } else if (step == 6) {
            checkCape();
            next(0);
        } else if (step < 7 + WORN_STEPS) {
            worn(options, step - 7);
        } else if (step == 7 + WORN_STEPS) {
            if (CeroApi.minecraftVersion().equals("1.8.9")) {
                finish("OK");
                return;
            }
            boolean replace = CeroApi.minecraftVersion().matches("1\\.1[2456]\\..*");
            command(replace ? "replaceitem entity Ceroplayer " + (isOld() ? "slot." : "") + "armor.chest minecraft:elytra" : "item replace entity Ceroplayer armor.chest with minecraft:elytra");
            next(20);
        } else if (step == 8 + WORN_STEPS) {
            screenshot("player-elytra");
            next(0);
        } else {
            finish("OK");
        }
    }

    // --- What is chosen in the menu while the game runs ---

    private static final int WORN_STEPS = 8;

    /** A magenta skin with slim arms and a green cape, then no cape, then a skin with wide arms. */
    private static void worn(Object options, int at) throws Exception {
        switch (at) {
            case 0:
                look(options, 1);
                receive("{\"type\":\"worn_skin\",\"slim\":true,\"data\":\"" + plain(64, 0xFFFF00FF) + "\"}");
                receive("{\"type\":\"worn_cape\",\"id\":\"1a-1\",\"data\":\"" + plain(32, 0xFF00FF00) + "\"}");
                next(20);
                break;
            case 1: screenshot("player-worn-back"); next(0); break;
            case 2:
                expectColors("player-worn-back", true, true);
                look(options, 2);
                next(20);
                break;
            case 3: screenshot("player-worn-front"); next(0); break;
            case 4:
                expectColors("player-worn-front", true, false);
                look(options, 1);
                receive("{\"type\":\"worn_cape\",\"id\":\"\"}");
                receive("{\"type\":\"worn_skin\",\"slim\":false,\"data\":\"" + plain(32, 0xFFFF00FF) + "\"}"); // the old format
                next(20);
                break;
            case 5: screenshot("player-worn-none"); next(0); break;
            case 6:
                expectColors("player-worn-none", true, false);
                // Both from behind: 14 pixels of a skin, then 16.
                int slim = across("player-worn-back"), wide = across("player-worn-none");
                report.println("ARMS " + slim + " " + wide);
                if (wide < slim * 1.06) report.println("PROBLEM player: the width of the arms does not change");
                next(0);
                break;
            default: next(0);
        }
    }

    private static void receive(String message) throws Exception {
        Class.forName("fr.cerostudio.core.social.Social", true, gameLoader).getMethod("receive", String.class).invoke(null, message);
    }

    private static String plain(int height, int color) throws Exception {
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(64, height, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        for (int i = 0; i < 64 * height; i++) image.setRGB(i % 64, i / 64, color);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image, "png", out);
        return java.util.Base64.getEncoder().encodeToString(out.toByteArray());
    }

    /** Pixels of the skin, then of the cape. */
    private static int[] colors(String name) throws Exception {
        java.awt.image.BufferedImage picture = javax.imageio.ImageIO.read(new File(shared, name + ".png"));
        int[] count = new int[2];
        for (int y = 0; y < picture.getHeight(); y++) {
            for (int x = 0; x < picture.getWidth(); x++) {
                java.awt.Color c = new java.awt.Color(picture.getRGB(x, y));
                if (c.getRed() > 70 && c.getBlue() > 70 && c.getGreen() * 3 < c.getRed()) count[0]++;
                if (c.getGreen() > 90 && c.getRed() * 4 < c.getGreen() && c.getBlue() * 4 < c.getGreen()) count[1]++;
            }
        }
        return count;
    }

    /** Width of the player, in pixels of the screen. */
    private static int across(String name) throws Exception {
        java.awt.image.BufferedImage picture = javax.imageio.ImageIO.read(new File(shared, name + ".png"));
        int left = picture.getWidth(), right = 0;
        for (int y = 240; y < 630; y++) {
            for (int x = 500; x < 1060; x++) {
                java.awt.Color c = new java.awt.Color(picture.getRGB(x, y));
                if (c.getRed() <= 70 || c.getBlue() <= 70 || c.getGreen() * 3 >= c.getRed()) continue;
                left = Math.min(left, x);
                right = Math.max(right, x + 1);
            }
        }
        return right - left;
    }

    private static void expectColors(String name, boolean skin, boolean cape) throws Exception {
        int[] count = colors(name);
        report.println("WORN " + name + " " + count[0] + " " + count[1]);
        if (skin != count[0] > 2000 || cape != count[1] > 1000) report.println("PROBLEM " + name + ": skin " + count[0] + ", cape " + count[1]);
    }

    // --- Screens of the game ---

    private static final int[] KEY_E = {18, 69, 8};

    private static void screens(Object screen) throws Exception {
        if (shooting) return;
        String name = screen == null ? "" : screen.getClass().getSimpleName();
        switch (step) {
            case 0:
                if (screen == null) break;
                click(screen, "Options...");
                next(5);
                break;
            case 1:
                pointAt(screen, "Language...");
                next(5);
                break;
            case 2:
                screenshot("all-options");
                next(0);
                break;
            case 3:
                pressKey(MenuCheck.ESCAPE);
                next(5);
                break;
            case 4:
                if (count("WorldJoin") == 0) click(screen, "Create New World", "Singleplayer");
                else next(40);
                break;
            case 5:
                if (screen != null) break;
                List<String> commands = new ArrayList<>(Arrays.asList("time set 6000", (isOld() ? "gamemode 0 " : "gamemode survival ") + "Ceroscreens"));
                for (String item : new String[]{"cobblestone 40", "stone 3", "diamond_sword 1", "torch 12"}) commands.add("give Ceroscreens minecraft:" + item);
                if (!isOld() || CeroApi.minecraftVersion().equals("1.12.2")) {
                    commands.add(CeroApi.minecraftVersion().matches("1\\.1[2456]\\..*")
                            ? "replaceitem entity Ceroscreens " + (isOld() ? "slot." : "") + "weapon.offhand minecraft:torch 5"
                            : "item replace entity Ceroscreens weapon.offhand with minecraft:torch 5");
                }
                command(commands.toArray(new String[0]));
                next(40);
                break;
            case 6:
                hands.scroll(-1);
                next(20);
                break;
            case 7:
                screenshot("all-hotbar");
                next(0);
                break;
            case 8:
                CeroApi.modules().get("hotbar").setEnabled(false);
                next(5);
                break;
            case 9:
                screenshot("all-hotbar-game");
                next(0);
                break;
            case 10:
                CeroApi.modules().get("hotbar").setEnabled(true);
                pressKey(KEY_E);
                next(10);
                break;
            case 11:
                if (!name.contains("Inventory")) report.println("PROBLEM inventory: not opened, screen " + name);
                screenshot("all-inventory");
                next(0);
                break;
            case 12:
                pressKey(MenuCheck.ESCAPE);
                next(5);
                break;
            case 13:
                pause();
                next(10);
                break;
            case 14:
                screenshot("all-pause");
                next(0);
                break;
            default:
                Class<?> hooks = Class.forName("fr.cerostudio.core.game.GameHooks", true, gameLoader);
                Field failed = hooks.getDeclaredField("FAILED");
                failed.setAccessible(true);
                if (!((Collection<?>) failed.get(null)).isEmpty()) report.println("PROBLEM hooks turned off: " + failed.get(null));
                finish("OK");
        }
    }

    private static void pointAt(Object screen, String label) throws Exception {
        List<Object> widgets = new ArrayList<>();
        collect(screen, widgets, new IdentityHashMap<>());
        for (Object widget : widgets) {
            if (!label.equals(text(widget))) continue;
            moveMouse((Integer) first(get(widget, "x"), get(widget, "field_146128_h")) + 10, (Integer) first(get(widget, "y"), get(widget, "field_146129_i")) + 10);
            return;
        }
        report.println("PROBLEM no button " + label);
    }

    // --- Modules that read the game ---

    private static void modules(Object screen) throws Exception {
        if (shooting) return;
        GameApi game = CeroApi.game();
        String me = "Ceromodules";
        String version = CeroApi.minecraftVersion();
        int x = (int) Math.floor(game.x()), z = (int) Math.floor(game.z());
        switch (step) {
            case 0:
                if (count("WorldJoin") == 0) click(screen, "Create New World", "Singleplayer");
                else next(40);
                break;
            case 1:
                if (screen != null) break;
                for (Module module : CeroApi.modules().all()) module.setEnabled(true);
                List<String> commands = new ArrayList<>(Arrays.asList("difficulty peaceful", "time set 30000"));
                for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 4; dz++) commands.add("setblock " + (x + dx) + " 199 " + (z + dz) + " minecraft:stone");
                commands.add("setblock " + x + " 199 " + z + (isOld() ? " minecraft:wool 1" : " minecraft:orange_wool"));
                commands.add("tp " + me + " " + (x + 0.5) + " 200 " + (z + 0.5));
                command(commands.toArray(new String[0]));
                next(40);
                break;
            case 2:
                turn(0, 90);
                // In 1.7.10, what is given falls at the feet of the player.
                command("give " + me + " minecraft:cobblestone 40", "give " + me + " minecraft:cobblestone 40",
                        version.equals("1.7.10") ? "effect " + me + " 1 600 1" : (isOld() ? "effect " : "effect give ") + me + " minecraft:speed 600 1");
                if (!version.equals("1.7.10")) {
                    command(version.matches("1\\.(8|12|14|15|16)\\..*") ? "replaceitem entity " + me + " " + (isOld() ? "slot." : "") + "armor.chest minecraft:diamond_chestplate"
                            : "item replace entity " + me + " armor.chest with minecraft:diamond_chestplate");
                }
                next(50);
                break;
            case 3:
                TargetInfo block = game.target();
                if (block == null || block.getKind() != TargetInfo.Kind.BLOCK || !block.getName().equals("Orange Wool") || Math.abs(block.getDistance() - 1.62) > 0.02) {
                    report.println("PROBLEM target: " + (block == null ? null : block.getName() + " at " + block.getDistance()));
                }
                if (game.heldItemTotal() != 80) report.println("PROBLEM held items: " + game.heldItemTotal());
                if (game.worldTime() < 30000 || game.worldTime() > 31000) report.println("PROBLEM time of the world: " + game.worldTime());
                if (game.saturation() < 0.5 || game.saturation() > 20) report.println("PROBLEM saturation: " + game.saturation());
                report.println("BIOME " + game.biome());
                if (game.biome().isEmpty() || game.biome().contains(".")) report.println("PROBLEM biome: " + game.biome());
                if (block != null && block.getItem() == null) report.println("PROBLEM the block has no item");
                if (!game.isFirstPerson()) report.println("PROBLEM not in first person");
                if (crosshairs == 0) report.println("PROBLEM the crosshair of the game does not ask");
                Object options = first(get(mc, "options"), get(mc, "field_71474_y"));
                look(options, 1);
                if (game.isFirstPerson()) report.println("PROBLEM still in first person from behind");
                look(options, 0);
                next(5);
                break;
            case 4:
                screenshot("all-block");
                next(0);
                break;
            case 5:
                command("summon " + (version.equals("1.7.10") || version.equals("1.8.9") ? "Pig " : "minecraft:pig ") + (x + 0.5) + " 200 " + (z + 2.5) + " {NoAI:1b}");
                turn(0, 32);
                game.setDown(GameKey.SNEAK, true);
                next(10);
                break;
            case 6:
                game.setDown(GameKey.SNEAK, false);
                next(5);
                break;
            case 7:
                if (!game.isDown(GameKey.SNEAK)) report.println("PROBLEM sneak: stops when the key is released");
                TargetInfo pig = game.target();
                if (pig == null || !pig.getName().equals("Pig")) report.println("PROBLEM target: " + (pig == null ? null : pig.getName()) + " instead of the pig");
                Hands hands = new Hands();
                hands.press(true);
                hands.press(false);
                next(10);
                break;
            case 8:
                Object combo = get(CeroApi.modules().get("combo"), "count"), reach = get(CeroApi.modules().get("reach"), "distance");
                if (!Integer.valueOf(1).equals(combo)) report.println("PROBLEM combo: " + combo);
                if (reach == null || (Double) reach < 1 || (Double) reach > 3) report.println("PROBLEM reach: " + reach);
                screenshot("all-pig");
                next(0);
                break;
            case 9:
                if (version.equals("1.7.10")) {
                    step = 11; // no command gives an effect to a pig
                    next(0);
                    return;
                }
                command(isOld() ? "effect @e[type=" + (version.equals("1.8.9") ? "Pig" : "minecraft:pig") + "] 14 60 0" : "effect give @e[type=minecraft:pig] minecraft:invisibility 60 0");
                next(10);
                break;
            case 10:
                if (game.target() != null && game.target().getKind() == TargetInfo.Kind.ENTITY) report.println("PROBLEM an invisible entity is shown");
                next(100); // the notifications of the game hide the effects
                break;
            case 11:
                screenshot("all-effects");
                next(0);
                break;
            case 12:
                boolean asks = !version.equals("1.7.10") && !version.equals("1.8.9"); // their HUD has no effects
                if (asks != effectsAsked > 0) report.println("PROBLEM the effects of the game ask: " + effectsAsked);
                ModuleCheck.setting("effects", "style").load("list");
                command("gamemode " + (isOld() ? "0" : "survival") + " " + me, "give " + me + " minecraft:bread 1");
                next(40);
                break;
            case 13:
                Object self = first(get(mc, "player"), get(mc, "field_71439_g"));
                Object inventory = first(get(self, "inventory"), get(self, "field_71071_by"));
                set(inventory, isOld() ? "field_70461_c" : "selected", 2);
                next(10);
                break;
            case 14:
                // Each time: in peaceful, the hunger bar fills by itself.
                Object eater = first(get(mc, "player"), get(mc, "field_71439_g"));
                Object food = invoke(eater, new String[]{"getFoodData", "func_71024_bL"}, new Class<?>[0]);
                set(food, isOld() ? "field_75127_a" : "foodLevel", 11);
                set(food, isOld() ? "field_75125_b" : "saturationLevel", 5f);
                if (game.hunger() != 11 || !game.showsHunger()) report.println("PROBLEM hunger: " + game.hunger() + ", shown: " + game.showsHunger());
                if (game.heldFood() == null || game.heldFood().getHunger() != 5 || Math.abs(game.heldFood().getSaturation() - 6) > 0.01) {
                    report.println("PROBLEM held food: " + (game.heldFood() == null ? null : game.heldFood().getHunger() + " " + game.heldFood().getSaturation()));
                }
                if (System.currentTimeMillis() % 1400 < 550 || System.currentTimeMillis() % 1400 > 850) break; // when it flashes
                screenshot("all-food");
                next(0);
                break;
            case 15:
                int gold = 0;
                java.awt.image.BufferedImage picture = javax.imageio.ImageIO.read(new File(shared, "all-food.png"));
                for (int py = picture.getHeight() / 2; py < picture.getHeight(); py++) {
                    for (int px = picture.getWidth() / 2; px < picture.getWidth(); px++) {
                        int rgb = picture.getRGB(px, py) & 0xFFFFFF;
                        if (rgb == 0xFFC83D) gold++;
                    }
                }
                report.println("SATURATION " + gold);
                if (gold < 100) report.println("PROBLEM saturation: its outline is not on the hunger bar, " + gold);
                next(0);
                break;
            default:
                finish("OK");
        }
    }

    private static void turn(float yaw, float pitch) throws Exception {
        Object player = first(get(mc, "player"), get(mc, "field_71439_g"));
        set(player, isOld() ? "field_70177_z" : "yRot", yaw);
        set(player, isOld() ? "field_70125_A" : "xRot", pitch);
    }

    /** @param view 0: first person, 1: from behind, 2: from the front */
    private static void look(Object options, int view) throws Exception {
        if (isOld()) {
            set(options, "field_74320_O", view);
        } else if (get(options, "thirdPersonView") != null) { // up to 1.15.2
            set(options, "thirdPersonView", view);
        } else {
            Class<?> camera = Class.forName("net.minecraft.client.CameraType", true, gameLoader);
            invoke(options, new String[]{"setCameraType"}, new Class<?>[]{camera}, camera.getField(view == 0 ? "FIRST_PERSON" : view == 1 ? "THIRD_PERSON_BACK" : "THIRD_PERSON_FRONT").get(null));
        }
    }

    /** The purple of the logo is in the middle of the picture. */
    private static void checkCape() throws Exception {
        java.awt.image.BufferedImage picture = javax.imageio.ImageIO.read(new File(shared, "player-cape.png"));
        int purple = 0;
        for (int y = 380; y < 520; y++) {
            for (int x = 600; x < 680; x++) {
                java.awt.Color c = new java.awt.Color(picture.getRGB(x, y));
                if (c.getBlue() > 90 && c.getGreen() < 45 && c.getRed() > 40 && c.getRed() < c.getBlue()) purple++;
            }
        }
        report.println("PURPLE " + purple);
        if (purple < 100) report.println("PROBLEM player: the cape is not on the picture");
    }

    /** As if the launcher had answered. */
    private static void wearCape(String cape) throws Exception {
        Class.forName("fr.cerostudio.core.social.Social", true, gameLoader).getMethod("receive", String.class).invoke(null,
                "{\"type\":\"players\",\"asked\":[\"Ceroplayer\"],\"players\":[\"Ceroplayer\"],\"capes\":{" + (cape == null ? "" : "\"Ceroplayer\":\"" + cape + "\"") + "}}");
    }

    private static final String[] LEGACY_PARTS = {"field_78116_c", "field_178720_f", "field_78115_e", "field_178730_v", "field_178723_h", "field_178732_b",
            "field_178724_i", "field_178734_a", "field_178721_j", "field_178731_d", "field_178722_k", "field_178733_c"};
    private static final String[] MODERN_PARTS = {"head", "hat", "body", "jacket", "rightArm", "rightSleeve", "leftArm", "leftSleeve",
            "rightLeg", "rightPants", "leftLeg", "leftPants"};

    /** Our faces, against those of a model that the game has just made. */
    private static void compareShapes(boolean slim) throws Exception {
        Object ours, game;
        if (isOld()) {
            Object renderers = get(call(mc, "func_175598_ae"), "field_178636_l");
            ours = get(((java.util.Map<?, ?>) renderers).get(slim ? "slim" : "default"), "field_77045_g");
            game = ours.getClass().getConstructor(float.class, boolean.class).newInstance(0f, slim);
        } else {
            Object found = null;
            for (java.util.Map.Entry<?, ?> entry : ((java.util.Map<?, ?>) get(call(mc, "getEntityRenderDispatcher"), "playerRenderers")).entrySet()) {
                if (entry.getKey().toString().equalsIgnoreCase("slim") == slim) found = entry.getValue();
            }
            ours = get(found, "model");
            Class<?> deformation = Class.forName("net.minecraft.client.model.geom.builders.CubeDeformation", true, gameLoader);
            Object mesh = ours.getClass().getMethod("createMesh", deformation, boolean.class).invoke(null, deformation.getField("NONE").get(null), slim);
            Object root = call(Class.forName("net.minecraft.client.model.geom.builders.LayerDefinition", true, gameLoader)
                    .getMethod("create", mesh.getClass(), int.class, int.class).invoke(null, mesh, 64, 64), "bakeRoot");
            game = ours.getClass().getConstructor(root.getClass(), boolean.class).newInstance(root, slim);
        }
        int faces = 0;
        for (String part : isOld() ? LEGACY_PARTS : MODERN_PARTS) {
            List<List<String>> a = faces(get(ours, part)), b = faces(get(game, part));
            for (List<String> face : a) {
                boolean same = false;
                for (List<String> other : b) {
                    // The same corners in the same turn, wherever it starts.
                    for (int i = 0; i < 4; i++) {
                        List<String> turned = new ArrayList<>(other);
                        java.util.Collections.rotate(turned.subList(0, 4), i);
                        same |= turned.equals(face);
                    }
                }
                if (same) faces++;
                else report.println("PROBLEM player " + part + (slim ? " slim" : "") + ": " + face + " is not in " + b);
            }
        }
        report.println("SAME " + faces + (slim ? " slim" : " wide"));
        if (faces != 72) report.println("PROBLEM player: " + faces + " faces like the game instead of 72");
    }

    /** For each face, its corners then its direction. */
    private static List<List<String>> faces(Object part) throws Exception {
        List<List<String>> all = new ArrayList<>();
        for (Object box : (List<?>) first(get(part, "cubes"), get(part, "field_78804_l"))) {
            for (Object face : (Object[]) first(get(box, "polygons"), get(box, "field_78254_i"))) {
                List<String> corners = new ArrayList<>();
                for (Object corner : (Object[]) first(get(face, "vertices"), get(face, "field_78239_a"))) {
                    Object place = get(corner, "field_78243_a");
                    corners.add(place == null
                            ? numbers(get(corner, "x"), get(corner, "y"), get(corner, "z"), get(corner, "u"), get(corner, "v"))
                            : numbers(get(place, "field_72450_a"), get(place, "field_72448_b"), get(place, "field_72449_c"), get(corner, "field_78241_b"), get(corner, "field_78242_c")));
                }
                Object normal = get(face, "normal");
                if (normal != null) corners.add(numbers(get(normal, "x"), get(normal, "y"), get(normal, "z")));
                all.add(corners);
            }
        }
        return all;
    }

    private static String numbers(Object... values) {
        StringBuilder text = new StringBuilder();
        for (Object value : values) text.append(Math.round(((Number) value).doubleValue() * 10000)).append(' ');
        return text.toString();
    }

    /** Our title screen, and the menu opened from it. */
    private static void checkTitle(Object screen) throws Exception {
        if (shooting) return;
        switch (titleStep++) {
            case 0:
                showPlayer();
                pointAtIcon(screen);
                wait = 130;
                break;
            case 1:
                screenshot("title");
                break;
            case 2:
                pressKey(MenuCheck.MENU);
                wait = 0;
                titleWait = 30;
                break;
            default:
        }
    }

    /** What the launcher sends: the player at the right of the buttons, here the default one of the game. */
    private static void showPlayer() throws Exception {
        for (String path : new String[]{"entity/player/wide/steve.png", "entity/steve.png"}) {
            try (java.io.InputStream in = Probe.class.getClassLoader().getResourceAsStream("assets/minecraft/textures/" + path)) {
                if (in == null) continue;
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                for (int b = in.read(); b >= 0; b = in.read()) out.write(b);
                hands.launcher("{\"type\":\"player\",\"name\":\"Steve\",\"skin\":\"" + java.util.Base64.getEncoder().encodeToString(out.toByteArray()) + "\"}");
                return;
            }
        }
        report.println("PROBLEM title: no skin in the game");
    }

    /** Pictures of screens opened from the title: buttons, a long list, then the creation of a world. */
    private static boolean checkMenus(Object screen) throws Exception {
        if (shooting) return false;
        if (menuStep >= 6) {
            String name = screen == null ? "" : screen.getClass().getSimpleName();
            if (menuStep == 6 && (name.equals("CreateWorldScreen") || name.equals("GuiCreateWorld"))) {
                menuStep++;
                screenshot("create");
                return false;
            }
            return true;
        }
        switch (menuStep++) {
            case 0: click(screen, "Options..."); break;
            case 1: screenshot("options"); break;
            case 2: click(screen, "Language..."); break;
            case 3: screenshot("language"); break;
            default: pressKey(MenuCheck.ESCAPE);
        }
        return false;
    }

    /** The button of the friends if there is one, or the first icon: its name must appear. */
    private static void pointAtIcon(Object screen) throws Exception {
        List<Object> widgets = new ArrayList<>();
        collect(screen, widgets, new IdentityHashMap<>());
        Object icon = null;
        for (Object widget : widgets) {
            Object width = first(get(widget, "width"), get(widget, "field_146120_f"));
            if (width == null || !width.equals(first(get(widget, "height"), get(widget, "field_146121_g")))) continue;
            if (icon == null || widget.getClass().getSimpleName().equals("FriendsButton")) icon = widget;
        }
        if (icon == null) {
            report.println("PROBLEM title: no button with an icon");
            return;
        }
        moveMouse((Integer) first(get(icon, "x"), get(icon, "field_146128_h")) + 10, (Integer) first(get(icon, "y"), get(icon, "field_146129_i")) + 10);
    }

    private static void join(Object screen, boolean title) throws Exception {
        switch (step) {
            case 0:
                if (title && hasFlag("hosting")) next(0);
                break;
            case 1:
            case 4:
                int expected = step == 1 ? 1 : 2;
                if (count("ServerConnect") == expected) {
                    next(60);
                } else {
                    click(screen, "Join Server", "Direct Connection", "Direct Connect", "Multiplayer", "Back to Server List",
                            "Back to server list", "Proceed");
                }
                break;
            case 2:
                if (count("ServerDisconnect") == 0 && !CeroApi.modules().get("zoom").isBlocked()) report.println("PROBLEM zoom allowed despite the rule of the server");
                if (screen == null) pause(); else click(screen, "Disconnect");
                if (count("ServerDisconnect") == 1) next(40);
                break;
            case 3:
                if (CeroApi.modules().get("zoom").isBlocked()) report.println("PROBLEM zoom still forbidden outside of the server");
                next(0);
                break;
            case 5:
                flag("joined");
                next(0);
                break;
            default:
                if (count("ServerDisconnect") == 2) {
                    wait = 40;
                    if (step++ > 6) finish("OK");
                }
        }
    }

    private static void problems(List<String> found) {
        for (String problem : found) report.println("PROBLEM " + problem);
    }

    private static void next(int delay) {
        step++;
        wait = delay;
        report.println("STEP " + step + " tick=" + tick);
    }

    private static void finish(String result) {
        report.println("RESULT " + result + " ticks=" + tick);
        Runtime.getRuntime().halt(0);
    }

    private static int count(String event) {
        int n = 0;
        for (String e : events) if (e.split(" ")[0].equals(event)) n++;
        return n;
    }

    private static void flag(String name) throws Exception {
        new File(shared, name).createNewFile();
    }

    private static boolean hasFlag(String name) {
        return new File(shared, name).exists();
    }

    // --- Game access, with the Mojang names or the SRG names used up to 1.12.2 ---

    private static void findGame() throws Exception {
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            ClassLoader cl = t.getContextClassLoader();
            if (cl != null && cl.getClass().getName().endsWith("RemappingClassLoader")) gameLoader = cl;
        }
        Class<?> type = Class.forName("net.minecraft.client.Minecraft", false, gameLoader);
        for (String name : new String[]{"getInstance", "func_71410_x"}) {
            try {
                mc = type.getMethod(name).invoke(null);
            } catch (NoSuchMethodException ignored) {
                // other naming
            }
        }
    }

    private static Object screen() {
        return first(get(mc, "screen"), get(mc, "field_71462_r"), get(get(mc, "gui"), "screen"));
    }

    private static void pause() throws Exception {
        if (find(mc.getClass(), "pauseGame", boolean.class) != null) {
            invoke(mc, new String[]{"pauseGame"}, new Class<?>[]{boolean.class}, false);
        } else {
            invoke(mc, new String[]{"func_71385_j"}, new Class<?>[0]);
        }
    }

    private static boolean isOld() {
        return System.getProperty("java.class.path").contains("lwjgl-2") || find(mc.getClass(), "func_71410_x") != null;
    }

    private static void runCommands() throws Exception {
        String version = CeroApi.minecraftVersion();
        String p = GameCheck.PLAYER;
        List<String> commands = new ArrayList<>();
        commands.add("difficulty peaceful"); // a creeper once ended the test
        commands.add("say " + GameCheck.CHAT);
        commands.add("give " + p + " minecraft:diamond_pickaxe");
        if (version.equals("1.7.10")) {
            commands.add("effect " + p + " 1 600 1");
        } else {
            commands.add((isOld() ? "effect " : "effect give ") + p + " minecraft:speed 600 1");
            boolean replace = version.matches("1\\.(8|12|14|15|16)\\..*");
            for (String item : new String[]{"head minecraft:diamond_helmet", "legs minecraft:diamond_leggings"}) {
                String[] parts = item.split(" ");
                commands.add(replace ? "replaceitem entity " + p + " " + (isOld() ? "slot." : "") + "armor." + parts[0] + " " + parts[1]
                        : "item replace entity " + p + " armor." + parts[0] + " with " + parts[1]);
            }
        }
        command(commands.toArray(new String[0]));
    }

    private static void command(String... commands) throws Exception {
        Object server = first(get(mc, "singleplayerServer"), get(mc, "field_71437_Z"));
        if (isOld()) {
            Object manager = call(server, "func_71187_D");
            for (Method m : manager.getClass().getMethods()) {
                if (!m.getName().equals("func_71556_a")) continue;
                m.setAccessible(true);
                onServer(server, () -> {
                    try {
                        for (String command : commands) m.invoke(manager, server, command);
                    } catch (ReflectiveOperationException e) {
                        e.printStackTrace(report);
                    }
                });
                return;
            }
        }
        ((java.util.concurrent.Executor) server).execute(() -> {
            try {
                Object manager = call(server, "getCommands");
                Object source = call(server, "createCommandSourceStack");
                for (String command : commands) {
                    invoke(manager, new String[]{"performPrefixedCommand", "performCommand"},
                            new Class<?>[]{source.getClass(), String.class}, source, command);
                }
            } catch (Exception e) {
                e.printStackTrace(report);
            }
        });
    }

    /** Up to 1.12.2. From our thread, a command can change the world while the server reads it. */
    @SuppressWarnings("unchecked")
    private static void onServer(Object server, Runnable action) throws Exception {
        if (find(server.getClass(), "func_152344_a", Runnable.class) != null) {
            invoke(server, new String[]{"func_152344_a"}, new Class<?>[]{Runnable.class}, action);
            return;
        }
        // 1.7.10 has no queue, but calls these objects at each tick.
        Class<?> type = Class.forName("net.minecraft.server.gui.IUpdatePlayerListBox", true, gameLoader);
        java.util.concurrent.atomic.AtomicBoolean done = new java.util.concurrent.atomic.AtomicBoolean();
        Object once = java.lang.reflect.Proxy.newProxyInstance(gameLoader, new Class<?>[]{type}, (proxy, method, args) -> {
            if (method.getName().equals("func_73660_a") && !done.getAndSet(true)) action.run();
            return null;
        });
        ((List<Object>) get(server, "field_71322_p")).add(once);
    }

    /** K, middle click, then one notch up and down (see GameCheck.INPUT). */
    private static void sendInput() throws Exception {
        sendKey(KEY_K, true);
        sendKey(KEY_K, false);
        sendButton(2, 2);
        if (isOld()) {
            sendMouse(-1, false, 120);
            sendMouse(-1, false, -120);
            return;
        }
        for (double scroll : new double[]{1, -1}) {
            invoke(get(mc, "mouseHandler"), new String[]{"onScroll"}, new Class<?>[]{long.class, double.class, double.class}, 0L, 0d, scroll);
        }
    }

    // --- What a player does in the menu. Here the game also receives the events. ---

    private static final class Hands implements MenuCheck.Hands {
        @Override
        public void move(int x, int y) throws Exception {
            moveMouse(x, y);
        }

        @Override
        public void press(boolean down) throws Exception {
            if (isOld()) {
                sendMouse(0, down, 0);
            } else {
                Object mouse = get(mc, "mouseHandler");
                send(mouse, has(mouse, "onButton") ? "onButton" : "onPress", isSdl() ? 1 : 0, down ? 1 : 0, window());
            }
        }

        @Override
        public void scroll(int notches) throws Exception {
            for (int i = 0; i < Math.abs(notches); i++) {
                int way = Integer.signum(notches);
                if (isOld()) sendMouse(-1, false, 120 * way);
                else invoke(get(mc, "mouseHandler"), new String[]{"onScroll"}, new Class<?>[]{long.class, double.class, double.class}, window(), 0d, (double) way);
            }
        }

        @Override
        public void type(String text) throws Exception {
            for (char c : text.toCharArray()) typeChar(c);
        }

        @Override
        public void key(int[] codes) throws Exception {
            pressKey(codes);
        }

        @Override
        public void screenshot(String name) {
            Probe.screenshot(name);
        }

        @Override
        public int[] find(String id) throws Exception {
            return (int[]) Class.forName("fr.cerostudio.core.game.ScreenHost", true, gameLoader).getMethod("find", String.class).invoke(null, id);
        }

        @Override
        public void launcher(String json) throws Exception {
            social("receive", new Class<?>[]{String.class}, json);
        }

        @Override
        public boolean linked() throws Exception {
            return System.getenv("CEROCLIENT_KEY") != null && (Boolean) social("isConnected", new Class<?>[0]);
        }

        private Object social(String method, Class<?>[] types, Object... args) throws Exception {
            return Class.forName("fr.cerostudio.core.social.Social", true, gameLoader).getMethod(method, types).invoke(null, args);
        }

        @Override
        public String screen() {
            return lastScreen;
        }

        @Override
        public Boolean canWrite() {
            Object manager = get(mc, "textInputManager");
            return manager == null ? null : (Boolean) get(manager, "textInputEnabled");
        }
    }

    private static long window() throws Exception {
        return isOld() ? 0 : (Long) invoke(get(mc, "window"), new String[]{"handle", "getWindow"}, new Class<?>[0]);
    }

    private static void pressKey(int[] codes) throws Exception {
        for (int action = 1; action >= 0; action--) {
            if (isOld()) sendKey(codes, action == 1);
            else send(get(mc, "keyboardHandler"), "keyPress", isSdl() ? codes[2] : codes[1], action, window());
        }
    }

    /** As if the launcher had answered. */
    private static void bothUseClient() throws Exception {
        Class.forName("fr.cerostudio.core.social.Social", true, gameLoader).getMethod("receive", String.class).invoke(null,
                        "{\"type\":\"players\",\"asked\":[\"Cerohost\",\"Cerojoin\"],\"players\":[\"Cerohost\",\"Cerojoin\"]}");
    }

    private static void holdTab(boolean down) throws Exception {
        if (isOld()) sendKey(TAB, down);
        else send(get(mc, "keyboardHandler"), "keyPress", isSdl() ? TAB[2] : TAB[1], down ? 1 : 0, window());
    }

    private static void typeChar(char c) throws Exception {
        if (isOld()) {
            ByteBuffer keys = lwjglEvents("org.lwjgl.input.Keyboard");
            keys.putInt(0).put((byte) 1).putInt(c).putLong(System.nanoTime()).put((byte) 0).flip();
            return;
        }
        Object keyboard = get(mc, "keyboardHandler");
        for (Method m : keyboard.getClass().getDeclaredMethods()) {
            if (!m.getName().equals("charTyped")) continue;
            m.setAccessible(true);
            Class<?>[] types = m.getParameterTypes();
            if (types.length == 3) {
                m.invoke(keyboard, window(), (int) c, 0);
            } else {
                java.lang.reflect.Constructor<?> constructor = types[1].getDeclaredConstructors()[0];
                m.invoke(keyboard, window(), constructor.getParameterTypes().length == 1 ? constructor.newInstance((int) c) : constructor.newInstance((int) c, 0));
            }
            return;
        }
        throw new NoSuchMethodException("charTyped");
    }

    /** In interface pixels. */
    private static void moveMouse(int x, int y) throws Exception {
        if (isOld()) {
            double scale = legacyScale();
            fakeMouse((int) ((x + 0.5) * scale), (Integer) get(mc, "field_71440_d") - 1 - (int) ((y + 0.5) * scale));
            return;
        }
        Object window = get(mc, "window");
        double scale = ((Number) call(window, "getScreenWidth")).doubleValue() / ((Number) call(window, "getGuiScaledWidth")).doubleValue();
        Object mouse = get(mc, "mouseHandler");
        set(mouse, "xpos", (x + 0.5) * scale);
        set(mouse, "ypos", (y + 0.5) * scale);
    }

    private static double legacyScale() throws Exception {
        java.lang.reflect.Constructor<?> c = Class.forName("net.minecraft.client.gui.ScaledResolution", true, gameLoader).getConstructors()[0];
        Object resolution = c.getParameterTypes().length == 1 ? c.newInstance(mc) : c.newInstance(mc, get(mc, "field_71443_c"), get(mc, "field_71440_d"));
        return ((Integer) get(mc, "field_71443_c")).doubleValue() / ((Number) call(resolution, "func_78326_a")).doubleValue();
    }

    private static int[] fakePosition;

    /** LWJGL 2 asks its implementation for the position on every frame: answers instead of it. */
    private static void fakeMouse(int x, int y) throws Exception {
        boolean first = fakePosition == null;
        fakePosition = new int[]{x, y};
        if (!first) return;
        Field field = Class.forName("org.lwjgl.input.Mouse", true, gameLoader).getDeclaredField("implementation");
        field.setAccessible(true);
        Object real = field.get(null);
        field.set(null, java.lang.reflect.Proxy.newProxyInstance(field.getType().getClassLoader(), new Class<?>[]{field.getType()}, (proxy, method, args) -> {
            method.setAccessible(true);
            Object result = method.invoke(real, args);
            if (method.getName().equals("pollMouse") && !Boolean.TRUE.equals(Class.forName("org.lwjgl.input.Mouse", true, gameLoader).getMethod("isGrabbed").invoke(null))) {
                ((java.nio.IntBuffer) args[0]).put(0, fakePosition[0]).put(1, fakePosition[1]);
            }
            return result;
        }));
    }

    private static void set(Object target, String name, Object value) throws Exception {
        for (Class<?> c = target.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                f.set(target, value);
                return;
            } catch (NoSuchFieldException ignored) {
                // look in the parent class
            }
        }
        throw new NoSuchFieldException(name);
    }

    /** One left click. */
    private static void click() throws Exception {
        sendButton(0, 1);
    }

    // Window 0 does not exist: the game ignores the event after our hook has seen it.

    private static void sendKey(int[] codes, boolean down) throws Exception {
        if (isOld()) {
            ByteBuffer keys = lwjglEvents("org.lwjgl.input.Keyboard");
            keys.putInt(codes[0]).put((byte) (down ? 1 : 0)).putInt(0).putLong(System.nanoTime()).put((byte) 0).flip();
        } else {
            send(get(mc, "keyboardHandler"), "keyPress", isSdl() ? codes[2] : codes[1], down ? 1 : 0);
        }
    }

    private static void sendButton(int old, int sdl) throws Exception {
        for (int action = 1; action >= 0; action--) {
            if (isOld()) {
                sendMouse(old, action == 1, 0);
            } else {
                Object mouse = get(mc, "mouseHandler");
                send(mouse, has(mouse, "onButton") ? "onButton" : "onPress", isSdl() ? sdl : old, action);
            }
        }
    }

    private static void sendMouse(int button, boolean down, int wheel) throws Exception {
        ByteBuffer mouse = lwjglEvents("org.lwjgl.input.Mouse");
        mouse.put((byte) button).put((byte) (down ? 1 : 0)).putInt(0).putInt(0).putInt(wheel).putLong(System.nanoTime()).flip();
    }

    private static boolean isSdl() {
        return CeroApi.capabilities().has(GameCapability.LWJGL3_SDL);
    }

    private static boolean has(Object target, String name) {
        for (Method m : target.getClass().getDeclaredMethods()) if (m.getName().equals(name)) return true;
        return false;
    }

    private static void send(Object handler, String name, int code, int action) throws Exception {
        send(handler, name, code, action, 0L);
    }

    private static void send(Object handler, String name, int code, int action, long window) throws Exception {
        for (Method m : handler.getClass().getDeclaredMethods()) {
            if (!m.getName().equals(name)) continue;
            m.setAccessible(true);
            Class<?>[] types = m.getParameterTypes();
            Object[] args = new Object[types.length];
            args[0] = window;
            boolean objects = false;
            for (int i = 1; i < types.length; i++) {
                args[i] = 0;
                if (types[i].isPrimitive()) continue;
                objects = true;
                java.lang.reflect.Constructor<?> c = types[i].getDeclaredConstructors()[0];
                Object[] values = new Object[c.getParameterTypes().length];
                for (int j = 0; j < values.length; j++) values[j] = c.getParameterTypes()[j] == boolean.class ? (Object) false : (Object) 0;
                values[0] = code;
                args[i] = c.newInstance(values);
            }
            if (objects) {
                args[types[1] == int.class ? 1 : 2] = action;
            } else {
                args[1] = code;
                args[name.equals("keyPress") ? 3 : 2] = action;
            }
            m.invoke(handler, args);
            return;
        }
        throw new NoSuchMethodException(name);
    }

    /** Pending events of LWJGL 2, ready to receive more. */
    private static ByteBuffer lwjglEvents(String type) throws Exception {
        Field field = Class.forName(type, true, gameLoader).getDeclaredField("readBuffer");
        field.setAccessible(true);
        ByteBuffer buffer = (ByteBuffer) field.get(null);
        buffer.compact();
        return buffer;
    }

    private static void screenshot(String name) {
        shooting = true;
        Thread thread = new Thread(() -> {
            try {
                ProcessBuilder builder = new ProcessBuilder("spectacle", "-b", "-n", "-f", "-o", new File(shared, name + ".png").getPath());
                builder.environment().remove("JAVA_TOOL_OPTIONS");
                builder.environment().remove("LD_LIBRARY_PATH");
                builder.redirectErrorStream(true).redirectOutput(new File(shared, "screenshot.log"));
                builder.start().waitFor();
            } catch (Exception e) {
                e.printStackTrace(report);
            } finally {
                shooting = false;
            }
        }, "cero-screenshot");
        thread.setDaemon(true);
        thread.start();
    }

    /** Presses the first active button whose text is one of the labels, in that order. */
    private static void click(Object screen, String... labels) throws Exception {
        if (screen == null) return;
        List<Object> widgets = new ArrayList<>();
        collect(screen, widgets, new IdentityHashMap<>());
        for (String label : labels) {
            for (Object widget : widgets) {
                if (!label.equals(text(widget))) continue;
                boolean active = !Boolean.FALSE.equals(first(get(widget, "active"), get(widget, "field_146124_l")));
                // 1.16.5 greys out multiplayer for our offline player.
                if (!active && !label.equals("Multiplayer")) continue;
                report.println("CLICK " + label);
                Object action = get(widget, "onPress");
                if (action != null) {
                    for (Method m : action.getClass().getMethods()) {
                        if (m.getName().equals("onPress") && m.getParameterTypes().length == 1) {
                            m.setAccessible(true);
                            m.invoke(action, widget);
                            return;
                        }
                    }
                }
                for (Class<?> c = screen.getClass(); c != null; c = c.getSuperclass()) {
                    for (Method m : c.getDeclaredMethods()) {
                        if (m.getName().equals("func_146284_a") && m.getParameterTypes().length == 1) {
                            m.setAccessible(true);
                            m.invoke(screen, widget);
                            return;
                        }
                    }
                }
                throw new IllegalStateException("button that cannot be pressed: " + widget.getClass());
            }
        }
    }

    private static void collect(Object parent, List<Object> out, IdentityHashMap<Object, Object> seen) {
        if (parent == null || seen.put(parent, parent) != null) return;
        for (Object list : new Object[]{call(parent, "children"), get(parent, "buttons"), get(parent, "field_146292_n")}) {
            if (!(list instanceof Collection)) continue;
            for (Object child : new ArrayList<>((Collection<?>) list)) {
                out.add(child);
                collect(child, out, seen);
            }
        }
    }

    private static String text(Object widget) {
        Object message = first(get(widget, "field_146126_j"), call(widget, "getMessage"));
        if (message == null || message instanceof String) return (String) message;
        return String.valueOf(call(message, "getString"));
    }

    // --- Reflection helpers ---

    private static Object first(Object... values) {
        for (Object v : values) if (v != null) return v;
        return null;
    }

    private static Object get(Object target, String name) {
        if (target == null) return null;
        for (Class<?> c = target.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(target);
            } catch (NoSuchFieldException ignored) {
                // look in the parent class
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }

    private static Method find(Class<?> type, String name, Class<?>... params) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            try {
                Method m = c.getDeclaredMethod(name, params);
                m.setAccessible(true);
                return m;
            } catch (NoSuchMethodException ignored) {
                // look in the parent class
            }
        }
        return null;
    }

    private static Object call(Object target, String name) {
        try {
            Method m = find(target.getClass(), name);
            if (m == null) m = target.getClass().getMethod(name); // default method of an interface
            m.setAccessible(true);
            return m.invoke(target);
        } catch (Exception e) {
            return null;
        }
    }

    private static Object invoke(Object target, String[] names, Class<?>[] params, Object... args) throws Exception {
        for (String name : names) {
            Method m = find(target.getClass(), name, params);
            if (m != null) return m.invoke(target, args);
        }
        throw new NoSuchMethodException(target.getClass().getName() + "." + String.join("|", names));
    }
}
