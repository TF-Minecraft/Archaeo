package net.tfminecraft.archaeo.prospect;

import net.tfminecraft.archaeo.Texts;
import net.kyori.adventure.text.Component;
import net.tfminecraft.tlibs.feedback.Channel;
import net.tfminecraft.tlibs.feedback.Message;
import net.tfminecraft.tlibs.feedback.MessageType;
import net.tfminecraft.archaeo.config.CatalogRegistry;
import net.tfminecraft.archaeo.config.InterestSettings;
import net.tfminecraft.archaeo.config.ProspectSettings;
import net.tfminecraft.archaeo.item.ProspectItem;
import net.tfminecraft.archaeo.model.BlockCell;
import net.tfminecraft.archaeo.model.ProspectResult;
import net.tfminecraft.archaeo.model.Site;
import net.tfminecraft.archaeo.model.SiteStatus;
import net.tfminecraft.archaeo.site.SiteRepository;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Samples ground in a hidden ruin chunk. Confirmation is per player and does not plant a camp.
 */
public class ProspectService {
    private final JavaPlugin plugin;
    private final net.tfminecraft.archaeo.ownership.CharacterWork identity;
    private final CatalogRegistry catalogs;
    private final SiteRepository sites;
    private final ProspectItem item;
    private ProspectSettings settings;
    private final Map<UUID, BukkitTask> channeling = new ConcurrentHashMap<>();
    private final Map<UUID, Long> cooldownUntilMs = new ConcurrentHashMap<>();
    /** Wall clock in milliseconds for the sampling cooldown; tests replace it to step past the cooldown. */
    LongSupplier clock = System::currentTimeMillis;

    /**
     * @param plugin scheduler owner
     * @param catalogs interest, hints, and prospect settings
     * @param sites ruin lookup
     * @param item kit recognition
     * @param settings sample counts and channel time
     */
    public ProspectService(
            JavaPlugin plugin,
            CatalogRegistry catalogs,
            SiteRepository sites,
            ProspectItem item,
            ProspectSettings settings
    ) {
        this.plugin = plugin;
        this.identity = new net.tfminecraft.archaeo.ownership.CharacterWork(plugin, this::cancel);
        this.catalogs = catalogs;
        this.sites = sites;
        this.item = item;
        this.settings = settings;
    }

    /**
     * @param settings values after {@code /archaeo reload}
     */
    public void setSettings(ProspectSettings settings) {
        this.settings = settings;
    }

    /**
     * Cancels in-progress samples (disable / quit).
     */
    public void stop() {
        for (UUID playerId : channeling.keySet()) {
            Player player = plugin.getServer().getPlayer(playerId);
            if (player != null) {
                clearActionBar(player);
            }
        }
        for (BukkitTask task : channeling.values()) {
            task.cancel();
        }
        channeling.clear();
        cooldownUntilMs.clear();
    }

    /**
     * @param player scanner
     */
    public void cancel(Player player) {
        BukkitTask task = channeling.remove(player.getUniqueId());
        if (task != null) {
            task.cancel();
        }
        clearActionBar(player);
    }

    /**
     * Starts a sample on {@code block}, or prints a recap if this player already confirmed.
     *
     * @param player scanner
     * @param block clicked ground
     */
    public void begin(Player player, Block block) {
        if (!settings.enabled()) {
            return;
        }
        if (!isSampleGround(block)) {
            refuseWrongGround(player);
            return;
        }
        if (onCooldown(player)) {
            return;
        }
        if (channeling.containsKey(player.getUniqueId()) && !identity.current(player)) cancel(player);
        if (channeling.containsKey(player.getUniqueId())) {
            return;
        }
        if (net.tfminecraft.archaeo.ownership.CharacterActors.session(player).isEmpty()) return;
        Location click = block.getLocation();
        Site site = sites.findByChunk(click.getWorld().getName(), click.getChunk().getX(), click.getChunk().getZ())
                .orElse(null);
        if (site == null || site.getStatus() != SiteStatus.HIDDEN) {
            armCooldown(player, 800);
            Texts.info(player, "prospect.nothing");
            return;
        }
        net.tfminecraft.archaeo.ownership.CharacterActors.remember(site, player);
        if (site.isProspectConfirmed(net.tfminecraft.archaeo.ownership.CharacterActors.id(site, player))) {
            armCooldown(player, 1500);
            sendConfirmed(player);
            return;
        }
        BlockCell cell = new BlockCell(block.getX(), block.getY(), block.getZ());
        if (site.hasProspectSample(net.tfminecraft.archaeo.ownership.CharacterActors.id(site, player), cell)) {
            Texts.denied(player, "prospect.same-spot");
            return;
        }
        if (tooClose(site, net.tfminecraft.archaeo.ownership.CharacterActors.id(site, player), cell)) {
            Texts.denied(player, "prospect.too-close", "blocks", settings.minSampleDistance());
            return;
        }
        startChannel(player, block, site, cell);
    }

