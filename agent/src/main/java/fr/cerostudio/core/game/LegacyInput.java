package fr.cerostudio.core.game;

import java.lang.reflect.Method;

/** Current keyboard or mouse event of LWJGL 2. */
final class LegacyInput {

    private final Method key;
    private final Method keyPressed;
    private final Method keyRepeated;
    private final Method button;
    private final Method buttonPressed;
    private final Method wheel;

    LegacyInput(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> keyboard = Reflect.type(loader, "org.lwjgl.input.Keyboard");
        key = Reflect.method(keyboard, "getEventKey");
        keyPressed = Reflect.method(keyboard, "getEventKeyState");
        keyRepeated = Reflect.method(keyboard, "isRepeatEvent");
        Class<?> mouse = Reflect.type(loader, "org.lwjgl.input.Mouse");
        button = Reflect.method(mouse, "getEventButton");
        buttonPressed = Reflect.method(mouse, "getEventButtonState");
        wheel = Reflect.method(mouse, "getEventDWheel");
    }

    int key() {
        return Reflect.callInt(key, null);
    }

    boolean keyPressed() {
        return (Boolean) Reflect.call(keyPressed, null);
    }

    boolean keyRepeated() {
        return (Boolean) Reflect.call(keyRepeated, null);
    }

    /** -1 when the mouse only moved or scrolled. */
    int button() {
        return Reflect.callInt(button, null);
    }

    boolean buttonPressed() {
        return (Boolean) Reflect.call(buttonPressed, null);
    }

    /** 120 for one notch. */
    int wheel() {
        return Reflect.callInt(wheel, null);
    }
}
