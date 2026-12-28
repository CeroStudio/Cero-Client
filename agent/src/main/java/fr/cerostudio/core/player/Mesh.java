package fr.cerostudio.core.player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Boxes with a texture, in the units of the game: 16 for a block, y goes down, the origin is the joint of the part. */
public final class Mesh {

    private final List<Quad> quads = new ArrayList<>();
    private final float textureWidth;
    private final float textureHeight;

    public Mesh(int textureWidth, int textureHeight) {
        this.textureWidth = textureWidth;
        this.textureHeight = textureHeight;
    }

    public List<Quad> quads() {
        return Collections.unmodifiableList(quads);
    }

    /**
     * Adds a box, with its texture unfolded like everywhere in Minecraft.
     *
     * @param u    left of the texture
     * @param v    top of the texture
     * @param grow added on every side, without changing the texture
     */
    public Mesh box(int u, int v, float x, float y, float z, int width, int height, int depth, float grow) {
        return box(u, v, x, y, z, width, height, depth, grow, false);
    }

    /** @param mirror flips the texture from left to right: up to 1.7, both arms and both legs share the same one */
    public Mesh box(int u, int v, float x, float y, float z, int width, int height, int depth, float grow, boolean mirror) {
        float left = x - grow, right = x + width + grow;
        float top = y - grow, bottom = y + height + grow;
        float front = z - grow, back = z + depth + grow;
        if (mirror) {
            float swap = left;
            left = right;
            right = swap;
        }
        int side = mirror ? -1 : 1;
        int u1 = u + depth, u2 = u1 + width, u3 = u2 + depth, v1 = v + depth, v2 = v1 + height;
        face(new float[][]{{right, top, back}, {right, top, front}, {right, bottom, front}, {right, bottom, back}}, u2, v1, u3, v2, side, 0, 0);
        face(new float[][]{{left, top, front}, {left, top, back}, {left, bottom, back}, {left, bottom, front}}, u, v1, u1, v2, -side, 0, 0);
        face(new float[][]{{right, top, back}, {left, top, back}, {left, top, front}, {right, top, front}}, u1, v, u2, v1, 0, -1, 0);
        face(new float[][]{{right, bottom, front}, {left, bottom, front}, {left, bottom, back}, {right, bottom, back}}, u2, v1, u2 + width, v, 0, 1, 0);
        face(new float[][]{{right, top, front}, {left, top, front}, {left, bottom, front}, {right, bottom, front}}, u1, v1, u2, v2, 0, 0, -1);
        face(new float[][]{{left, top, back}, {right, top, back}, {right, bottom, back}, {left, bottom, back}}, u3, v1, u3 + width, v2, 0, 0, 1);
        return this;
    }

    /** The first corner has the end of the texture in u, and the turn is always the same seen from outside. */
    private void face(float[][] points, float u1, float v1, float u2, float v2, float nx, float ny, float nz) {
        float[][] corners = new float[4][];
        for (int i = 0; i < 4; i++) {
            float u = i == 0 || i == 3 ? u2 : u1;
            float v = i < 2 ? v1 : v2;
            corners[i] = new float[]{points[i][0], points[i][1], points[i][2], u / textureWidth, v / textureHeight};
        }
        float[] a = corners[0], b = corners[1], c = corners[2];
        float[] turn = cross(b[0] - a[0], b[1] - a[1], b[2] - a[2], c[0] - b[0], c[1] - b[1], c[2] - b[2]);
        if (turn[0] * nx + turn[1] * ny + turn[2] * nz < 0) {
            corners = new float[][]{corners[3], corners[2], corners[1], corners[0]};
        }
        quads.add(new Quad(corners, new float[]{nx, ny, nz}));
    }

    private static float[] cross(float ax, float ay, float az, float bx, float by, float bz) {
        return new float[]{ay * bz - az * by, az * bx - ax * bz, ax * by - ay * bx};
    }
}
