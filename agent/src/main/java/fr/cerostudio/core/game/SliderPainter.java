package fr.cerostudio.core.game;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.draw.Draw;
import fr.cerostudio.core.ui.Theme;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

/** The value of a slider of the game: a filled part with a thin handle, on the picture of a button. The text comes later. */
final class SliderPainter {

    private static final float RADIUS = 5;      // like the buttons
    private static final float HANDLE = 2;
    private static final float MARGIN = 4;

    private final Field x;
    private final Field y;
    private final Field width;
    private final Field height;
    private final Field active;
    private final Map<Class<?>, Field> values = new HashMap<>();

    SliderPainter(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> widget = Reflect.type(loader, "net.minecraft.client.gui.components.AbstractWidget", "net.minecraft.client.gui.GuiButton");
        x = Reflect.field(widget, "x", "field_146128_h");
        y = Reflect.field(widget, "y", "field_146129_i");
        width = Reflect.field(widget, "width", "field_146120_f");
        height = Reflect.field(widget, "height", "field_146121_g");
        active = Reflect.field(widget, "active", "field_146124_l");
    }

    /** From 0 to 1. Up to 1.12.2, each kind of slider has its own. */
    private float value(Object slider) throws NoSuchFieldException {
        Field field = values.get(slider.getClass());
        if (field == null) {
            field = Reflect.field(slider.getClass(), "value", "field_146134_p", "field_146156_o", "field_175227_p");
            values.put(slider.getClass(), field);
        }
        return Math.max(0, Math.min(1, ((Number) Reflect.get(field, slider)).floatValue()));
    }

    void draw(BaseDraw draw, Object slider) throws NoSuchFieldException {
        int left = (Integer) Reflect.get(x, slider), top = (Integer) Reflect.get(y, slider);
        int w = (Integer) Reflect.get(width, slider), h = (Integer) Reflect.get(height, slider);
        boolean enabled = (Boolean) Reflect.get(active, slider);
        float smallest = HANDLE + 2 * MARGIN;
        float filled = smallest + value(slider) * (w - smallest);
        int accent = CeroApi.launcherSettings().accentColor() | 0xFF000000;
        int handle = Theme.mix(accent, 0xFFFFFFFF, 0.35f); // not white: the text goes over it
        draw.roundRect(left, top, filled, h, RADIUS, Draw.fade(accent, enabled ? 0.55f : 0.2f));
        draw.roundRect(left + filled - MARGIN - HANDLE, top + MARGIN, HANDLE, h - 2 * MARGIN, HANDLE / 2, Draw.fade(handle, enabled ? 1 : 0.4f));
    }
}
