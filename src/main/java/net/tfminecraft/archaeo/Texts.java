package net.tfminecraft.archaeo;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import net.tfminecraft.archaeo.model.SiteRole;
import net.tfminecraft.tlibs.feedback.Arg;
import net.tfminecraft.tlibs.feedback.Message;
import net.tfminecraft.tlibs.feedback.MessageType;
import net.tfminecraft.tlibs.feedback.PluginMessages;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Archaeo's wording, from {@code messages.yml}. Until {@link #load} it is the copy in the jar.
 *
 * <p>Placeholders are passed as name and value in turn: {@code info(player, "dig.exhausted", "site", name)}.
 * A {@link Component} value keeps its colours, anything else is inserted as plain text.
 */
public final class Texts {
    private static volatile PluginMessages messages = PluginMessages.bundled(Texts.class);

    private Texts() {
    }

    /**
     * Reads the server's {@code messages.yml}.
     *
     * @param plugin owner of the file
     */
    public static void load(Plugin plugin) {
        messages = PluginMessages.load(plugin);
    }

    /** Reads the file again, keeping the old texts if it is broken. */
    public static void reload() {
        messages.reload();
    }

    /** Whether the server's file is broken or holds texts that cannot be used; the log lists them. */
    public static boolean hasProblems() {
        return !messages.problems().isEmpty();
    }

    public static Message get(String key, MessageType type, Object... values) {
        return messages.get(key, type, args(values));
    }

    public static void info(CommandSender to, String key, Object... values) {
        get(key, MessageType.INFO, values).send(to);
    }

    public static void success(CommandSender to, String key, Object... values) {
        get(key, MessageType.SUCCESS, values).send(to);
    }

    public static void warning(CommandSender to, String key, Object... values) {
        get(key, MessageType.WARNING, values).send(to);
    }

    /** Refused or failed, with something to read: chat. */
    public static void error(CommandSender to, String key, Object... values) {
        get(key, MessageType.ERROR, values).send(to);
    }

    /** Refused with nothing lost and an obvious reason: action bar, so not while a menu or the dig HUD is up. */
    public static void denied(Player to, String key, Object... values) {
        get(key, MessageType.DENIED, values).send(to);
    }

    /** Asks for an answer in chat. */
    public static void prompt(Player to, String key, Object... values) {
        get(key, MessageType.PROMPT, values).send(to);
    }

    public static void usage(CommandSender to, String key, Object... values) {
        get(key, MessageType.USAGE, values).send(to);
    }

    public static void list(CommandSender to, String key, Object... values) {
        get(key, MessageType.LIST, values).send(to);
    }

    /** Staff only; the message names the plugin. */
    public static void staff(CommandSender to, String key, Object... values) {
        get(key, MessageType.STAFF, values).send(to);
    }

    /** A part of another text. */
    public static Component part(String key, Object... values) {
        return get(key, MessageType.INFO, values).component();
    }

    /** Only the characters, for a word that goes into another text. */
    public static String word(String key, Object... values) {
        return get(key, MessageType.INFO, values).plain();
    }

    /** A menu title, in the colours for a light background. */
    public static Component menuTitle(String key, Object... values) {
        return get(key, MessageType.INFO, values).onLightBackground().component();
    }

    /** Lines for an item in a menu; none when the text is blank. */
    public static List<Component> lines(String key, Object... values) {
        Message message = get(key, MessageType.INFO, values);
        return message.isEmpty() ? new ArrayList<>() : new ArrayList<>(message.itemLines());
    }

    /** A line of an item that already has its colours, as a menu line. */
    public static Component itemLine(String legacy) {
        return LegacyComponentSerializer.legacySection().deserialize(legacy)
                .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    /**
     * A menu icon.
     *
     * @param material icon
     * @param lines its name, then its lore
     * @return stack
     */
    public static ItemStack icon(Material material, List<Component> lines) {
        return icon(new ItemStack(material), lines);
    }

    /**
     * @param stack icon to name; changed and returned
     * @param lines its name, then its lore
     * @return {@code stack}
     */
    public static ItemStack icon(ItemStack stack, List<Component> lines) {
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(lines.isEmpty() ? Component.empty() : lines.getFirst());
        if (lines.size() > 1) {
            meta.lore(lines.subList(1, lines.size()));
        } else {
            meta.lore(null);
        }
        stack.setItemMeta(meta);
        return stack;
    }

    /** The grey pane behind a menu's buttons. */
    public static ItemStack filler() {
        return icon(Material.GRAY_STAINED_GLASS_PANE, List.of(Component.space()));
    }

    /** An icon with a button word every plugin shares, such as back or close, and a line saying where it leads. */
    public static ItemStack button(Material material, String id, String loreKey) {
        List<Component> lines = new ArrayList<>(List.of(messages.button(id).item()));
        lines.addAll(lines(loreKey));
        return icon(material, lines);
    }

    /** A line under the crosshair with its own timing in ticks, which a message type cannot give it. */
    public static void subtitle(Player to, String key, int in, int stay, int out) {
        to.showTitle(Title.title(Component.empty(), part(key), Title.Times.times(ticks(in), ticks(stay), ticks(out))));
    }

    public static String role(SiteRole role) {
        return word("role." + role.yamlKey() + ".name");
    }

    public static String duty(SiteRole role) {
        return word("role." + role.yamlKey() + ".duty");
    }

    private static Duration ticks(int ticks) {
        return Duration.ofMillis(ticks * 50L);
    }

    private static Arg[] args(Object... values) {
        if (values.length % 2 != 0) {
            throw new IllegalArgumentException("A placeholder has no value: " + Arrays.toString(values));
        }
        Arg[] args = new Arg[values.length / 2];
        for (int i = 0; i < args.length; i++) {
            String name = (String) values[2 * i];
            Object value = values[2 * i + 1];
            args[i] = value instanceof Component part ? Arg.component(name, part) : Arg.text(name, value);
        }
        return args;
    }
}
