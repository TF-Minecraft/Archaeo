package net.tfminecraft.archaeo;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.tfminecraft.tlibs.feedback.MessageType;
import net.tfminecraft.tlibs.feedback.SentMessages;
import org.bukkit.command.CommandSender;
import org.junit.rules.ExternalResource;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/** What players and the console were told in this test, as plain text. It also fails a test that left a placeholder empty. */
public final class Said extends ExternalResource {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{[a-z_]+}");
    private static final Map<CommandSender, Integer> read = new IdentityHashMap<>();
    private static SentMessages sent;

    @Override
    protected void before() {
        read.clear();
        sent = SentMessages.record();
    }

    @Override
    protected void after() {
        List<SentMessages.Sent> all = sent.all();
        sent.close();
        for (SentMessages.Sent one : all) {
            assertFalse(one.toString(), PLACEHOLDER.matcher(one.message().plain()).find());
        }
    }

    public static List<String> all(CommandSender to) {
        return sent.all().stream().filter(one -> one.to() == to).map(one -> one.message().plain()).toList();
    }

    /** Only the texts of one type, for example the HUD. */
    public static List<String> all(MessageType type, CommandSender to) {
        return sent.all().stream().filter(one -> one.to() == to && one.message().type() == type)
                .map(one -> one.message().plain()).toList();
    }

    public static void once(CommandSender to, String fragment) {
        times(1, to, fragment);
    }

    public static void times(int times, CommandSender to, String fragment) {
        List<String> all = all(to);
        assertEquals('"' + fragment + "\" in " + all, times, all.stream().filter(text -> text.contains(fragment)).count());
    }

    /** Exactly this text, with this type. */
    public static void as(MessageType type, CommandSender to, String text) {
        sent.assertSent(to, type, text);
    }

    public static void nothing(CommandSender to) {
        assertEquals(List.of(), all(to));
    }

    /** The oldest text this player was told and no earlier call returned, or null. */
    public static String next(CommandSender to) {
        List<String> all = all(to);
        int index = read.getOrDefault(to, 0);
        if (index >= all.size()) {
            return null;
        }
        read.put(to, index + 1);
        return all.get(index);
    }

    /** Every line this player was told and no earlier call returned. */
    public static List<String> lines(CommandSender to) {
        List<String> lines = new ArrayList<>();
        String text;
        while ((text = next(to)) != null) {
            lines.addAll(text.lines().toList());
        }
        return lines;
    }

    /** What clicking the parts of the messages to this player does. */
    public static List<ClickEvent> clicks(CommandSender to) {
        return sent.all().stream().filter(one -> one.to() == to).flatMap(one -> parts(one.message().component()))
                .map(Component::clickEvent).filter(Objects::nonNull).distinct().toList();
    }

    public static String plain(Component text) {
        return PlainTextComponentSerializer.plainText().serialize(text);
    }

    private static Stream<Component> parts(Component part) {
        return Stream.concat(Stream.of(part), part.children().stream().flatMap(Said::parts));
    }
}
