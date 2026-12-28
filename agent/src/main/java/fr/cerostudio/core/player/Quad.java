package fr.cerostudio.core.player;

/** One face: four corners (x, y, z, u, v), and the direction it looks at. */
public final class Quad {

    public final float[][] corners;
    public final float[] normal;

    Quad(float[][] corners, float[] normal) {
        this.corners = corners;
        this.normal = normal;
    }
}
