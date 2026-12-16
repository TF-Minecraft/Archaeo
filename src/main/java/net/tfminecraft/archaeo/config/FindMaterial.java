package net.tfminecraft.archaeo.config;

import org.bukkit.Material;

import java.util.List;

/**
 * One entry from {@code materials.yml}: field-trace label, burial survival, and cabinet wipe look.
 *
 * @param id catalog key such as {@code ceramic}
 * @param displayName English name shown in chat and HUD
 * @param survival multiplier on the buried-condition roll; {@code 1.0} keeps the roll, lower rots
 * @param cleanGlass pane colour of a cleaned field cell
 * @param stains stain ids from {@code sketch.lab.stains} that may appear on this material
 */
public record FindMaterial(
        String id,
        String displayName,
        double survival,
        Material cleanGlass,
        List<String> stains
) {
    /**
     * @return infinitive for lore
     */
    public String firstStepVerb() {
        return "clean";
    }

    /**
     * @return pane used for a cleaned cell
     */
    public Material cleanPane() {
        return cleanGlass == null || cleanGlass.isAir() ? Material.WHITE_STAINED_GLASS_PANE : cleanGlass;
    }
}
