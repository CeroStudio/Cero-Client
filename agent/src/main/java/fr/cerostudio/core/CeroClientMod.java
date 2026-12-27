package fr.cerostudio.core;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.event.client.GameStopEvent;
import fr.cerostudio.api.event.client.ServerConnectEvent;
import fr.cerostudio.api.event.client.ServerDisconnectEvent;
import fr.cerostudio.api.event.client.WorldJoinEvent;
import fr.cerostudio.api.event.client.WorldLeaveEvent;
import fr.cerostudio.api.mod.ClientModInitializer;
import fr.cerostudio.core.launcher.LauncherArgs;
import fr.cerostudio.core.launcher.LauncherConnection;
import fr.cerostudio.core.module.Modules;

import java.util.logging.Logger;

public final class CeroClientMod implements ClientModInitializer {

    private static final Logger LOGGER = Logger.getLogger("CeroClientMod");

    private volatile LauncherConnection launcherConnection;

    @Override
    public void onInitializeClient() {
        String version = CeroApi.minecraftVersion();
        String pseudo = CeroApi.player() != null ? CeroApi.player().getUsername() : "Player";
        CeroApi.window().setTitle("CeroClient - " + version + " - " + pseudo);

        connectToLauncher(version, pseudo);
        registerShutdownHook();
        registerDiscordPresence();
        Modules.registerAll(CeroApi.modules());
    }

    private void registerDiscordPresence() {
        CeroApi.events().register(WorldJoinEvent.class, event -> {
            try {
                CeroApi.discord().setPresence("En jeu", "Monde solo", event.getTimestampMs() / 1000);
            } catch (Throwable t) {
                LOGGER.warning("Discord (WorldJoinEvent) en échec : " + t);
            }
        });

        // The address is never shown: it may be a private server.
        CeroApi.events().register(ServerConnectEvent.class, event -> {
            try {
                CeroApi.discord().setPresence("En jeu", "Multijoueur", event.getTimestampMs() / 1000);
            } catch (Throwable t) {
                LOGGER.warning("Discord (ServerConnectEvent) en échec : " + t);
            }
        });

        CeroApi.events().register(WorldLeaveEvent.class, event -> cero$backToMenuPresence());
        CeroApi.events().register(ServerDisconnectEvent.class, event -> cero$backToMenuPresence());

        cero$backToMenuPresence();
    }

    private void cero$backToMenuPresence() {
        try {
            CeroApi.discord().setPresence("CeroClient", "Dans les menus");
        } catch (Throwable t) {
            LOGGER.warning("Discord (retour menu) en échec : " + t);
        }
    }

    private void connectToLauncher(String version, String pseudo) {
        String[] programArgs = CeroApi.launchArguments();
        Integer port = LauncherArgs.resolvePort(programArgs);

        if (port == null) {
            LOGGER.warning("Aucun port de launcher fourni, connexion ignorée.");
            return;
        }

        LauncherConnection connection = new LauncherConnection(port);
        if (!connection.connect()) {
            LOGGER.warning("Échec de connexion au launcher sur le port " + port);
            return;
        }

        CeroApi.launcher().bind(port, connection);

        connection.send("HELLO;CeroClient;" + version + ";" + pseudo);

        // Only the games started by the launcher have the key: it opens the private messages.
        String key = System.getenv("CEROCLIENT_KEY");
        if (key != null) connection.send("KEY;" + key);

        CeroApi.services().register(LauncherConnection.class, connection);
        this.launcherConnection = connection;
    }

    private void registerShutdownHook() {
        Runtime.getRuntime().addShutdownHook(new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    CeroApi.events().post(new GameStopEvent(System.currentTimeMillis()));
                } catch (Throwable t) {
                    LOGGER.warning("GameStopEvent en échec : " + t);
                }
                LauncherConnection connection = launcherConnection;
                if (connection != null) {
                    try {
                        connection.send("SHOW");
                    } catch (Throwable t) {
                        LOGGER.warning("SHOW en échec : " + t);
                    }
                    try {
                        connection.disconnect();
                    } catch (Throwable t) {
                        LOGGER.warning("Déconnexion en échec : " + t);
                    }
                }
                try {
                    CeroApi.scheduler().shutdown();
                } catch (Throwable t) {
                    LOGGER.warning("Arrêt du scheduler en échec : " + t);
                }
            }
        }, "Cero-Shutdown"));
    }

    public LauncherConnection getLauncherConnection() {
        return launcherConnection;
    }
}