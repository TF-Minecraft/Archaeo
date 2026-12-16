package net.tfminecraft.archaeo.establish;

import net.tfminecraft.archaeo.Texts;
import net.kyori.adventure.text.Component;
import net.tfminecraft.archaeo.model.Site;
import net.tfminecraft.archaeo.model.SiteRole;
import net.tfminecraft.archaeo.model.WorkerRecord;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One person's page in the excavation dossier: what they have contributed, what it cost the finds,
 * and — for the director — their role and the door out.
 *
 * <p>The roster used to remove a worker on a single click, which put the most destructive action in
 * the plugin one misclick away. Reading the person first and dismissing them from inside their own
 * page makes the removal deliberate, and gives the numbers somewhere to live.
 */
public final class CampWorkerBoard implements InventoryHolder {
    static final int SLOT_HEAD = 4;
    static final int SLOT_BACK = CampGui.SLOT_BACK;
    static final int SLOT_WORK = 10;
    static final int SLOT_FINDS = 12;
    static final int SLOT_ROLE = 14;
    static final int SLOT_REMOVE = 16;
    /** Role buttons sit spaced out across the bottom row, centred on however many roles exist. */
    private static final int ROLE_ROW = 18;
    private static final int ROLE_ROW_WIDTH = 9;
    private static final int ROLE_STRIDE = 2;

    private final UUID siteId;
    private final UUID member;
    private final boolean director;
    private Inventory inventory;

    /**
     * @param siteId excavation
     * @param member staff member being read
     * @param director whether the viewer may change the role or dismiss this person
     */
    public CampWorkerBoard(UUID siteId, UUID member, boolean director) {
        this.siteId = siteId;
        this.member = member;
        this.director = director;
    }

    /**
     * @return excavation id
     */
    public UUID siteId() {
        return siteId;
    }

    /**
     * @return staff member on this page
     */
    public UUID member() {
        return member;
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
        String name = CampNames.of(player, member);
        // Player names and the short-id fallback both fit the 32-character title limit.
        inventory = Bukkit.createInventory(this, 27, Texts.menuTitle("worker-menu.title", "player", name));
        ItemStack filler = Texts.filler();
        for (int slot = 0; slot < 27; slot++) {
            inventory.setItem(slot, filler);
        }
        WorkerRecord record = site.workerRecord(member);
        SiteRole role = site.roleOf(member);
        boolean lead = site.isDirector(member);
        inventory.setItem(SLOT_HEAD, headItem(name, role, record));
        inventory.setItem(SLOT_WORK, workItem(record));
        inventory.setItem(SLOT_FINDS, findsItem(record));
        inventory.setItem(SLOT_ROLE, roleCard(role, lead));
        inventory.setItem(SLOT_BACK, Texts.button(Material.BARRIER, "back", "worker-menu.back"));
        if (director && !lead) {
            List<SiteRole> options = SiteRole.assignable();
            for (int i = 0; i < options.size(); i++) {
                inventory.setItem(roleSlot(i, options.size()), roleItem(options.get(i), role));
            }
            inventory.setItem(SLOT_REMOVE, Texts.icon(Material.IRON_DOOR, Texts.lines("worker-menu.remove")));
        }
        net.tfminecraft.archaeo.ownership.CharacterActors.open(player, inventory);
    }

    /**
     * Keeps the row balanced whatever the role list looks like, so adding or dropping a role never
     * leaves the buttons hanging off one side of the board.
     *
     * @param index position in {@link SiteRole#assignable()}
     * @param count how many roles are on offer
     * @return slot for that button
     */
    private static int roleSlot(int index, int count) {
        int span = count * ROLE_STRIDE - 1;
        return ROLE_ROW + (ROLE_ROW_WIDTH - span) / 2 + index * ROLE_STRIDE;
    }

    /**
     * @param slot clicked top slot
     * @return role that button hands out, or {@code null} when the slot is not a role button
     */
    static SiteRole roleAt(int slot) {
        List<SiteRole> options = SiteRole.assignable();
        for (int index = 0; index < options.size(); index++) {
            if (roleSlot(index, options.size()) == slot) {
                return options.get(index);
            }
        }
        return null;
    }

