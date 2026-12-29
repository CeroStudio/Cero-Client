package fr.cerostudio.core.player;

import java.awt.image.BufferedImage;

/** Draws a player in a picture, for the menu. */
public final class Portrait {

    private static final float TURN = 0.45f;
    private static final float TILT = 0.14f;
    private static final float HEIGHT = 36; // what is seen, in pixels of a skin
    private static final int SAMPLES = 2;
    private static final Mesh CAPE = new Mesh(64, 32).box(0, 0, -5, 0, -1, 10, 16, 1, 0);

    private final int width;
    private final int height;
    private final int[] colors;
    private final float[] depths;

    private Portrait(int width, int height) {
        this.width = width;
        this.height = height;
        colors = new int[width * height];
        depths = new float[width * height];
    }

    /**
     * @param skin of 64 x 64
     * @param cape or null
     * @param back seen from behind
     */
    public static BufferedImage draw(BufferedImage skin, boolean slim, BufferedImage cape, boolean back, int width, int height) {
        return draw(skin, slim, cape, back ? Math.PI + TURN : TURN, width, height);
    }

    /** @param turn in radians, 0 from the front */
    public static BufferedImage draw(BufferedImage skin, boolean slim, BufferedImage cape, double turn, int width, int height) {
        Portrait portrait = new Portrait(width * SAMPLES, height * SAMPLES);
        PlayerModel model = slim ? PlayerModel.SLIM : PlayerModel.WIDE;
        int[] texture = pixels(skin);
        for (BodyPart part : BodyPart.values()) {
            for (Layer layer : Layer.values()) {
                for (Quad quad : model.mesh(part, layer).quads()) portrait.quad(quad, texture, skin.getWidth(), skin.getHeight(), joint(part), swing(part), false, turn);
            }
        }
        if (cape != null) {
            int[] cloth = pixels(cape);
            for (Quad quad : CAPE.quads()) portrait.quad(quad, cloth, cape.getWidth(), cape.getHeight(), new float[]{0, 0, 2.3f}, 0.17, true, turn);
        }
        return portrait.reduced();
    }

    private static int[] pixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    private static float[] joint(BodyPart part) {
        switch (part) {
            case RIGHT_ARM: return new float[]{-5, 2, 0};
            case LEFT_ARM: return new float[]{5, 2, 0};
            case RIGHT_LEG: return new float[]{-2, 12, 0};
            case LEFT_LEG: return new float[]{2, 12, 0};
            default: return new float[3];
        }
    }

    private static double swing(BodyPart part) {
        switch (part) {
            case RIGHT_ARM: case LEFT_LEG: return 0.15;
            case LEFT_ARM: case RIGHT_LEG: return -0.15;
            default: return 0;
        }
    }

    /** x, y, then the distance. */
    private static double[] place(float[] point, float[] joint, double swing, boolean behind, double turn) {
        double x = point[0], y = point[1] * Math.cos(swing) - point[2] * Math.sin(swing), z = point[1] * Math.sin(swing) + point[2] * Math.cos(swing);
        if (behind) {
            // Its outside is the front of the box.
            x = -x;
            y = point[1] * Math.cos(swing) + point[2] * Math.sin(swing);
            z = point[1] * Math.sin(swing) - point[2] * Math.cos(swing);
        }
        x += joint[0];
        y += joint[1] - 8; // the middle of the player
        z += joint[2];
        double across = x * Math.cos(turn) + z * Math.sin(turn), deep = z * Math.cos(turn) - x * Math.sin(turn);
        return new double[]{across, y * Math.cos(TILT) - deep * Math.sin(TILT), y * Math.sin(TILT) + deep * Math.cos(TILT)};
    }