    /**
     * Shovel-dug ground: dirt, grass, sand, gravel, clay, mud, snow, and the rest of
     * {@link Tag#MINEABLE_SHOVEL}. Stations, wool, stone, and furniture are not samples.
     *
     * @param block clicked block, or {@code null}
     * @return whether the kit may take a soil sample here
     */
    public boolean isSampleGround(Block block) {
        return block != null && Tag.MINEABLE_SHOVEL.isTagged(block.getType());
    }

    /**
     * Tells the player that this block is not soil. Cooldown stops chat spam.
     *
     * @param player scanner
     */
    public void refuseWrongGround(Player player) {
        if (player == null || onCooldown(player)) {
            return;
        }
        armCooldown(player, 800);
        Message refusal = Texts.get("prospect.not-soil", MessageType.DENIED);
        // A running sample redraws the action bar every tick, so the refusal would never be seen there.
        (channeling.containsKey(player.getUniqueId()) ? refusal.on(Channel.CHAT) : refusal).send(player);
    }

    /**
     * @param site hidden ruin
     * @param playerId sampler
     * @param cell new point
     * @return whether another sample is closer than {@code min-sample-distance}
     */
    private boolean tooClose(Site site, UUID playerId, BlockCell cell) {
        int min = settings.minSampleDistance();
        for (BlockCell existing : site.prospectSamples(playerId)) {
            double dx = existing.x() - cell.x();
            double dy = existing.y() - cell.y();
            double dz = existing.z() - cell.z();
            if (Math.sqrt(dx * dx + dy * dy + dz * dz) < min) {
                return true;
            }
        }
        return false;
    }

