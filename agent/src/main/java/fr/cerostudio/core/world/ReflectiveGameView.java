package fr.cerostudio.core.world;

import fr.cerostudio.core.game.Reflect;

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
        level = Reflect.field(game, "level", "field_71441_e");
        player = Reflect.field(game, "player", "field_71439_g");
        singleplayerServer = Reflect.field(game, "singleplayerServer", "field_71437_Z");
        currentServer = Reflect.method(game, "getCurrentServer", "func_147104_D");
        serverIp = Reflect.field(currentServer.getReturnType(), "ip", "field_78845_b");
        packetListener = Reflect.method(game, "getConnection", "func_147114_u");
        listenerConnection = Reflect.method(packetListener.getReturnType(), "getConnection", "func_147298_b");
        isConnected = Reflect.method(listenerConnection.getReturnType(), "isConnected", "func_150724_d");
        remoteAddress = Reflect.method(listenerConnection.getReturnType(), "getRemoteAddress", "func_74430_c");
    }

    @Override
    public boolean inWorld() {
        return Reflect.get(level, minecraft) != null && Reflect.get(player, minecraft) != null;
    }

    @Override
    public Object connection() {
        Object listener = Reflect.call(packetListener, minecraft);
        return listener == null ? null : Reflect.call(listenerConnection, listener);
    }

    @Override
    public boolean isConnected(Object connection) {
        return (Boolean) Reflect.call(isConnected, connection);
    }

    @Override
    public String serverAddress() {
        if (Reflect.get(singleplayerServer, minecraft) != null) {
            return null;
        }
        Object server = Reflect.call(currentServer, minecraft);
        Object ip = server == null ? null : Reflect.get(serverIp, server);
        if (ip != null && !ip.toString().isEmpty()) {
            return ip.toString();
        }
        // The game does not always keep the server entry, for example with the --server argument.
        Object connection = connection();
        Object remote = connection == null ? null : Reflect.call(remoteAddress, connection);
        return remote instanceof SocketAddress ? describe((SocketAddress) remote) : UNKNOWN_ADDRESS;
    }

    private static String describe(SocketAddress address) {
        if (!(address instanceof InetSocketAddress)) {
            return UNKNOWN_ADDRESS;
        }
        InetSocketAddress inet = (InetSocketAddress) address;
        return inet.getPort() == 25565 ? inet.getHostString() : inet.getHostString() + ":" + inet.getPort();
    }
}
