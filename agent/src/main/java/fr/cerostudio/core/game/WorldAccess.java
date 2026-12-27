package fr.cerostudio.core.game;

import fr.cerostudio.api.event.client.ScreenOpenEvent;
import fr.cerostudio.core.social.Worlds;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;

/**
 * Opens the singleplayer world, and joins the one of a friend. "Open to LAN" of the game would show the world to
 * the whole local network: here, only this computer can connect.
 */
final class WorldAccess implements Worlds.Game {

    private final BaseGame game;
    private final Field server;
    private final Method runs;
    private Object opened;
    private int port;

    WorldAccess(BaseGame game) throws ReflectiveOperationException {
        this.game = game;
        server = Reflect.field(game.minecraft.getClass(), "singleplayerServer", "field_71437_Z");
        // Old versions create an empty server when the game starts, and keep it on the servers of others.
        runs = Reflect.method(game.minecraft.getClass(), "hasSingleplayerServer", "func_71356_B");
    }

    @Override
    public Object ownWorld() {
        return game.inWorld() && isRunning() ? Reflect.get(server, game.minecraft) : null;
    }

    @Override
    public int open(Object world) {
        try {
            if (world == opened && isPublished(world)) return port;
            InetAddress here = InetAddress.getByName("127.0.0.1");
            try (ServerSocket free = new ServerSocket(0, 1, here)) {
                port = free.getLocalPort();
            }
            Object network = Reflect.call(Reflect.method(world.getClass(), "getConnection", "func_147137_ag"), world);
            Reflect.call(Reflect.method(network.getClass(), new Class<?>[]{InetAddress.class, int.class}, "startTcpServerListener", "func_151265_a"),
                    network, here, port);
            publish(world);
            opened = world;
            return port;
        } catch (IOException | ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean isPublished(Object world) throws ReflectiveOperationException {
        return (Boolean) Reflect.call(Reflect.method(world.getClass(), "isPublished", "func_71344_c"), world);
    }

    /** The game would stop the time for everybody when its menu is open. */
    private void publish(Object world) throws ReflectiveOperationException {
        if (isPublished(world)) return; // the player opened it to the local network too
        Class<?> type = world.getClass();
        Field publishedPort = Reflect.findField(type, "publishedPort");
        if (publishedPort == null) {
            Reflect.set(Reflect.field(type, "field_71346_p"), world, true); // up to 1.12.2
            return;
        }
        Reflect.set(publishedPort, world, port);
        Field scope = Reflect.findField(type, "multiplayerScope"); // 26.2 and later
        if (scope != null) Reflect.set(scope, world, Reflect.call(Reflect.method(scope.getType(), new Class<?>[]{String.class}, "valueOf"), null, "LAN"));
    }

    @Override
    public boolean canJoin() {
        return !game.inWorld() && !isRunning();
    }

    private boolean isRunning() {
        return (Boolean) Reflect.call(runs, game.minecraft);
    }

    @Override
    public boolean join(String address) {
        Object screen = game.screen();
        if (screen == null) return false;
        if (ScreenHost.isOpen()) {
            ScreenHost.close();
            return false;
        }
        String name = screen.getClass().getName();
        if (GameHooks.screenType(name.substring(name.lastIndexOf('.') + 1)) != ScreenOpenEvent.Type.TITLE || isLoading()) return false;
        try {
            connect(screen, address);
            return true;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The loading picture covers the title screen when the game starts. */
    private boolean isLoading() {
        Class<?> type = game.minecraft.getClass();
        Field overlay = Reflect.findField(type, "overlay");
        if (overlay != null) return Reflect.get(overlay, game.minecraft) != null;
        Field gui = Reflect.findField(type, "gui"); // 26.2 and later
        Object owner = gui == null ? null : Reflect.get(gui, game.minecraft);
        overlay = owner == null ? null : Reflect.findField(owner.getClass(), "overlay");
        return overlay != null && Reflect.get(overlay, owner) != null;
    }

    private void connect(Object screen, String address) throws ReflectiveOperationException {
        Class<?> data = Reflect.type(game.loader, "net.minecraft.client.multiplayer.ServerData");
        Object entry = null;
        for (Constructor<?> constructor : data.getDeclaredConstructors()) {
            Class<?>[] params = constructor.getParameterTypes();
            if (params.length != 3 || params[0] != String.class || params[1] != String.class) continue;
            // Its kind, from 1.20.2.
            Object kind = params[2] == boolean.class ? (Object) false
                    : Reflect.call(Reflect.method(params[2], new Class<?>[]{String.class}, "valueOf"), null, "OTHER");
            entry = create(constructor, "CeroClient", address, kind);
        }
        if (entry == null) throw new NoSuchMethodException("ServerData");

        Class<?> screens = Reflect.type(game.loader, "net.minecraft.client.gui.screens.ConnectScreen", "net.minecraft.client.multiplayer.GuiConnecting");
        for (Method method : screens.getDeclaredMethods()) {
            if (!method.getName().equals("startConnecting")) continue; // 1.17 and later
            Class<?>[] params = method.getParameterTypes();
            Object[] args = new Object[params.length];
            args[0] = screen;
            args[1] = game.minecraft;
            args[2] = Reflect.call(Reflect.method(params[2], new Class<?>[]{String.class}, "parseString"), null, address);
            args[3] = entry;
            if (args.length > 4) args[4] = false; // quick play
            method.setAccessible(true);
            Reflect.call(method, null, args);
            return;
        }
        for (Constructor<?> constructor : screens.getDeclaredConstructors()) {
            Class<?>[] params = constructor.getParameterTypes();
            if (params.length != 3 || params[2] != data) continue;
            game.setScreen(create(constructor, screen, game.minecraft, entry));
            return;
        }
        throw new NoSuchMethodException("ConnectScreen");
    }

    private static Object create(Constructor<?> constructor, Object... args) throws ReflectiveOperationException {
        constructor.setAccessible(true);
        try {
            return constructor.newInstance(args);
        } catch (InvocationTargetException e) {
            throw new IllegalStateException(constructor + " failed", e.getCause());
        }
    }
}
