package net.tfminecraft.archaeo.command;

import net.tfminecraft.archaeo.Texts;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.tfminecraft.archaeo.ArcheologyPlugin;
import net.tfminecraft.archaeo.config.ArtifactTemplate;
import net.tfminecraft.archaeo.config.CatalogRegistry;
import net.tfminecraft.archaeo.establish.CampClosure;
import net.tfminecraft.archaeo.establish.CampNames;
import net.tfminecraft.archaeo.establish.EstablishService;
import net.tfminecraft.archaeo.excavation.FindDustService;
import net.tfminecraft.archaeo.excavation.HandPickService;
import net.tfminecraft.archaeo.excavation.PrismListener;
import net.tfminecraft.archaeo.excavation.RecoverService;
import net.tfminecraft.archaeo.item.BrushItem;
import net.tfminecraft.archaeo.item.EstablishItem;
import net.tfminecraft.archaeo.item.ItemMatcher;
import net.tfminecraft.archaeo.item.ProspectItem;
import net.tfminecraft.archaeo.item.RecoveredFindItem;
import net.tfminecraft.archaeo.item.TrackerItem;
import net.tfminecraft.archaeo.model.BuriedFind;
import net.tfminecraft.archaeo.model.InterestLevel;
import net.tfminecraft.archaeo.model.Site;
import net.tfminecraft.archaeo.model.SiteStatus;
import net.tfminecraft.archaeo.model.StratumBand;
import net.tfminecraft.archaeo.prospect.ProspectService;
import net.tfminecraft.archaeo.site.RuinAutoSpawner;
import net.tfminecraft.archaeo.site.SiteCensus;
import net.tfminecraft.archaeo.site.SiteGenerator;
import net.tfminecraft.archaeo.site.SitePurge;
import net.tfminecraft.archaeo.site.SiteRepository;
import net.tfminecraft.archaeo.tracker.TrackerService;
import org.bukkit.Bukkit;
import net.tfminecraft.archaeo.excavation.PrismFill;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Staff-only {@code /archaeo} commands. Players never use this; discovery is tracker and kits.
 */
public class ArchaeoCommand implements CommandExecutor, TabCompleter {
    private static final List<String> INTERESTS = List.of("low", "medium", "high", "exceptional");
    private static final List<String> ROOT = List.of(
            "give", "ruin", "workday", "find", "sketch", "reload");
    private static final List<String> RUIN_ACTIONS = List.of(
            "create", "info", "list", "stats", "set-interest", "close", "delete", "camps", "tp", "auto");
    private static final List<String> RUIN_AUTO_ACTIONS = List.of("status", "reset");
    private static final List<String> GIVE_KINDS = List.of(
            "tracker", "prospect", "establish", "tool", "brush", "paper", "pencil", "artifact");
    private static final List<String> WORKDAY_ACTIONS = List.of("reset");
    private static final List<String> FIND_ACTIONS = List.of("spawn", "list", "info", "delete", "restore");

    private final ArcheologyPlugin plugin;
    private final CatalogRegistry catalogs;
    private final SiteGenerator generator;
    private final SiteRepository sites;
    private final TrackerItem trackerItem;
    private final TrackerService tracker;
    private final ProspectItem prospectItem;
    private final ProspectService prospect;
    private final EstablishItem establishItem;
    private final EstablishService establish;
    private final HandPickService handPick;
    private final FindDustService findDust;
    private final PrismListener prism;
    private final BrushItem brushItem;
    private final RecoverService recover;
    private final RuinAutoSpawner autoRuins;
    private final CampClosure campClosure;
    private final SitePurge sitePurge;
    private final RecoveredFindItem recoveredItem;

    /**
     * @param plugin owner used to re-bind ItemsAdder / MMOItems on reload
     * @param catalogs staff permission and YAML catalogs
     * @param generator used to persist a new managed ruin
     * @param sites lookup for {@code ruin info} and reload
     * @param trackerItem factory for {@code give tracker}
     * @param tracker live scan loop, updated on reload
     * @param prospectItem factory for {@code give prospect}
     * @param prospect sample loop, updated on reload
     * @param establishItem factory for {@code give establish}
     * @param establish camp outline loop, updated on reload
     * @param handPick excavation loop and tool whitelist, updated on reload
     * @param findDust leak on exposed find cells, updated on reload
     * @param prism prism fill lock, updated on reload
     * @param brushItem factory for {@code give brush}
     * @param recover field-brush loop, updated on reload
     * @param autoRuins trial chunk auto-spawner, updated on reload
     * @param campClosure staff close of a standing camp, same path as the board
     * @param sitePurge staff wipe of a ruin in any status
     * @param recoveredItem factory for staff-given artifacts with ruin provenance
     */
    public ArchaeoCommand(
            ArcheologyPlugin plugin,
            CatalogRegistry catalogs,
            SiteGenerator generator,
            SiteRepository sites,
            TrackerItem trackerItem,
            TrackerService tracker,
            ProspectItem prospectItem,
            ProspectService prospect,
            EstablishItem establishItem,
            EstablishService establish,
            HandPickService handPick,
            FindDustService findDust,
            PrismListener prism,
            BrushItem brushItem,
            RecoverService recover,
            RuinAutoSpawner autoRuins,
            CampClosure campClosure,
            SitePurge sitePurge,
            RecoveredFindItem recoveredItem
    ) {
        this.plugin = plugin;
        this.catalogs = catalogs;
        this.generator = generator;
        this.sites = sites;
        this.trackerItem = trackerItem;
        this.tracker = tracker;
        this.prospectItem = prospectItem;
        this.prospect = prospect;
        this.establishItem = establishItem;
        this.establish = establish;
        this.handPick = handPick;
        this.findDust = findDust;
        this.prism = prism;
        this.brushItem = brushItem;
        this.recover = recover;
        this.autoRuins = autoRuins;
        this.campClosure = campClosure;
        this.sitePurge = sitePurge;
        this.recoveredItem = recoveredItem;
    }

