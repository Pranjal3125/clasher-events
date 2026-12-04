package network.clasher.events.arena;

import network.clasher.events.model.Arena;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class SpongeSchematicPasterTest {
    private static final Set<String> FORBIDDEN_FLOOR_BLOCKS = Set.of(
            "minecraft:air",
            "minecraft:lava",
            "minecraft:water",
            "minecraft:ice",
            "minecraft:packed_ice",
            "minecraft:blue_ice",
            "minecraft:frosted_ice",
            "minecraft:magma_block",
            "minecraft:campfire",
            "minecraft:soul_campfire",
            "minecraft:fire",
            "minecraft:soul_fire",
            "minecraft:cactus",
            "minecraft:cobweb"
    );

    private static void assertAllPaletteMaterialsValid(String label, SpongeSchematicPaster.ParsedSchematic parsed) {
        assertTrue(parsed.palette().length >= 10, label + " should have a rich architectural palette");
        for (String entry : parsed.palette()) {
            if (entry == null) continue;
            int bracket = entry.indexOf('[');
            String baseKey = bracket >= 0 ? entry.substring(0, bracket) : entry;
            Material mat = Material.matchMaterial(baseKey);
            assertNotNull(mat, label + " contains unknown Paper 26.2 material in palette: " + entry);
        }
    }

    private static void assertSpawnClearance(
            String label,
            SpongeSchematicPaster.ParsedSchematic parsed,
            int pasteX, int pasteY, int pasteZ,
            double worldX, double worldY, double worldZ
    ) {
        int sx = (int) Math.floor(worldX) - pasteX - parsed.offsetX();
        int sy = (int) Math.floor(worldY) - pasteY - parsed.offsetY();
        int sz = (int) Math.floor(worldZ) - pasteZ - parsed.offsetZ();

        String floor = parsed.blockAt(sx, sy - 1, sz);
        String feet = parsed.blockAt(sx, sy, sz);
        String head = parsed.blockAt(sx, sy + 1, sz);

        assertFalse(FORBIDDEN_FLOOR_BLOCKS.contains(floor), label + " spawn has unsafe floor: " + floor);
        assertEquals("minecraft:air", feet, label + " spawn feet blocked by " + feet);
        assertEquals("minecraft:air", head, label + " spawn head blocked by " + head);
    }

    @Test
    void parsesAllFiftyOneBundledArenasValidatesZeroHolesMultiPoolsAndZeroOverlap() throws Exception {
        File resourcesDir = new File("src/main/resources");
        File arenasFile = new File(resourcesDir, "arenas.yml");
        assertTrue(arenasFile.isFile(), "arenas.yml must exist");

        YamlConfiguration yml = YamlConfiguration.loadConfiguration(arenasFile);
        ConfigurationSection arenas = yml.getConfigurationSection("arenas");
        assertNotNull(arenas);
        assertEquals(51, arenas.getKeys(false).size(),
                "All 51 arenas (27 Main/FFA across 9 modes + 24 Dedicated 1v1 Duels across 8 kits) must be configured");

        Map<String, Integer> groupCounts = new HashMap<>();
        List<int[]> boxes = new ArrayList<>();
        List<String> boxNames = new ArrayList<>();

        for (String arenaId : arenas.getKeys(false)) {
            boolean isDuelArena = arenaId.startsWith("duel-");
            boolean isCrystalPit = arenaId.startsWith("crystal-ffa");
            ConfigurationSection sec = arenas.getConfigurationSection(arenaId);
            assertNotNull(sec);
            String schemName = sec.getString("schematic");
            File schemFile = new File(new File(resourcesDir, "schematics"), schemName);
            assertTrue(schemFile.isFile(), "Missing bundled schematic: " + schemName);

            SpongeSchematicPaster.ParsedSchematic parsed = SpongeSchematicPaster.parse(schemFile);
            if (isDuelArena) {
                assertTrue(parsed.width() >= 76, arenaId + " duel width should be >= 76");
                assertTrue(parsed.height() >= 40, arenaId + " duel height should be >= 40");
                assertTrue(parsed.length() >= 76, arenaId + " duel length should be >= 76");
                assertTrue(parsed.nonAirBlockCount() > 18_000, arenaId + " duel arena must have rich architecture");
            } else {
                assertTrue(parsed.width() >= 120, arenaId + " width should be >= 120");
                assertTrue(parsed.height() >= 58, arenaId + " height should be >= 58");
                assertTrue(parsed.length() >= 120, arenaId + " length should be >= 120");
                assertTrue(parsed.nonAirBlockCount() > 55_000, arenaId + " must have rich architecture");
            }
            assertAllPaletteMaterialsValid(arenaId, parsed);

            int pasteX = sec.getInt("paste.x");
            int pasteY = sec.getInt("paste.y");
            int pasteZ = sec.getInt("paste.z");
            Arena arena = new Arena(arenaId, sec.getString("display-name", arenaId), schemName, pasteX, pasteY, pasteZ, sec);
            groupCounts.merge(arena.modeGroup(), 1, Integer::sum);

            boxes.add(new int[]{arena.minX(), arena.maxX(), arena.minZ(), arena.maxZ()});
            boxNames.add(arenaId);

            // Blast-proof Bedrock subfloor check on ALL arenas!
            assertEquals("minecraft:bedrock", parsed.blockAt(-parsed.offsetX(), -parsed.offsetY(), -parsed.offsetZ()),
                    arenaId + " must have unbreakable bedrock subfloor");

            // Deep Crystal Terrain 15-block solid diggable layers check
            if (isCrystalPit) {
                for (int relY = 1; relY <= 15; relY++) {
                    String blk = parsed.blockAt(-parsed.offsetX(), relY - parsed.offsetY(), -parsed.offsetZ());
                    assertFalse(FORBIDDEN_FLOOR_BLOCKS.contains(blk), arenaId + " deep terrain hole/hazard at relY=" + relY + ": " + blk);
                    assertNotEquals("minecraft:bedrock", blk, arenaId + " diggable layer relY=" + relY + " must not be bedrock");
                }
            }

            // Anti-escape & build bounds guarantees
            int expectedSkyboxFloorRelY = isCrystalPit ? 56 : 46;
            if (isDuelArena) {
                assertTrue(arena.playableRadius() >= 25.0 && arena.playableRadius() <= 30.0, arenaId + " duel playableRadius sanity");
                assertTrue(arena.combatMaxY() >= pasteY + 24, arenaId + " duel combat ceiling sanity");
            } else {
                assertTrue(arena.playableRadius() >= 42.0 && arena.playableRadius() <= 50.0, arenaId + " playableRadius sanity");
                assertTrue(arena.combatMaxY() < pasteY + expectedSkyboxFloorRelY, arenaId + " combat ceiling must stay strictly below waiting skybox floor");
                assertFalse(arena.isInsideCombatBounds(arena.centerX(), pasteY + expectedSkyboxFloorRelY + 1.0, arena.centerZ()),
                        arenaId + " waiting skybox height must be outside combat bounds");
                assertFalse(arena.isInsideBuildBounds(pasteX, pasteY + expectedSkyboxFloorRelY, pasteZ),
                        arenaId + " waiting skybox must be outside fighter build bounds");
                assertTrue(arena.isInsideSpectatorBounds(arena.centerX(), pasteY + expectedSkyboxFloorRelY + 1.0, arena.centerZ()),
                        arenaId + " spectator bounds should allow viewing around arena & skybox");
            }
            assertFalse(arena.isInsideBuildBounds(pasteX, pasteY, pasteZ), arenaId + " subfloor must NOT be breakable");
            assertFalse(arena.isInsideCombatBounds(arena.centerX() + arena.playableRadius() + 2.0, pasteY + 2.0, arena.centerZ()),
                    arenaId + " outside playable radius must be rejected");

            // Mathematically verify EVERY single spawn
            List<String> phases = isDuelArena
                    ? List.of("wave1", "wave2", "final", "audience")
                    : List.of("wave1", "wave2", "final", "audience", "waiting");
            for (String phase : phases) {
                List<Map<?, ?>> spawns = sec.getMapList("spawns." + phase);
                assertFalse(spawns.isEmpty(), arenaId + " missing spawns for " + phase);
                for (Map<?, ?> sp : spawns) {
                    double wx = ((Number) sp.get("x")).doubleValue();
                    double wy = ((Number) sp.get("y")).doubleValue();
                    double wz = ((Number) sp.get("z")).doubleValue();
                    assertSpawnClearance(arenaId + "." + phase, parsed, pasteX, pasteY, pasteZ, wx, wy, wz);
                    if (List.of("wave1", "wave2", "final").contains(phase)) {
                        assertTrue(arena.isInsideCombatBounds(wx, wy, wz),
                                arenaId + "." + phase + " combat spawn must lie strictly inside playable combat bounds");
                    }
                }
            }

            // ZERO HOLES + ZERO HAZARDS + ZERO ICE + ZERO MID-ARENA OBSTRUCTIONS across the ENTIRE playable combat floor!
            int cx = -parsed.offsetX();
            int cz = -parsed.offsetZ();
            int checkR = (int) Math.floor(arena.playableRadius());
            int clearR = checkR - 1;
            int floorRelY = isCrystalPit ? 15 : 1;
            for (int dz = -checkR; dz <= checkR; dz++) {
                for (int dx = -checkR; dx <= checkR; dx++) {
                    int d2 = dx * dx + dz * dz;
                    if (d2 > checkR * checkR) continue;
                    String sub = parsed.blockAt(cx + dx, -parsed.offsetY(), cz + dz);
                    assertFalse(FORBIDDEN_FLOOR_BLOCKS.contains(sub),
                            arenaId + " has subfloor hole (" + sub + ") at dx=" + dx + ", dz=" + dz);
                    String surface = parsed.blockAt(cx + dx, floorRelY - parsed.offsetY(), cz + dz);
                    assertFalse(FORBIDDEN_FLOOR_BLOCKS.contains(surface),
                            arenaId + " has combat floor hole/hazard/ice (" + surface + ") at dx=" + dx + ", dz=" + dz);
                    if (d2 <= clearR * clearR) {
                        for (int airRelY = floorRelY + 1; airRelY <= floorRelY + 3; airRelY++) {
                            String above = parsed.blockAt(cx + dx, airRelY - parsed.offsetY(), cz + dz);
                            assertEquals("minecraft:air", above,
                                    arenaId + " combat floor obstructed by " + above + " at dx=" + dx + ", dy=" + airRelY + ", dz=" + dz);
                        }
                    }
                }
            }

            // Verify 100%-sealed 19x9x19 waiting skybox shell on all 27 Main/FFA arenas
            if (!isDuelArena) {
                int yFloor = expectedSkyboxFloorRelY - parsed.offsetY();
                int yRoof = (expectedSkyboxFloorRelY + 7) - parsed.offsetY();
                for (int dx = -9; dx <= 9; dx++) {
                    for (int dz = -9; dz <= 9; dz++) {
                        assertNotEquals("minecraft:air", parsed.blockAt(cx + dx, yFloor, cz + dz),
                                arenaId + " waiting skybox floor hole at dx=" + dx + ", dz=" + dz);
                        assertNotEquals("minecraft:air", parsed.blockAt(cx + dx, yRoof, cz + dz),
                                arenaId + " waiting skybox roof hole at dx=" + dx + ", dz=" + dz);
                        if (Math.max(Math.abs(dx), Math.abs(dz)) == 9) {
                            for (int y = yFloor + 1; y < yRoof; y++) {
                                assertNotEquals("minecraft:air", parsed.blockAt(cx + dx, y, cz + dz),
                                        arenaId + " waiting skybox wall hole at dx=" + dx + ", y=" + y + ", dz=" + dz);
                            }
                        }
                    }
                }
            }
        }

        // Verify EVERY SINGLE gamemode (both Main/FFA AND Duels) has at least 3 distinct arenas!
        for (String mainGroup : List.of("nethpot", "axe-shield", "build-uhc", "sword", "uhc", "crystal", "crystal-ffa", "smp", "diamond-pot")) {
            assertEquals(3, groupCounts.getOrDefault(mainGroup, 0),
                    "Main/FFA group '" + mainGroup + "' must have 3 distinct arenas");
        }
        for (String duelGroup : List.of("duel-nethpot", "duel-axe-shield", "duel-build-uhc", "duel-sword", "duel-uhc", "duel-crystal", "duel-smp", "duel-diamond-pot")) {
            assertEquals(3, groupCounts.getOrDefault(duelGroup, 0),
                    "Duel group '" + duelGroup + "' must have 3 distinct arenas");
        }

        // Verify ZERO bounding-box overlaps across all 51 arenas!
        for (int i = 0; i < boxes.size(); i++) {
            int[] a = boxes.get(i);
            for (int j = i + 1; j < boxes.size(); j++) {
                int[] b = boxes.get(j);
                boolean overlaps = a[0] <= b[1] && a[1] >= b[0] && a[2] <= b[3] && a[3] >= b[2];
                assertFalse(overlaps, "Arena bounds overlap between " + boxNames.get(i) + " and " + boxNames.get(j));
            }
        }
    }

    @Test
    void parsesFlagshipLobbyWinnerPodiumAndTournamentHallAndVerifiesAllHeroPedestalsAndSpawns() throws Exception {
        File resourcesDir = new File("src/main/resources");
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(new File(resourcesDir, "config.yml"));

        // 1. Celestial Sakura Imperial Palace Main Lobby (132x68x132)
        File lobbyFile = new File(new File(resourcesDir, "schematics"), "lobby.schem");
        assertTrue(lobbyFile.isFile(), "lobby.schem must exist");
        SpongeSchematicPaster.ParsedSchematic lobby = SpongeSchematicPaster.parse(lobbyFile);
        assertTrue(lobby.width() >= 132 && lobby.height() >= 68 && lobby.length() >= 132, "Flagship Lobby dimensions");
        assertTrue(lobby.offsetY() < 0, "Sakura Imperial Palace Lobby must include floating rock underside");
        assertTrue(lobby.nonAirBlockCount() > 75_000, "Flagship Lobby must have rich multi-layer architecture");
        assertAllPaletteMaterialsValid("lobby", lobby);

        assertSpawnClearance("config.locations.lobby", lobby,
                ArenaManager.LOBBY_ORIGIN_X, ArenaManager.LOBBY_ORIGIN_Y, ArenaManager.LOBBY_ORIGIN_Z,
                cfg.getDouble("locations.lobby.x"), cfg.getDouble("locations.lobby.y"), cfg.getDouble("locations.lobby.z"));

        // Verify ALL 4 Symmetric Elevated Hero NPC Pedestals (exact LobbyNpcManager coords!)
        assertSpawnClearance("npc.join_event", lobby,
                ArenaManager.LOBBY_ORIGIN_X, ArenaManager.LOBBY_ORIGIN_Y, ArenaManager.LOBBY_ORIGIN_Z,
                ArenaManager.LOBBY_ORIGIN_X - 2.5, ArenaManager.LOBBY_ORIGIN_Y + 3.0, ArenaManager.LOBBY_ORIGIN_Z - 7.5);
        assertSpawnClearance("npc.duel_queue", lobby,
                ArenaManager.LOBBY_ORIGIN_X, ArenaManager.LOBBY_ORIGIN_Y, ArenaManager.LOBBY_ORIGIN_Z,
                ArenaManager.LOBBY_ORIGIN_X + 3.5, ArenaManager.LOBBY_ORIGIN_Y + 3.0, ArenaManager.LOBBY_ORIGIN_Z - 7.5);
        assertSpawnClearance("npc.warmup_ffa", lobby,
                ArenaManager.LOBBY_ORIGIN_X, ArenaManager.LOBBY_ORIGIN_Y, ArenaManager.LOBBY_ORIGIN_Z,
                ArenaManager.LOBBY_ORIGIN_X - 7.5, ArenaManager.LOBBY_ORIGIN_Y + 3.0, ArenaManager.LOBBY_ORIGIN_Z - 4.5);
        assertSpawnClearance("npc.leaderboards", lobby,
                ArenaManager.LOBBY_ORIGIN_X, ArenaManager.LOBBY_ORIGIN_Y, ArenaManager.LOBBY_ORIGIN_Z,
                ArenaManager.LOBBY_ORIGIN_X + 8.5, ArenaManager.LOBBY_ORIGIN_Y + 3.0, ArenaManager.LOBBY_ORIGIN_Z - 4.5);

        // Verify Lobby Sky Parkour Start & Finish Pads
        assertSpawnClearance("lobby.parkour.start", lobby,
                ArenaManager.LOBBY_ORIGIN_X, ArenaManager.LOBBY_ORIGIN_Y, ArenaManager.LOBBY_ORIGIN_Z,
                ArenaManager.LOBBY_ORIGIN_X + 22.5, ArenaManager.LOBBY_ORIGIN_Y + 3.0, ArenaManager.LOBBY_ORIGIN_Z - 17.5);
        assertSpawnClearance("lobby.parkour.finish", lobby,
                ArenaManager.LOBBY_ORIGIN_X, ArenaManager.LOBBY_ORIGIN_Y, ArenaManager.LOBBY_ORIGIN_Z,
                ArenaManager.LOBBY_ORIGIN_X + 10.5, ArenaManager.LOBBY_ORIGIN_Y + 20.0, ArenaManager.LOBBY_ORIGIN_Z - 36.5);

        // 2. Royal Olympic Champions Winner Podium (96x52x96)
        File winnerFile = new File(new File(resourcesDir, "schematics"), "winner-podium.schem");
        assertTrue(winnerFile.isFile(), "winner-podium.schem must exist");
        SpongeSchematicPaster.ParsedSchematic winner = SpongeSchematicPaster.parse(winnerFile);
        assertTrue(winner.width() >= 96 && winner.height() >= 52 && winner.length() >= 96, "Winner Podium dimensions");
        assertTrue(winner.offsetY() < 0, "Winner Podium must include floating island underside");
        assertTrue(winner.nonAirBlockCount() > 24_000, "Winner Podium must have rich stadium architecture");
        assertAllPaletteMaterialsValid("winner-podium", winner);

        assertSpawnClearance("config.locations.winner", winner,
                ArenaManager.WINNER_ORIGIN_X, ArenaManager.WINNER_ORIGIN_Y, ArenaManager.WINNER_ORIGIN_Z,
                cfg.getDouble("locations.winner.x"), cfg.getDouble("locations.winner.y"), cfg.getDouble("locations.winner.z"));
        assertSpawnClearance("winner-podium.second", winner,
                ArenaManager.WINNER_ORIGIN_X, ArenaManager.WINNER_ORIGIN_Y, ArenaManager.WINNER_ORIGIN_Z,
                ArenaManager.WINNER_ORIGIN_X - 7.5, ArenaManager.WINNER_ORIGIN_Y + 4.0, ArenaManager.WINNER_ORIGIN_Z - 5.5);
        assertSpawnClearance("winner-podium.third", winner,
                ArenaManager.WINNER_ORIGIN_X, ArenaManager.WINNER_ORIGIN_Y, ArenaManager.WINNER_ORIGIN_Z,
                ArenaManager.WINNER_ORIGIN_X + 8.5, ArenaManager.WINNER_ORIGIN_Y + 3.0, ArenaManager.WINNER_ORIGIN_Z - 5.5);
        assertSpawnClearance("config.locations.winner-crowd", winner,
                ArenaManager.WINNER_ORIGIN_X, ArenaManager.WINNER_ORIGIN_Y, ArenaManager.WINNER_ORIGIN_Z,
                cfg.getDouble("locations.winner-crowd.x"), cfg.getDouble("locations.winner-crowd.y"), cfg.getDouble("locations.winner-crowd.z"));

        // 3. Colosseum of Champions Esports Tournament Stadium (128x62x128)
        File tourneyFile = new File(new File(resourcesDir, "schematics"), "tournament-lobby.schem");
        assertTrue(tourneyFile.isFile(), "tournament-lobby.schem must exist");
        SpongeSchematicPaster.ParsedSchematic tourney = SpongeSchematicPaster.parse(tourneyFile);
        assertTrue(tourney.width() >= 128 && tourney.height() >= 62 && tourney.length() >= 128, "Tournament Hall dimensions");
        assertTrue(tourney.offsetY() < 0, "Tournament Hall must include floating island underside");
        assertTrue(tourney.nonAirBlockCount() > 60_000, "Tournament Stadium must have rich multi-tier architecture");
        assertAllPaletteMaterialsValid("tournament-lobby", tourney);

        assertSpawnClearance("config.locations.tournament-lobby", tourney,
                ArenaManager.TOURNAMENT_LOBBY_ORIGIN_X, ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Y, ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Z,
                cfg.getDouble("locations.tournament-lobby.x"), cfg.getDouble("locations.tournament-lobby.y"), cfg.getDouble("locations.tournament-lobby.z"));

        // 4. Verify ClasherEventsPlugin.bundledAssets() covers 100% of arenas.yml schematics + all 3 Hubs!
        List<String> bundled = network.clasher.events.ClasherEventsPlugin.bundledAssets();
        assertTrue(bundled.contains("schematics/lobby.schem"));
        assertTrue(bundled.contains("schematics/winner-podium.schem"));
        assertTrue(bundled.contains("schematics/tournament-lobby.schem"));
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(new File(resourcesDir, "arenas.yml"));
        ConfigurationSection arenas = yml.getConfigurationSection("arenas");
        assertNotNull(arenas);
        for (String arenaId : arenas.getKeys(false)) {
            String schem = arenas.getString(arenaId + ".schematic");
            assertTrue(bundled.contains("schematics/" + schem),
                    "ClasherEventsPlugin.BUNDLED_ASSETS is missing schematics/" + schem);
        }
    }
}
