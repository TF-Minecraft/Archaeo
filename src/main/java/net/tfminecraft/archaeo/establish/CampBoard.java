package net.tfminecraft.archaeo.establish;

import net.tfminecraft.archaeo.Texts;
import net.kyori.adventure.text.Component;
import net.tfminecraft.archaeo.config.CatalogRegistry;
import net.tfminecraft.archaeo.config.HintTemplate;
import net.tfminecraft.archaeo.config.InterestSettings;
import net.tfminecraft.archaeo.config.StratumDefinition;
import net.tfminecraft.archaeo.model.BuriedFind;
import net.tfminecraft.archaeo.model.FindState;
import net.tfminecraft.archaeo.model.Site;
import net.tfminecraft.archaeo.model.SiteRole;
import net.tfminecraft.archaeo.model.SiteStatus;
import net.tfminecraft.archaeo.model.StratumBand;
import org.bukkit.Bukkit;
import org.bukkit.DyeColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Chest GUI for an excavation camp: site card, finds register, staff access, and director camp tools.
 *
 * <pre>
 *           [ Site ]                    [Close]
 *   [Finds] [Staff] [Dossier] [Limits]
 *   [Rename] [Pri]  [Sec]     [Move]
 * </pre>
 *
 * Navigation and director tools share columns 1, 3, 5 and 7 so the board stays centred
 * whether or not the bottom row is shown. Close sits on the top-right, away from wool,
 * move, and the nested-board Back corner. After the camp is filed, Limits becomes Location.
 */
public final class CampBoard implements InventoryHolder {
    static final int SLOT_INFO = 4;
    static final int SLOT_DOCUMENTATION = 10;
    static final int SLOT_PERSONAL = 12;
    static final int SLOT_INFORMATION = 14;
    static final int SLOT_LIMITS = 16;
    static final int SLOT_RENAME = 19;
    static final int SLOT_WOOL_PRIMARY = 21;
    static final int SLOT_WOOL_SECONDARY = 23;
    static final int SLOT_MOVE = 25;
    /** Top-right of the chest, opposite the centred Site card. */
    static final int SLOT_CLOSE = 8;
    /** Characters per lore line before a field note is broken. */
    private static final int LINE_WIDTH = 34;

    private final UUID siteId;
    private final boolean director;
    private final boolean canClose;
    private final CatalogRegistry catalogs;
    private Inventory inventory;

