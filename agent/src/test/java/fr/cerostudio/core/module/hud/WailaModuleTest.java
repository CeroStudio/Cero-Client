package fr.cerostudio.core.module.hud;

import fr.cerostudio.api.draw.Draw;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class WailaModuleTest {

    private final Map<String, Integer> texts = new LinkedHashMap<>(); // drawn in this frame, with their transparency
    private float box;

    private final Draw draw = (Draw) Proxy.newProxyInstance(Draw.class.getClassLoader(), new Class<?>[]{Draw.class}, (proxy, method, args) -> {
        switch (method.getName()) {
            case "textWidth": return 6 * ((String) args[0]).length();
            case "textHeight": return 9;
            case "text": texts.put((String) args[0], (Integer) args[3] >>> 24); return null;
            case "roundRect": box = (Float) args[2]; return null;
            default: return null;
        }
    });

    private void frame(WailaModule module, String name) {
        texts.clear();
        module.advance(draw, name == null ? null : new WailaModule.Content(name, null, name), 16);
        module.draw(draw, 200, 15);
    }

    @Test
    void oneNameMeltsIntoTheNext() {
        WailaModule module = new WailaModule();
        for (int i = 0; i < 20; i++) frame(module, "Dirt");
        assertEquals(36, box);
        assertEquals(255, texts.get("Dirt"));
        float before = box;
        boolean both = false;
        for (int i = 0; i < 40; i++) {
            frame(module, "Diamond Ore");
            assertTrue(box >= before, "the box shrinks");
            assertTrue(box - before < 25, "the box jumps");
            for (String text : texts.keySet()) assertTrue(6 * text.length() <= box - 10, text + " is out of the box");
            both |= texts.size() == 2;
            before = box;
        }
        assertTrue(both, "never two names at once");
        assertEquals(78, box);
        assertEquals("{Diamond Ore=255}", texts.toString());
    }

    @Test
    void fadesAway() {
        WailaModule module = new WailaModule();
        for (int i = 0; i < 20; i++) frame(module, "Dirt");
        frame(module, null);
        assertTrue(texts.get("Dirt") < 255);
        for (int i = 0; i < 20; i++) frame(module, null);
        assertTrue(texts.isEmpty());
    }
}
