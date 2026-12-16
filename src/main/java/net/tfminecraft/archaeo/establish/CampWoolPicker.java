package net.tfminecraft.archaeo.establish;

import net.tfminecraft.archaeo.Texts;
import net.tfminecraft.archaeo.model.Site;
import org.bukkit.Bukkit;
import org.bukkit.DyeColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import java.util.UUID;

/**
 * Director palette for one camp wool role. Slots 0–15 are the vanilla colours.
 */
public final class CampWoolPicker implements InventoryHolder {
    static final int SLOT_BACK = CampGui.SLOT_BACK;

    private final UUID siteId;
    private final CampWoolRole role;
    private Inventory inventory;

    /**
     * @param siteId excavation
     * @param role primary ({@code W}) or secondary ({@code R})
     */
    public CampWoolPicker(UUID siteId, CampWoolRole role) {
        this.siteId = siteId;
        this.role = role;
    }

    /**
     * @return excavation id
     */
    public UUID siteId() {
        return siteId;
    }

    /**
     * @return which tent wool this palette edits
     */
    public CampWoolRole role() {
        return role;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Inventory getInventory() {
        return inventory;
    }

    /**
     * @param player director
     * @param site excavation
     */
    public void open(Player player, Site site) {
        DyeColor fallback = role == CampWoolRole.PRIMARY ? DyeColor.WHITE : DyeColor.RED;
        String stored = role == CampWoolRole.PRIMARY ? site.getCampWoolPrimary() : site.getCampWoolSecondary();
        DyeColor current = CampWools.parse(stored, fallback);
        inventory = Bukkit.createInventory(this, 27, Texts.menuTitle(
                role == CampWoolRole.PRIMARY ? "colour-menu.primary" : "colour-menu.secondary"));
        DyeColor[] palette = CampWools.palette();
        for (int i = 0; i < palette.length; i++) {
            DyeColor color = palette[i];
            inventory.setItem(i, Texts.icon(
                    CampWools.woolOf(color.name(), fallback),
                    Texts.lines(color == current ? "colour-menu.current" : "colour-menu.option",
                            "colour", CampWools.label(color))));
        }
        inventory.setItem(SLOT_BACK, Texts.button(Material.BARRIER, "back", "board.back"));
        net.tfminecraft.archaeo.ownership.CharacterActors.open(player, inventory);
    }

    /**
     * @param slot clicked top slot
     * @return colour for that palette cell, or {@code null} if it is not a wool choice
     */
    static DyeColor colorAt(int slot) {
        DyeColor[] palette = CampWools.palette();
        if (slot < 0 || slot >= palette.length) {
            return null;
        }
        return palette[slot];
    }
}
