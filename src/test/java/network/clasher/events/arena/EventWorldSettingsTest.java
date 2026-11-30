package network.clasher.events.arena;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.File;

import static network.clasher.events.arena.EventWorldSettings.Generation.*;
import static org.junit.jupiter.api.Assertions.*;

class EventWorldSettingsTest {
    private YamlConfiguration bundledConfig() {
        return YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml"));
    }

    @Test
    void newInstallationUsesFlatTerrainAndKeepsEventLocationsInItsWorld() {
        EventWorldSettings settings = EventWorldSettings.read(bundledConfig());
        assertEquals(FLAT, settings.generation());
        assertEquals("clasher_events", settings.name());
        assertTrue(settings.allowsLocationIn("CLASHER_EVENTS"));
        assertFalse(settings.allowsLocationIn("world"));
    }

    @Test
    void legacyConfigKeepsItsGeneratorEvenWithBundledFlatDefaults() {
        YamlConfiguration disk = new YamlConfiguration();
        disk.setDefaults(bundledConfig());
        disk.set("use-void-world", true);
        assertEquals(VOID, EventWorldSettings.read(disk).generation());
        disk.set("use-void-world", false);
        EventWorldSettings legacy = EventWorldSettings.read(disk);
        assertEquals(NORMAL, legacy.generation());
        assertTrue(legacy.allowsLocationIn("world"));
    }

    @Test
    void explicitMigrationOverridesLegacySettingsAndUsesTheNewWorldForRouting() {
        YamlConfiguration disk = bundledConfig();
        disk.set("shared-world", "clasher_events_flat");
        disk.set("use-void-world", true);
        disk.set("world-generation", " Flat ");
        EventWorldSettings settings = EventWorldSettings.read(disk);
        assertEquals(FLAT, settings.generation());
        assertTrue(settings.allowsLocationIn("clasher_events_flat"));
        assertFalse(settings.allowsLocationIn("clasher_events"));
        disk.set("world-generation", "normal");
        assertEquals(NORMAL, EventWorldSettings.read(disk).generation());
        disk.set("world-generation", "void");
        assertEquals(VOID, EventWorldSettings.read(disk).generation());
    }

    @Test
    void invalidGeneratorIsReportedBeforeAnyWorldIsCreated() {
        YamlConfiguration disk = bundledConfig();
        disk.set("world-generation", "falt");
        assertThrows(IllegalArgumentException.class, () -> EventWorldSettings.read(disk));
    }
}
