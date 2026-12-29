package fr.cerostudio.api.draw;

import fr.cerostudio.api.game.ItemInfo;

/**
 * Draws on the HUD, in scaled screen coordinates. Only valid during the event that provides it.
 * Colors are ARGB: an alpha of 0 is invisible, use 0xFFRRGGBB for an opaque color.
 */
public interface Draw {

    int screenWidth();

    int screenHeight();

    int textWidth(String text);

    int textHeight();

    void text(String text, int x, int y, int argb, boolean shadow);

    void rect(int x, int y, int width, int height, int argb);

    /**
     * Draws a part of a texture at its real size (use {@link #scale} to resize it).
     *
     * @param id            "minecraft:textures/..." or "textures/..."
     * @param u             left of the part, in texture pixels
     * @param v             top of the part, in texture pixels
     * @param textureWidth  size of the whole texture, in pixels
     * @param textureHeight size of the whole texture, in pixels
     */
    default void texture(String id, int x, int y, float u, float v, int width, int height, int textureWidth, int textureHeight) {
        texture(id, x, y, u, v, width, height, textureWidth, textureHeight, 0xFFFFFFFF);
    }

    /** @param argb multiplies the colors and the transparency of the texture */
    void texture(String id, int x, int y, float u, float v, int width, int height, int textureWidth, int textureHeight, int argb);

    /** A rectangle with smooth rounded corners. The radius is reduced if there is not enough room. */
    void roundRect(float x, float y, float width, float height, float radius, int argb);

    /** The same color, more transparent. @param strength from 0 to 1 */
    static int fade(int argb, float strength) {
        return Math.round((argb >>> 24) * strength) << 24 | argb & 0xFFFFFF;
    }

    /** Draws an item like in the inventory, 16 pixels wide and high, without its count or its durability. */
    void item(ItemInfo item, int x, int y);

    /** Saves the current position and scale. Every push needs a matching {@link #pop}. */
    void push();

    /** Until {@link #pop}, covers the HUD of the game: in some versions, it is in front of what is drawn later. */
    void pushAboveHud();

    void pop();

    void translate(float x, float y);

    void scale(float factor);
}
