package fr.cerostudio.api.module;

import fr.cerostudio.api.config.ConfigApi;
import fr.cerostudio.api.draw.Draw;
import fr.cerostudio.api.event.EventBus;
import fr.cerostudio.api.event.client.ChatEvent;
import fr.cerostudio.api.event.client.ClientTickEvent;
import fr.cerostudio.api.event.client.GameStopEvent;
import fr.cerostudio.api.event.client.KeyEvent;
import fr.cerostudio.api.event.client.ScreenCloseEvent;
import fr.cerostudio.api.event.client.ScreenOpenEvent;
import fr.cerostudio.api.event.client.ServerConnectEvent;
import fr.cerostudio.api.event.client.ServerDisconnectEvent;
import fr.cerostudio.api.input.Key;
import fr.cerostudio.api.module.setting.NumberSetting;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModuleApiTest {

    private static final class Sample extends Module {
        final NumberSetting size = setting(new NumberSetting("size", 1, 0, 10, 1));
        int received;
        int activations;

        Sample() {
            super("sample", ModuleCategory.GAME, false);
            listen(ChatEvent.class, event -> received++);
        }

        @Override
        protected void onActivate() {
            activations++;
        }

        @Override
        protected void onDeactivate() {
            activations--;
        }
    }

    @TempDir
    Path gameDir;
    private EventBus events;
    private ModuleApi modules;
    private Sample module;

    @BeforeEach
    void start() {
        events = new EventBus();
        modules = new ModuleApi(events, new ConfigApi(gameDir.toString(), events));
        module = new Sample();
        modules.register(module);
    }

    private void press(Key key) {
        events.post(new KeyEvent(key, KeyEvent.Action.PRESS));
        events.post(new KeyEvent(key, KeyEvent.Action.REPEAT));
        events.post(new KeyEvent(key, KeyEvent.Action.RELEASE));
    }

    @Test
    void onlyAnActiveModuleReceivesEvents() {
        events.post(new ChatEvent("a"));
        module.setEnabled(true);
        events.post(new ChatEvent("b"));
        module.setEnabled(false);
        events.post(new ChatEvent("c"));
        assertEquals(1, module.received);
        assertEquals(0, module.activations);
    }

    @Test
    void shortcutTogglesOutsideOfScreens() {
        module.toggleKey().set(Key.K);
        press(Key.K);
        assertTrue(module.isActive());
        events.post(new ScreenOpenEvent(ScreenOpenEvent.Type.CHAT, "ChatScreen"));
        press(Key.K);
        assertTrue(module.isActive());
        events.post(new ScreenCloseEvent());
        press(Key.K);
        assertFalse(module.isActive());
        press(Key.UNKNOWN);
        assertFalse(module.isActive());
    }

    @Test
    void settingsSurviveARestart() {
        module.setEnabled(true);
        module.size.set(7.0);
        events.post(new GameStopEvent(0));
        start();
        assertTrue(module.isActive());
        assertEquals(7, module.size.get());
    }

    @Test
    void settingsAreSavedWithoutWaitingForTheEnd() {
        module.size.set(7.0);
        for (int i = 0; i < 60; i++) events.post(new ClientTickEvent(ClientTickEvent.Phase.END));
        start();
        assertEquals(7, module.size.get());
    }

    @Test
    void profilesAreIndependent() {
        module.size.set(7.0);
        modules.useProfile("pvp");
        assertEquals(1, module.size.get());
        module.size.set(3.0);
        module.setEnabled(true);
        modules.copyProfile("copy");
        modules.useProfile(ModuleApi.DEFAULT_PROFILE);
        assertEquals(7, module.size.get());
        assertFalse(module.isActive());
        assertEquals(Arrays.asList("copy", "default", "pvp"), modules.profiles());

        modules.useProfile("copy");
        start();
        assertEquals("copy", modules.profile());
        assertEquals(3, module.size.get());
        modules.deleteProfile("pvp");
        assertEquals(Arrays.asList("copy", "default"), modules.profiles());
        assertThrows(IllegalArgumentException.class, () -> modules.deleteProfile("copy"));
        assertThrows(IllegalArgumentException.class, () -> modules.useProfile("../x"));
    }

    @Test
    void forbiddenModuleStopsOnTheServerAndComesBack() throws Exception {
        Path rules = gameDir.resolve("cero/config/server-rules.properties");
        Files.createDirectories(rules.getParent());
        Files.write(rules, Collections.singletonList("sample=example.org, other.net"));
        start();
        module.setEnabled(true);
        events.post(new ServerConnectEvent("Play.Example.org:25565", 0));
        assertTrue(module.isBlocked());
        assertFalse(module.isActive());
        module.toggle();
        module.toggle();
        assertFalse(module.isActive());
        events.post(new ServerDisconnectEvent(0));
        assertTrue(module.isActive());
    }

    @Test
    void ruleAppliesToTheWholeNameOnly() {
        ServerRules rules = new ServerRules();
        rules.load(Collections.singletonMap("sample", "example.org,::1"));
        assertTrue(rules.isForbidden("sample", "example.org."));
        assertTrue(rules.isForbidden("sample", "::1"));
        assertFalse(rules.isForbidden("sample", "badexample.org"));
        assertFalse(rules.isForbidden("other", "example.org"));
        assertFalse(rules.isForbidden("sample", null));
    }

    @Test
    void hudStaysOnTheScreen() {
        assertEquals(4, HudModule.position(0, 4, 50, 400));
        assertEquals(175, HudModule.position(1, 4, 50, 400));
        assertEquals(346, HudModule.position(2, 4, 50, 400));
        assertEquals(350, HudModule.position(0, 900, 50, 400));
        assertEquals(0, HudModule.position(2, 900, 50, 400));
        assertEquals(0, HudModule.position(0, 4, 500, 400));
    }

    @Test
    void movedHudIsAttachedToTheNearestCorner() {
        HudModule hud = new HudModule("hud", true, HudModule.Corner.TOP_LEFT, 4, 4) {
            @Override
            protected int width(Draw draw) {
                return 50;
            }

            @Override
            protected int height(Draw draw) {
                return 10;
            }

            @Override
            protected void draw(Draw draw, int width, int height) {}
        };
        hud.moveTo(new HudModule.Bounds(340, 200, 50, 10), false, 400, 220);
        assertEquals(HudModule.Corner.BOTTOM_RIGHT, hud.corner.get());
        assertEquals(10, hud.x.asInt());
        assertEquals(10, hud.y.asInt());
        hud.moveTo(new HudModule.Bounds(175, 30, 50, 10), true, 400, 220);
        assertEquals(HudModule.Corner.TOP_CENTER, hud.corner.get());
        assertEquals(30, hud.y.asInt());
    }
}
