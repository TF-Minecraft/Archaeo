package net.tfminecraft.archaeo.site;

import net.tfminecraft.archaeo.Said;
import net.tfminecraft.archaeo.model.*;
import org.bukkit.Location;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

import java.io.File;
import java.time.Instant;
import java.util.UUID;

import static org.junit.Assert.*;

public class SiteClosureTest {
    @org.junit.Rule public final Said said = new Said();
    private ServerMock server;
    private WorldMock world;
    private JavaPlugin plugin;
    private SiteRepository sites;
    private PlayerMock director;
    private Site site;
    private BuriedFind find;

    @Before public void setUp() {
        server = net.tfminecraft.archaeo.CharacterTestSupport.mock();
        world = server.addSimpleWorld("world");
        plugin = MockBukkit.createMockPlugin();
        sites = new SiteRepository(plugin); sites.loadAll();
        director = server.addPlayer("Director");
        site = new Site(); site.setId(UUID.randomUUID()); site.setSerial(1); site.setName("Ford");
        site.setCreatedAt(Instant.parse("2026-01-01T00:00:00Z")); site.setWorldName("world"); site.setInterest(InterestLevel.LOW);
        net.tfminecraft.archaeo.CharacterTestSupport.establish(site, director.getUniqueId(), 0, 0, 8, 5, 8);
        find = new BuriedFind(); find.setId(UUID.randomUUID()); find.getCells().add(new BlockCell(4, 2, 4)); site.getFinds().add(find);
        net.tfminecraft.archaeo.CharacterTestSupport.save(sites, site);
    }
    @After public void tearDown() { MockBukkit.unmock(); }

    @Test
    public void fieldAnnouncementReachesOnlyTheThreeByThreeChunksAroundTheCut() {
        PlayerMock corner = at("Corner", 31, -16), eastOnly = at("East", 20, 40), northOnly = at("North", 40, 8), onCut = at("OnCut", 8, 8);
        director.teleport(new Location(world, 500, 5, 500));
        find.setState(FindState.RECOVERED);
        assertTrue(SiteClosure.settle(sites, site));
        for (PlayerMock told : new PlayerMock[]{corner, onCut, director}) assertTrue(told.getName(), Said.next(told).contains("Ford is exhausted"));
        assertNull(Said.next(eastOnly)); assertNull(Said.next(northOnly));
    }

    @Test
    public void cutInAnUnloadedWorldStillTellsItsRosterButNoBystanderAtTheSameCoordinates() {
        PlayerMock worker = server.addPlayer("Worker"), bystander = at("Bystander", 8, 8);
        worker.teleport(new Location(world, 900, 5, 900));
        site.setWorldName("archive_world"); site.getExcavators().add(net.tfminecraft.archaeo.CharacterTestSupport.actor(site, worker.getUniqueId()));
        find.setState(FindState.RECOVERED);
        assertTrue(SiteClosure.settle(sites, site));
        assertTrue(Said.next(director).contains("is exhausted")); assertNull(Said.next(director));
        assertTrue(Said.next(worker).contains("is exhausted"));
        assertNull(Said.next(bystander));
    }

    @Test
    public void handEditedDossierWithoutWorldOrDirectorStillSettlesAndTellsItsExcavators() throws Exception {
        PlayerMock worker = server.addPlayer("Worker");
        site.getExcavators().add(net.tfminecraft.archaeo.CharacterTestSupport.actor(site, worker.getUniqueId())); find.setState(FindState.RECOVERED);
        net.tfminecraft.archaeo.CharacterTestSupport.save(sites, site);
        File file = new File(new File(plugin.getDataFolder(), "sites"), site.getId() + ".yml");
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        yaml.set("world", null); yaml.set("director", null); yaml.save(file);
        sites.loadAll();
        Site loaded = sites.findById(site.getId()).orElseThrow();
        assertNull(loaded.getWorldName()); assertNull(loaded.getDirector());
        assertTrue(SiteClosure.settle(sites, loaded));
        // The director's own line went with the edit; planting the camp also enrolled them as an excavator.
        for (PlayerMock told : new PlayerMock[]{worker, director}) { assertTrue(Said.next(told).contains("Ford is exhausted")); assertNull(Said.next(told)); }
        sites.loadAll();
        assertEquals(SiteStatus.EXHAUSTED, sites.findById(site.getId()).orElseThrow().getStatus());
    }

    private PlayerMock at(String name, int x, int z) {
        PlayerMock player = server.addPlayer(name); player.teleport(new Location(world, x, 5, z)); return player;
    }
}
