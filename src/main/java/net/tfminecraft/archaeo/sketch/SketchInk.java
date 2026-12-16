package net.tfminecraft.archaeo.sketch;

import net.tfminecraft.archaeo.Texts;
import java.awt.Color;
import java.util.Locale;

/**
 * Field-notebook pigments. Paper is erase-only; the inventory palette selects strokes.
 * Existing entries must keep their order: saved sketches store these ordinals.
 */
public enum SketchInk {
    PAPER(247, 236, 214),
    CHARCOAL(36, 32, 30),
    RED(168, 42, 36),
    OCHRE(186, 122, 48),
    SLATE(62, 92, 138),
    MOSS(72, 108, 58),

    // Append new pigments so existing map items and autosaves retain their colours.
    LIGHT_CHARCOAL(145, 140, 133),
    DARK_CHARCOAL(15, 14, 13),
    LIGHT_RED(214, 120, 99),
    DARK_RED(105, 26, 25),
    LIGHT_OCHRE(229, 190, 111),
    DARK_OCHRE(120, 76, 31),
    LIGHT_SLATE(137, 167, 195),
    DARK_SLATE(38, 46, 66),
    LIGHT_MOSS(139, 163, 102),
    DARK_MOSS(41, 59, 35),
    BROWN(117, 79, 49),
    LIGHT_BROWN(182, 139, 100),
    DARK_BROWN(68, 45, 30),
    IVORY(225, 214, 180),
    LIGHT_IVORY(255, 255, 255),
    DARK_IVORY(180, 178, 172),
    TURQUOISE(48, 139, 139),
    LIGHT_TURQUOISE(121, 190, 179),
    DARK_TURQUOISE(28, 80, 83),
    VIOLET(126, 82, 145),
    LIGHT_VIOLET(190, 125, 205),
    DARK_VIOLET(78, 41, 88);

    private final Color color;

    /**
     * @param red 0–255
     * @param green 0–255
     * @param blue 0–255
     */
    SketchInk(int red, int green, int blue) {
        this.color = new Color(red, green, blue);
    }

    /**
     * @return nearest-match RGB for {@code MapCanvas#setPixelColor}
     */
    public Color color() {
        return color;
    }

    /**
     * @return palette and HUD name
     */
    public String label() {
        return Texts.word("ink." + name().toLowerCase(Locale.ROOT).replace('_', '-'));
    }
}
