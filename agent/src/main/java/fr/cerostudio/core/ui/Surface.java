package fr.cerostudio.core.ui;

/** Where a {@link Canvas} shows its picture: square tiles, in real pixels of the window. */
public interface Surface {

    int TILE = 256;

    /** Replaces a tile. The array holds TILE * TILE colors in ARGB, and is reused by the caller. */
    void upload(int tile, int[] argb);

    /** Draws a tile with its top left corner at this pixel. */
    void show(int tile, int x, int y);
}
