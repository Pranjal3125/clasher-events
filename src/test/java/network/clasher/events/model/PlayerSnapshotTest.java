package network.clasher.events.model;

import org.bukkit.GameMode;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class PlayerSnapshotTest {
    @Test
    void spectatorAbilitiesRoundTripThroughRecoveryFile() throws Exception {
        var original = new PlayerSnapshot.AbilityState(true, true, true, false);
        var saved = new YamlConfiguration();
        original.write(saved);
        var loaded = new YamlConfiguration();
        loaded.loadFromString(saved.saveToString());
        assertEquals(original, PlayerSnapshot.AbilityState.read(loaded, GameMode.SURVIVAL));
    }

    @Test
    void preUpgradeRecoveryUsesNormalAbilitiesForOriginalMode() {
        var legacy = new YamlConfiguration();
        assertEquals(new PlayerSnapshot.AbilityState(false, false, false, true),
                PlayerSnapshot.AbilityState.read(legacy, GameMode.SURVIVAL));
        assertTrue(PlayerSnapshot.AbilityState.read(legacy, GameMode.CREATIVE).allowFlight());
        assertTrue(PlayerSnapshot.AbilityState.read(legacy, GameMode.SPECTATOR).flying());
    }
}
