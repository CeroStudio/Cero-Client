package fr.cerostudio.core.game;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * The cave of the title behind the other screens, as long as no world is open. Up to 1.20.4 the lists paint their
 * own dirt: behind their lines, then above and below to hide the lines that go too far. The dirt is not drawn, or
 * covered in the oldest versions, and the lines are cut instead.
 */
final class MenuBackground {

    private static final int SHADE = 0x80000000;      // the texts of the game are above
    private static final int LIST_SHADE = 0x60000000;
    private static final int GL_SCISSOR_TEST = 0x0C11;

    private final Intro intro;
    private final Class<?> type;
    private final Field left, top, right, bottom;                  // null in 1.20.4
    private final Method getLeft, getTop, getRight, getBottom;
    private final Field dirt;          // from 1.16.5
    private final Field dirtAround;    // 1.16.5 to 1.20.1
    private final boolean cutByGame;   // from 1.19.4
    private final Method enable;
    private final Method disable;
    private final Method scissor;

    private Object list;               // being drawn with our background
    private boolean hadDirt;
    private boolean hadDirtAround;

    MenuBackground(BaseGame game, Intro intro) throws ReflectiveOperationException {
        this.intro = intro;
        type = Reflect.type(game.loader, "net.minecraft.client.gui.components.AbstractSelectionList", "net.minecraft.client.gui.GuiSlot");
        left = Reflect.findField(type, "x0", "field_148152_e");
        top = Reflect.findField(type, "y0", "field_148153_b");
        right = Reflect.findField(type, "x1", "field_148151_d");
        bottom = Reflect.findField(type, "y1", "field_148154_c");
        Class<?>[] none = {};
        getLeft = left != null ? null : Reflect.findMethod(type, none, "getX");
        getTop = left != null ? null : Reflect.findMethod(type, none, "getY");
        getRight = left != null ? null : Reflect.findMethod(type, none, "getRight");
        getBottom = left != null ? null : Reflect.findMethod(type, none, "getBottom");
        dirt = Reflect.findField(type, "renderBackground");
        dirtAround = Reflect.findField(type, "renderTopAndBottom");
        boolean cut = false;
        for (Method method : type.getDeclaredMethods()) cut |= method.getName().equals("enableScissor");
        cutByGame = cut;
        boolean unused = left == null; // from 1.20.4
        Class<?> gl = unused ? null : Reflect.type(game.loader, "org.lwjgl.opengl.GL11");
        Class<?> i = int.class;
        enable = unused ? null : Reflect.method(gl, new Class<?>[]{i}, "glEnable");
        disable = unused ? null : Reflect.method(gl, new Class<?>[]{i}, "glDisable");
        scissor = unused ? null : Reflect.method(gl, new Class<?>[]{i, i, i, i}, "glScissor");
    }

    /** Returns false if the picture is not ready. */
    boolean screen(Object context, boolean shaded) throws ReflectiveOperationException {
        return intro.background(context, shaded ? SHADE : 0);
    }

    private int[] box(Object list) {
        if (left == null) {
            return new int[]{Reflect.callInt(getLeft, list), Reflect.callInt(getTop, list), Reflect.callInt(getRight, list), Reflect.callInt(getBottom, list)};
        }
        return new int[]{(Integer) Reflect.get(left, list), (Integer) Reflect.get(top, list), (Integer) Reflect.get(right, list), (Integer) Reflect.get(bottom, list)};
    }

    private void cut(Object context, int left, int top, int right, int bottom) {
        int[] pixels = intro.toPixels(context, new int[]{left, top, right, bottom});
        Reflect.call(enable, null, GL_SCISSOR_TEST);
        Reflect.call(scissor, null, pixels[0], pixels[1], pixels[2], pixels[3]);
    }

    void beforeList(Object context, Object list) throws ReflectiveOperationException {
        if (dirt != null && !(Boolean) Reflect.get(dirt, list)) return; // it lets the screen be seen
        if (!intro.hasBackground()) return;
        this.list = list;
        int[] box = box(list);
        // Some screens have no other background than the dirt around their list.
        boolean around = dirt == null ? left != null : dirtAround != null && (Boolean) Reflect.get(dirtAround, list);
        if (around) {
            cut(context, box[0], 0, box[2], intro.height(context));
            intro.background(context, SHADE);
            if (cutByGame) Reflect.call(disable, null, GL_SCISSOR_TEST);
        }
        if (!cutByGame) cut(context, box[0], box[1], box[2], box[3]);
        if (dirt == null) return;
        hadDirt = true;
        Reflect.set(dirt, list, false);
        if (dirtAround != null) {
            hadDirtAround = (Boolean) Reflect.get(dirtAround, list);
            Reflect.set(dirtAround, list, false);
        }
        intro.shade(context, box, LIST_SHADE);
    }

    /** Up to 1.15.2, once the dirt is there and before the lines. */
    void insideList(Object list) throws ReflectiveOperationException {
        if (this.list != list || dirt != null) return;
        intro.background(null, SHADE);
        intro.shade(null, box(list), LIST_SHADE);
    }

    void afterList(Object list) {
        if (this.list != list) return;
        this.list = null;
        if (!cutByGame) Reflect.call(disable, null, GL_SCISSOR_TEST);
        if (hadDirt) Reflect.set(dirt, list, true);
        if (hadDirtAround) Reflect.set(dirtAround, list, true);
        hadDirt = hadDirtAround = false;
    }
}
