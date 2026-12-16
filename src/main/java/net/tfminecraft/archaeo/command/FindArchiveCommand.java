package net.tfminecraft.archaeo.command;

import net.tfminecraft.archaeo.Texts;
import net.tfminecraft.archaeo.config.ArtifactTemplate;
import net.tfminecraft.archaeo.config.CatalogRegistry;
import net.tfminecraft.archaeo.item.RecoveredFindItem;
import net.tfminecraft.archaeo.model.BuriedFind;
import net.tfminecraft.archaeo.model.FindState;
import net.tfminecraft.archaeo.model.Site;
import net.tfminecraft.archaeo.site.SitePurge;
import net.tfminecraft.archaeo.site.SiteRepository;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Collectors;

/** Staff inspection, removal, and restoration of individual recovered pieces. */
final class FindArchiveCommand {
    private static final int PAGE_SIZE = 8;
    private final SiteRepository sites;
    private final CatalogRegistry catalogs;
    private final RecoveredFindItem recovered;
    private final SitePurge purge;

    FindArchiveCommand(SiteRepository sites, CatalogRegistry catalogs, RecoveredFindItem recovered, SitePurge purge) {
        this.sites = sites;
        this.catalogs = catalogs;
        this.recovered = recovered;
        this.purge = purge;
    }

