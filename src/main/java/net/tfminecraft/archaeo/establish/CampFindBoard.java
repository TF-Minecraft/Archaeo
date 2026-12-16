package net.tfminecraft.archaeo.establish;

import net.tfminecraft.archaeo.Texts;
import net.kyori.adventure.text.Component;
import net.tfminecraft.archaeo.config.ArtifactTemplate;
import net.tfminecraft.archaeo.config.CatalogRegistry;
import net.tfminecraft.archaeo.item.RecoveredFindItem;
import net.tfminecraft.archaeo.model.BuriedFind;
import net.tfminecraft.archaeo.model.FindInterpretation;
import net.tfminecraft.archaeo.model.FindState;
import net.tfminecraft.archaeo.model.Site;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.UUID;

/**
 * One find's consultation page in the excavation archive: identity, provenience, condition, and signed readings.
 */
public final class CampFindBoard implements InventoryHolder {
    static final int SLOT_IDENTITY = 4;
    static final int SLOT_BACK = CampGui.SLOT_BACK;
    static final int SLOT_PROVENIENCE = 11;
    static final int SLOT_CONDITION = 13;
    static final int SLOT_READINGS = 15;

    private final UUID siteId;
    private final UUID findId;
    private final CatalogRegistry catalogs;
    private final boolean museum;
    private Inventory inventory;

    /**
     * Consultation page opened from the excavation finds register.
     *
     * @param siteId excavation
     * @param findId archive row
     * @param catalogs materials, rarity, and interpretation labels
     */
    public CampFindBoard(UUID siteId, UUID findId, CatalogRegistry catalogs) {
        this(siteId, findId, catalogs, false);
    }

    /**
     * @param siteId excavation
     * @param findId archive row
     * @param catalogs materials, rarity, and interpretation labels
     * @param museum when true, this is a world plaque: no cabinet hint, and Back closes
     */
    public CampFindBoard(UUID siteId, UUID findId, CatalogRegistry catalogs, boolean museum) {
        this.siteId = siteId;
        this.findId = findId;
        this.catalogs = catalogs;
        this.museum = museum;
    }

    /**
     * @return excavation id
     */
    public UUID siteId() {
        return siteId;
    }

    /**
     * @return archive row id
     */
    public UUID findId() {
        return findId;
    }

    /**
     * @return whether this window was opened from a displayed piece, not the camp register
     */
    public boolean isMuseum() {
        return museum;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Inventory getInventory() {
        return inventory;
    }

    /**
     * @param player viewer
     * @param site excavation
     */
    public void open(Player player, Site site) {
        BuriedFind find = site.findById(findId).orElse(null);
        if (find == null) {
            player.closeInventory();
            return;
        }
        ArtifactTemplate template = catalogs.artifact(find.getArtifactId());
        String number = find.publicNumber(site);
        String title = number == null ? Texts.word("find-menu.no-number") : number;
        if (title.length() > 32) {
            title = title.substring(0, 32);
        }
        inventory = Bukkit.createInventory(this, 27, Texts.menuTitle("find-menu.title", "number", title));
        ItemStack filler = Texts.filler();
        for (int slot = 0; slot < 27; slot++) {
            inventory.setItem(slot, filler);
        }
        inventory.setItem(SLOT_IDENTITY, identityItem(template, find, number));
        inventory.setItem(SLOT_PROVENIENCE, provenienceItem(player, site, find));
        inventory.setItem(SLOT_CONDITION, conditionItem(find));
        inventory.setItem(SLOT_READINGS, readingsItem(find));
        inventory.setItem(SLOT_BACK, museum
                ? Texts.button(Material.BARRIER, "close", "find-menu.leave")
                : Texts.button(Material.BARRIER, "back", "find-menu.back"));
        net.tfminecraft.archaeo.ownership.CharacterActors.open(player, inventory);
    }

    /**
     * Catalog identity that grows with cabinet work: material after cleaning, rarity after a filed sketch.
     *
     * @param template catalog row, or {@code null}
     * @param find archive row
     * @param number public inventory number
     * @return identity icon
     */
    private ItemStack identityItem(ArtifactTemplate template, BuriedFind find, String number) {
        String name = find.shownName(template == null ? null : template.displayName());
        List<Component> lines = Texts.lines("find-menu.find",
                "find", name, "number", number == null ? "—" : number, "status", find.catalogStatusLabel());
        if (template != null && RecoveredFindItem.conditionKnown(find)) {
            lines.addAll(Texts.lines("find-menu.material",
                    "material", catalogs.materialDisplayName(template.material())));
        }
        if (find.hasFieldSketch() && template != null) {
            lines.add(Texts.itemLine(catalogs.rarityLoreLine(template)));
        }
        if (!museum) {
            String hint = RecoveredFindItem.nextCabinetHint(template, find, catalogs);
            if (hint != null) {
                lines.add(Texts.itemLine(hint));
            }
        }
        return Texts.icon(Material.NAME_TAG, lines);
    }

    /**
     * @param player viewer
     * @param site excavation
     * @param find archive row
     * @return provenience card
     */
    private static ItemStack provenienceItem(Player player, Site site, BuriedFind find) {
        return Texts.icon(Material.MAP, Texts.lines("find-menu.provenience", "site", RecoveredFindItem.siteName(site),
                "stratum", find.getStratumId(), "player", CampNames.of(player, find.getRecoveredBy())));
    }

    /**
     * @param find archive row
     * @return condition card
     */
    private ItemStack conditionItem(BuriedFind find) {
        String grade = catalogs.pick().conservation().gradeLabel(find.getConservation());
        List<Component> lines = Texts.lines("find-menu.condition");
        if (RecoveredFindItem.conditionKnown(find)) {
            lines.addAll(Texts.lines(grade.isBlank() ? "find-menu.conservation" : "find-menu.conservation-graded",
                    "conservation", find.getConservation(), "grade", grade));
        } else {
            // Register rows have left the cut, so a piece that is neither cleaned nor lost is recovered.
            lines.addAll(Texts.lines("find-menu.condition-unknown"));
        }
        if (find.isDisturbedBeforeDig()) {
            lines.addAll(Texts.lines("find-menu.disturbed"));
        }
        if (find.isFieldDamaged()) {
            lines.addAll(Texts.lines("find-menu.hurt"));
        }
        if (find.getState() == FindState.LOST) {
            lines.addAll(Texts.lines("find-menu.lost"));
        }
        return Texts.icon(Material.SPYGLASS, lines);
    }

    /**
     * @param find archive row
     * @return readings card
     */
    private ItemStack readingsItem(BuriedFind find) {
        List<Component> lines = Texts.lines("find-menu.readings");
        if (find.getInterpretations().isEmpty()) {
            lines.addAll(Texts.lines("find-menu.no-readings"));
            return Texts.icon(Material.WRITABLE_BOOK, lines);
        }
        for (FindInterpretation reading : find.getInterpretations()) {
            lines.addAll(Texts.lines("find-menu.reading", "reading", RecoveredFindItem.readingPhrase(reading, catalogs),
                    "player", CampNames.of(null, reading.author())));
        }
        return Texts.icon(Material.WRITTEN_BOOK, lines);
    }
}