    private void quad(Quad quad, int[] texture, int columns, int rows, float[] joint, double swing, boolean behind, double turn) {
        double zoom = height / HEIGHT;
        double[][] points = new double[4][];
        for (int i = 0; i < 4; i++) {
            points[i] = place(quad.corners[i], joint, swing, behind, turn);
            points[i][0] = points[i][0] * zoom + width / 2.0;
            points[i][1] = points[i][1] * zoom + height / 2.0;
        }
        double[] origin = place(new float[3], joint, swing, behind, turn), normal = place(quad.normal, joint, swing, behind, turn);
        for (int i = 0; i < 3; i++) normal[i] -= origin[i];
        if (normal[2] >= 0) return; // seen from the inside
        double light = Math.max(0.45, Math.min(1, 0.74 - 0.2 * normal[2] - 0.14 * normal[1] - 0.06 * normal[0]));

        // The view has no perspective: the face is a parallelogram, and the texture is straight on it.
        double[] a = points[0], b = points[1], c = points[3];
        double abx = b[0] - a[0], aby = b[1] - a[1], acx = c[0] - a[0], acy = c[1] - a[1], area = abx * acy - aby * acx;
        if (Math.abs(area) < 1e-6) return;
        float[] ta = quad.corners[0], tb = quad.corners[1], tc = quad.corners[3];
        int left = width, top = height, right = 0, bottom = 0;
        for (double[] point : points) {
            left = Math.min(left, (int) point[0]);
            top = Math.min(top, (int) point[1]);
            right = Math.max(right, (int) Math.ceil(point[0]));
            bottom = Math.max(bottom, (int) Math.ceil(point[1]));
        }
        for (int y = Math.max(0, top); y < Math.min(height, bottom); y++) {
            for (int x = Math.max(0, left); x < Math.min(width, right); x++) {
                double px = x + 0.5 - a[0], py = y + 0.5 - a[1];
                double s = (px * acy - py * acx) / area, t = (abx * py - aby * px) / area;
                if (s < 0 || t < 0 || s > 1 || t > 1) continue;
                float near = (float) (1000 - (a[2] + s * (b[2] - a[2]) + t * (c[2] - a[2])));
                int i = y * width + x;
                if (near <= depths[i]) continue;
                int u = texel(ta[3] + s * (tb[3] - ta[3]) + t * (tc[3] - ta[3]), columns, ta[3], tb[3], tc[3]);
                int v = texel(ta[4] + s * (tb[4] - ta[4]) + t * (tc[4] - ta[4]), rows, ta[4], tb[4], tc[4]);
                int color = texture[v * columns + u];
                if (color >>> 24 < 128) continue;
                depths[i] = near;
                colors[i] = 0xFF000000 | shade(color >> 16, light) << 16 | shade(color >> 8, light) << 8 | shade(color, light);
            }
        }
    }

    /** Never a pixel of the next face. */
    private static int texel(double place, int size, float a, float b, float c) {
        int first = Math.round(Math.min(a, Math.min(b, c)) * size), last = Math.round(Math.max(a, Math.max(b, c)) * size) - 1;
        return Math.max(first, Math.min(last, (int) (place * size)));
    }

    private static int shade(int color, double light) {
        return (int) ((color & 0xFF) * light);
    }

    /** Average of the samples, for smooth edges. */
    private BufferedImage reduced() {
        BufferedImage image = new BufferedImage(width / SAMPLES, height / SAMPLES, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int count = 0, r = 0, g = 0, b = 0;
                for (int i = 0; i < SAMPLES * SAMPLES; i++) {
                    int color = colors[(y * SAMPLES + i / SAMPLES) * width + x * SAMPLES + i % SAMPLES];
                    if (color == 0) continue;
                    count++;
                    r += color >> 16 & 0xFF;
                    g += color >> 8 & 0xFF;
                    b += color & 0xFF;
                }
                if (count > 0) image.setRGB(x, y, count * 255 / (SAMPLES * SAMPLES) << 24 | r / count << 16 | g / count << 8 | b / count);
            }
        }
        return image;
    }
}
