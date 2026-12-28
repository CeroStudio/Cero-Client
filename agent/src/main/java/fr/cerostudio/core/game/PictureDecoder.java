package fr.cerostudio.core.game;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;

/** Reads JPEG and PNG files, on any thread: with the library that comes with the game, or that of Java up to 1.12.2. */
final class PictureDecoder {

    /** Four bytes for each pixel: red, green, blue, alpha. */
    static final class Picture {
        final ByteBuffer pixels;
        final int width;
        final int height;
        final long address; // to give back, or 0

        Picture(ByteBuffer pixels, int width, int height, long address) {
            this.pixels = pixels;
            this.width = width;
            this.height = height;
            this.address = address;
        }

        /** Makes it transparent where the other one is dark. */
        void cut(Picture holes) {
            IntBuffer colors = pixels.duplicate().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
            IntBuffer shades = holes.pixels.duplicate().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
            for (int i = 0; i < width * height; i++) colors.put(i, colors.get(i) & 0xFFFFFF | shades.get(i) << 24);
        }
    }

    private final Method load; // null up to 1.12.2
    private final Method free;
    private final Method address;
    private final Method buffer;

    PictureDecoder(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> stb = Reflect.findType(loader, "org.lwjgl.stb.STBImage");
        if (stb == null) {
            load = null;
            free = null;
            address = null;
            buffer = null;
            return;
        }
        load = Reflect.method(stb, new Class<?>[]{long.class, int.class, long.class, long.class, long.class, int.class}, "nstbi_load_from_memory");
        free = Reflect.method(stb, new Class<?>[]{long.class}, "nstbi_image_free");
        Class<?> memory = Reflect.type(loader, "org.lwjgl.system.MemoryUtil");
        address = Reflect.method(memory, new Class<?>[]{ByteBuffer.class}, "memAddress");
        buffer = Reflect.method(memory, new Class<?>[]{long.class, int.class}, "memByteBuffer");
    }

    Picture decode(byte[] file) {
        return load == null ? withJava(file) : withLibrary(file);
    }

    void free(Picture picture) {
        if (picture.address != 0) Reflect.call(free, null, picture.address);
    }

    private Picture withLibrary(byte[] file) {
        ByteBuffer data = ByteBuffer.allocateDirect(file.length);
        data.put(file);
        ((java.nio.Buffer) data).flip();
        ByteBuffer sizes = ByteBuffer.allocateDirect(12).order(ByteOrder.nativeOrder());
        long at = (Long) Reflect.call(address, null, sizes);
        long pixels = (Long) Reflect.call(load, null, Reflect.call(address, null, data), file.length, at, at + 4, at + 8, 4);
        if (pixels == 0) throw new IllegalStateException("Unreadable picture");
        int width = sizes.getInt(0);
        int height = sizes.getInt(4);
        return new Picture((ByteBuffer) Reflect.call(buffer, null, pixels, width * height * 4), width, height, pixels);
    }

    private static Picture withJava(byte[] file) {
        BufferedImage image;
        ImageReader reader = ImageIO.getImageReadersByFormatName(file[0] == (byte) 0xFF ? "jpeg" : "png").next();
        try {
            reader.setInput(new MemoryCacheImageInputStream(new ByteArrayInputStream(file)), true, true);
            image = reader.read(0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } finally {
            reader.dispose();
        }
        int width = image.getWidth();
        int height = image.getHeight();
        int[] colors = new int[width * height];
        if (image.getType() == BufferedImage.TYPE_3BYTE_BGR) {
            byte[] bytes = ((DataBufferByte) image.getRaster().getDataBuffer()).getData();
            for (int i = 0, from = 0; i < colors.length; i++, from += 3) {
                colors[i] = 0xFF000000 | (bytes[from] & 0xFF) << 16 | (bytes[from + 1] & 0xFF) << 8 | bytes[from + 2] & 0xFF;
            }
        } else if (image.getType() == BufferedImage.TYPE_BYTE_GRAY) {
            // Not getRGB, which would also change the brightness.
            byte[] bytes = ((DataBufferByte) image.getRaster().getDataBuffer()).getData();
            for (int i = 0; i < colors.length; i++) colors[i] = 0xFF000000 | (bytes[i] & 0xFF) * 0x10101;
        } else {
            image.getRGB(0, 0, width, height, colors, 0, width);
            for (int i = 0; i < colors.length; i++) {
                int c = colors[i];
                colors[i] = c & 0xFF00FF00 | c >> 16 & 0xFF | (c & 0xFF) << 16;
            }
        }
        ByteBuffer pixels = ByteBuffer.allocateDirect(colors.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        pixels.asIntBuffer().put(colors);
        return new Picture(pixels, width, height, 0);
    }
}
