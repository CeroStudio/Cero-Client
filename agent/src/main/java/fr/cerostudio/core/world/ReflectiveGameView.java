package fr.cerostudio.core.world;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.net.SocketAddress;

/** Reads the game state with the Mojang names, or the SRG names used up to 1.12.2. */
final class ReflectiveGameView implements GameView {

    private static final String UNKNOWN_ADDRESS = "un serveur";

    private final Object minecraft;
    private final Field level;
    private final Field player;
    private final Field singleplayerServer;
    private final Method currentServer;
    private final Field serverIp;
    private final Method packetListener;
    private final Method listenerConnection;
    private final Method isConnected;
    private final Method remoteAddress;

    ReflectiveGameView(Object minecraft) throws ReflectiveOperationException {
        this.minecraft = minecraft;
        Class<?> game = minecraft.getClass();
        level = field(game, "level", "field_71441_e");
        player = field(game, "player", "field_71439_g");
        singleplayerServer = field(game, "singleplayerServer", "field_71437_Z");
        currentServer = method(game, "getCurrentServer", "func_147104_D");
        serverIp = field(currentServer.getReturnType(), "ip", "field_78845_b");
        packetListener = method(game, "getConnection", "func_147114_u");
        listenerConnection = method(packetListener.getReturnType(), "getConnection", "func_147298_b");
        isConnected = method(listenerConnection.getReturnType(), "isConnected", "func_150724_d");
        remoteAddress = method(listenerConnection.getReturnType(), "getRemoteAddress", "func_74430_c");
    }

    @Override
    public boolean inWorld() {
        return get(level, minecraft) != null && get(player, minecraft) != null;
    }

    @Override
    public Object connection() {
        Object listener = call(packetListener, minecraft);
        return listener == null ? null : call(listenerConnection, listener);
    }

    @Override
    public boolean isConnected(Object connection) {
        return (Boolean) call(isConnected, connection);
    }

    @Override
    public String serverAddress() {
        if (get(singleplayerServer, minecraft) != null) {
            return null;
        }
        Object server = call(currentServer, minecraft);
        Object ip = server == null ? null : get(serverIp, server);
        if (ip != null && !ip.toString().isEmpty()) {
            return ip.toString();
        }
        // The game does not always keep the server entry, for example with the --server argument.
        Object connection = connection();
        Object remote = connection == null ? null : call(remoteAddress, connection);
        return remote instanceof SocketAddress ? describe((SocketAddress) remote) : UNKNOWN_ADDRESS;
    }

    private static String describe(SocketAddress address) {
        if (!(address instanceof InetSocketAddress)) {
            return UNKNOWN_ADDRESS;
        }
        InetSocketAddress inet = (InetSocketAddress) address;
        return inet.getPort() == 25565 ? inet.getHostString() : inet.getHostString() + ":" + inet.getPort();
    }

    private static Field field(Class<?> owner, String... names) throws NoSuchFieldException {
        for (String name : names) {
            for (Class<?> c = owner; c != null; c = c.getSuperclass()) {
                try {
                    Field field = c.getDeclaredField(name);
                    field.setAccessible(true);
                    return field;
                } catch (NoSuchFieldException ignored) {
                    // try the next class or name
                }
            }
        }
        throw new NoSuchFieldException(owner.getName() + "." + String.join("|", names));
    }

    private static Method method(Class<?> owner, String... names) throws NoSuchMethodException {
        for (String name : names) {
            for (Class<?> c = owner; c != null; c = c.getSuperclass()) {
                try {
                    Method method = c.getDeclaredMethod(name);
                    method.setAccessible(true);
                    return method;
                } catch (NoSuchMethodException ignored) {
                    // try the next class or name
                }
            }
        }
        throw new NoSuchMethodException(owner.getName() + "." + String.join("|", names));
    }

    private static Object get(Field field, Object target) {
        try {
            return field.get(target);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Object call(Method method, Object target) {
        try {
            return method.invoke(target);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
