package network.clasher.events.match;

import network.clasher.events.arena.ArenaManager;
import network.clasher.events.arena.SpongeSchematicPaster;
import network.clasher.events.kit.KitManager;
import network.clasher.events.model.Arena;
import network.clasher.events.storage.YamlAtomicStorage;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.*;

final class AuditFixesTest {

    @Test
    void bug08ResolveTournamentKitVoteMapsCrystalFfaAndPreservesValidKits() {
        assertEquals("crystal", EventManager.resolveTournamentKitVote("crystal-ffa"));
        assertEquals("crystal", EventManager.resolveTournamentKitVote("CRYSTAL-TERRAIN"));
        assertEquals("nethpot", EventManager.resolveTournamentKitVote("nethpot"));
        assertEquals("axe-shield", EventManager.resolveTournamentKitVote("axe-shield"));
        assertNull(EventManager.resolveTournamentKitVote(null));
        assertNull(EventManager.resolveTournamentKitVote("   "));

        KitManager km = new KitManager(new File("src/main/resources"));
        km.load();
        assertTrue(km.exists(EventManager.resolveTournamentKitVote("crystal-ffa")));
        assertTrue(km.exists(EventManager.resolveTournamentKitVote("nethpot")));
        assertTrue(km.exists(EventManager.resolveTournamentKitVote("axe-shield")));
        assertFalse(km.exists(EventManager.resolveTournamentKitVote("nonexistent-kit")));
    }

    @Test
    void bug15SpongeSchematicPasterRejectsOverlongVarInt(@TempDir Path tempDir) throws Exception {
        File corruptSchem = tempDir.resolve("corrupt-varint.schem").toFile();
        ByteArrayOutputStream rawNbt = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(rawNbt))) {
            // Root TAG_Compound ("Schematic")
            out.writeByte(10);
            out.writeUTF("Schematic");

            // Width = 1, Height = 1, Length = 1 (TAG_Short)
            out.writeByte(2);
            out.writeUTF("Width");
            out.writeShort(1);

            out.writeByte(2);
            out.writeUTF("Height");
            out.writeShort(1);

            out.writeByte(2);
            out.writeUTF("Length");
            out.writeShort(1);

            // Palette compound: {"minecraft:air": 0}
            out.writeByte(10);
            out.writeUTF("Palette");
            out.writeByte(3);
            out.writeUTF("minecraft:air");
            out.writeInt(0);
            out.writeByte(0); // end Palette

            // BlockData TAG_Byte_Array with a >35-bit VarInt (6 bytes with continuation bit 0x80 set)
            out.writeByte(7);
            out.writeUTF("BlockData");
            out.writeInt(6);
            out.write(new byte[]{(byte) 0x80, (byte) 0x80, (byte) 0x80, (byte) 0x80, (byte) 0x80, (byte) 0x80});

            out.writeByte(0); // end Root
        }
        Files.write(corruptSchem.toPath(), rawNbt.toByteArray());

        IOException thrown = assertThrows(IOException.class, () -> SpongeSchematicPaster.parse(corruptSchem));
        assertTrue(thrown.getMessage().contains("VarInt too long"), "Unexpected message: " + thrown.getMessage());
    }

    @Test
    void bug15KitManagerSkipsOutOfRangeSlotsWithoutException(@TempDir Path tempDir) {
        KitManager km = new KitManager(tempDir.toFile());
        YamlConfiguration kit = new YamlConfiguration();
        kit.set("items", List.of(
                Map.of("slot", -1, "material", "DIAMOND_SWORD"),
                Map.of("slot", 36, "material", "GOLDEN_APPLE"),
                Map.of("slot", 40, "material", "TOTEM_OF_UNDYING"),
                Map.of("slot", 99, "material", "ENDER_PEARL")
        ));

        Map<Integer, ?> built = assertDoesNotThrow(() -> km.buildItems(kit));
        assertTrue(built.isEmpty(), "All out-of-range slots (<0 or >=36) must be skipped cleanly");
    }

    @Test
    void bug15YamlAtomicStorageCleansUpTempFileOnMoveFailureAndSuccess(@TempDir Path tempDir) throws Exception {
        Logger logger = Logger.getLogger("AuditFixesTest");
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("test.value", 42);

        // Failure case: target is an existing non-empty directory so atomic/fallback move fails
        Path nonEmptyDir = tempDir.resolve("blocked-target.yml");
        Files.createDirectories(nonEmptyDir);
        Files.writeString(nonEmptyDir.resolve("keep.txt"), "non-empty");
        Path expectedTemp = tempDir.resolve("blocked-target.yml.tmp");

        boolean failed = YamlAtomicStorage.saveAtomically(yaml, nonEmptyDir.toFile(), logger, "expected failure");
        assertFalse(failed);
        assertFalse(Files.exists(expectedTemp), "Stray .tmp file must be deleted when save fails");

        // Success case: target file is written and no stray .tmp remains
        File validTarget = tempDir.resolve("valid.yml").toFile();
        Path validTemp = tempDir.resolve("valid.yml.tmp");
        assertTrue(YamlAtomicStorage.saveAtomically(yaml, validTarget, logger, "should succeed"));
        assertTrue(validTarget.isFile());
        assertFalse(Files.exists(validTemp), "Stray .tmp file must not remain after successful atomic save");
        assertEquals(42, YamlConfiguration.loadConfiguration(validTarget).getInt("test.value"));
    }

    @Test
    void bug01WinnerPodiumBoundaryCoversFullNinetySixBlockPodium() {
        Arena podium = new Arena(
                "winner-podium",
                "Champions Winner Podium",
                "winner-podium.schem",
                ArenaManager.WINNER_ORIGIN_X,
                ArenaManager.WINNER_ORIGIN_Y,
                ArenaManager.WINNER_ORIGIN_Z,
                null
        );
        CombatBorders borders = new CombatBorders();
        // Use a fake wall proxy via reflection-free boundary check on Arena & CombatBorders.Boundary
        CombatBorders.Boundary podiumBorder = new CombatBorders.Boundary(
                podium,
                "clasher_events",
                CombatBordersTestWallHelper.newWall(),
                96.0
        );
        assertEquals(96.0, podiumBorder.size(), 1e-6);
        assertFalse(podiumBorder.shrinking);
        assertTrue(podiumBorder.distanceOutside(podium.centerX() + 47.0, podium.centerZ() - 47.0) <= 0.0);
        assertTrue(podiumBorder.distanceOutside(podium.centerX() + 49.0, podium.centerZ()) > 0.0);
    }

    private static final class CombatBordersTestWallHelper {
        static org.bukkit.WorldBorder newWall() {
            double[] size = {0};
            return (org.bukkit.WorldBorder) java.lang.reflect.Proxy.newProxyInstance(
                    org.bukkit.WorldBorder.class.getClassLoader(),
                    new Class<?>[]{org.bukkit.WorldBorder.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "setSize" -> { size[0] = (double) args[0]; yield null; }
                        case "getSize" -> size[0];
                        case "getMaxSize" -> 60_000_000.0;
                        case "setCenter", "setWarningDistance", "setWarningTimeTicks",
                                "setDamageBuffer", "setDamageAmount", "changeSize" -> null;
                        default -> throw new AssertionError("Unexpected WorldBorder call: " + method.getName());
                    }
            );
        }
    }
}
