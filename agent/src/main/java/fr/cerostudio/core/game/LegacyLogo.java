package fr.cerostudio.core.game;

import fr.cerostudio.api.CeroApi;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Up to 1.12.2, the letters of the font are drawn one by one: draws the one of the logo. */
final class LegacyLogo {

    static final int WIDTH = 10; // with the space after it
    private static final int SIZE = 9;
    private static final int GL_TRIANGLE_STRIP = 5;

    private final Object textures;
    private final Method bind;
    private final Object id;
    private final Field x;
    private final Field y;
    private final Method begin;
    private final Method end;
    private final Method corner;
    private final Method point;

    LegacyLogo(ClassLoader loader, Class<?> font) throws ReflectiveOperationException {
        Class<?> game = Reflect.type(loader, "net.minecraft.client.Minecraft");
        textures = Reflect.call(Reflect.method(game, "func_110434_K"), Reflect.call(Reflect.method(game, "func_71410_x"), null));
        Class<?> resource = Reflect.type(loader, "net.minecraft.util.ResourceLocation");
        bind = Reflect.method(textures.getClass(), new Class<?>[]{resource}, "func_110577_a");
        id = resource.getConstructor(String.class).newInstance("cero:logo");
        Object texture = Reflect.type(loader, "net.minecraft.client.renderer.texture.DynamicTexture")
                .getConstructor(BufferedImage.class).newInstance(image());
        Reflect.call(Reflect.method(textures.getClass(), new Class<?>[]{resource,
                Reflect.type(loader, "net.minecraft.client.renderer.texture.ITextureObject")}, "func_110579_a"), textures, id, texture);
        x = Reflect.field(font, "field_78295_j");
        y = Reflect.field(font, "field_78296_k");
        Class<?> gl = Reflect.type(loader, "org.lwjgl.opengl.GL11");
        begin = Reflect.method(gl, new Class<?>[]{int.class}, "glBegin");
        end = Reflect.method(gl, "glEnd");
        corner = Reflect.method(gl, new Class<?>[]{float.class, float.class}, "glTexCoord2f");
        point = Reflect.method(gl, new Class<?>[]{float.class, float.class, float.class}, "glVertex3f");
    }

    private static BufferedImage image() {
        try (InputStream in = CeroApi.class.getResourceAsStream("/cero/font/logo.png")) {
            return ImageIO.read(in);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** With the current color, like the other letters: darker for the shadow. */
    float draw(Object font) {
        Reflect.call(bind, textures, id);
        float left = (Float) Reflect.get(x, font);
        float top = (Float) Reflect.get(y, font) - 1;
        Reflect.call(begin, null, GL_TRIANGLE_STRIP);
        for (int i = 0; i < 4; i++) {
            float right = i / 2;
            float bottom = i % 2;
            Reflect.call(corner, null, right, bottom);
            Reflect.call(point, null, left + right * SIZE, top + bottom * SIZE, 0f);
        }
        Reflect.call(end, null);
        return WIDTH;
    }
}