    boolean execute(CommandSender sender, String[] args) {
        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "list" -> list(sender, args);
            case "info" -> info(sender, args);
            case "delete" -> delete(sender, args);
            case "restore" -> restore(sender, args);
            default -> usage(sender);
        }
        return true;
    }

    private void list(CommandSender sender, String[] args) {
        if (args.length < 3 || args.length > 4) {
            Texts.usage(sender, "staff.usage-one", "usage", "/archaeo find list <#serial> [page]");
            return;
        }
        Site site = site(sender, args[2]);
        if (site == null) return;
        List<BuriedFind> finds = site.getFinds().stream()
                .filter(find -> find.getState() == FindState.RECOVERED).toList();
        int pages = Math.max(1, (finds.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int page = args.length == 4 ? positiveInt(args[3]) : 1;
        if (page < 1 || page > pages) {
            Texts.error(sender, "staff.page-range", "pages", pages);
            return;
        }
        Texts.list(sender, "staff.find.list", "site", site.displayLabel(), "page", page, "pages", pages);
        finds.stream().skip((long) (page - 1) * PAGE_SIZE).limit(PAGE_SIZE).forEach(find -> {
            Texts.list(sender, "staff.find.row", "index", find.getFindNumber(), "artifact", find.getArtifactId(),
                    "number", find.publicNumber(site));
            mapping(sender, find);
        });
        if (finds.isEmpty()) Texts.list(sender, "staff.find.none");
        Texts.list(sender, "staff.find.inspect", "serial", site.getSerial());
    }

    private void info(CommandSender sender, String[] args) {
        if (args.length == 2 && sender instanceof Player player) {
            ItemStack held = player.getInventory().getItemInMainHand();
            UUID siteId = recovered.siteIdOf(held);
            UUID findId = recovered.findIdOf(held);
            Site site = siteId == null ? null : sites.findById(siteId).orElse(null);
            BuriedFind find = site == null ? null : site.findById(findId).orElse(null);
            if (find == null) {
                Texts.error(sender, "staff.find.hold-piece");
                return;
            }
            describe(sender, site, find);
            Texts.list(sender, "staff.find.held", "material", held.getType().name());
            return;
        }
        if (args.length != 4) {
            Texts.usage(sender, "staff.usage-find-info");
            return;
        }
        Site site = site(sender, args[2]);
        if (site == null) return;
        BuriedFind find = find(sender, site, args[3]);
        if (find != null) describe(sender, site, find);
    }

    private void delete(CommandSender sender, String[] args) {
        if (args.length < 4 || args.length > 5 || (args.length == 5 && !"confirm".equalsIgnoreCase(args[4]))) {
            Texts.usage(sender, "staff.usage-one", "usage", "/archaeo find delete <#serial> <number|uuid> confirm");
            return;
        }
        Site site = site(sender, args[2]);
        if (site == null) return;
        BuriedFind find = find(sender, site, args[3]);
        if (find == null) return;
        if (find.getState() != FindState.RECOVERED) {
            Texts.error(sender, "staff.find.delete-only-recovered");
            return;
        }
        if (site.isOwnershipHeld()) {
            Texts.error(sender, "staff.find.delete-held");
            return;
        }
        if (args.length == 4) {
            describe(sender, site, find);
            Texts.warning(sender, "staff.find.delete-confirm", "serial", site.getSerial(), "id", find.getId());
            return;
        }
        String number = find.publicNumber(site);
        Path backup;
        try {
            backup = purge.eraseFind(site, find);
        } catch (RuntimeException failure) {
            Texts.error(sender, "staff.find.delete-failed", "reason", failure.getMessage(),
                    "serial", site.getSerial(), "id", find.getId());
            return;
        }
        Texts.staff(sender, "staff.find.deleted", "number", number, "id", find.getId(),
                "site", site.displayLabel(), "backup", backup);
    }

    /** Rebuilds a confirmed missing physical piece from its existing archive row. */
    private void restore(CommandSender sender, String[] args) {
        if (args.length < 5 || args.length > 6 || (args.length == 6 && !"confirm".equalsIgnoreCase(args[5]))) {
            Texts.usage(sender, "staff.usage-one", "usage", "/archaeo find restore <#serial> <number|uuid> <player> confirm");
            return;
        }
        Site site = site(sender, args[2]);
        if (site == null) return;
        BuriedFind find = find(sender, site, args[3]);
        if (find == null) return;
        if (find.getState() != FindState.RECOVERED) {
            Texts.error(sender, "staff.find.restore-only-recovered");
            return;
        }
        if (site.isOwnershipHeld()) {
            Texts.error(sender, "staff.find.restore-held");
            return;
        }
        Player target = Bukkit.getPlayerExact(args[4]);
        if (target == null) {
            Texts.error(sender, "staff.player-offline", "player", args[4]);
            return;
        }
        ArtifactTemplate template = catalogs.artifact(find.getArtifactId());
        if (template == null || find.getItem() == null) {
            Texts.error(sender, "staff.find.restore-missing");
            return;
        }
        if (args.length == 5) {
            describe(sender, site, find);
            Texts.warning(sender, "staff.find.restore-confirm", "player", target.getName(),
                    "serial", site.getSerial(), "id", find.getId());
            return;
        }
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (hasFind(online.getInventory().getContents(), find)
                    || hasFind(online.getEnderChest().getContents(), find)
                    || recovered.isThisFind(online.getItemOnCursor(), find.getId())) {
                Texts.error(sender, "staff.find.restore-duplicate");
                return;
            }
        }
        int slot = -1;
        ItemStack[] storage = target.getInventory().getStorageContents();
        for (int index = 0; index < storage.length; index++) {
            if (storage[index] == null || storage[index].getType().isAir()) {
                slot = index;
                break;
            }
        }
        if (slot < 0) {
            Texts.error(sender, "staff.find.restore-full");
            return;
        }
        String grade = catalogs.pick().conservation().gradeLabel(find.getConservation());
        ItemStack stack = recovered.create(template, site, find, find.getRecoveredBy(), grade,
                find.isFieldDamaged(), catalogs);
        target.getInventory().setItem(slot, stack);
        Texts.staff(sender, "staff.find.restored", "number", find.publicNumber(site), "player", target.getName());
    }

    private boolean hasFind(ItemStack[] contents, BuriedFind find) {
        for (ItemStack stack : contents) {
            if (recovered.isThisFind(stack, find.getId())) return true;
        }
        return false;
    }

    private void describe(CommandSender sender, Site site, BuriedFind find) {
        Texts.list(sender, "staff.find.info", "number", find.publicNumber(site), "site", site.displayLabel(),
                "id", find.getId(), "artifact", find.getArtifactId(), "state", find.getState(),
                "conservation", find.getConservation());
        mapping(sender, find);
        Texts.list(sender, "staff.find.recovered", "player", find.getRecoveredBy(), "time", find.getRecoveredAt());
    }

    private void mapping(CommandSender sender, BuriedFind find) {
        ArtifactTemplate template = catalogs.artifact(find.getArtifactId());
        String stored = find.getItem();
        Texts.list(sender, "staff.find.stored", "item",
                stored == null || stored.isBlank() ? Texts.word("staff.find.stored-unknown") : stored);
        if (template == null) {
            Texts.list(sender, "staff.find.current-missing");
            return;
        }
        Texts.list(sender, "staff.find.current", "items", template.items().stream()
                .map(ref -> ref.commandToken()).collect(Collectors.joining(", ")));
        if (stored != null && !stored.isBlank() && !template.offers(stored)) {
            Texts.list(sender, "staff.find.outside-pool");
        }
    }

    private Site site(CommandSender sender, String token) {
        int serial = positiveInt(token.startsWith("#") ? token.substring(1) : token);
        Site site = serial < 1 ? null : sites.findBySerial(serial).orElse(null);
        if (site == null) Texts.error(sender, "staff.find.unknown-serial");
        return site;
    }

    private BuriedFind find(CommandSender sender, Site site, String token) {
        BuriedFind found = null;
        int number = positiveInt(token);
        if (number > 0) {
            List<BuriedFind> matches = site.getFinds().stream().filter(find -> find.getFindNumber() == number).toList();
            if (matches.size() > 1) {
                Texts.error(sender, "staff.find.same-number");
                return null;
            }
            if (matches.size() == 1) found = matches.getFirst();
        } else {
            try {
                found = site.findById(UUID.fromString(token)).orElse(null);
            } catch (IllegalArgumentException ignored) {
                // Require a full UUID or an inventory number, never an artifact type shared by many pieces.
            }
        }
        if (found == null) Texts.error(sender, "staff.find.unknown", "serial", site.getSerial());
        return found;
    }

    List<String> complete(String[] args) {
        String action = args[1].toLowerCase(Locale.ROOT);
        if (!List.of("list", "info", "delete", "restore").contains(action)) return List.of();
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        if (args.length == 3) {
            return sites.all().stream().map(site -> "#" + site.getSerial())
                    .filter(serial -> serial.startsWith(typed) || serial.substring(1).startsWith(typed)).sorted().toList();
        }
        int serial = positiveInt(args[2].startsWith("#") ? args[2].substring(1) : args[2]);
        Site site = sites.findBySerial(serial).orElse(null);
        if (site == null) return List.of();
        if (args.length == 4 && !"list".equals(action)) {
            return site.getFinds().stream()
                    .filter(find -> !("delete".equals(action) || "restore".equals(action)) || find.getState() == FindState.RECOVERED)
                    .map(find -> find.getFindNumber() > 0 ? String.valueOf(find.getFindNumber()) : find.getId().toString())
                    .filter(number -> number.toLowerCase(Locale.ROOT).startsWith(typed)).distinct().toList();
        }
        if (args.length == 5 && "restore".equals(action)) {
            return Bukkit.getOnlinePlayers().stream().map(Player::getName)
                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(typed)).sorted().toList();
        }
        return ((args.length == 5 && "delete".equals(action)) || (args.length == 6 && "restore".equals(action)))
                && "confirm".startsWith(typed) ? List.of("confirm") : List.of();
    }

    private static int positiveInt(String token) {
        try {
            int number = Integer.parseInt(token);
            return number > 0 ? number : -1;
        } catch (NumberFormatException failure) {
            return -1;
        }
    }

    static void usage(CommandSender sender) {
        Texts.usage(sender, "staff.usage-find");
    }
}
