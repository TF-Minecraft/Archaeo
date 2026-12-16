package net.tfminecraft.archaeo;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.tfminecraft.archaeo.model.SiteRole;
import net.tfminecraft.archaeo.model.SiteStatus;
import net.tfminecraft.archaeo.sketch.SketchInk;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class TextsTest {
    /** Anything in the code that looks like a key of one of the file's sections. */
    private static final Pattern QUOTED = Pattern.compile("\"([a-z][a-z-]*(?:\\.[a-z][a-z-]*)+)(\\.?)\"");
    /** Keys put together in code from an id, see the other tests. */
    private static final List<String> BUILT =
            List.of("role.", "site-status.", "camp.refused.", "ink.", "received.", "staff.give.item.");

    @Test
    public void everyKeyInTheCodeIsInTheFileAndEveryTextIsUsed() throws IOException {
        Set<String> keys = keys();
        Set<String> sections = new TreeSet<>();
        keys.forEach(key -> sections.add(key.substring(0, key.indexOf('.') + 1)));
        Set<String> used = new TreeSet<>();
        try (Stream<Path> sources = Files.walk(Path.of("src/main/java"))) {
            for (Path source : sources.filter(path -> path.toString().endsWith(".java")).toList()) {
                String code = Files.readString(source);
                if (!code.contains("Texts") && !code.contains("camp.refused.")) {
                    continue;
                }
                Matcher quoted = QUOTED.matcher(code);
                while (quoted.find()) {
                    String key = quoted.group(1);
                    if (quoted.group(2).isEmpty() && sections.stream().anyMatch(key::startsWith)) {
                        used.add(key);
                    }
                }
            }
        }
        Set<String> missing = new TreeSet<>(used);
        missing.removeAll(keys);
        missing.removeIf(key -> BUILT.contains(key + "."));
        assertEquals("Not in messages.yml", Set.of(), missing);
        Set<String> unused = new TreeSet<>(keys);
        unused.removeAll(used);
        unused.removeIf(key -> BUILT.stream().anyMatch(key::startsWith));
        assertEquals("Never shown", Set.of(), unused);
    }

    @Test
    public void everyRoleStatusAndPigmentHasAWord() {
        for (SiteRole role : SiteRole.values()) {
            assertFalse(role.name(), Texts.role(role).contains("."));
            assertTrue(role.name(), Texts.duty(role).endsWith("."));
        }
        for (SketchInk ink : SketchInk.values()) {
            assertEquals(ink.name().toLowerCase(Locale.ROOT).replace('_', ' '), ink.label());
        }
        Set<String> keys = keysOf("site-status");
        for (SiteStatus status : SiteStatus.values()) {
            assertTrue(status.name(), keys.contains("site-status." + status.name().toLowerCase(Locale.ROOT)));
        }
    }

    @Test
    public void playersNeverSeeThePluginsName() {
        for (String key : keys()) {
            if (!key.startsWith("staff.")) {
                assertFalse(key, Texts.word(key).toLowerCase(Locale.ROOT).contains("archaeo "));
            }
        }
    }

    @Test
    public void iconLinesKeepTheirOwnColoursWithoutItalics() {
        Component line = Texts.itemLine("§6Rare §7find");
        assertEquals("Rare find", Said.plain(line));
        assertEquals(TextDecoration.State.FALSE, line.decoration(TextDecoration.ITALIC));
        assertEquals(TextDecoration.State.FALSE, Texts.lines("board.rename").getFirst().decoration(TextDecoration.ITALIC));
        assertEquals(3, Texts.lines("board.rename").size());
    }

    @Test
    public void aPlaceholderWithoutAValueIsAMistakeInTheCode() {
        assertThrows(IllegalArgumentException.class, () -> Texts.word("dig.exhausted", "site"));
    }

    private static Set<String> keys() {
        return keysOf("");
    }

    private static Set<String> keysOf(String section) {
        YamlConfiguration file = YamlConfiguration.loadConfiguration(new InputStreamReader(
                TextsTest.class.getResourceAsStream("/messages.yml"), StandardCharsets.UTF_8));
        Set<String> keys = new TreeSet<>();
        for (String key : file.getKeys(true)) {
            ConfigurationSection entry = file.getConfigurationSection(key);
            boolean text = entry == null ? !key.endsWith(".text") && !key.endsWith(".sound") : entry.isSet("text");
            if (text && key.startsWith(section)) {
                keys.add(key);
            }
        }
        return keys;
    }
}
