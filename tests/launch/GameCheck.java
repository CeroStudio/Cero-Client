import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.draw.Draw;
import fr.cerostudio.api.event.EventBus;
import fr.cerostudio.api.event.client.ChatEvent;
import fr.cerostudio.api.event.client.KeyEvent;
import fr.cerostudio.api.event.client.MouseButtonEvent;
import fr.cerostudio.api.event.client.MouseScrollEvent;
import fr.cerostudio.api.event.client.RenderHudEvent;
import fr.cerostudio.api.event.client.ScreenCloseEvent;
import fr.cerostudio.api.event.client.ScreenOpenEvent;
import fr.cerostudio.api.game.EffectInfo;
import fr.cerostudio.api.game.GameApi;
import fr.cerostudio.api.game.GameKey;
import fr.cerostudio.api.game.ItemInfo;
import fr.cerostudio.api.input.Key;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Uses the game API like a module would: the same code runs on every version. */
final class GameCheck {

    static final String PLAYER = "Cerohost";
    static final String CHAT = "bonjour de test";
    static final List<String> INPUT = Arrays.asList("RIGHT_SHIFT PRESS", "RIGHT_SHIFT RELEASE",
            "button 2 true", "button 2 false", "scroll 1.0", "scroll -1.0");

    private final List<String> input = new ArrayList<>();
    private final List<String> chat = new ArrayList<>();
    private final List<String> screens = new ArrayList<>();
    private boolean drawing = true;
    private int frames;
    private String drawProblem;

    GameCheck() {
        EventBus events = CeroApi.events();
        events.register(RenderHudEvent.class, e -> {
            if (!drawing) return;
            frames++;
            try {
                draw(e.getDraw());
            } catch (RuntimeException ex) {
                drawProblem = ex + " / " + ex.getCause();
            }
        });
        events.register(KeyEvent.class, e -> {
            if (e.getKey() == Key.RIGHT_SHIFT) input.add(e.getKey() + " " + e.getAction());
        });
        events.register(MouseButtonEvent.class, e -> input.add("button " + e.getButton() + " " + e.isPressed()));
        events.register(MouseScrollEvent.class, e -> input.add("scroll " + e.getAmount()));
        events.register(ChatEvent.class, e -> chat.add(e.getText()));
        events.register(ScreenOpenEvent.class, e -> screens.add(e.getType().name()));
        events.register(ScreenCloseEvent.class, e -> screens.add("closed"));
    }

    void stopDrawing() {
        drawing = false;
    }

    void clearInput() {
        input.clear();
    }

    private void draw(Draw draw) {
        GameApi game = CeroApi.game();
        List<String> lines = new ArrayList<>();
        lines.add("FPS " + game.fps() + "  ping " + game.ping());
        lines.add(String.format("XYZ %.1f %.1f %.1f", game.x(), game.y(), game.z()));
        for (ItemInfo item : game.armor()) lines.add(item.getName() + " " + item.getDurability() + "/" + item.getMaxDurability());
        for (EffectInfo effect : game.effects()) lines.add(effect.getName() + " " + effect.getLevel());

        int width = 0;
        for (String line : lines) width = Math.max(width, draw.textWidth(line));
        int height = lines.size() * (draw.textHeight() + 1);
        draw.rect(4, 4, width + 6, height + 5, 0x80000000);
        for (int i = 0; i < lines.size(); i++) {
            draw.text(lines.get(i), 7, 7 + i * (draw.textHeight() + 1), 0xFF55FF55, true);
        }

        String dirt = CeroApi.minecraftVersion().matches("1\\.(7|8|12)\\..*") ? "blocks" : "block";
        draw.push();
        draw.translate(7, height + 14);
        draw.scale(2);
        draw.texture("textures/" + dirt + "/dirt.png", 0, 0, 0, 0, 16, 16, 16, 16);
        draw.text("x2", 20, 4, 0xFFFFFFFF, false);
        draw.pop();
        // Bottom right corner: checks the screen size and that pop() restored the position.
        draw.rect(draw.screenWidth() - 12, draw.screenHeight() - 12, 10, 10, 0xFFFF0000);
    }

    /** Returns the problems found. */
    List<String> verify() {
        GameApi game = CeroApi.game();
        List<String> problems = new ArrayList<>();
        boolean oldest = CeroApi.minecraftVersion().equals("1.7.10"); // no command to wear armor
        if (frames == 0) problems.add("RenderHudEvent jamais reçu");
        if (drawProblem != null) problems.add("dessin : " + drawProblem);
        if (game.isScreenOpen() || game.isDebugScreenOpen()) problems.add("écran ouvert");
        if (game.fps() <= 0) problems.add("fps " + game.fps());
        if (game.ping() < 0) problems.add("ping " + game.ping());
        if (!game.inWorld() || game.y() <= -65 || (game.x() == 0 && game.z() == 0)) problems.add("position " + game.x() + " " + game.y() + " " + game.z());
        if (game.health() <= 0 || game.maxHealth() != 20) problems.add("vie " + game.health() + "/" + game.maxHealth());
        if (Float.isNaN(game.yaw() + game.pitch())) problems.add("orientation");
        for (GameKey key : GameKey.values()) if (game.isDown(key)) problems.add("touche enfoncée " + key);

        ItemInfo held = game.heldItem();
        if (held == null || held.getMaxDurability() != 1561 || held.getDurability() != 1561 || held.getCount() != 1) {
            problems.add("objet en main : " + (held == null ? null : held.getName() + " " + held.getDurability() + "/" + held.getMaxDurability()));
        }
        List<ItemInfo> armor = game.armor();
        if (!oldest && (armor.size() != 2 || armor.get(0).getMaxDurability() != 363 || armor.get(1).getMaxDurability() != 495)) {
            problems.add("armure : " + armor.size());
        }
        List<EffectInfo> effects = game.effects();
        if (effects.size() != 1 || !effects.get(0).getName().equals("Speed") || effects.get(0).getLevel() != 2
                || effects.get(0).getDurationTicks() < 100) {
            problems.add("effets : " + effects.size() + (effects.isEmpty() ? "" : " " + effects.get(0).getName() + " " + effects.get(0).getLevel()));
        }
        // LWJGL 2 reads the mouse before the keyboard.
        List<String> expected = new ArrayList<>(INPUT);
        Collections.sort(expected);
        Collections.sort(input);
        if (!input.equals(expected)) problems.add("entrées : " + input);
        int received = 0;
        for (String line : chat) if (line.contains(CHAT)) received++;
        if (received != 1) problems.add("chat : " + chat);
        if (screens.isEmpty() || !screens.get(screens.size() - 1).equals("closed")) problems.add("écrans : " + screens);
        return problems;
    }
}
