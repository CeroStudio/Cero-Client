package fr.cerostudio.core.game;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** The generated class must be accepted by the JVM for each shape of the parent screen. */
class ScreenFactoryTest {

    public static class Title {}

    public static class Typed {
        public int codepoint() {
            return 'a';
        }
    }

    public static class Old {
        public void func_73863_a(int x, int y, float t) {}
        public void func_73869_a(char c, int key) {}
        public boolean func_73868_f() {
            return true;
        }
        public void func_146281_b() {}
    }

    public static class Recent {
        public Recent(Title title) {}
        public void extractRenderState(Object graphics) {}
        public void extractBackground(Object graphics) {
            throw new AssertionError();
        }
        public boolean isPauseScreen() {
            return true;
        }
        public boolean shouldCloseOnEsc() {
            return true;
        }
        public void removed() {}
    }

    private static Class<?> define(byte[] bytes) throws Exception {
        Class<?> type = new ClassLoader(ScreenFactoryTest.class.getClassLoader()) {
            Class<?> define() {
                return defineClass(null, bytes, 0, bytes.length);
            }
        }.define();
        return Class.forName(type.getName(), true, type.getClassLoader());
    }

    @Test
    void oldScreen() throws Exception {
        Class<?> type = define(ScreenFactory.generate(Old.class, null, null));
        Object screen = type.getConstructor().newInstance();
        assertEquals(false, type.getMethod("func_73868_f").invoke(screen));
        assertEquals(type, type.getMethod("func_73863_a", int.class, int.class, float.class).getDeclaringClass());
        assertEquals(type, type.getMethod("func_73869_a", char.class, int.class).getDeclaringClass());
    }

    @Test
    void recentScreen() throws Exception {
        Class<?> type = define(ScreenFactory.generate(Recent.class, Title.class, Typed.class));
        Object screen = type.getConstructor(Title.class).newInstance(new Title());
        assertEquals(false, type.getMethod("isPauseScreen").invoke(screen));
        assertEquals(false, type.getMethod("shouldCloseOnEsc").invoke(screen));
        type.getMethod("extractBackground", Object.class).invoke(screen, "");
        assertNotNull(type.getMethod("charTyped", Typed.class));
        Method old = define(ScreenFactory.generate(Recent.class, Title.class, null)).getMethod("charTyped", char.class, int.class);
        assertEquals(boolean.class, old.getReturnType());
    }
}