    /**
     * @param name display name
     * @param role current role
     * @param record tally, or {@code null} when they have never been filed
     * @return skull with the identity lines
     */
    private ItemStack headItem(String name, SiteRole role, WorkerRecord record) {
        ItemStack stack = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) stack.getItemMeta();
        OfflinePlayer owner = Bukkit.getOfflinePlayer(net.tfminecraft.tlibs.character.Characters.info(member).map(info->info.ref().ownerId()).orElse(member));
        meta.setOwningPlayer(owner);
        stack.setItemMeta(meta);
        return Texts.icon(stack, Texts.lines("worker-menu.head", "player", name, "role", Texts.role(role),
                "joined", record == null ? Texts.word("worker-menu.time.unknown") : ago(record.getJoinedAt()),
                "active", record == null ? Texts.word("worker-menu.time.never") : ago(record.getLastActiveAt())));
    }

    /**
     * @param record tally, or {@code null}
     * @return how much ground this person has moved
     */
    private static ItemStack workItem(WorkerRecord record) {
        int blocks = record == null ? 0 : record.getBlocksRemoved();
        int brushed = record == null ? 0 : record.getCellsBrushed();
        List<Component> lines = Texts.lines("worker-menu.work", "blocks", blocks, "cubes", brushed);
        if (blocks == 0 && brushed == 0) {
            lines.add(Component.empty());
            lines.addAll(Texts.lines("worker-menu.no-work"));
        }
        return Texts.icon(Material.COARSE_DIRT, lines);
    }

    /**
     * Recovered and ruined sit on the same item on purpose: a dig is judged by both, and reading
     * one without the other flatters a careless worker.
     *
     * @param record tally, or {@code null}
     * @return what this person's hands did to the pieces
     */
    private static ItemStack findsItem(WorkerRecord record) {
        int recovered = record == null ? 0 : record.getFindsRecovered();
        int damaged = record == null ? 0 : record.getFindsDamaged();
        int lost = record == null ? 0 : record.getFindsLost();
        List<Component> lines = Texts.lines("worker-menu.finds",
                "recovered", recovered, "damaged", damaged, "lost", lost);
        lines.add(Component.empty());
        lines.addAll(Texts.lines(careKey(recovered, damaged, lost)));
        return Texts.icon(Material.DECORATED_POT, lines);
    }

    /**
     * @param role role shown
     * @param lead whether this person is the director
     * @return what the role lets them do
     */
    private ItemStack roleCard(SiteRole role, boolean lead) {
        List<Component> lines = Texts.lines("worker-menu.role", "role", Texts.role(role), "duty", Texts.duty(role));
        lines.add(Component.empty());
        if (lead) {
            lines.addAll(Texts.lines("worker-menu.role-fixed"));
        } else {
            lines.addAll(Texts.lines(director ? "worker-menu.role-pick" : "worker-menu.role-locked"));
        }
        return Texts.icon(Material.PAPER, lines);
    }

    /**
     * @param option role this button hands out
     * @param current role right now
     * @return role button
     */
    private static ItemStack roleItem(SiteRole option, SiteRole current) {
        ItemStack stack = Texts.icon(roleIcon(option), Texts.lines(
                option == current ? "worker-menu.role-current" : "worker-menu.role-option",
                "role", Texts.role(option), "duty", Texts.duty(option)));
        // The glint marks an action, not a read-only card.
        stack.editMeta(meta -> meta.setEnchantmentGlintOverride(true));
        return stack;
    }

    /**
     * @param role current role
     * @return icon that reads as the tool of that role
     */
    private static Material roleIcon(SiteRole role) {
        return switch (role) {
            case DIRECTOR -> Material.WRITABLE_BOOK;
            case ARCHAEOLOGIST -> Material.BRUSH;
            case EXCAVATOR -> Material.IRON_PICKAXE;
        };
    }

    /**
     * A verdict the director can read at a glance, so the numbers do not have to be compared by eye.
     *
     * @param recovered pieces lifted
     * @param damaged pieces chipped
     * @param lost pieces destroyed
     * @return message key of a one-line judgement of this person's hands
     */
    private static String careKey(int recovered, int damaged, int lost) {
        if (recovered == 0 && damaged == 0 && lost == 0) {
            return "worker-menu.care.none";
        }
        if (lost > 0) {
            return "worker-menu.care.lost";
        }
        if (damaged > recovered) {
            return "worker-menu.care.rough";
        }
        if (damaged == 0) {
            return "worker-menu.care.clean";
        }
        return "worker-menu.care.steady";
    }

    /**
     * Board lore has no room for a timestamp, and a date would not tell the director what they want
     * to know: whether this person is still on the dig.
     *
     * @param moment recorded instant, or {@code null}
     * @return coarse "how long ago", or a dash when nothing was recorded
     */
    private static String ago(Instant moment) {
        if (moment == null) {
            return Texts.word("worker-menu.time.unknown");
        }
        Duration elapsed = Duration.between(moment, Instant.now());
        long days = elapsed.toDays();
        if (days >= 2) {
            return Texts.word("worker-menu.time.days", "count", days);
        }
        long hours = elapsed.toHours();
        if (hours >= 2) {
            return Texts.word("worker-menu.time.hours", "count", hours);
        }
        long minutes = elapsed.toMinutes();
        if (minutes >= 2) {
            return Texts.word("worker-menu.time.minutes", "count", minutes);
        }
        return Texts.word("worker-menu.time.now");
    }
}
