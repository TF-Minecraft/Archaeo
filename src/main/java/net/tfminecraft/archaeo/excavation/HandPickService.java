package net.tfminecraft.archaeo.excavation;

import net.tfminecraft.archaeo.Texts;
import net.tfminecraft.tlibs.feedback.MessageType;
import net.tfminecraft.archaeo.config.CatalogRegistry;
import net.tfminecraft.archaeo.config.CueSettings;
import net.tfminecraft.archaeo.config.DigClass;
import net.tfminecraft.archaeo.config.ExcavationTool;
import net.tfminecraft.archaeo.config.PickSettings;
import net.tfminecraft.archaeo.item.ToolWear;
import net.tfminecraft.archaeo.model.BlockCell;
import net.tfminecraft.archaeo.model.BuriedFind;
import net.tfminecraft.archaeo.model.FindState;
import net.tfminecraft.archaeo.model.Site;
import net.tfminecraft.archaeo.model.WorkerRecord;
import net.tfminecraft.archaeo.site.SiteClosure;
import net.tfminecraft.archaeo.site.SiteRepository;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Hand Pick: client mining is frozen. Cue beats follow {@code cue-ticks} on the tool profile,
 * scaled by {@code excavation.cues} pick/shovel fill affinity from the held dig-class.
 * When {@code cue-ticks} is {@code 0}, the legacy vanilla {@link Block#getBreakSpeed} path remains
 * (optional {@code mining-speed} / multiplier, then leftover {@code legacy-chime-ticks}).
 * Release on the ready chime lifts {@code lift-on-ready}; later also lifts extra cubes downward.
 */
public class HandPickService {
    private static final long WARN_MS = 3000L;
    /** Mining packets stop shortly after release; this delay treats the button as up. */
    private static final int STALE_TICKS = 16;
    /** Progress is counted only while packets still arrive; must be less than {@link #STALE_TICKS}. */
    private static final int ACTIVE_HOLD_TICKS = 8;
    /** Crosshair trace length, in blocks. */
    private static final int REACH = 6;
    /**
     * Blocks from the player's own block to the farthest cell a {@link #REACH} trace can return:
     * the reach, one for where the eye sits inside its block, and one for a cell whose far face
     * the ray hits.
     */
    private static final int REACH_CELLS = REACH + 2;
    /**
     * Ticks a per-tick shortcut is trusted before the server is asked again: the held tool's
     * whitelist match (pack registries can reload under an unchanged stack) and a confirmed
     * mining unlock (another plugin could restore the modifier).
     */
    private static final int RECHECK_TICKS = 20;
    /** Ticks before an unchanged HUD line is sent again. */
    private static final int HUD_REFRESH_TICKS = 10;

    private final JavaPlugin plugin;
    private final net.tfminecraft.archaeo.ownership.CharacterWork identity;
    private final SiteRepository sites;
    private final CatalogRegistry catalogs;
    private final DigTools tools;
    private final NamespacedKey noVanillaMineKey;
    private PickSettings settings;
    private BukkitTask task;
    private int gameTick;
    private final Map<UUID, Cycle> cycles = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastWarn = new ConcurrentHashMap<>();
    private final Map<UUID, HeldState> held = new ConcurrentHashMap<>();
    /** Wall clock in milliseconds for the warning cooldown; tests replace it to step past the cooldown. */
    LongSupplier clock = System::currentTimeMillis;

    /**
     * @param plugin scheduler
     * @param sites excavation dossiers
     * @param catalogs strata labels for the HUD
     * @param tools excavation whitelist
     * @param settings cue range, ready window, jornada, and allowed tools
     */
    public HandPickService(
            JavaPlugin plugin,
            SiteRepository sites,
            CatalogRegistry catalogs,
            DigTools tools,
            PickSettings settings
    ) {
        this.plugin = plugin;
        this.identity = new net.tfminecraft.archaeo.ownership.CharacterWork(plugin, this::finish);
        this.sites = sites;
        this.catalogs = catalogs;
        this.tools = tools;
        this.noVanillaMineKey = new NamespacedKey(plugin, "no_vanilla_mine");
        this.settings = settings;
        this.tools.setProfiles(settings.profiles());
    }

    /**
     * @param settings after reload
     */
    public void setSettings(PickSettings settings) {
        this.settings = settings;
        this.tools.setProfiles(settings.profiles());
        toolsChanged();
    }

    /**
     * Forgets every cached held-tool match, so the next tick matches again. Call after the
     * whitelist or the pack-plugin lookup behind it changes.
     */
    public void toolsChanged() {
        held.clear();
    }

    /**
     * Starts the HUD and break-clock tick.
     */
    public void start() {
        stop();
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    /**
     * Ends open cycles, unlocks mining speed, and stops the tick.
     */
    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            finish(player);
            setVanillaMineLocked(player, false);
        }
        cycles.clear();
        held.clear();
    }

    /**
     * Drops the per-tick shortcuts kept for a player who is leaving.
     *
     * @param player quitting player
     */
    public void forget(Player player) {
        held.remove(player.getUniqueId());
    }

    /**
     * Starts or keeps a hold on prism fill. The live block stays put until clang resolution.
     *
     * @param player holder
     * @param block cell in the excavation prism
     */
    public void noteMining(Player player, Block block) {
        if (!settings.enabled()) {
            return;
        }
        Site site = excavationAt(block);
        if (site == null) {
            return;
        }
        if (!site.mayWork(net.tfminecraft.archaeo.ownership.CharacterActors.id(site, player))) {
            warn(player, "general.not-authorised");
            return;
        }
        ExcavationTool tool = tools.match(player.getInventory().getItemInMainHand()).orElse(null);
        if (tool == null) {
            return;
        }
        ensureJornada(site, player.getWorld());
        if (!hasWorkday(site, tool.jornadaCost())) {
            warn(player, "dig.work-day-over");
            return;
        }
        Cycle existing = cycles.get(player.getUniqueId());
        if (existing != null && !net.tfminecraft.archaeo.ownership.CharacterActors.current(existing.actor, player)) { finish(player); existing = null; }
        if (existing != null && (!existing.sameCell(block) || !existing.tool.id().equals(tool.id()))) {
            finish(player);
            existing = null;
        }
        syncHeldTool(player);
        if (existing == null) {
            ItemStack held = player.getInventory().getItemInMainHand();
            cycles.put(
                    player.getUniqueId(),
                    new Cycle(
                            block.getX(),
                            block.getY(),
                            block.getZ(),
                            gameTick,
                            HoldCuePlan.roll(),
                            tool,
                            tool.resolveDigClass(held)));
            cycles.get(player.getUniqueId()).actor = identity.capture(player);
            return;
        }
        existing.lastActiveTick = gameTick;
    }

    /**
     * Locks or unlocks client mining from the stack that is (or will be) in the main hand.
     * Must run when the slot changes, not when {@code BlockDamageEvent} arrives.
     *
     * @param player holder
     */
    public void syncHeldTool(Player player) {
        syncHeldTool(player, player.getInventory().getItemInMainHand());
    }

    /**
     * @param player holder
     * @param held stack that is or will be in the main hand
     */
    public void syncHeldTool(Player player, ItemStack held) {
        boolean allowed = tools.isAllowed(held);
        if (allowed) {
            tools.restoreAllowedTool(held);
        }
        // Without a whitelisted tool the lock always comes off, so the crosshair is not traced.
        setVanillaMineLocked(player, allowed && (isCycling(player) || isTargetingCut(player)));
    }

    /**
     * @param stack main-hand stack, or {@code null}
     * @return whether this service's tool whitelist accepts the stack
     */
    public boolean isExcavationTool(ItemStack stack) {
        return tools.isAllowed(stack);
    }

    /**
     * @return the first non-air stack from {@code excavation.tools} (staff give suggestion)
     */
    public ItemStack sampleTool() {
        return tools.sampleStack();
    }

    /**
     * @return YAML item ids listed under {@code excavation.tools}, excluding empty hand
     */
    public List<String> giveToolTokens() {
        return tools.giveTokens();
    }

    /**
     * @param token staff argument matching a configured tool id
     * @return that stack, or empty when the token is not on the whitelist
     */
    public Optional<ItemStack> toolForGive(String token) {
        return tools.createByToken(token);
    }

    /**
     * Re-sends the real {@link BlockData} if the client predicted a vanilla finish.
     *
     * @param player miner
     * @param block cell the client tried to finish
     */
    public void suppressVanillaBreak(Player player, Block block) {
        pinBlock(player, block);
        syncHeldTool(player);
        // noteMining ignores cells that are not prism fill, such as a break predicted mid-hold elsewhere.
        noteMining(player, block);
    }

    /**
     * Release: early does nothing; clang in the ready window lifts this cell; later also lifts below.
     *
     * @param player holder
     */
    public void finish(Player player) {
        Cycle cycle = cycles.remove(player.getUniqueId());
        if (cycle == null) {
            return;
        }
        if (cycle.clangTick < 0) {
            return;
        }
        boolean late = cycle.lastActiveTick - cycle.clangTick > cycle.tool.readyWindowTicks();
        resolveCut(player, cycle, late);
    }

    /**
     * @param player holder
     * @return whether a cycle is open
     */
    public boolean isCycling(Player player) {
        return cycles.containsKey(player.getUniqueId());
    }

    /**
     * Refills today's Hand Pick budget on an established excavation.
     *
     * @param site established site
     * @param world used for the current Minecraft day id
     * @return actions after refill, or {@code 0} when the work day is uncapped
     */
    public int refillJornada(Site site, World world) {
        if (settings.unlimitedWorkday()) {
            return 0;
        }
        ensureJornada(site, world);
        site.setJornadaPickLeft(settings.jornadaActions());
        sites.save(site);
        return site.getJornadaPickLeft();
    }

    /**
     * Restores pick actions when the world day rolls over and marks the dossier dirty so the
     * new budget survives a restart.
     *
     * @param site excavation
     * @param world site world
     */
    public void ensureJornada(Site site, World world) {
        if (settings.unlimitedWorkday()) {
            return;
        }
        long day = world.getFullTime() / 24000L;
        if (site.getJornadaWorldDay() != day) {
            site.setJornadaWorldDay(day);
            site.setJornadaPickLeft(settings.jornadaActions());
            sites.touch(site);
        }
    }

    /**
     * @param site excavation
     * @param cost actions this cut would spend
     * @return whether the remaining budget covers {@code cost}
     */
    private boolean hasWorkday(Site site, int cost) {
        return settings.unlimitedWorkday() || site.getJornadaPickLeft() >= cost;
    }

    /**
     * Spends work-day actions unless the server has turned the daily cap off.
     *
     * @param site excavation
     * @param cost actions this cut spends
     * @return whether the cut may proceed
     */
    private boolean spendWorkday(Site site, int cost) {
        if (settings.unlimitedWorkday()) {
            return true;
        }
        if (site.getJornadaPickLeft() < cost) {
            return false;
        }
        site.setJornadaPickLeft(site.getJornadaPickLeft() - cost);
        return true;
    }

    /**
     * Counts vanilla-equivalent break cycles while the button is down.
     */
    private void tick() {
        gameTick++;
        for (Map.Entry<UUID, Cycle> entry : new ArrayList<>(cycles.entrySet())) {
            Player player = Bukkit.getPlayer(entry.getKey());
            Cycle cycle = entry.getValue();
            if (player == null) {
                cycles.remove(entry.getKey());
                continue;
            }
            if (!net.tfminecraft.archaeo.ownership.CharacterActors.current(cycle.actor, player)) { finish(player); continue; }
            ExcavationTool held = heldTool(state(player), player.getInventory().getItemInMainHand(), false);
            if (held == null || !held.id().equals(cycle.tool.id())) {
                finish(player);
                continue;
            }
            if (gameTick - cycle.lastActiveTick > STALE_TICKS) {
                finish(player);
                continue;
            }
            Block block = player.getWorld().getBlockAt(cycle.x, cycle.y, cycle.z);
            Site heldSite = sites.findEstablishedPrism(
                    block.getWorld().getName(),
                    block.getX(),
                    block.getY(),
                    block.getZ()).orElse(null);
            if (heldSite != null && !heldSite.mayWork(net.tfminecraft.archaeo.ownership.CharacterActors.id(heldSite, player))) {
                cycles.remove(entry.getKey());
                warn(player, "general.not-authorised");
                continue;
            }
            if (gameTick - cycle.lastActiveTick > ACTIVE_HOLD_TICKS) {
                continue;
            }
            if (!isExcavationFill(block)) {
                finish(player);
                continue;
            }
            if (cycle.clangTick >= 0
                    && cycle.lastActiveTick - cycle.clangTick > cycle.tool.readyWindowTicks()) {
                resolveCut(player, cycle, true);
                continue;
            }
            if (advanceCues(player, block, cycle)) {
                continue;
            }
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            syncAndShowHud(player);
        }
    }

    /**
     * Per-tick {@link #syncHeldTool} plus the HUD, with one tool match and at most one crosshair
     * trace. The HUD shows while cycling, or while the crosshair is inside an established prism
     * (opened air included, so neighbour traces can sit on the empty cube like a minesweeper
     * number). The mining lock covers cycling and aiming at prism fill. The player's shortcuts
     * are looked up once here and handed to each step.
     *
     * @param player online player
     */
    private void syncAndShowHud(Player player) {
        HeldState state = state(player);
        ItemStack held = player.getInventory().getItemInMainHand();
        if (heldTool(state, held, true) == null) {
            keepVanillaMineUnlocked(player, state);
            return;
        }
        Cycle cycle = cycles.get(player.getUniqueId());
        if (cycle != null) {
            setVanillaMineLocked(player, state, true);
            Block cell = player.getWorld().getBlockAt(cycle.x, cycle.y, cycle.z);
            showHud(player, cycle, cell, establishedAt(cell));
            return;
        }
        Block target = aimedNearSite(player);
        Site site = target == null ? null : establishedAt(target);
        if (site != null && PrismFill.isTerrainFill(target.getType())) {
            setVanillaMineLocked(player, state, true);
        } else {
            keepVanillaMineUnlocked(player, state);
        }
        if (site != null) {
            showHud(player, null, target, site);
        }
    }

    /**
     * The whitelist profile for the main-hand stack, matched again only when the stack differs
     * from the one matched last (any change to type, amount, or data) or after
     * {@link #RECHECK_TICKS}. Matching asks every whitelist entry and the pack plugins, which is
     * too slow to repeat for every online player on every tick.
     *
     * @param state the holder's shortcuts
     * @param stack current main-hand stack
     * @param restore whether to strip a legacy mine lock from a whitelisted stack, as
     *                {@link DigTools#restoreAllowedTool} does; skipped while the stack is the one
     *                already restored, since a restored stack has nothing left to strip
     * @return matching profile, or {@code null} when the stack is not an excavation tool
     */
    private ExcavationTool heldTool(HeldState state, ItemStack stack, boolean restore) {
        boolean same = stack != null
                && state.stack != null
                && gameTick - state.matchedTick < RECHECK_TICKS
                && state.stack.equals(stack);
        if (!same) {
            state.tool = tools.match(stack).orElse(null);
            state.matchedTick = gameTick;
            state.restored = false;
        }
        if (restore && !state.restored) {
            if (state.tool != null) {
                tools.restoreAllowedTool(stack);
            }
            state.restored = true;
            // Restoring may have changed the stack, so remember it as it is now.
            same = false;
        }
        if (!same) {
            state.stack = stack == null ? null : stack.clone();
        }
        return state.tool;
    }

    /**
     * Unlocks vanilla mining, skipping the attribute read while an unlock was already confirmed
     * within {@link #RECHECK_TICKS}. Only {@link #setVanillaMineLocked} adds the lock, and it
     * clears that confirmation when it does.
     *
     * @param player holder
     * @param state the holder's shortcuts
     */
    private void keepVanillaMineUnlocked(Player player, HeldState state) {
        if (state.unlocked && gameTick - state.unlockedTick < RECHECK_TICKS) {
            return;
        }
        setVanillaMineLocked(player, state, false);
    }

    /**
     * @param player online player
     * @return shortcuts for this player object; a rejoin gets a fresh one
     */
    private HeldState state(Player player) {
        HeldState state = held.get(player.getUniqueId());
        if (state == null || state.player != player) {
            state = new HeldState(player);
            held.put(player.getUniqueId(), state);
        }
        return state;
    }

    /**
     * @param player viewer
     * @return whether the crosshair is on prism fill
     */
    private boolean isTargetingCut(Player player) {
        Block target = aimedNearSite(player);
        return target != null && isExcavationFill(target);
    }

    /**
     * The crosshair cell, traced only when an established excavation is within reach; otherwise
     * no cell the trace could return is in a prism, so {@code null} answers the same.
     *
     * @param player viewer
     * @return aimed cell, or {@code null} when nothing is aimed or no established site is in reach
     */
    private Block aimedNearSite(Player player) {
        Location at = player.getLocation();
        int x = at.getBlockX();
        int z = at.getBlockZ();
        if (!sites.hasEstablishedIn(
                player.getWorld().getName(),
                (x - REACH_CELLS) >> 4,
                (x + REACH_CELLS) >> 4,
                (z - REACH_CELLS) >> 4,
                (z + REACH_CELLS) >> 4)) {
            return null;
        }
        return player.getTargetBlockExact(REACH);
    }

    /**
     * @param block world cell
     * @return established excavation whose prism holds this cell, fill or opened air, or {@code null}
     */
    private Site establishedAt(Block block) {
        return sites.findEstablishedPrism(
                block.getWorld().getName(),
                block.getX(),
                block.getY(),
                block.getZ()).orElse(null);
    }

    /**
     * @param block world cell
     * @return whether the Hand Pick clock runs here (excavation prism fill)
     */
    private boolean isExcavationFill(Block block) {
        return excavationAt(block) != null;
    }

    /**
     * @param block world cell
     * @return established excavation whose prism fill this cell is, or {@code null}
     */
    private Site excavationAt(Block block) {
        if (!PrismFill.isTerrainFill(block.getType())) {
            return null;
        }
        return sites.findEstablishedPrism(
                block.getWorld().getName(),
                block.getX(),
                block.getY(),
                block.getZ()).orElse(null);
    }

    /**
     * Client-only restore of the live block so a predicted break cannot flash air.
     * Uses {@link Block#getBlockData()} so orientation and extra states stay exact.
     *
     * @param player viewer
     * @param block live cell
     */
    private void pinBlock(Player player, Block block) {
        BlockData data = block.getBlockData();
        player.sendBlockChange(block.getLocation(), data);
    }

    /**
     * Adds this tick of cue progress from {@code cue-ticks}, or the legacy vanilla sample.
     *
     * @param player miner
     * @param block unchanged cell
     * @param cycle this hold
     * @return whether the cycle already resolved (caller should skip remaining work)
     */
    private boolean advanceCues(Player player, Block block, Cycle cycle) {
        if (cycle.tool.usesCueTicks()) {
            int interval = settings.cues().intervalTicks(
                    cycle.tool.cueTicks(),
                    cycle.digClass,
                    block.getType());
            if (gameTick - cycle.lastStrikeTick < interval) {
                return false;
            }
            cycle.lastStrikeTick = gameTick;
            return onVanillaBreak(player, block, cycle);
        }
        float step = VanillaBreakClock.tickProgress(
                player,
                block,
                noVanillaMineKey,
                cycle.tool.miningSpeed(),
                cycle.tool.miningSpeedMultiplier());
        float need = settings.cues().progressPerCue();
        if (step > 0f) {
            cycle.progress += step;
            while (cycle.progress >= need) {
                cycle.progress -= need;
                if (onVanillaBreak(player, block, cycle)) {
                    return true;
                }
            }
            return false;
        }
        if (!cycle.tool.hasChimeFallback()) {
            return false;
        }
        int legacyInterval = Math.max(1, cycle.tool.chimeTicks() * CueSettings.STAGE_COST);
        if (gameTick - cycle.lastStrikeTick < legacyInterval) {
            return false;
        }
        cycle.lastStrikeTick = gameTick;
        return onVanillaBreak(player, block, cycle);
    }

    /**
     * One prevented vanilla break: cling, clang, or late cut according to this hold's plan.
     *
     * @param player miner
     * @param block unchanged cell
     * @param cycle this hold
     * @return {@code true} when the cut already resolved
     */
    private boolean onVanillaBreak(Player player, Block block, Cycle cycle) {
        switch (cycle.cues.nextCue()) {
            case CLING -> playCling(player, block);
            case CLANG -> {
                cycle.clangTick = gameTick;
                playClang(player, block);
            }
            case AFTER -> {
                resolveCut(player, cycle, true);
                return true;
            }
        }
        return false;
    }

    /**
     * Lifts cubes using {@code break-shape}: same pattern on time and late; only the count changes.
     *
     * @param player miner
     * @param cycle hold that just ended
     * @param late whether the ready window was missed
     */
    private void resolveCut(Player player, Cycle cycle, boolean late) {
        cycles.remove(player.getUniqueId());
        Block block = player.getWorld().getBlockAt(cycle.x, cycle.y, cycle.z);
        Site site = excavationAt(block);
        if (site == null) {
            return;
        }
        if (!site.mayWork(net.tfminecraft.archaeo.ownership.CharacterActors.id(site, player))) {
            warn(player, "general.not-authorised");
            return;
        }
        ensureJornada(site, player.getWorld());
        int cost = cycle.tool.jornadaCost();
        if (!spendWorkday(site, cost)) {
            warn(player, "dig.work-day-over");
            return;
        }
        List<Block> lifted = LiftPlan.cells(site, block, cycle.tool, late);
        ItemStack tool = player.getInventory().getItemInMainHand();
        WorkerRecord log = site.staffLog(net.tfminecraft.archaeo.ownership.CharacterActors.id(site, player));
        FindWoundLedger ledger = new FindWoundLedger();
        boolean smashedFind = false;
        for (Block cell : lifted) {
            boolean aimed = cell.getX() == block.getX()
                    && cell.getY() == block.getY()
                    && cell.getZ() == block.getZ();
            BuriedFind struck = site.findAt(new BlockCell(cell.getX(), cell.getY(), cell.getZ())).orElse(null);
            boolean wounded = PrismWound.smashFindAt(
                    site,
                    cell.getX(),
                    cell.getY(),
                    cell.getZ(),
                    aimed);
            if (wounded) {
                ledger.charge(log, struck);
            }
            smashedFind |= wounded;
            liftFill(cell, tool);
        }
        // mayWork above means a director or excavator, so the staff log exists.
        log.addBlocksRemoved(lifted.size());
        ToolWear.spend(
                player,
                tool,
                catalogs.toolWear().pick() * lifted.size(),
                catalogs.toolWear().unbreaking());
        if (smashedFind) {
            FindBreakCue.play(player, block);
        } else {
            tellNeighborTraces(player, site, block);
        }
        if (late && lifted.size() > 1) {
            playLateSmash(block);
        }
        site.catalogSettledFinds(net.tfminecraft.archaeo.ownership.CharacterActors.id(site, player));
        sites.save(site);
        SiteClosure.settle(sites, site);
    }

    /**
     * After a cut, reports how many live find cubes share a face with the aimed cell.
     * Skipped when the lift itself smashed a find cube (shatter cue is the feedback).
     *
     * @param player miner
     * @param site excavation
     * @param origin aimed cube, now usually air
     */
    private void tellNeighborTraces(Player player, Site site, Block origin) {
        if (!settings.neighborTraces()) {
            return;
        }
        Map<String, Integer> traces = NeighborTraces.count(site, catalogs, origin);
        if (!traces.isEmpty()) {
            Texts.info(player, "dig.traces", "traces", NeighborTraces.joined(catalogs, traces));
        }
    }

    /**
     * Removes one fill cell the way vanilla would: spoil drops for the tool in hand, the block
     * break effect, and real neighbour updates, so the grass, flower, or torch that was sitting on
     * the cell pops off by itself instead of floating over the cut.
     *
     * <p>Only the release moment is ours. Passing the held tool keeps the drops honest: rock dug
     * with a shovel leaves nothing behind, exactly as it would outside the excavation.
     *
     * @param block cell to remove
     * @param tool item in the digger's main hand
     */
    private void liftFill(Block block, ItemStack tool) {
        BlockData data = block.getBlockData();
        Location at = block.getLocation().add(0.5, 0.5, 0.5);
        block.breakNaturally(tool);
        block.getWorld().spawnParticle(Particle.BLOCK, at, 28, 0.3, 0.3, 0.3, 0.08, data);
    }

    /**
     * Late blow sound after extra cells come out.
     *
     * @param lifted cell that just became air (or the origin of the column)
     */
    private void playLateSmash(Block lifted) {
        // Bukkit cancels a plugin's pending tasks when it is disabled.
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> lifted.getWorld().playSound(
                lifted.getLocation(),
                Sound.ITEM_MACE_SMASH_GROUND,
                SoundCategory.BLOCKS,
                0.9f,
                0.7f), 2L);
    }

    /**
     * Soft cling: the clang is coming, not which beat.
     *
     * @param player miner
     * @param block unchanged cell
     */
    private void playCling(Player player, Block block) {
        block.getWorld().playSound(
                block.getLocation(),
                Sound.BLOCK_NOTE_BLOCK_CHIME,
                SoundCategory.BLOCKS,
                0.4f,
                0.85f);
        if (!settings.visualCues()) {
            return;
        }
        Location at = block.getLocation().add(0.5, 1.05, 0.5);
        player.spawnParticle(
                Particle.DUST,
                at,
                10,
                0.18,
                0.08,
                0.18,
                0,
                new Particle.DustOptions(Color.fromRGB(160, 210, 255), 1.15f));
        Texts.subtitle(player, "dig.soon", 0, 10, 4);
    }

    /**
     * Louder clang: release now to lift only this cube.
     *
     * @param player miner
     * @param block unchanged cell
     */
    private void playClang(Player player, Block block) {
        block.getWorld().playSound(
                block.getLocation(),
                Sound.BLOCK_NOTE_BLOCK_CHIME,
                SoundCategory.BLOCKS,
                1f,
                1.45f);
        if (!settings.visualCues()) {
            return;
        }
        Location at = block.getLocation().add(0.5, 1.05, 0.5);
        player.spawnParticle(
                Particle.DUST,
                at,
                22,
                0.28,
                0.18,
                0.28,
                0,
                new Particle.DustOptions(Color.fromRGB(255, 210, 70), 1.45f));
        player.spawnParticle(Particle.END_ROD, at, 6, 0.2, 0.15, 0.2, 0.02);
        Texts.subtitle(player, "dig.release", 0, 16, 6);
    }

    /**
     * Multiplies client mining speed to zero while the Hand Pick is in the main hand.
     *
     * @param player holder
     * @param locked whether vanilla destroy progress must stay at zero on the client
     */
    private void setVanillaMineLocked(Player player, boolean locked) {
        setVanillaMineLocked(player, state(player), locked);
    }

    /**
     * {@link #setVanillaMineLocked(Player, boolean)} for a caller that already holds the
     * player's shortcuts, so they are not looked up again.
     *
     * @param player holder
     * @param state the holder's shortcuts
     * @param locked whether vanilla destroy progress must stay at zero on the client
     */
    private void setVanillaMineLocked(Player player, HeldState state, boolean locked) {
        AttributeInstance speed = player.getAttribute(Attribute.BLOCK_BREAK_SPEED);
        if (speed == null) {
            return;
        }
        AttributeModifier found = null;
        for (AttributeModifier modifier : speed.getModifiers()) {
            if (noVanillaMineKey.equals(modifier.getKey())) {
                found = modifier;
                break;
            }
        }
        state.unlocked = !locked;
        state.unlockedTick = gameTick;
        if (locked && found == null) {
            speed.addModifier(new AttributeModifier(
                    noVanillaMineKey,
                    -1.0,
                    AttributeModifier.Operation.MULTIPLY_SCALAR_1,
                    EquipmentSlotGroup.ANY));
            return;
        }
        if (!locked && found != null) {
            speed.removeModifier(found);
        }
    }

    /**
     * @param player viewer
     * @param cycle open hold, or {@code null}
     * @param target held cell while cycling, otherwise the aimed cell
     * @param site established excavation at {@code target}, or {@code null}
     */
    private void showHud(Player player, Cycle cycle, Block target, Site site) {
        if (site == null) {
            return;
        }
        if (!site.mayWork(net.tfminecraft.archaeo.ownership.CharacterActors.id(site, player))) {
            sendHud(player, "dig.hud-not-authorised");
            return;
        }
        ensureJornada(site, player.getWorld());
        String layer = site.stratumAt(target.getY()).getId();
        String pick = settings.unlimitedWorkday() ? "∞" : String.valueOf(site.getJornadaPickLeft());
        BuriedFind aimed = site.findAt(new BlockCell(target.getX(), target.getY(), target.getZ())).orElse(null);
        if (aimed != null && aimed.getState() != FindState.HIDDEN && aimed.getState() != FindState.RECOVERED) {
            sendHud(player, "dig.hud-condition", "stratum", layer, "actions", pick, "conservation", aimed.getConservation());
            return;
        }
        Block opened = settings.neighborTraces() ? openedPrismCell(player, site, cycle, target) : null;
        if (opened == null) {
            sendHud(player, "dig.hud", "stratum", layer, "actions", pick);
            return;
        }
        Map<String, Integer> traces = NeighborTraces.count(site, catalogs, opened);
        if (traces.isEmpty()) {
            sendHud(player, "dig.hud-clear", "stratum", layer, "actions", pick);
        } else {
            sendHud(player, "dig.hud-traces", "stratum", layer, "actions", pick,
                    "traces", NeighborTraces.joined(catalogs, traces));
        }
    }

    /**
     * Shows a HUD line at once when it changed, otherwise every {@link #HUD_REFRESH_TICKS}: it stays
     * on screen longer than that, and formatting it for every player on every tick is wasted work.
     *
     * @param player viewer
     * @param key message
     * @param values its placeholders
     */
    private void sendHud(Player player, String key, Object... values) {
        HeldState state = state(player);
        List<Object> line = new ArrayList<>(List.of(values));
        line.add(key);
        if (line.equals(state.hud) && gameTick - state.hudTick < HUD_REFRESH_TICKS) {
            return;
        }
        state.hud = line;
        state.hudTick = gameTick;
        Texts.get(key, MessageType.PROGRESS, values).send(player);
    }

    /**
     * The revealed cube whose neighbour count should be shown: the held cell if it is already air,
     * otherwise the air in front of the aimed wall (the hole the player is looking into).
     *
     * @param player viewer
     * @param site excavation
     * @param cycle open hold, or {@code null}
     * @param target HUD focus cell
     * @return opened prism cell, or {@code null} when still facing unrevealed fill from outside
     */
    private static Block openedPrismCell(Player player, Site site, Cycle cycle, Block target) {
        if (!PrismFill.isTerrainFill(target.getType())) {
            return target;
        }
        if (cycle != null) {
            return null;
        }
        List<Block> line = player.getLastTwoTargetBlocks(null, REACH);
        if (line.size() < 2) {
            return null;
        }
        Block previous = line.get(0);
        if (!previous.getType().isAir()) {
            return null;
        }
        if (!site.isInPrism(previous.getX(), previous.getY(), previous.getZ())) {
            return null;
        }
        return previous;
    }

    /**
     * @param player viewer
     * @param key message; chat, because the HUD holds the action bar
     */
    private void warn(Player player, String key) {
        long now = clock.getAsLong();
        Long previous = lastWarn.get(player.getUniqueId());
        if (previous != null && now - previous < WARN_MS) {
            return;
        }
        lastWarn.put(player.getUniqueId(), now);
        Texts.error(player, key);
    }

    /**
     * Per-tick shortcuts for one online player object.
     */
    private static final class HeldState {
        private final Player player;
        /** Copy of the main-hand stack last matched, or {@code null} before the first match. */
        private ItemStack stack;
        private ExcavationTool tool;
        private int matchedTick;
        /** Whether {@link DigTools#restoreAllowedTool} already ran on {@link #stack}. */
        private boolean restored;
        /** Whether the mining lock was last seen absent, at {@link #unlockedTick}. */
        private boolean unlocked;
        private int unlockedTick;
        /** The HUD line last sent, at {@link #hudTick}, or {@code null}. */
        private List<Object> hud;
        private int hudTick;

        /**
         * @param player online player object
         */
        private HeldState(Player player) {
            this.player = player;
        }
    }

    /**
     * One player's current left-click hold on a cell.
     */
    private static final class Cycle {
        private net.tfminecraft.tlibs.character.CharacterSession actor;
        private final int x;
        private final int y;
        private final int z;
        private final HoldCuePlan cues;
        private final ExcavationTool tool;
        private final DigClass digClass;
        private int lastActiveTick;
        private int lastStrikeTick;
        private float progress;
        private int clangTick = -1;

        /**
         * @param x block X
         * @param y block Y
         * @param z block Z
         * @param tick current service tick
         * @param cues cling / clang schedule for this hold
         * @param tool profile that started the hold
         * @param digClass pick / shovel affinity for this hold
         */
        private Cycle(
                int x,
                int y,
                int z,
                int tick,
                HoldCuePlan cues,
                ExcavationTool tool,
                DigClass digClass
        ) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.lastActiveTick = tick;
            this.lastStrikeTick = tick;
            this.cues = cues;
            this.tool = tool;
            this.digClass = digClass;
        }

        /**
         * @param block world cell
         * @return whether this cycle is still on that cell
         */
        private boolean sameCell(Block block) {
            return block.getX() == x && block.getY() == y && block.getZ() == z;
        }
    }
}
