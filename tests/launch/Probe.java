import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.capability.GameCapability;
import fr.cerostudio.api.game.GameKey;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.function.Consumer;

/**
 * Java agent driving the game for run.py, from the CeroClient tick event (so on the game thread).
 * Roles: "menu" stops at the title screen, "host" plays a world and opens it, "join" connects to it twice,
 * "restart" checks the settings kept by "host".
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
    private static volatile boolean shooting;

    /** The same key for LWJGL 2, GLFW and SDL. */
    private static final int[] RIGHT_SHIFT = {54, 344, 229};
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
        wait = 10;
        boolean title = name.equals("TitleScreen") || name.equals("GuiMainMenu");

        if (role.equals("menu")) {
            if (title) finish("OK");
        } else if (role.equals("restart")) {
            if (!title) return;
            problems(ModuleCheck.restarted());
            finish("OK");
        } else if (role.equals("host")) {
            host(screen, title);
        } else {
            join(screen, title);
        }
    }

    private static void host(Object screen, boolean title) throws Exception {
        if (check == null) {
            check = new GameCheck();
            modules = new ModuleCheck();
        }
        switch (step) {
            case 0:
                if (count("WorldJoin") == 0) {
                    click(screen, "Create New World", "Singleplayer");
                } else {
                    next(40);
                }
                break;
            case 1:
                if (screen != null) break; // the loading screen stays open for a while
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
                command("time set 18000");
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
                Object server = first(get(mc, "singleplayerServer"), get(mc, "field_71437_Z"));
                invoke(server, new String[]{"setUsesAuthentication", "func_71229_d"}, new Class<?>[]{boolean.class}, false);
                Object network = invoke(server, new String[]{"getConnection", "func_147137_ag"}, new Class<?>[0]);
                invoke(network, new String[]{"startTcpServerListener", "func_151265_a"},
                        new Class<?>[]{InetAddress.class, int.class}, InetAddress.getByName("127.0.0.1"), PORT);
                flag("hosting");
                next(0);
                break;
            case 10:
                if (hasFlag("joined")) next(0);
                break;
            case 11:
                if (screen == null) pause(); else click(screen, "Save and Quit to Title", "Respawn");
                if (count("WorldLeave") > 0) next(20);
                break;
            default:
                if (title) finish("OK");
        }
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
                if (count("ServerDisconnect") == 0 && !CeroApi.modules().get("zoom").isBlocked()) report.println("PROBLEM zoom permis malgré la règle du serveur");
                if (screen == null) pause(); else click(screen, "Disconnect");
                if (count("ServerDisconnect") == 1) next(40);
                break;
            case 3:
                if (CeroApi.modules().get("zoom").isBlocked()) report.println("PROBLEM zoom toujours interdit hors du serveur");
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
                for (String command : commands) m.invoke(manager, server, command);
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

    /** Right shift, middle click, then one notch up and down (see GameCheck.INPUT). */
    private static void sendInput() throws Exception {
        sendKey(RIGHT_SHIFT, true);
        sendKey(RIGHT_SHIFT, false);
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
        for (Method m : handler.getClass().getDeclaredMethods()) {
            if (!m.getName().equals(name)) continue;
            m.setAccessible(true);
            Class<?>[] types = m.getParameterTypes();
            Object[] args = new Object[types.length];
            args[0] = 0L;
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
                throw new IllegalStateException("bouton impossible à presser : " + widget.getClass());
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