    /**
     * @param siteId excavation
     * @param director whether the viewer may edit camp and staff
     * @param canClose whether Close is shown (director or server staff, while the camp still stands)
     * @param catalogs strata labels and work-day size for the site card
     */
    public CampBoard(UUID siteId, boolean director, boolean canClose, CatalogRegistry catalogs) {
        this.siteId = siteId;
        this.director = director;
        this.canClose = canClose;
        this.catalogs = catalogs;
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
     * Opens the board for {@code player}.
     *
     * @param player viewer
     * @param site excavation
     */
    public void open(Player player, Site site) {
        String title = site.publicName();
        if (title.length() > 32) {
            title = title.substring(0, 32);
        }
        inventory = Bukkit.createInventory(this, 27, Texts.menuTitle("board.title", "site", title));
        ItemStack filler = Texts.filler();
        for (int slot = 0; slot < 27; slot++) {
            inventory.setItem(slot, filler);
        }
        inventory.setItem(SLOT_INFO, infoItem(player, site));
        inventory.setItem(SLOT_DOCUMENTATION, findsItem(site));
        inventory.setItem(SLOT_PERSONAL, staffItem(site));
        inventory.setItem(SLOT_INFORMATION, dossierItem(site));
        inventory.setItem(SLOT_LIMITS, site.getStatus() == SiteStatus.CLOSED ? locationItem(site) : limitsItem());
        if (director) {
            inventory.setItem(SLOT_RENAME, Texts.icon(Material.NAME_TAG, Texts.lines("board.rename")));
            inventory.setItem(SLOT_MOVE, Texts.icon(Material.CAMPFIRE, Texts.lines("board.move")));
            inventory.setItem(SLOT_WOOL_PRIMARY, Texts.icon(
                    CampWools.woolOf(site.getCampWoolPrimary(), DyeColor.WHITE),
                    Texts.lines("board.primary-colour", "colour",
                            CampWools.label(CampWools.parse(site.getCampWoolPrimary(), DyeColor.WHITE)))));
            inventory.setItem(SLOT_WOOL_SECONDARY, Texts.icon(
                    CampWools.woolOf(site.getCampWoolSecondary(), DyeColor.RED),
                    Texts.lines("board.secondary-colour", "colour",
                            CampWools.label(CampWools.parse(site.getCampWoolSecondary(), DyeColor.RED)))));
        }
        if (canClose) {
            List<Component> close = Texts.lines("board.close.name");
            close.addAll(Texts.lines("board.close.confirm"));
            if (site.getFinds().size() > 0 && site.completionPercent() < 100) {
                close.addAll(Texts.lines("board.close.unfinished", "percent", site.completionPercent()));
            }
            close.addAll(Texts.lines("board.close.result"));
            inventory.setItem(SLOT_CLOSE, Texts.icon(Material.LECTERN, close));
        }
        net.tfminecraft.archaeo.ownership.CharacterActors.open(player, inventory);
    }

    /**
     * @param player viewer (for director name lookup)
     * @param site excavation
     * @return site card
     */
    private ItemStack infoItem(Player player, Site site) {
        List<Component> lines = Texts.lines("board.site.name");
        lines.addAll(Texts.lines("board.site.site", "site", site.publicName()));
        lines.addAll(Texts.lines("board.site.director", "player", CampNames.of(player, site.getDirector())));
        lines.addAll(Texts.lines("board.site.status",
                "status", Texts.word("site-status." + site.getStatus().name().toLowerCase(Locale.ROOT))));
        if (site.getStatus() != SiteStatus.CLOSED) {
            lines.addAll(catalogs.pick().unlimitedWorkday()
                    ? Texts.lines("board.site.work-day-unlimited")
                    : Texts.lines("board.site.work-day",
                            "left", site.getJornadaPickLeft(), "total", catalogs.pick().jornadaActions()));
        }
        lines.addAll(Texts.lines("board.site.progress", "bar", progressBar(site)));
        if (site.getStatus() == SiteStatus.CLOSED) {
            lines.addAll(Texts.lines("board.site.completion", "percent", site.completionPercent()));
            lines.addAll(site.getFinds().isEmpty()
                    ? Texts.lines("board.site.no-finds")
                    : Texts.lines("board.site.settled",
                            "settled", site.settledFindCount(), "total", site.getFinds().size()));
        }
        lines.add(Component.empty());
        addStratumLines(lines, site);
        if (site.getStatus() == SiteStatus.EXHAUSTED) {
            lines.add(Component.empty());
            lines.addAll(Texts.lines("board.site.exhausted"));
        } else if (site.getStatus() == SiteStatus.CLOSED) {
            lines.add(Component.empty());
            lines.addAll(Texts.lines("board.site.closed"));
            if (site.getFinds().size() > 0 && site.completionPercent() < 100) {
                lines.addAll(Texts.lines("board.site.unfinished"));
            }
        }
        if (director) {
            lines.add(Component.empty());
            lines.addAll(Texts.lines("board.site.you-direct"));
        } else if (site.getExcavators().contains(net.tfminecraft.archaeo.ownership.CharacterActors.id(site, player))) {
            SiteRole role = site.roleOf(net.tfminecraft.archaeo.ownership.CharacterActors.id(site, player));
            lines.add(Component.empty());
            lines.addAll(Texts.lines("board.site.your-role", "role", Texts.role(role), "duty", Texts.duty(role)));
        }
        return Texts.icon(Material.WRITABLE_BOOK, lines);
    }

    /**
     * @param site excavation
     * @return staff button
     */
    private ItemStack staffItem(Site site) {
        int count = CampNames.roster(site).size();
        List<Component> lines = Texts.lines(count == 1 ? "board.staff-one" : "board.staff", "count", count);
        lines.addAll(Texts.lines(director ? "board.staff-manage" : "board.staff-read"));
        return Texts.icon(Material.PLAYER_HEAD, lines);
    }

    /**
     * @param site excavation
     * @return finds-register button
     */
    private ItemStack findsItem(Site site) {
        int filed = site.cataloguedFinds().size();
        List<Component> lines = Texts.lines(filed == 1 ? "board.finds-one" : "board.finds", "count", filed);
        if (director && site.getStatus() == SiteStatus.EXHAUSTED) {
            lines.addAll(Texts.lines("board.finds-report"));
        }
        return Texts.icon(Material.DECORATED_POT, lines);
    }

    /**
     * The prospecting dossier: what the survey suggested and the field notes it produced.
     * They live here rather than on the site card so that card stays a progress sheet.
     *
     * @param site excavation
     * @return information item
     */
    private ItemStack dossierItem(Site site) {
        List<Component> lines = Texts.lines("board.dossier.name");
        if (site.getInterest() != null) {
            InterestSettings interest = catalogs.interest(site.getInterest());
            String label = interest == null ? site.getInterest().yamlKey() : interest.displayName();
            lines.addAll(Texts.lines("board.dossier.interest", "interest", label));
            lines.add(Component.empty());
        }
        if (site.getHintIds().isEmpty()) {
            lines.addAll(Texts.lines("board.dossier.no-notes"));
            return Texts.icon(Material.FEATHER, lines);
        }
        lines.addAll(Texts.lines("board.dossier.notes"));
        for (String hintId : site.getHintIds()) {
            HintTemplate hint = catalogs.hint(hintId);
            wrap(lines, hint == null ? hintId : hint.text());
        }
        return Texts.icon(Material.FEATHER, lines);
    }

    /**
     * @return button that traces the prism for the viewer alone
     */
    private ItemStack limitsItem() {
        return Texts.icon(Material.ENDER_EYE,
                Texts.lines("board.limits", "seconds", catalogs.pick().limits().seconds()));
    }

    /**
     * After the camp is filed there is no prism to trace; this is where the cut was.
     *
     * @param site closed excavation
     * @return location card
     */
    private ItemStack locationItem(Site site) {
        return Texts.icon(Material.COMPASS, Texts.lines("board.location",
                "x", site.centerBlockX(), "y", site.getSurfaceY(), "z", site.centerBlockZ(), "biome", biomeLabel(site)));
    }

    /**
     * @param site excavation
     * @return biome at the dig centre, or {@code unknown} if the world is not loaded
     */
    private static String biomeLabel(Site site) {
        if (site.getWorldName() == null) {
            return Texts.word("board.unknown-biome");
        }
        World world = Bukkit.getWorld(site.getWorldName());
        if (world == null) {
            return Texts.word("board.unknown-biome");
        }
        try {
            Biome biome = world.getBiome(
                    site.centerBlockX(),
                    site.getSurfaceY(),
                    site.centerBlockZ());
            return titleCase(biomeKey(biome).getKey().replace('_', ' '));
        } catch (RuntimeException ignored) {
            return Texts.word("board.unknown-biome");
        }
    }

    /**
     * Prefers Spigot's {@code RegistryAware#getKeyOrNull}, which paper-api 1.21.10 does not
     * have, so it is looked up reflectively; otherwise falls back to {@link Biome#getKey()}.
     *
     * @param biome chunk biome
     * @return namespaced key
     */
    @SuppressWarnings("deprecation")
    private static NamespacedKey biomeKey(Biome biome) {
        try {
            Object value = biome.getClass().getMethod("getKeyOrNull").invoke(biome);
            if (value instanceof NamespacedKey key) {
                return key;
            }
        } catch (ReflectiveOperationException ignored) {
            // paper-api 1.21.10 has no RegistryAware#getKeyOrNull; use getKey below.
        }
        return biome.getKey();
    }

    /**
     * @param raw biome key path with spaces; namespaced keys are never empty
     * @return each word capitalised
     */
    private static String titleCase(String raw) {
        String[] words = raw.split(" ");
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < words.length; i++) {
            String word = words[i];
            if (word.isEmpty()) {
                continue;
            }
            if (text.length() > 0) {
                text.append(' ');
            }
            text.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return text.toString();
    }

    /**
     * Field notes are sentences, and lore lines are not: this breaks one note on word
     * boundaries and marks the continuation lines so the note still reads as one note.
     *
     * @param lines lore being built
     * @param text one field note
     */
    private static void wrap(List<Component> lines, String text) {
        StringBuilder line = new StringBuilder();
        String key = "board.dossier.note";
        for (String word : text.split("\\s+")) {
            if (line.length() > 0 && line.length() + word.length() + 1 > LINE_WIDTH) {
                lines.addAll(Texts.lines(key, "line", line));
                line.setLength(0);
                key = "board.dossier.note-more";
            }
            if (line.length() > 0) {
                line.append(' ');
            }
            line.append(word);
        }
        if (line.length() > 0) {
            lines.addAll(Texts.lines(key, "line", line));
        }
    }

    /**
     * One lore line per present band: recovered, generated total, and destroyed finds.
     *
     * @param lines site-card lore
     * @param site excavation
     */
    private void addStratumLines(List<Component> lines, Site site) {
        boolean any = false;
        for (StratumBand band : site.getStrata().values()) {
            if (!band.isPresent()) {
                continue;
            }
            any = true;
            lines.addAll(stratumLine(site, band));
        }
        if (!any) {
            lines.addAll(Texts.lines("board.site.no-strata"));
        }
    }

    /**
     * @param band present stratum
     * @return catalog display name, falling back to the roman id
     */
    private String stratumLabel(StratumBand band) {
        StratumDefinition definition = catalogs.stratum(band.getId());
        if (definition == null || definition.displayName().isBlank()) {
            return band.getId();
        }
        return definition.displayName();
    }

    /**
     * @param site excavation
     * @param band present stratum
     * @return recovered, total, and lost counts for that layer
     */
    private List<Component> stratumLine(Site site, StratumBand band) {
        int recovered = 0;
        int lost = 0;
        int total = 0;
        for (BuriedFind find : site.getFinds()) {
            if (!band.getId().equals(find.getStratumId())) {
                continue;
            }
            total++;
            if (find.getState() == FindState.RECOVERED) {
                recovered++;
            } else if (find.getState() == FindState.LOST) {
                lost++;
            }
        }
        return Texts.lines("board.site.stratum", "stratum", stratumLabel(band),
                "recovered", recovered, "total", total, "lost", lost);
    }

    /**
     * @param site excavation
     * @return recovered share of generated finds
     */
    private static String progressBar(Site site) {
        int total = site.getFinds().size();
        if (total <= 0) {
            return "—";
        }
        int recovered = 0;
        for (BuriedFind find : site.getFinds()) {
            if (find.getState() == FindState.RECOVERED) {
                recovered++;
            }
        }
        int filled = Math.round(10f * recovered / total);
        StringBuilder bar = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            bar.append(i < filled ? "█" : "░");
        }
        return bar + " " + recovered + "/" + total;
    }

    /**
     * Fixed wording for the printed report. The board reads its own from {@code messages.yml}.
     *
     * @param status lifecycle
     * @return English label
     */
    static String statusLabel(SiteStatus status) {
        return switch (status) {
            case HIDDEN -> "Hidden";
            case ESTABLISHED -> "Active";
            case EXHAUSTED -> "Finished";
            case CLOSED -> "Closed";
        };
    }
}
