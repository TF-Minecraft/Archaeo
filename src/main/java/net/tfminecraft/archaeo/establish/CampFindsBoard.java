package net.tfminecraft.archaeo.establish;

import net.tfminecraft.archaeo.Texts;
import net.kyori.adventure.text.Component;
import net.tfminecraft.archaeo.config.ArtifactTemplate;
import net.tfminecraft.archaeo.config.CatalogRegistry;
import net.tfminecraft.archaeo.item.RecoveredFindItem;
import net.tfminecraft.archaeo.model.BuriedFind;
import net.tfminecraft.archaeo.model.FindState;
import net.tfminecraft.archaeo.model.Site;
import net.tfminecraft.archaeo.model.SiteStatus;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Finds register for one excavation: every piece that has left the cut, including those lost in it.
 */
public final class CampFindsBoard implements InventoryHolder {
    static final int SLOT_REPORT = 18;
    static final int SLOT_BACK = CampGui.SLOT_BACK;
    private static final int LIST_SLOTS = CampGui.LIST_SLOTS;

    private final UUID siteId;
    private final boolean director;
    private final CatalogRegistry catalogs;
    private final RecoveredFindItem recovered;
    private final List<UUID> finds = new ArrayList<>();
    private Inventory inventory;

    /**
     * @param siteId excavation
     * @param director whether the viewer may issue the closing report
     * @param catalogs artifact labels
     * @param recovered pack-aware icons for each find
     */
    public CampFindsBoard(UUID siteId, boolean director, CatalogRegistry catalogs, RecoveredFindItem recovered) {
        this.siteId = siteId;
        this.director = director;
        this.catalogs = catalogs;
        this.recovered = recovered;
    }

    /**
     * @return excavation id
     */
    public UUID siteId() {
        return siteId;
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
        List<BuriedFind> register = site.cataloguedFinds();
        finds.clear();
        for (BuriedFind find : register) {
            finds.add(find.getId());
        }
        inventory = Bukkit.createInventory(this, 27, Texts.menuTitle("finds-menu.title"));
        int shown = Math.min(register.size(), LIST_SLOTS);
        for (int i = 0; i < shown; i++) {
            inventory.setItem(i, rowItem(site, register.get(i)));
        }
        if (director && site.getStatus() == SiteStatus.EXHAUSTED) {
            inventory.setItem(SLOT_REPORT, Texts.icon(Material.WRITTEN_BOOK, Texts.lines("finds-menu.report")));
        }
        inventory.setItem(SLOT_BACK, Texts.button(Material.BARRIER, "back", "board.back"));
        net.tfminecraft.archaeo.ownership.CharacterActors.open(player, inventory);
    }

    /**
     * @param slot clicked top slot
     * @return find id, or {@code null}
     */
    UUID findAt(int slot) {
        if (slot < 0 || slot >= finds.size() || slot >= LIST_SLOTS) {
            return null;
        }
        return finds.get(slot);
    }

    /**
     * @param site excavation
     * @param find archive row
     * @return list icon
     */
    private ItemStack rowItem(Site site, BuriedFind find) {
        ArtifactTemplate template = catalogs.artifact(find.getArtifactId());
        String name = find.shownName(template == null ? null : template.displayName());
        String number = find.publicNumber(site);
        List<Component> lines = Texts.lines("finds-menu.row",
                "find", name, "number", number == null ? "—" : number, "stratum", find.getStratumId());
        lines.addAll(Texts.lines(statusKey(find), "status", find.catalogStatusLabel()));
        lines.addAll(Texts.lines("finds-menu.open"));
        ItemStack base = recovered.baseStack(template, find);
        ItemStack icon = base == null ? new ItemStack(Material.BRICK) : base.clone();
        icon.setAmount(1);
        return Texts.icon(icon, lines);
    }

    /**
     * @param find archive row
     * @return message key that colours the status line
     */
    private static String statusKey(BuriedFind find) {
        if (find.getState() == FindState.LOST) {
            return "finds-menu.status-lost";
        }
        if (find.isCatalogued()) {
            return "finds-menu.status-done";
        }
        if (find.isStudied() || find.hasFieldSketch() || find.isLabCleaned()) {
            return "finds-menu.status-started";
        }
        return "finds-menu.status";
    }
}