    /**
     * Holds the player on the block for {@code use-ticks}, then records the sample.
     *
     * @param player scanner
     * @param block clicked block
     * @param site hidden ruin
     * @param cell sample coordinates
     */
    private void startChannel(Player player, Block block, Site site, BlockCell cell) {
        Location start = player.getLocation().clone();
        int total = Math.max(1, settings.useTicks());
        player.playSound(player.getLocation(), Sound.ITEM_HOE_TILL, SoundCategory.PLAYERS, 0.5f, 0.9f);
        showSampleProgress(player, 0, total);
        var captured = identity.capture(player);
        final BukkitTask[] capturedTask = {null};
        final int[] elapsed = {0};
        BukkitTask task = plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
            if (!net.tfminecraft.archaeo.ownership.CharacterActors.current(captured, player) || site.isOwnershipHeld()
                    || sites.findById(site.getId()).orElse(null)!=site || site.getStatus()!=SiteStatus.HIDDEN) { identity.cancelCaptured(player, captured); capturedTask[0].cancel(); return; }
            if (!player.isOnline() || !item.isProspect(player.getInventory().getItemInMainHand())) {
                cancel(player);
                return;
            }
            if (player.getLocation().distanceSquared(start) > 4.0) {
                Texts.error(player, "prospect.interrupted");
                cancel(player);
                return;
            }
            elapsed[0]++;
            showSampleProgress(player, elapsed[0], total);
            if (elapsed[0] % 10 == 0) {
                player.swingMainHand();
                player.getWorld().spawnParticle(
                        org.bukkit.Particle.BLOCK,
                        block.getLocation().add(0.5, 1.05, 0.5),
                        6,
                        0.2,
                        0.05,
                        0.2,
                        0.0,
                        block.getBlockData()
                );
            }
            if (elapsed[0] < total) {
                return;
            }
            cancel(player);
            finishSample(player, site, cell);
        }, 1L, 1L);
        capturedTask[0] = task;
        channeling.put(player.getUniqueId(), task);
    }

    /**
     * Stores the point, maps progress to a result, and persists the site.
     *
     * @param player scanner
     * @param site hidden ruin
     * @param cell sample coordinates
     */
    private void finishSample(Player player, Site site, BlockCell cell) {
        if(sites.findById(site.getId()).orElse(null)!=site||site.isOwnershipHeld()||site.getStatus()!=SiteStatus.HIDDEN)return;
        // begin() refused a repeated cell and one player runs one channel, so the point is new.
        site.addProspectSample(net.tfminecraft.archaeo.ownership.CharacterActors.id(site, player), cell);
        damageKit(player);
        int count = site.prospectSamples(net.tfminecraft.archaeo.ownership.CharacterActors.id(site, player)).size();
        int need = Math.max(1, settings.pointsRequired());
        ProspectResult result = resultFor(count, need);
        if (result == ProspectResult.CONFIRMED) {
            site.confirmProspect(net.tfminecraft.archaeo.ownership.CharacterActors.id(site, player));
        }
        sites.save(site);
        sendResult(player, site, result, count, need);
    }

    /**
     * @param count unique samples this player has on the site
     * @param need samples required to confirm
     * @return staged result; confirmation cannot be skipped
     */
    private ProspectResult resultFor(int count, int need) {
        if (count >= need) {
            return ProspectResult.CONFIRMED;
        }
        if (count >= Math.max(1, need - 1)) {
            return ProspectResult.POSSIBLE;
        }
        if (count >= 2) {
            return ProspectResult.WEAK;
        }
        return ProspectResult.INSUFFICIENT;
    }

    /**
     * @param player scanner
     * @param site dossier
     * @param result stage reached
     * @param count samples so far
     * @param need samples required
     */
    private void sendResult(Player player, Site site, ProspectResult result, int count, int need) {
        player.playSound(player.getLocation(), Sound.BLOCK_GRAVEL_HIT, SoundCategory.PLAYERS, 0.6f, 1.1f);
        switch (result) {
            case INSUFFICIENT -> Texts.info(player, "prospect.not-enough", "count", count, "need", need);
            case WEAK -> Texts.info(player, "prospect.weak", "count", count, "need", need);
            case POSSIBLE -> Texts.info(player, "prospect.possible", "count", count, "need", need);
            case CONFIRMED -> {
                player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.PLAYERS, 0.7f, 1.2f);
                sendConfirmed(player);
            }
        }
        if (result != ProspectResult.CONFIRMED && result != ProspectResult.INSUFFICIENT) {
            Texts.info(player, readingFlavor(site, player, count));
        }
    }

    /**
     * Wealth jitter for flavour only; never below the staff base wealth.
     *
     * @param site ruin
     * @param player scanner
     * @param sampleIndex which sample this is
     * @return message key of a short line
     */
    private String readingFlavor(Site site, Player player, int sampleIndex) {
        if (site.getInterest() == null) {
            return "prospect.reading.unclear";
        }
        // The catalogue always holds every interest level (a failed reload keeps the old one).
        InterestSettings interest = catalogs.interest(site.getInterest());
        int extra = 0;
        if (interest.variation() > 0) {
            int hash = Objects.hash(site.getId(), net.tfminecraft.archaeo.ownership.CharacterActors.id(site, player), sampleIndex);
            extra = Math.floorMod(hash, interest.variation() + 1);
        }
        int reading = interest.baseWealth() + extra;
        if (reading >= 8) {
            return "prospect.reading.rich";
        }
        if (reading >= 4) {
            return "prospect.reading.fair";
        }
        return "prospect.reading.modest";
    }

    /**
     * One confirmation line. Interest and field notes live on the camp board after planting.
     *
     * @param player scanner
     */
    private void sendConfirmed(Player player) {
        Texts.success(player, "prospect.confirmed");
    }

    /**
     * Applies one durability point to the kit in the main hand. The channel checked the kit is
     * still held on this tick, and every server item meta is {@link Damageable}.
     *
     * @param player scanner
     */
    private void damageKit(Player player) {
        ItemStack stack = player.getInventory().getItemInMainHand();
        ItemMeta meta = stack.getItemMeta();
        Damageable damageable = (Damageable) meta;
        short max = stack.getType().getMaxDurability();
        if (max <= 0) {
            return;
        }
        damageable.setDamage(damageable.getDamage() + 1);
        stack.setItemMeta(meta);
        if (damageable.getDamage() >= max) {
            player.getInventory().setItemInMainHand(null);
            player.playSound(player.getLocation(), Sound.ENTITY_ITEM_BREAK, SoundCategory.PLAYERS, 1.0f, 1.0f);
        }
    }

    /**
     * Updates the action bar to match {@code use-ticks} remaining.
     *
     * @param player scanner
     * @param elapsed ticks already spent
     * @param total channel length from config
     */
    private void showSampleProgress(Player player, int elapsed, int total) {
        int width = 10;
        int clamped = Math.min(total, Math.max(0, elapsed));
        int filled = (int) Math.round((clamped / (double) total) * width);
        filled = Math.min(width, Math.max(0, filled));
        double remain = Math.max(0, total - clamped) / 20.0;
        Texts.get("prospect.progress", MessageType.PROGRESS,
                "done", "█".repeat(filled),
                "left", "█".repeat(width - filled),
                "seconds", String.format("%.1f", remain)).send(player);
    }

    /**
     * Clears the sampling action bar so it does not linger after cancel or finish.
     *
     * @param player scanner
     */
    private void clearActionBar(Player player) {
        player.sendActionBar(Component.empty());
    }

    /**
     * @param player scanner
     * @return whether the kit is still cooling down
     */
    private boolean onCooldown(Player player) {
        Long until = cooldownUntilMs.get(player.getUniqueId());
        return until != null && until > clock.getAsLong();
    }

    /**
     * @param player scanner
     * @param millis cooldown length
     */
    private void armCooldown(Player player, long millis) {
        cooldownUntilMs.put(player.getUniqueId(), clock.getAsLong() + millis);
    }
}