    /**
     * Dispatches ruin and tracker staff subcommands. Permission node comes from {@code config.yml}.
     *
     * @param sender command issuer
     * @param command Bukkit command metadata
     * @param label alias used
     * @param args tokens after the command name
     * @return {@code true} so Bukkit does not print the plugin.yml usage line
     */
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission(catalogs.staffPermission())) {
            Texts.error(sender, "general.no-permission");
            return true;
        }
        if (args.length >= 1 && "reload".equalsIgnoreCase(args[0])) {
            return handleReload(sender);
        }
        if (args.length >= 1 && "give".equalsIgnoreCase(args[0])) {
            return handleGive(sender, args);
        }
        if (args.length >= 1 && ("workday".equalsIgnoreCase(args[0]) || "pick".equalsIgnoreCase(args[0]))) {
            return handleWorkday(sender, args);
        }
        if (args.length >= 1 && "find".equalsIgnoreCase(args[0])) {
            return handleFind(sender, args);
        }
        if (args.length >= 1 && "sketch".equalsIgnoreCase(args[0])) {
            return handleSketch(sender);
        }
        if (args.length < 2 || !"ruin".equalsIgnoreCase(args[0])) {
            sendUsage(sender);
            return true;
        }
        if ("create".equalsIgnoreCase(args[1])) {
            return handleCreate(sender, args);
        }
        if ("info".equalsIgnoreCase(args[1])) {
            return handleInfo(sender, args);
        }
        if ("list".equalsIgnoreCase(args[1])) {
            return new RuinListCommand(sites).execute(sender, args);
        }
        if ("stats".equalsIgnoreCase(args[1])) {
            return handleRuinStats(sender, args);
        }
        if ("set-interest".equalsIgnoreCase(args[1])) {
            return handleSetInterest(sender, args);
        }
        if ("close".equalsIgnoreCase(args[1])) {
            return handleRuinClose(sender, args);
        }
        if ("delete".equalsIgnoreCase(args[1])) {
            return handleRuinDelete(sender, args);
        }
        if ("tp".equalsIgnoreCase(args[1])) {
            return handleRuinTp(sender, args);
        }
        if ("camps".equalsIgnoreCase(args[1])) {
            return handleCamps(sender, args);
        }
        if ("auto".equalsIgnoreCase(args[1])) {
            return handleRuinAuto(sender, args);
        }
        sendUsage(sender);
        return true;
    }

    /**
     * Re-reads catalog YAML from the data folder into memory. Does not overwrite existing files.
     * Dirty site dossiers are flushed first so reload cannot throw away jornada or brush progress.
     *
     * @param sender staff issuer
     * @return {@code true} always (handled)
     */
    private boolean handleReload(CommandSender sender) {
        try {
            Texts.reload();
            sites.flushDirty();
            catalogs.load();
            plugin.bindItemMatcher(ItemMatcher.detect(plugin));
            trackerItem.update(catalogs.items().tracker());
            tracker.setSettings(catalogs.tracker());
            prospectItem.update(catalogs.items().prospect());
            prospect.setSettings(catalogs.prospect());
            establishItem.update(catalogs.items().establish());
            establish.setSettings(catalogs.establish());
            handPick.setSettings(catalogs.pick());
            findDust.setSettings(catalogs.pick());
            prism.setProtectDigSite(catalogs.establish().protectDigSite());
            brushItem.update(catalogs.items().brush());
            recover.setSettings(catalogs.recovery());
            plugin.sketchSupplies().update(
                    catalogs.items().sketchPaper(),
                    catalogs.items().sketchPencil(),
                    catalogs.sketch().pencilUses());
            plugin.sketch().setSettings(catalogs.sketch());
            autoRuins.setSettings(catalogs.autoRuins());
            if (Texts.hasProblems()) {
                Texts.error(sender, "staff.reload-texts");
            }
            if(!sites.loadAll()){
                Texts.error(sender, "staff.reload-held");
                return true;
            }
            Texts.staff(sender, "staff.reloaded");
            Texts.staff(sender, "staff.auto-status", "status", autoRuins.statusLine());
        } catch (RuntimeException exception) {
            Texts.error(sender, "staff.reload-failed", "reason", exception.getMessage());
        }
        return true;
    }

    /**
     * Staff spawn of a configured role item: {@code /archaeo give <kind> [player]}.
     *
     * @param sender staff issuer
     * @param args {@code give <tracker|prospect|establish|tool|brush> [id] [player]}
     * @return {@code true} always (handled)
     */
    private boolean handleGive(CommandSender sender, String[] args) {
        if (args.length < 2) {
            Texts.usage(sender, "staff.usage-give");
            return true;
        }
        String kind = args[1].toLowerCase(Locale.ROOT);
        if ("pick".equals(kind)) {
            kind = "tool";
        }
        if ("tool".equals(kind)) {
            return handleGiveTool(sender, args);
        }
        if ("artifact".equals(kind)) {
            return handleGiveArtifact(sender, args);
        }
        Player target = resolveOnlinePlayer(sender, args, 2, "/archaeo give <kind> <player>");
        if (target == null) {
            return true;
        }
        ItemStack stack = switch (kind) {
            case "tracker" -> trackerItem.create();
            case "prospect" -> prospectItem.create();
            case "establish" -> establishItem.create();
            case "brush" -> brushItem.create();
            case "paper" -> plugin.sketchSupplies().createPaper();
            case "pencil" -> plugin.sketchSupplies().createPencil();
            default -> null;
        };
        if (stack == null) {
            Texts.error(sender, "staff.give.unknown");
            return true;
        }
        return giveStack(sender, target, stack, Texts.part("staff.give.item." + kind), "received." + kind);
    }

    /**
     * Gives a recovered catalog artifact and records it in the selected ruin's archive.
     *
     * @param sender staff issuer
     * @param args {@code give artifact <artifact> <#serial> [player]}
     * @return {@code true} always
     */
    private boolean handleGiveArtifact(CommandSender sender, String[] args) {
        String usage = "/archaeo give artifact <artifact> <#serial> [player]";
        if (args.length < 4 || args.length > 5) {
            Texts.usage(sender, "staff.usage-one", "usage", usage);
            return true;
        }
        ArtifactTemplate template = catalogs.artifact(args[2]);
        if (template == null) {
            template = catalogs.artifacts().entrySet().stream()
                    .filter(entry -> entry.getKey().equalsIgnoreCase(args[2]))
                    .map(entry -> entry.getValue())
                    .findFirst()
                    .orElse(null);
        }
        if (template == null) {
            Texts.error(sender, "staff.give.unknown-artifact", "artifacts", String.join(", ", catalogs.artifacts().keySet()));
            return true;
        }
        Optional<Integer> serial = parseSerial(args[3]);
        if (serial.isEmpty()) {
            Texts.error(sender, "staff.give.pick-serial");
            return true;
        }
        Optional<Site> resolved = resolveQuery(sender, args[3]);
        if (resolved.isEmpty()) {
            return true;
        }
        Player target = resolveOnlinePlayer(sender, args, 4, usage);
        if (target == null) {
            return true;
        }
        Site site = resolved.get();
        try {
            BuriedFind find = generator.createStaffRecoveredFind(site, template, target.getUniqueId());
            String grade = catalogs.pick().conservation().gradeLabel(find.getConservation());
            ItemStack stack = recoveredItem.create(
                    template, site, find, target.getUniqueId(), grade, false, catalogs);
            int previousCount = site.getRecoveredCount();
            site.getFinds().add(find);
            site.setRecoveredCount(previousCount + 1);
            try {
                sites.save(site);
            } catch (RuntimeException exception) {
                site.getFinds().remove(find);
                site.setRecoveredCount(previousCount);
                throw exception;
            }
            // The archive is saved before delivery so the item always has a live dossier.
            target.getInventory().addItem(stack).values().forEach(leftover ->
                    target.getWorld().dropItemNaturally(target.getLocation(), leftover));
            Texts.staff(sender, "staff.give.artifact", "find", template.displayName(),
                    "number", find.publicNumber(site), "site", site.displayLabel(), "player", target.getName());
            if (target != sender) {
                Texts.success(target, "received.artifact", "find", template.displayName(),
                        "number", find.publicNumber(site), "site", site.displayLabel());
            }
        } catch (IllegalStateException | IllegalArgumentException exception) {
            Texts.error(sender, "staff.give.failed", "reason", exception.getMessage());
        }
        return true;
    }

    /**
     * Gives one stack from {@code excavation.tools}. A missing id uses the first listed item.
     *
     * @param sender staff issuer
     * @param args {@code give tool [item] [player]}
     * @return {@code true} always
     */
    private boolean handleGiveTool(CommandSender sender, String[] args) {
        ItemStack stack;
        int playerIndex = 2;
        Optional<ItemStack> named = args.length >= 3 ? handPick.toolForGive(args[2]) : Optional.empty();
        if (named.isPresent()) {
            stack = named.get();
            playerIndex = 3;
        } else if (args.length >= 3 && Bukkit.getPlayerExact(args[2]) == null
                && !handPick.giveToolTokens().isEmpty()) {
            Texts.error(sender, "staff.give.unknown-tool");
            return true;
        } else {
            stack = handPick.sampleTool();
        }
        Player target = resolveOnlinePlayer(sender, args, playerIndex, "/archaeo give tool [item] <player>");
        if (target == null) {
            return true;
        }
        String label = stack.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return giveStack(
                sender,
                target,
                stack,
                Texts.part("staff.give.item.tool", "material", label),
                "received.tool");
    }

    /**
     * @param sender staff issuer
     * @param target inventory to fill
     * @param stack item to add
     * @param givenLabel staff confirmation noun phrase
     * @param receivedKey message sent to {@code target} when they are not the issuer
     * @return {@code true} always
     */
    private static boolean giveStack(
            CommandSender sender,
            Player target,
            ItemStack stack,
            Component givenLabel,
            String receivedKey
    ) {
        if (stack.getType().isAir()) {
            Texts.error(sender, "staff.give.no-item");
            return true;
        }
        target.getInventory().addItem(stack);
        Texts.staff(sender, "staff.give.done", "item", givenLabel, "player", target.getName());
        if (target != sender) {
            Texts.success(target, receivedKey);
        }
        return true;
    }

    /**
     * @param sender issuer
     * @param args tokens
     * @param playerIndex index of an optional player name
     * @param consoleUsage usage shown when console omits the name
     * @return online player, or {@code null} after an error message
     */
    private static Player resolveOnlinePlayer(
            CommandSender sender,
            String[] args,
            int playerIndex,
            String consoleUsage
    ) {
        if (args.length > playerIndex) {
            Player target = Bukkit.getPlayerExact(args[playerIndex]);
            if (target == null) {
                Texts.error(sender, "staff.player-offline", "player", args[playerIndex]);
                return null;
            }
            return target;
        }
        if (sender instanceof Player player) {
            return player;
        }
        Texts.error(sender, "staff.console-needs-player", "usage", consoleUsage);
        return null;
    }

    /**
     * Restores today's cut budget on the excavation at a player's feet, or every established site.
     *
     * @param sender staff issuer
     * @param args {@code workday reset [player|all]} ( {@code pick reset} still accepted )
     * @return {@code true} always (handled)
     */
    private boolean handleWorkday(CommandSender sender, String[] args) {
        if (args.length < 2 || !"reset".equalsIgnoreCase(args[1])) {
            Texts.usage(sender, "staff.usage-one", "usage", "/archaeo workday reset [player|all]");
            return true;
        }
        return handleWorkdayReset(sender, args);
    }

    /**
     * Restores Hand Pick jornada on the excavation at a player's feet, or every established site.
     *
     * @param sender staff issuer
     * @param args {@code workday reset [player|all]}
     * @return {@code true} always (handled)
     */
    private boolean handleWorkdayReset(CommandSender sender, String[] args) {
        if (catalogs.pick().unlimitedWorkday()) {
            Texts.staff(sender, "staff.work-day.unlimited");
            return true;
        }
        if (args.length >= 3 && "all".equalsIgnoreCase(args[2])) {
            int count = 0;
            for (Site site : sites.all()) {
                if (site.getStatus() != SiteStatus.ESTABLISHED) {
                    continue;
                }
                org.bukkit.World world = Bukkit.getWorld(site.getWorldName());
                if (world == null) {
                    continue;
                }
                int left = handPick.refillJornada(site, world);
                count++;
                Texts.staff(sender, "staff.work-day.reset", "site", "#" + site.getSerial(), "left", left);
            }
            if (count == 0) {
                Texts.error(sender, "staff.work-day.none");
            }
            return true;
        }
        Player target;
        if (args.length >= 3) {
            target = Bukkit.getPlayerExact(args[2]);
            if (target == null) {
                Texts.error(sender, "staff.player-offline", "player", args[2]);
                return true;
            }
        } else if (sender instanceof Player player) {
            target = player;
        } else {
            Texts.error(sender, "staff.work-day.console");
            return true;
        }
        Site site = establishedSiteNear(target).orElse(null);
        if (site == null) {
            Texts.error(sender, "staff.work-day.not-there", "player", target.getName());
            return true;
        }
        int left = handPick.refillJornada(site, target.getWorld());
        Texts.staff(sender, "staff.work-day.reset", "site", site.displayLabel(), "left", left);
        if (target != sender) {
            Texts.info(target, "received.work-day", "left", left);
        }
        return true;
    }

    /**
     * @param player whose location to search
     * @return established site at the ruin chunk, prism cell, or camp chunk
     */
    private Optional<Site> establishedSiteNear(Player player) {
        String world = player.getWorld().getName();
        int x = player.getLocation().getBlockX();
        int y = player.getLocation().getBlockY();
        int z = player.getLocation().getBlockZ();
        int chunkX = x >> 4;
        int chunkZ = z >> 4;
        return sites.findEstablishedPrism(world, x, y, z)
                .or(() -> sites.findByChunk(world, chunkX, chunkZ)
                        .filter(site -> site.getStatus() == SiteStatus.ESTABLISHED))
                .or(() -> sites.findByEstablishmentChunk(world, chunkX, chunkZ)
                        .filter(site -> site.getStatus() == SiteStatus.ESTABLISHED));
    }

    /**
     * Inspects, removes, or restores archived finds, or plants a test find at the issuer's feet.
     *
     * @param sender staff issuer
     * @param args {@code find spawn|list|info|delete|restore ...}
     * @return {@code true} always (handled)
     */
    private boolean handleFind(CommandSender sender, String[] args) {
        if (args.length < 2) {
            FindArchiveCommand.usage(sender);
            return true;
        }
        if (!"spawn".equalsIgnoreCase(args[1])) {
            return new FindArchiveCommand(sites, catalogs, recoveredItem, sitePurge).execute(sender, args);
        }
        if (!(sender instanceof Player player)) {
            Texts.error(sender, "staff.spawn.players-only");
            return true;
        }
        ArtifactTemplate template = catalogs.artifact("vessel");
        if (args.length >= 3) {
            template = catalogs.artifact(args[2].toLowerCase(Locale.ROOT));
            if (template == null) {
                Texts.error(sender, "staff.give.unknown-artifact", "artifacts", String.join(", ", catalogs.artifacts().keySet()));
                return true;
            }
        } else if (template == null) {
            template = catalogs.artifacts().values().stream().findFirst().orElse(null);
            if (template == null) {
                Texts.error(sender, "staff.spawn.no-artifacts");
                return true;
            }
        }
        int size = template.sizeMax();
        if (args.length >= 4) {
            try {
                size = Integer.parseInt(args[3]);
            } catch (NumberFormatException exception) {
                Texts.error(sender, "staff.spawn.size");
                return true;
            }
        }
        Block origin = staffFindOrigin(player);
        if (origin == null) {
            Texts.error(sender, "staff.spawn.ground");
            return true;
        }
        try {
            BuriedFind find = generator.spawnStaffFind(origin, player.getUniqueId(), template, size);
            Site site = sites.findByChunk(
                    origin.getWorld().getName(),
                    origin.getChunk().getX(),
                    origin.getChunk().getZ()).orElseThrow();
            handPick.refillJornada(site, player.getWorld());
            findDust.syncTimer();
            Texts.staff(sender, "staff.spawn.done", "find", template.displayName(), "cells", find.getCells().size(),
                    "x", origin.getX(), "y", origin.getY(), "z", origin.getZ(), "serial", site.getSerial());
        } catch (IllegalStateException | IllegalArgumentException exception) {
            Texts.error(sender, "staff.refused", "reason", exception.getMessage());
        }
        return true;
    }

    /**
     * Fill cell under the player, or the cell they occupy if that is already fill.
     *
     * @param player staff tester
     * @return origin, or {@code null} if neither cell is fill
     */
    private static Block staffFindOrigin(Player player) {
        Block feet = player.getLocation().getBlock();
        if (PrismFill.isTerrainFill(feet.getType())) {
            return feet;
        }
        Block below = feet.getRelative(BlockFace.DOWN);
        if (PrismFill.isTerrainFill(below.getType())) {
            return below;
        }
        return null;
    }

    /**
     * Registers a ruin in the player's current chunk.
     *
     * @param sender command issuer
     * @param args full argument list including {@code ruin create}
     * @return {@code true} always (handled)
     */
    private boolean handleCreate(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            Texts.error(sender, "staff.ruin.create-in-chunk");
            return true;
        }
        if (args.length < 3) {
            Texts.usage(sender, "staff.usage-one", "usage", "/archaeo ruin create <low|medium|high|exceptional> [name]");
            return true;
        }
        InterestLevel interest = InterestLevel.fromInput(args[2]);
        if (interest == null) {
            Texts.error(sender, "staff.ruin.unknown-interest");
            return true;
        }
        String name = args.length > 3
                ? Arrays.stream(args).skip(3).collect(Collectors.joining(" "))
                : null;
        try {
            Site site = generator.createManagedRuin(player.getLocation().getChunk(), interest, name, player.getUniqueId());
            Texts.staff(sender, "staff.ruin.created", "site", site.displayLabel(),
                    "x", site.getChunkX(), "z", site.getChunkZ(),
                    "finds", site.getFinds().size(), "hints", site.getHintIds().size());
            if (site.getFinds().isEmpty()) {
                Texts.warning(sender, "staff.ruin.no-finds-try");
            }
        } catch (IllegalStateException | IllegalArgumentException exception) {
            Texts.error(sender, "staff.refused", "reason", exception.getMessage());
        }
        return true;
    }

    /**
     * Opens a camp record for players. Hidden ruins and console retain the text dossier.
     * With no query, uses the player's ruin or camp chunk; otherwise resolves a name or serial.
     *
     * @param sender command issuer
     * @param args full argument list including {@code ruin info}
     * @return {@code true} always (handled)
     */
    private boolean handleInfo(CommandSender sender, String[] args) {
        Optional<Site> resolved;
        if (args.length == 2) {
            resolved = siteHere(sender);
        } else {
            String query = Arrays.stream(args).skip(2).collect(Collectors.joining(" "));
            resolved = resolveQuery(sender, query);
        }
        resolved.ifPresent(site -> {
            if (sender instanceof Player player && site.mayConsult()) {
                plugin.camp().openBoard(player, site);
            } else {
                sendSiteInfo(sender, site);
            }
        });
        return true;
    }

    /**
     * Prints how many ruins exist, how many of those are excavations, and how many are closed.
     * Active and exhausted camps are listed so the numbers add up.
     *
     * @param sender staff issuer
     * @param args {@code ruin stats [world]}
     * @return {@code true} always (handled)
     */
    private boolean handleRuinStats(CommandSender sender, String[] args) {
        String worldName = args.length >= 3 ? Arrays.stream(args).skip(2).collect(Collectors.joining(" ")) : null;
        if (worldName != null && Bukkit.getWorld(worldName) == null) {
            boolean known = false;
            for (Site site : sites.all()) {
                if (worldName.equalsIgnoreCase(site.getWorldName())) {
                    known = true;
                    break;
                }
            }
            if (!known) {
                Texts.error(sender, "staff.ruin.unknown-world", "world", worldName);
                return true;
            }
        }
        SiteCensus census = sites.census(worldName);
        String scope = worldName == null ? Texts.word("staff.ruin.all-worlds") : worldName;
        Texts.list(sender, "staff.ruin.stats", "total", census.total(), "scope", scope,
                "hidden", census.hidden(), "excavations", census.excavations(),
                "active", census.established(), "exhausted", census.exhausted(), "closed", census.closed());
        return true;
    }

    /**
     * Rebuilds a hidden ruin at a new interest. Established camps, confirmed prospecting, and
     * wounded finds are refused so the rewrite cannot change a live dossier.
     *
     * @param sender staff issuer
     * @param args {@code ruin set-interest <low|medium|high|exceptional> [name|#serial]}
     * @return {@code true} always (handled)
     */
    private boolean handleSetInterest(CommandSender sender, String[] args) {
        if (args.length < 3) {
            Texts.usage(sender, "staff.usage-one", "usage", "/archaeo ruin set-interest <low|medium|high|exceptional> [name|#serial]");
            return true;
        }
        InterestLevel interest = InterestLevel.fromInput(args[2]);
        if (interest == null) {
            Texts.error(sender, "staff.ruin.unknown-interest");
            return true;
        }
        Optional<Site> resolved;
        if (args.length == 3) {
            resolved = siteHere(sender);
            if (resolved.isEmpty()) {
                return true;
            }
        } else {
            String query = Arrays.stream(args).skip(3).collect(Collectors.joining(" "));
            resolved = resolveQuery(sender, query);
            if (resolved.isEmpty()) {
                return true;
            }
        }
        Site site = resolved.get();
        try {
            generator.regenerateInterest(site, interest);
            Texts.staff(sender, "staff.ruin.rebuilt", "site", site.displayLabel(), "interest", interest.yamlKey(),
                    "finds", site.getFinds().size(), "hints", site.getHintIds().size());
            if (site.getFinds().isEmpty()) {
                Texts.warning(sender, "staff.ruin.no-finds");
            }
        } catch (IllegalStateException | IllegalArgumentException exception) {
            Texts.error(sender, "staff.refused", "reason", exception.getMessage());
        }
        return true;
    }

    /**
     * Closes a standing camp the same way the board does: unlock, field book, no signed report.
     * An unfinished cut needs {@code confirm}.
     *
     * @param sender staff issuer
     * @param args {@code ruin close [name|#serial] [confirm]}
     * @return {@code true} always (handled)
     */
    private boolean handleRuinClose(CommandSender sender, String[] args) {
        boolean confirm = args.length >= 3 && "confirm".equalsIgnoreCase(args[args.length - 1]);
        String query;
        if (args.length == 2) {
            query = "";
        } else if (confirm && args.length == 3) {
            query = "";
        } else if (confirm) {
            query = Arrays.stream(args).skip(2).limit(args.length - 3L).collect(Collectors.joining(" "));
        } else {
            query = Arrays.stream(args).skip(2).collect(Collectors.joining(" "));
        }
        Optional<Site> resolved;
        if (query.isBlank()) {
            resolved = siteHere(sender);
            if (resolved.isEmpty()) {
                return true;
            }
        } else {
            resolved = resolveQuery(sender, query);
            if (resolved.isEmpty()) {
                return true;
            }
        }
        Site site = resolved.get();
        if (!site.isCampLocked()) {
            Texts.error(sender, "staff.ruin.no-camp-to-close", "site", site.displayLabel());
            return true;
        }
        if (site.isUnfinishedCut() && !confirm) {
            Texts.warning(sender, "staff.ruin.close-confirm", "site", site.displayLabel(),
                    "percent", site.completionPercent(), "serial", site.getSerial());
            return true;
        }
        campClosure.close(sender, site);
        return true;
    }

    /**
     * Wipes a ruin in any status: dossier, camp, tagged items, and auto-spawn memory.
     * Always needs {@code confirm}.
     *
     * @param sender staff issuer
     * @param args {@code ruin delete [name|#serial] [confirm]}
     * @return {@code true} always (handled)
     */
    private boolean handleRuinDelete(CommandSender sender, String[] args) {
        boolean confirm = args.length >= 3 && "confirm".equalsIgnoreCase(args[args.length - 1]);
        String query;
        if (args.length == 2) {
            query = "";
        } else if (confirm && args.length == 3) {
            query = "";
        } else if (confirm) {
            query = Arrays.stream(args).skip(2).limit(args.length - 3L).collect(Collectors.joining(" "));
        } else {
            query = Arrays.stream(args).skip(2).collect(Collectors.joining(" "));
        }
        Optional<Site> resolved;
        if (query.isBlank()) {
            resolved = siteHere(sender);
            if (resolved.isEmpty()) {
                return true;
            }
        } else {
            resolved = resolveQuery(sender, query);
            if (resolved.isEmpty()) {
                return true;
            }
        }
        Site site = resolved.get();
        if (!confirm) {
            Texts.warning(sender, "staff.ruin.delete-confirm", "site", site.displayLabel(), "serial", site.getSerial());
            return true;
        }
        String label = site.displayLabel();
        try{sitePurge.erase(site);}catch(IllegalStateException refused){Texts.error(sender,"staff.ruin.delete-refused","reason",refused.getMessage());return true;}
        Texts.staff(sender, "staff.ruin.deleted", "site", label);
        return true;
    }

    /**
     * Site in the issuer's ruin chunk or camp chunk. Console must pass a name or serial.
     *
     * @param sender staff issuer
     * @return the site, or empty after an error message
     */
    private Optional<Site> siteHere(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            Texts.error(sender, "staff.ruin.console-needs-site");
            return Optional.empty();
        }
        String world = player.getWorld().getName();
        int chunkX = player.getLocation().getBlockX() >> 4;
        int chunkZ = player.getLocation().getBlockZ() >> 4;
        Optional<Site> resolved = sites.findByChunk(world, chunkX, chunkZ)
                .or(() -> sites.findByEstablishmentChunk(world, chunkX, chunkZ));
        if (resolved.isEmpty()) {
            Texts.error(sender, "staff.ruin.none-here", "x", chunkX, "z", chunkZ);
        }
        return resolved;
    }

    /**
     * Staff teleport to the centre of a ruin chunk (surface datum). Used by auto-ruin {@code [tp]} links.
     *
     * @param sender must be a player
     * @param args {@code ruin tp <name|#serial>}
     * @return {@code true} always (handled)
     */
    private boolean handleRuinTp(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            Texts.error(sender, "staff.ruin.tp-in-game");
            return true;
        }
        if (args.length < 3) {
            Texts.usage(sender, "staff.usage-one", "usage", "/archaeo ruin tp <name|#serial>");
            return true;
        }
        String query = Arrays.stream(args).skip(2).collect(Collectors.joining(" "));
        Optional<Site> resolved = resolveQuery(sender, query);
        if (resolved.isEmpty()) {
            return true;
        }
        Site site = resolved.get();
        World world = Bukkit.getWorld(site.getWorldName());
        if (world == null) {
            Texts.error(sender, "staff.ruin.world-not-loaded", "world", site.getWorldName());
            return true;
        }
        int blockX = (site.getChunkX() << 4) + 8;
        int blockZ = (site.getChunkZ() << 4) + 8;
        world.getChunkAt(site.getChunkX(), site.getChunkZ()).load();
        int y = site.getSurfaceY() + 1;
        player.teleport(new Location(world, blockX + 0.5, y, blockZ + 0.5));
        Texts.staff(sender, "staff.ruin.teleported", "site", site.displayLabel(),
                "x", site.getChunkX(), "z", site.getChunkZ(), "world", site.getWorldName());
        return true;
    }

    /**
     * Trial auto-spawn diagnostics: status line, or wipe the per-chunk evaluation ledger.
     *
     * @param sender staff issuer
     * @param args {@code ruin auto status|reset}
     * @return {@code true} always (handled)
     */
    private boolean handleRuinAuto(CommandSender sender, String[] args) {
        if (args.length < 3) {
            Texts.usage(sender, "staff.usage-one", "usage", "/archaeo ruin auto status|reset");
            return true;
        }
        String action = args[2].toLowerCase(Locale.ROOT);
        if ("status".equals(action)) {
            Texts.staff(sender, "staff.auto-status", "status", autoRuins.statusLine());
            return true;
        }
        if ("reset".equals(action)) {
            autoRuins.clearEvaluated("staff /archaeo ruin auto reset");
            Texts.staff(sender, "staff.auto-reset");
            Texts.staff(sender, "staff.auto-status", "status", autoRuins.statusLine());
            return true;
        }
        Texts.usage(sender, "staff.usage-one", "usage", "/archaeo ruin auto status|reset");
        return true;
    }

    /**
     * Lists locked camps a player still directs, and teleports staff to one when chosen.
     * One camp teleports immediately; several print a clickable list (or take {@code #serial}).
     *
     * @param sender staff issuer
     * @param args {@code ruin camps [player] [#serial]}
     * @return {@code true} always (handled)
     */
    private boolean handleCamps(CommandSender sender, String[] args) {
        net.tfminecraft.tlibs.character.CharacterRef director;
        Optional<Integer> serial = Optional.empty();
        if (args.length == 2) {
            if (!(sender instanceof Player player)) {
                Texts.error(sender, "staff.camps.console");
                return true;
            }
            director = net.tfminecraft.archaeo.ownership.CharacterActors.session(player).map(s -> s.ref()).orElse(null);
            if (director == null) { Texts.error(sender, "staff.camps.need-character"); return true; }
        } else if (args.length == 3) {
            Optional<Integer> onlySerial = parseSerial(args[2]);
            if (onlySerial.isPresent()) {
                if (!(sender instanceof Player)) {
                    Texts.error(sender, "staff.camps.console-serial");
                    return true;
                }
                return teleportToCamp((Player) sender, onlySerial.get(), null);
            }
            director = net.tfminecraft.archaeo.ownership.CharacterActors.invited(args[2]).orElse(null);
            if (director == null) {
                Texts.error(sender, "staff.unknown-player", "player", args[2]);
                return true;
            }
        } else {
            director = net.tfminecraft.archaeo.ownership.CharacterActors.invited(args[2]).orElse(null);
            if (director == null) {
                Texts.error(sender, "staff.unknown-player", "player", args[2]);
                return true;
            }
            serial = parseSerial(Arrays.stream(args).skip(3).collect(Collectors.joining(" ")));
            if (serial.isEmpty()) {
                Texts.usage(sender, "staff.usage-one", "usage", "/archaeo ruin camps [player] [#serial]");
                return true;
            }
        }
        UUID directorId = director.characterId();
        if (serial.isPresent()) {
            if (!(sender instanceof Player player)) {
                Texts.error(sender, "staff.camps.players-only");
                return true;
            }
            return teleportToCamp(player, serial.get(), directorId);
        }
        List<Site> camps = sites.findDirectedCamps(directorId);
        String who = CampNames.of(sender instanceof Player player ? player : null, directorId);
        if (camps.isEmpty()) {
            Texts.error(sender, "staff.camps.none", "player", who);
            return true;
        }
        if (camps.size() == 1 && sender instanceof Player player) {
            Site only = camps.getFirst();
            sendCampLine(sender, only, null);
            return teleportPlayerToCamp(player, only);
        }
        Texts.list(sender, "staff.camps.list", "player", who, "count", camps.size());
        for (Site camp : camps) {
            sendCampLine(sender, camp, sender instanceof Player player ? player : null);
        }
        if (camps.size() > 1 && sender instanceof Player) {
            Texts.list(sender, "staff.camps.hint", "player", args.length >= 3 ? args[2] + " " : "");
        }
        return true;
    }

    /**
     * Teleports the issuer to a directed camp after checking the optional director filter.
     *
     * @param traveler issuing player, who also receives errors
     * @param serial site serial
     * @param expectedDirector required director, or {@code null} to accept any locked camp
     * @return {@code true} always
     */
    private boolean teleportToCamp(Player traveler, int serial, UUID expectedDirector) {
        Optional<Site> resolved = sites.findBySerial(serial);
        if (resolved.isEmpty()) {
            Texts.error(traveler, "staff.ruin.no-serial", "serial", serial);
            return true;
        }
        Site site = resolved.get();
        if (!site.isCampLocked() || site.getCampX() == null) {
            Texts.error(traveler, "staff.camps.no-standing", "site", site.displayLabel());
            return true;
        }
        if (expectedDirector != null && !site.isDirector(expectedDirector)) {
            Texts.error(traveler, "staff.camps.other-director", "site", site.displayLabel());
            return true;
        }
        return teleportPlayerToCamp(traveler, site);
    }

    /**
     * Moves the issuing player to the camp table block of {@code site}.
     *
     * @param traveler issuing player, who also receives confirmations
     * @param site locked camp
     * @return {@code true} always
     */
    private boolean teleportPlayerToCamp(Player traveler, Site site) {
        World world = Bukkit.getWorld(site.getWorldName());
        if (world == null) {
            Texts.error(traveler, "staff.ruin.world-not-loaded", "world", site.getWorldName());
            return true;
        }
        // The table's three coordinates are written together (Site#establish, dossier load).
        if (site.getCampX() == null) {
            Texts.error(traveler, "staff.camps.no-coordinates", "site", site.displayLabel());
            return true;
        }
        Location destination = new Location(
                world,
                site.getCampX() + 0.5,
                site.getCampY() + 1.0,
                site.getCampZ() + 0.5);
        traveler.teleport(destination);
        Texts.staff(traveler, "staff.camps.teleported", "site", site.displayLabel(),
                "x", site.getCampX(), "y", site.getCampY(), "z", site.getCampZ(), "world", site.getWorldName());
        return true;
    }

    /**
     * Prints one directed-camp summary, optionally with a clickable teleport token.
     *
     * @param sender who receives the line
     * @param site locked camp
     * @param clickable player to receive a {@code [tp]} run-command, or {@code null} for plain text
     */
    private void sendCampLine(CommandSender sender, Site site, Player clickable) {
        String coords = site.getCampX() == null
                ? Texts.word("staff.camps.no-camp")
                : site.getCampX() + "," + site.getCampY() + "," + site.getCampZ();
        Texts.list(clickable == null ? sender : clickable,
                clickable == null ? "staff.camps.row" : "staff.camps.row-tp",
                "site", site.displayLabel(), "status", site.getStatus().name().toLowerCase(Locale.ROOT),
                "world", site.getWorldName(), "camp", coords, "serial", site.getSerial());
    }

    /**
     * Resolves a staff query to one site, or sends an error and returns empty.
     *
     * @param sender who will receive ambiguity errors
     * @param query name or serial
     * @return the site, if exactly one match
     */
    private Optional<Site> resolveQuery(CommandSender sender, String query) {
        Optional<Integer> serial = parseSerial(query);
        if (serial.isPresent()) {
            Optional<Site> bySerial = sites.findBySerial(serial.get());
            if (bySerial.isEmpty()) {
                Texts.error(sender, "staff.ruin.no-serial", "serial", serial.get());
            }
            return bySerial;
        }
        List<Site> matches = sites.findByName(query);
        if (matches.isEmpty()) {
            Texts.error(sender, "staff.ruin.no-name", "name", query);
            return Optional.empty();
        }
        if (matches.size() > 1) {
            Texts.list(sender, "staff.ruin.same-name");
            for (Site site : matches) {
                Texts.list(sender, "staff.ruin.same-name-row", "site", site.displayLabel(),
                        "x", site.getChunkX(), "z", site.getChunkZ());
            }
            return Optional.empty();
        }
        return Optional.of(matches.getFirst());
    }

    /**
     * @param raw staff query such as {@code 14} or {@code #14}
     * @return serial if the whole query is a number
     */
    private Optional<Integer> parseSerial(String raw) {
        String trimmed = raw.trim();
        if (trimmed.startsWith("#")) {
            trimmed = trimmed.substring(1).trim();
        }
        if (trimmed.isEmpty() || !trimmed.chars().allMatch(Character::isDigit)) {
            return Optional.empty();
        }
        try {
            return Optional.of(Integer.parseInt(trimmed));
        } catch (NumberFormatException ignored) {
            return Optional.empty();
        }
    }

    /**
     * Sends the dossier summary used by staff to verify generation without opening YAML.
     *
     * @param sender who receives the lines
     * @param site loaded site
     */
    private void sendSiteInfo(CommandSender sender, Site site) {
        Texts.list(sender, "staff.site.head", "site", site.displayLabel(), "id", site.getId(),
                "type", site.getType().name(), "status", site.getStatus().name(),
                "interest", site.getInterest() == null ? "none" : site.getInterest().yamlKey(),
                "world", site.getWorldName(), "x", site.getChunkX(), "z", site.getChunkZ(), "y", site.getSurfaceY(),
                "range", catalogs.tracker().defaultMaxRange(),
                "creator", site.getCreatedBy() == null ? "unknown" : site.getCreatedBy(),
                "created", site.getCreatedAt() == null ? "unknown" : site.getCreatedAt(),
                "director", site.getDirector() == null ? "none" : site.getDirector(),
                "visibility", site.getVisibility(), "recovered", site.getRecoveredCount());
        if (site.hasEstablishment()) {
            Texts.list(sender, "staff.site.camp", "x", site.getEstablishmentChunkX(), "z", site.getEstablishmentChunkZ(),
                    "camp", site.getCampX() + "," + site.getCampY() + "," + site.getCampZ());
        }
        Texts.list(sender, "staff.site.strata");
        for (StratumBand band : site.getStrata().values()) {
            if (!band.isPresent()) {
                Texts.list(sender, "staff.site.band-absent", "stratum", band.getId());
                continue;
            }
            Texts.list(sender, band.isDisturbed() ? "staff.site.band-disturbed" : "staff.site.band",
                    "stratum", band.getId(), "min", band.getMinY(), "max", band.getMaxY());
        }
        Texts.list(sender, "staff.site.finds",
                "hints", site.getHintIds().isEmpty() ? "(none)" : String.join(", ", site.getHintIds()),
                "confirmed", site.getProspectConfirmed().size(), "samplers", site.allProspectSamples().size(),
                "finds", site.getFinds().size());
        for (BuriedFind find : site.getFinds()) {
            TextComponent.Builder notes = Component.text();
            if (!find.getCleanedCells().isEmpty()) {
                notes.append(Texts.part("staff.site.note-cleaned", "count", find.getCleanedCells().size()));
            }
            if (find.isDisturbedBeforeDig()) {
                notes.append(Texts.part("staff.site.note-disturbed", "count", find.getPriorCells().size()));
            }
            if (find.isFieldDamaged()) {
                notes.append(Texts.part("staff.site.note-hurt"));
            }
            Texts.list(sender, "staff.site.find", "artifact", find.getArtifactId(), "stratum", find.getStratumId(),
                    "state", find.getState().name(), "cells", find.getCells().size(),
                    "conservation", find.getConservation(), "buried", find.getBuriedConservation(),
                    "notes", notes.build());
        }
    }

    /**
     * @param sender who receives usage
     */
    private void sendUsage(CommandSender sender) {
        Texts.usage(sender, "staff.usage");
    }

    /**
     * Gives a new unsigned sketch, or reminds how to save / sign if one is already in hand.
     *
     * @param sender staff issuer; must be a player
     * @return {@code true} always
     */
    private boolean handleSketch(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            Texts.error(sender, "staff.sketch-players-only");
            return true;
        }
        plugin.sketch().begin(player);
        return true;
    }

    /**
     * Completes ruin/tracker staff tokens.
     *
     * @param sender command issuer
     * @param command Bukkit command metadata
     * @param alias alias used
     * @param args tokens typed so far
     * @return matching suggestions, or empty
     */
    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission(catalogs.staffPermission())) {
            return List.of();
        }
        if (args.length == 1) {
            return ROOT.stream()
                    .filter(value -> value.startsWith(args[0].toLowerCase(Locale.ROOT)))
                    .toList();
        }
        if ("give".equalsIgnoreCase(args[0])) {
            if (args.length == 2) {
                return GIVE_KINDS.stream()
                        .filter(value -> value.startsWith(args[1].toLowerCase(Locale.ROOT)))
                        .toList();
            }
            if ("artifact".equalsIgnoreCase(args[1])) {
                if (args.length == 3) {
                    String typed = args[2].toLowerCase(Locale.ROOT);
                    return catalogs.artifacts().keySet().stream()
                            .filter(id -> id.toLowerCase(Locale.ROOT).startsWith(typed))
                            .toList();
                }
                if (args.length == 4) {
                    String typed = args[3];
                    return sites.all().stream()
                            .map(site -> "#" + site.getSerial())
                            .filter(id -> id.startsWith(typed) || id.substring(1).startsWith(typed))
                            .sorted()
                            .toList();
                }
                return args.length == 5 ? onlineNamesStartingWith(args[4]) : List.of();
            }
            if (args.length == 3) {
                if ("tool".equalsIgnoreCase(args[1]) || "pick".equalsIgnoreCase(args[1])) {
                    String typed = args[2].toLowerCase(Locale.ROOT);
                    return java.util.stream.Stream.concat(handPick.giveToolTokens().stream(),
                                    onlineNamesStartingWith(args[2]).stream()
                                            .filter(name -> handPick.toolForGive(name).isEmpty()))
                            .distinct()
                            .filter(token -> token.toLowerCase(Locale.ROOT).startsWith(typed))
                            .toList();
                }
                return onlineNamesStartingWith(args[2]);
            }
            if (args.length == 4 && ("tool".equalsIgnoreCase(args[1]) || "pick".equalsIgnoreCase(args[1]))) {
                return onlineNamesStartingWith(args[3]);
            }
            return List.of();
        }
        if ("workday".equalsIgnoreCase(args[0]) || "pick".equalsIgnoreCase(args[0])) {
            if (args.length == 2) {
                return WORKDAY_ACTIONS.stream()
                        .filter(value -> value.startsWith(args[1].toLowerCase(Locale.ROOT)))
                        .toList();
            }
            if (args.length == 3 && "reset".equalsIgnoreCase(args[1])) {
                List<String> names = new ArrayList<>(onlineNamesStartingWith(args[2]));
                if ("all".startsWith(args[2].toLowerCase(Locale.ROOT))) {
                    names.add(0, "all");
                }
                return names;
            }
            return List.of();
        }
        if ("find".equalsIgnoreCase(args[0])) {
            if (args.length == 2) {
                return FIND_ACTIONS.stream()
                        .filter(value -> value.startsWith(args[1].toLowerCase(Locale.ROOT)))
                        .toList();
            }
            if (!"spawn".equalsIgnoreCase(args[1])) {
                return new FindArchiveCommand(sites, catalogs, recoveredItem, sitePurge).complete(args);
            }
            if (args.length == 3 && "spawn".equalsIgnoreCase(args[1])) {
                String typed = args[2].toLowerCase(Locale.ROOT);
                return catalogs.artifacts().keySet().stream()
                        .filter(id -> id.startsWith(typed))
                        .toList();
            }
            return List.of();
        }
        if (!"ruin".equalsIgnoreCase(args[0])) {
            return List.of();
        }
        if (args.length == 2) {
            return RUIN_ACTIONS.stream()
                    .filter(value -> value.startsWith(args[1].toLowerCase(Locale.ROOT)))
                    .toList();
        }
        if ("list".equalsIgnoreCase(args[1])) {
            return new RuinListCommand(sites).complete(args);
        }
        if (args.length == 3 && "auto".equalsIgnoreCase(args[1])) {
            return RUIN_AUTO_ACTIONS.stream()
                    .filter(value -> value.startsWith(args[2].toLowerCase(Locale.ROOT)))
                    .toList();
        }
        if (args.length == 3 && "stats".equalsIgnoreCase(args[1])) {
            return worldNamesStartingWith(args[2]);
        }
        // From here every ruin action has at least one token after it (args.length >= 3).
        if ("set-interest".equalsIgnoreCase(args[1])) {
            if (args.length == 3) {
                return INTERESTS.stream()
                        .filter(value -> value.startsWith(args[2].toLowerCase(Locale.ROOT)))
                        .toList();
            }
            return suggestSiteQueries(
                    Arrays.stream(args).skip(3).collect(Collectors.joining(" ")),
                    args.length == 4,
                    site -> site.getStatus() == SiteStatus.HIDDEN);
        }
        if ("close".equalsIgnoreCase(args[1])) {
            String last = args[args.length - 1].toLowerCase(Locale.ROOT);
            if ("confirm".equals(last) && args.length > 3) {
                return List.of();
            }
            List<String> suggestions = new ArrayList<>(suggestSiteQueries(
                    Arrays.stream(args).skip(2).collect(Collectors.joining(" ")),
                    args.length == 3,
                    Site::isCampLocked));
            if ("confirm".startsWith(last)) {
                suggestions.add("confirm");
            }
            return suggestions;
        }
        if ("delete".equalsIgnoreCase(args[1])) {
            String last = args[args.length - 1].toLowerCase(Locale.ROOT);
            if ("confirm".equals(last) && args.length > 3) {
                return List.of();
            }
            List<String> suggestions = new ArrayList<>(suggestSiteQueries(
                    Arrays.stream(args).skip(2).collect(Collectors.joining(" ")),
                    args.length == 3,
                    site -> true));
            if ("confirm".startsWith(last)) {
                suggestions.add("confirm");
            }
            return suggestions;
        }
        if ("create".equalsIgnoreCase(args[1])) {
            if (args.length == 3) {
                return INTERESTS.stream()
                        .filter(value -> value.startsWith(args[2].toLowerCase(Locale.ROOT)))
                        .toList();
            }
            return List.of();
        }
        if ("info".equalsIgnoreCase(args[1]) || "tp".equalsIgnoreCase(args[1])) {
            String typed = Arrays.stream(args).skip(2).collect(Collectors.joining(" "));
            return suggestSiteQueries(typed, args.length == 3, site -> true);
        }
        if ("camps".equalsIgnoreCase(args[1])) {
            if (args.length == 3) {
                List<String> suggestions = new ArrayList<>(onlineNamesStartingWith(args[2]).stream()
                        .filter(name -> parseSerial(name).isEmpty()
                            && net.tfminecraft.archaeo.ownership.CharacterActors.invited(name).isPresent())
                        .toList());
                String token = args[2].toLowerCase(Locale.ROOT);
                for (Site site : sites.all()) {
                    if (!site.isCampLocked()) {
                        continue;
                    }
                    var director = site.getDirector() == null ? null
                            : net.tfminecraft.tlibs.character.Characters.info(site.getDirector()).orElse(null);
                    if (director != null) {
                        String id = director.ref().characterId().toString();
                        if (id.startsWith(token)) suggestions.add(id);
                        String name = director.name();
                        if (name != null && !name.isBlank() && name.chars().noneMatch(Character::isWhitespace)
                                && parseSerial(name).isEmpty() && name.toLowerCase(Locale.ROOT).startsWith(token)
                                && net.tfminecraft.archaeo.ownership.CharacterActors.invited(name)
                                    .filter(ref -> ref.equals(director.ref())).isPresent()) {
                            suggestions.add(name);
                        }
                    }
                    String serial = "#" + site.getSerial();
                    if (serial.startsWith(token) || String.valueOf(site.getSerial()).startsWith(token)) {
                        suggestions.add(serial);
                    }
                }
                return suggestions.stream().distinct().toList();
            }
            if (args.length == 4) {
                var director = net.tfminecraft.archaeo.ownership.CharacterActors.invited(args[2]).orElse(null);
                if (director == null) {
                    return List.of();
                }
                String token = args[3].toLowerCase(Locale.ROOT);
                List<String> serials = new ArrayList<>();
                for (Site site : sites.findDirectedCamps(director.characterId())) {
                    String serial = "#" + site.getSerial();
                    if (serial.startsWith(token) || String.valueOf(site.getSerial()).startsWith(token)) {
                        serials.add(serial);
                    }
                }
                return serials;
            }
            return List.of();
        }
        return List.of();
    }

    /**
     * Name and serial suggestions for a staff site query, optionally filtered.
     *
     * @param needle text after the subcommand
     * @param includeSerials whether the current token can still be a serial
     * @param filter sites to offer
     * @return matching names and serials
     */
    private List<String> suggestSiteQueries(String needle, boolean includeSerials, Predicate<Site> filter) {
        List<String> names = new ArrayList<>();
        for (String name : sites.namesStartingWith(needle)) {
            boolean allowed = false;
            for (Site site : sites.findByName(name)) {
                if (filter.test(site)) {
                    allowed = true;
                    break;
                }
            }
            if (allowed) {
                names.add(name.substring(needle.lastIndexOf(' ') + 1));
            }
        }
        if (includeSerials) {
            String token = needle.toLowerCase(Locale.ROOT);
            for (Site site : sites.all()) {
                if (!filter.test(site)) {
                    continue;
                }
                String serial = "#" + site.getSerial();
                if (serial.startsWith(token) || String.valueOf(site.getSerial()).startsWith(token)) {
                    names.add(serial);
                }
            }
        }
        return names;
    }

    /**
     * @param prefix world-name prefix already typed
     * @return loaded worlds plus worlds that still have a site dossier
     */
    private List<String> worldNamesStartingWith(String prefix) {
        String typed = prefix.toLowerCase(Locale.ROOT);
        List<String> names = new ArrayList<>();
        for (World world : Bukkit.getWorlds()) {
            if (world.getName().toLowerCase(Locale.ROOT).startsWith(typed)) {
                names.add(world.getName());
            }
        }
        for (Site site : sites.all()) {
            String worldName = site.getWorldName();
            if (worldName != null
                    && worldName.toLowerCase(Locale.ROOT).startsWith(typed)
                    && !names.contains(worldName)) {
                names.add(worldName);
            }
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    /**
     * @param prefix player-name prefix already typed
     * @return online names that start with {@code prefix}
     */
    private List<String> onlineNamesStartingWith(String prefix) {
        String typed = prefix.toLowerCase(Locale.ROOT);
        List<String> names = new ArrayList<>();
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (online.getName().toLowerCase(Locale.ROOT).startsWith(typed)) {
                names.add(online.getName());
            }
        }
        return names;
    }
}
