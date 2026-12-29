package network.clasher.events.arena;

import network.clasher.events.match.EventManager;
import network.clasher.events.model.Arena;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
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

    private static String blockRel(SpongeSchematicPaster.ParsedSchematic parsed, int dx, int dy, int dz) {
        return parsed.blockAt(dx - parsed.offsetX(), dy - parsed.offsetY(), dz - parsed.offsetZ());
    }

    private static void assertAreaAir(
            String label,
            SpongeSchematicPaster.ParsedSchematic parsed,
            int dx, int dz, int yFrom, int yTo
    ) {
        for (int dy = yFrom; dy <= yTo; dy++) {
            String blk = blockRel(parsed, dx, dy, dz);
            assertEquals("minecraft:air", blk, label + " obstructed at (" + dx + "," + dy + "," + dz + ") by " + blk);
        }
    }

    private static boolean isPassable(String blockId) {
        return "minecraft:air".equals(blockId)
                || "minecraft:light_weighted_pressure_plate".equals(blockId)
                || "minecraft:lily_pad".equals(blockId);
    }

    private static double[] simulateJumpPadLanding(
            String label,
            SpongeSchematicPaster.ParsedSchematic schem,
            boolean tournamentLobby,
            int relX,
            int relZ
    ) {
        Vector vel = EventManager.jumpPadVelocity(tournamentLobby, relX, relZ);
        assertNotNull(vel, label + " missing EventManager.jumpPadVelocity");
        double x = relX + 0.5;
        double y = 2.1;
        double z = relZ + 0.5;
        double vx = vel.getX();
        double vy = vel.getY();
        double vz = vel.getZ();

        for (int tick = 1; tick <= 80; tick++) {
            double nextX = x + vx;
            double nextY = y + vy;
            double nextZ = z + vz;
            int bx = (int) Math.floor(nextX);
            int bz = (int) Math.floor(nextZ);
            int prevFeetY = (int) Math.floor(y);
            int nextFeetY = (int) Math.floor(nextY);
            int headY = (int) Math.floor(nextY + 1.75);

            assertTrue(isPassable(blockRel(schem, bx, headY, bz)),
                    label + " head hit solid block " + blockRel(schem, bx, headY, bz)
                            + " at tick " + tick + " (" + bx + "," + headY + "," + bz + ")");

            if (vy <= 0.0 && nextFeetY <= prevFeetY) {
                for (int scanY = prevFeetY; scanY >= nextFeetY; scanY--) {
                    String blk = blockRel(schem, bx, scanY, bz);
                    if (!isPassable(blk)) {
                        assertTrue(isPassable(blockRel(schem, bx, scanY + 1, bz))
                                        && isPassable(blockRel(schem, bx, scanY + 2, bz)),
                                label + " landed inside/under solid block at (" + bx + "," + scanY + "," + bz + ")");
                        return new double[]{nextX, scanY, nextZ};
                    }
                }
            } else {
                String blk = blockRel(schem, bx, nextFeetY, bz);
                assertTrue(isPassable(blk),
                        label + " collided mid-air while ascending into " + blk
                                + " at tick " + tick + " (" + bx + "," + nextFeetY + "," + bz + ")");
            }

            x = nextX;
            y = nextY;
            z = nextZ;
            vy = (vy - 0.08) * 0.98;
            vx *= 0.91;
            vz *= 0.91;
        }
        fail(label + " did not land within 80 ticks (last pos: " + x + "," + y + "," + z + ")");
        return new double[0];
    }

    private static void assertJumpPad(
            String label,
            SpongeSchematicPaster.ParsedSchematic parsed,
            int dx, int dy, int dz
    ) {
        assertEquals("minecraft:emerald_block", blockRel(parsed, dx, dy - 1, dz),
                label + " must have emerald_block base at dy=" + (dy - 1));
        assertEquals("minecraft:light_weighted_pressure_plate", blockRel(parsed, dx, dy, dz),
                label + " must have light_weighted_pressure_plate at dy=" + dy);
        assertAreaAir(label + " headroom", parsed, dx, dz, dy + 1, dy + 3);
    }

    private static void assertBoundingBoxesDisjoint(List<int[]> boxes, List<String> names) {
        for (int i = 0; i < boxes.size(); i++) {
            int[] a = boxes.get(i);
            for (int j = i + 1; j < boxes.size(); j++) {
                int[] b = boxes.get(j);
                boolean overlaps = a[0] <= b[1] && a[1] >= b[0] && a[2] <= b[3] && a[3] >= b[2];
                assertFalse(overlaps, "Structure bounds overlap between " + names.get(i) + " and " + names.get(j));
            }
        }
    }

    private static int[] schematicBoundsXZ(int originX, int originZ, SpongeSchematicPaster.ParsedSchematic parsed) {
        int minX = originX + parsed.offsetX();
        int maxX = minX + parsed.width() - 1;
        int minZ = originZ + parsed.offsetZ();
        int maxZ = minZ + parsed.length() - 1;
        return new int[]{minX, maxX, minZ, maxZ};
    }

    private static void assertParkourCourseReachable(SpongeSchematicPaster.ParsedSchematic lobby) {
        record Pad(int x, int y, int z, int radius) {}

        // Collect all valid 3x3 parkour pads (solid top + shroomlight/sea_lantern support + 3+ air above)
        List<Pad> pads = new ArrayList<>();
        Set<Long> milestoneKeys = new HashSet<>();
        List<Pad> milestones = List.of(
                new Pad(22, 2, -18, 2),   // Start
                new Pad(48, 9, 12, 2),    // CP1
                new Pad(-2, 13, 48, 2),   // CP2
                new Pad(-42, 17, -20, 2), // CP3
                new Pad(24, 19, -38, 2)   // Finish Crown Tower
        );
        for (Pad m : milestones) {
            pads.add(m);
            milestoneKeys.add(packCoord(m.x(), m.y(), m.z()));
        }

        int minDx = lobby.offsetX() + 1;
        int maxDx = lobby.offsetX() + lobby.width() - 2;
        int minDz = lobby.offsetZ() + 1;
        int maxDz = lobby.offsetZ() + lobby.length() - 2;
        for (int dy = 2; dy <= 21; dy++) {
            for (int dz = minDz; dz <= maxDz; dz++) {
                for (int dx = minDx; dx <= maxDx; dx++) {
                    if (milestoneKeys.contains(packCoord(dx, dy, dz))) continue;
                    String support = blockRel(lobby, dx, dy - 1, dz);
                    if (!"minecraft:shroomlight".equals(support) && !"minecraft:sea_lantern".equals(support)) continue;
                    boolean solid3x3WithHeadroom = true;
                    for (int ox = -1; ox <= 1 && solid3x3WithHeadroom; ox++) {
                        for (int oz = -1; oz <= 1 && solid3x3WithHeadroom; oz++) {
                            String top = blockRel(lobby, dx + ox, dy, dz + oz);
                            if (FORBIDDEN_FLOOR_BLOCKS.contains(top)) {
                                solid3x3WithHeadroom = false;
                                break;
                            }
                            for (int ay = 1; ay <= 3; ay++) {
                                if (!"minecraft:air".equals(blockRel(lobby, dx + ox, dy + ay, dz + oz))) {
                                    solid3x3WithHeadroom = false;
                                    break;
                                }
                            }
                        }
                    }
                    if (solid3x3WithHeadroom) {
                        pads.add(new Pad(dx, dy, dz, 1));
                    }
                }
            }
        }

        // BFS from Start pad (index 0) verifying reachable jump physics (dy <= 1, edge_gap <= 4.0)
        boolean[] visited = new boolean[pads.size()];
        Queue<Integer> q = new ArrayDeque<>();
        visited[0] = true;
        q.add(0);
        while (!q.isEmpty()) {
            int curIdx = q.poll();
            Pad a = pads.get(curIdx);
            for (int nextIdx = 0; nextIdx < pads.size(); nextIdx++) {
                if (visited[nextIdx]) continue;
                Pad b = pads.get(nextIdx);
                if (b.y() - a.y() > 1 || a.y() - b.y() > 4) continue;
                int gapX = Math.max(0, Math.abs(b.x() - a.x()) - (a.radius() + b.radius() + 1));
                int gapZ = Math.max(0, Math.abs(b.z() - a.z()) - (a.radius() + b.radius() + 1));
                if (Math.hypot(gapX, gapZ) <= 4.0) {
                    visited[nextIdx] = true;
                    q.add(nextIdx);
                }
            }
        }

        assertTrue(visited[1], "Parkour CP1 (48,9,12) must be reachable from Start with <=4.0 block jump gaps");
        assertTrue(visited[2], "Parkour CP2 (-2,13,48) must be reachable via Sky-Parkour course");
        assertTrue(visited[3], "Parkour CP3 (-42,17,-20) must be reachable via Sky-Parkour course");
        assertTrue(visited[4], "Parkour Finish Crown Tower (24,19,-38) must be reachable via Sky-Parkour course");
    }

    private static long packCoord(int x, int y, int z) {
        return (((long) (x & 0xFFFFF)) << 40) | (((long) (y & 0xFFFFF)) << 20) | (z & 0xFFFFFL);
    }

    @Test
    void parsesFlagshipLobbyWinnerPodiumAndTournamentHallAndVerifiesAllHeroPedestalsAndSpawns() throws Exception {
        File resourcesDir = new File("src/main/resources");
        File rootSchemDir = new File("schematics");
        File resSchemDir = new File(resourcesDir, "schematics");
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(new File(resourcesDir, "config.yml"));

        // Verify schematics/ and src/main/resources/schematics/ hub schematics exist & are byte-identical!
        for (String hubSchem : List.of("lobby.schem", "tournament-lobby.schem", "winner-podium.schem")) {
            File rootFile = new File(rootSchemDir, hubSchem);
            File resFile = new File(resSchemDir, hubSchem);
            assertTrue(rootFile.isFile(), "Missing schematics/" + hubSchem);
            assertTrue(resFile.isFile(), "Missing src/main/resources/schematics/" + hubSchem);
            assertArrayEquals(Files.readAllBytes(rootFile.toPath()), Files.readAllBytes(resFile.toPath()),
                    "schematics/" + hubSchem + " and src/main/resources/schematics/" + hubSchem + " must be byte-identical");
        }

        // 1. Celestial Zenith Citadel Main Lobby (144x76x144, offsetY == -18, >= 85,000 non-air blocks)
        File lobbyFile = new File(resSchemDir, "lobby.schem");
        SpongeSchematicPaster.ParsedSchematic lobby = SpongeSchematicPaster.parse(lobbyFile);
        assertEquals(144, lobby.width(), "Main Lobby width must be 144");
        assertEquals(76, lobby.height(), "Main Lobby height must be 76");
        assertEquals(144, lobby.length(), "Main Lobby length must be 144");
        assertEquals(-18, lobby.offsetY(), "Main Lobby offsetY must be -18 (floating underside)");
        assertFalse(FORBIDDEN_FLOOR_BLOCKS.contains(blockRel(lobby, 0, -1, 0)),
                "Main Lobby must have solid floating cliff underside below dy=0");
        assertTrue(lobby.nonAirBlockCount() >= 85_000,
                "Main Lobby must have >= 85,000 non-air blocks, got " + lobby.nonAirBlockCount());
        assertAllPaletteMaterialsValid("lobby", lobby);

        // Spawn (0, 2, 0): solid floor & 16-block clear headroom (dy=2..17)
        assertSpawnClearance("config.locations.lobby", lobby,
                ArenaManager.LOBBY_ORIGIN_X, ArenaManager.LOBBY_ORIGIN_Y, ArenaManager.LOBBY_ORIGIN_Z,
                cfg.getDouble("locations.lobby.x"), cfg.getDouble("locations.lobby.y"), cfg.getDouble("locations.lobby.z"));
        assertAreaAir("lobby.spawn.headroom16", lobby, 0, 0, 2, 17);

        // All 6 Hero NPC pedestals: (-3,2,-8), (+3,2,-8), (-8,2,-5), (+8,2,-5), (-11,2,-1), (+11,2,-1) with dy=3..5 clearance
        int[][] lobbyPedestals = {{-3, -8}, {3, -8}, {-8, -5}, {8, -5}, {-11, -1}, {11, -1}};
        for (int[] ped : lobbyPedestals) {
            String top = blockRel(lobby, ped[0], 2, ped[1]);
            assertFalse(FORBIDDEN_FLOOR_BLOCKS.contains(top),
                    "Main Lobby NPC pedestal (" + ped[0] + ",2," + ped[1] + ") must be solid, got " + top);
            assertAreaAir("lobby.npc.pedestal(" + ped[0] + "," + ped[1] + ")", lobby, ped[0], ped[1], 3, 5);
        }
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
        assertSpawnClearance("npc.party_manager", lobby,
                ArenaManager.LOBBY_ORIGIN_X, ArenaManager.LOBBY_ORIGIN_Y, ArenaManager.LOBBY_ORIGIN_Z,
                ArenaManager.LOBBY_ORIGIN_X - 10.5, ArenaManager.LOBBY_ORIGIN_Y + 3.0, ArenaManager.LOBBY_ORIGIN_Z - 0.5);
        assertSpawnClearance("npc.kit_editor", lobby,
                ArenaManager.LOBBY_ORIGIN_X, ArenaManager.LOBBY_ORIGIN_Y, ArenaManager.LOBBY_ORIGIN_Z,
                ArenaManager.LOBBY_ORIGIN_X + 11.5, ArenaManager.LOBBY_ORIGIN_Y + 3.0, ArenaManager.LOBBY_ORIGIN_Z - 0.5);

        // All 4 Flush Jump-Pads: (14,2,-12), (0,2,24), (-15,2,0), (15,2,0)
        assertJumpPad("lobby.jumppad.parkour", lobby, 14, 2, -12);
        assertJumpPad("lobby.jumppad.south", lobby, 0, 2, 24);
        assertJumpPad("lobby.jumppad.west", lobby, -15, 2, 0);
        assertJumpPad("lobby.jumppad.east", lobby, 15, 2, 0);

        // Complete Sky-Parkour Course: Start (all 20 Gold cells unobstructed), CP1, CP2, CP3, Finish Crown Tower + Reachable Jump-Gaps + 3+ Air
        for (int dx = 20; dx <= 24; dx++) {
            for (int dz = -20; dz <= -17; dz++) {
                assertEquals("minecraft:gold_block", blockRel(lobby, dx, 2, dz), "Parkour Start pad at (" + dx + ",2," + dz + ")");
                assertAreaAir("lobby.parkour.start", lobby, dx, dz, 3, 5);
            }
        }
        for (int dx = 46; dx <= 50; dx++) {
            for (int dz = 10; dz <= 14; dz++) {
                assertEquals("minecraft:diamond_block", blockRel(lobby, dx, 9, dz), "Parkour CP1 pad at (" + dx + ",9," + dz + ")");
                assertAreaAir("lobby.parkour.cp1", lobby, dx, dz, 10, 12);
            }
        }
        for (int dx = -4; dx <= 0; dx++) {
            for (int dz = 46; dz <= 50; dz++) {
                assertEquals("minecraft:emerald_block", blockRel(lobby, dx, 13, dz), "Parkour CP2 pad at (" + dx + ",13," + dz + ")");
                assertAreaAir("lobby.parkour.cp2", lobby, dx, dz, 14, 16);
            }
        }
        for (int dx = -44; dx <= -40; dx++) {
            for (int dz = -22; dz <= -18; dz++) {
                assertEquals("minecraft:amethyst_block", blockRel(lobby, dx, 17, dz), "Parkour CP3 pad at (" + dx + ",17," + dz + ")");
                assertAreaAir("lobby.parkour.cp3", lobby, dx, dz, 18, 20);
            }
        }
        for (int dx = 22; dx <= 26; dx++) {
            for (int dz = -40; dz <= -36; dz++) {
                String finishPad = blockRel(lobby, dx, 19, dz);
                assertTrue("minecraft:gold_block".equals(finishPad) || "minecraft:diamond_block".equals(finishPad),
                        "Parkour Finish Crown pad at (" + dx + ",19," + dz + ") was " + finishPad);
                assertAreaAir("lobby.parkour.finish", lobby, dx, dz, 20, 22);
            }
        }
        assertParkourCourseReachable(lobby);

        // Main Lobby Landmarks: Triumph Torii Gate, North Citadel, West/East Pavilions, Sky Islets, Zen Koi Bridges
        assertAreaAir("lobby.torii.arch", lobby, 0, -15, 2, 13);
        assertEquals("minecraft:crimson_planks", blockRel(lobby, -10, 10, -15), "Triumph Torii Gate left pillar");
        assertEquals("minecraft:crimson_planks", blockRel(lobby, 10, 10, -15), "Triumph Torii Gate right pillar");
        assertEquals("minecraft:crimson_planks", blockRel(lobby, 0, 17, -15), "Triumph Torii Gate lintel");
        assertEquals("minecraft:gold_block", blockRel(lobby, 0, 53, -34), "North Imperial Citadel spire");
        assertEquals("minecraft:gold_block", blockRel(lobby, -21, 2, -1), "West Leaderboard Pavilion center");
        assertAreaAir("lobby.west_pavilion.holo", lobby, -21, -1, 3, 9);
        assertEquals("minecraft:diamond_block", blockRel(lobby, 21, 2, -1), "East Leaderboard Pavilion center");
        assertAreaAir("lobby.east_pavilion.holo", lobby, 21, -1, 3, 9);
        assertAreaAir("lobby.welcome.holo", lobby, 0, -15, 8, 12);
        for (int[] islet : new int[][]{{-56, 18, -36}, {56, 19, -36}, {-56, 19, 36}, {56, 18, 36}}) {
            String blk = blockRel(lobby, islet[0], islet[1], islet[2]);
            assertFalse(FORBIDDEN_FLOOR_BLOCKS.contains(blk), "Sky Islet (" + islet[0] + "," + islet[1] + "," + islet[2] + ") must be solid");
        }
        for (int[] pool : new int[][]{{-31, -16}, {31, -16}, {-31, 16}, {31, 16}}) {
            assertEquals("minecraft:water", blockRel(lobby, pool[0], 2, pool[1] - 3), "Zen Koi Pool basin water");
            assertEquals("minecraft:spruce_planks", blockRel(lobby, pool[0], 4, pool[1]), "Zen Koi Bridge center");
        }

        // 2. Royal Olympic Champions Winner Podium (96x52x96)
        File winnerFile = new File(resSchemDir, "winner-podium.schem");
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

        // 3. Colosseum of Champions Esports Tournament Stadium (136x68x136, offsetY == -16, >= 70,000 non-air blocks)
        File tourneyFile = new File(resSchemDir, "tournament-lobby.schem");
        SpongeSchematicPaster.ParsedSchematic tourney = SpongeSchematicPaster.parse(tourneyFile);
        assertEquals(136, tourney.width(), "Tournament Hall width must be 136");
        assertEquals(68, tourney.height(), "Tournament Hall height must be 68");
        assertEquals(136, tourney.length(), "Tournament Hall length must be 136");
        assertEquals(-16, tourney.offsetY(), "Tournament Hall offsetY must be -16 (floating underside)");
        assertFalse(FORBIDDEN_FLOOR_BLOCKS.contains(blockRel(tourney, 0, -1, 0)),
                "Tournament Hall must have solid floating underside below dy=0");
        assertTrue(tourney.nonAirBlockCount() >= 70_000,
                "Tournament Stadium must have >= 70,000 non-air blocks, got " + tourney.nonAirBlockCount());
        assertAllPaletteMaterialsValid("tournament-lobby", tourney);

        assertSpawnClearance("config.locations.tournament-lobby", tourney,
                ArenaManager.TOURNAMENT_LOBBY_ORIGIN_X, ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Y, ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Z,
                cfg.getDouble("locations.tournament-lobby.x"), cfg.getDouble("locations.tournament-lobby.y"), cfg.getDouble("locations.tournament-lobby.z"));
        assertAreaAir("tourney.spawn.headroom", tourney, 0, 0, 2, 15);

        // All 4 Tournament NPC pedestals: (-4,2,-8), (+4,2,-8), (-9,2,-5), (+9,2,-5) with dy=3..5 clearance
        int[][] tourneyPedestals = {{-4, -8}, {4, -8}, {-9, -5}, {9, -5}};
        for (int[] ped : tourneyPedestals) {
            String top = blockRel(tourney, ped[0], 2, ped[1]);
            assertFalse(FORBIDDEN_FLOOR_BLOCKS.contains(top),
                    "Tournament NPC pedestal (" + ped[0] + ",2," + ped[1] + ") must be solid, got " + top);
            assertAreaAir("tourney.npc.pedestal(" + ped[0] + "," + ped[1] + ")", tourney, ped[0], ped[1], 3, 5);
        }
        assertSpawnClearance("npc.tourney_squad", tourney,
                ArenaManager.TOURNAMENT_LOBBY_ORIGIN_X, ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Y, ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Z,
                ArenaManager.TOURNAMENT_LOBBY_ORIGIN_X - 3.5, ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Y + 3.0, ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Z - 7.5);
        assertSpawnClearance("npc.tourney_bracket", tourney,
                ArenaManager.TOURNAMENT_LOBBY_ORIGIN_X, ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Y, ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Z,
                ArenaManager.TOURNAMENT_LOBBY_ORIGIN_X + 4.5, ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Y + 3.0, ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Z - 7.5);
        assertSpawnClearance("npc.tourney_kit", tourney,
                ArenaManager.TOURNAMENT_LOBBY_ORIGIN_X, ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Y, ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Z,
                ArenaManager.TOURNAMENT_LOBBY_ORIGIN_X - 8.5, ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Y + 3.0, ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Z - 4.5);
        assertSpawnClearance("npc.tourney_leave", tourney,
                ArenaManager.TOURNAMENT_LOBBY_ORIGIN_X, ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Y, ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Z,
                ArenaManager.TOURNAMENT_LOBBY_ORIGIN_X + 9.5, ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Y + 3.0, ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Z - 4.5);

        // Both Flush Mezzanine Jump-Pads: (-32, 2, 0) & (32, 2, 0)
        assertJumpPad("tourney.jumppad.west", tourney, -32, 2, 0);
        assertJumpPad("tourney.jumppad.east", tourney, 32, 2, 0);

        // Jump-Pad Minecraft Air-Drag Trajectory Verification across all 4 Main + 2 Tournament jump-pads
        double[] mainParkourLand = simulateJumpPadLanding("lobby.traj.parkour", lobby, false, 14, -12);
        assertTrue(mainParkourLand[0] >= 19.0 && mainParkourLand[0] <= 26.0
                        && mainParkourLand[2] >= -21.0 && mainParkourLand[2] <= -16.0,
                "Parkour jump-pad must land on Start pad area, landed at (" + mainParkourLand[0] + "," + mainParkourLand[1] + "," + mainParkourLand[2] + ")");

        double[] mainSouthLand = simulateJumpPadLanding("lobby.traj.south_overlook", lobby, false, 0, 24);
        assertEquals(5.0, mainSouthLand[1], 0.01, "South Overlook jump-pad must land on dy=5 overlook deck");
        assertTrue(mainSouthLand[2] >= 30.0,
                "South Overlook jump-pad must land at dz >= 30, landed at dz=" + mainSouthLand[2]);

        double[] mainWestLand = simulateJumpPadLanding("lobby.traj.west_pavilion", lobby, false, -15, 0);
        assertTrue(mainWestLand[0] <= -19.0 && mainWestLand[1] >= 1.0 && mainWestLand[1] <= 3.0,
                "West Pavilion jump-pad must land near West Pavilion deck, landed at (" + mainWestLand[0] + "," + mainWestLand[1] + "," + mainWestLand[2] + ")");

        double[] mainEastLand = simulateJumpPadLanding("lobby.traj.east_pavilion", lobby, false, 15, 0);
        assertTrue(mainEastLand[0] >= 19.0 && mainEastLand[1] >= 1.0 && mainEastLand[1] <= 3.0,
                "East Pavilion jump-pad must land near East Pavilion deck, landed at (" + mainEastLand[0] + "," + mainEastLand[1] + "," + mainEastLand[2] + ")");

        double[] tourneyWestLand = simulateJumpPadLanding("tourney.traj.mezzanine_west", tourney, true, -32, 0);
        assertEquals(10.0, tourneyWestLand[1], 0.01, "West Mezzanine jump-pad must land on dy=10 mezzanine");
        assertTrue(Math.hypot(tourneyWestLand[0], tourneyWestLand[2]) >= 45.0,
                "West Mezzanine jump-pad must reach r >= 45, landed at r=" + Math.hypot(tourneyWestLand[0], tourneyWestLand[2]));

        double[] tourneyEastLand = simulateJumpPadLanding("tourney.traj.mezzanine_east", tourney, true, 32, 0);
        assertEquals(10.0, tourneyEastLand[1], 0.01, "East Mezzanine jump-pad must land on dy=10 mezzanine");
        assertTrue(Math.hypot(tourneyEastLand[0], tourneyEastLand[2]) >= 45.0,
                "East Mezzanine jump-pad must reach r >= 45, landed at r=" + Math.hypot(tourneyEastLand[0], tourneyEastLand[2]));

        // Tournament Grandstand Continuous Tier Regression: zero radial tier gaps (dy=1 holes) in South-half arc (dz >= 0, 37.0 <= r <= 44.9)
        for (int dz = 0; dz <= 45; dz++) {
            for (int dx = -45; dx <= 45; dx++) {
                double r = Math.hypot(dx, dz);
                if (r >= 37.0 && r <= 44.9) {
                    String tierBlock = blockRel(tourney, dx, 2, dz);
                    assertFalse(FORBIDDEN_FLOOR_BLOCKS.contains(tierBlock),
                            "Tournament South-half grandstand radial tier gap (dy=1 hole) at dx=" + dx + ", dz=" + dz + " (r=" + String.format("%.2f", r) + "): dy=2 was " + tierBlock);
                }
            }
        }

        // Tournament Landmarks: 4 Team Lounges, Finals Stage + Crossed-Swords, 5-Tier Grandstands + Mezzanine, Jumbotron, 4 Corner Obelisks, Holograms
        for (int[] lounge : new int[][]{{-24, -24}, {24, -24}, {-24, 24}, {24, 24}}) {
            assertEquals("minecraft:sea_lantern", blockRel(tourney, lounge[0], 2, lounge[1]), "Team Lounge centerpiece");
            assertEquals("minecraft:sea_lantern", blockRel(tourney, lounge[0], 14, lounge[1]), "Team Lounge canopy");
        }
        assertEquals("minecraft:deepslate_tiles", blockRel(tourney, 0, 2, -25), "Finals Stage deck");
        assertEquals("minecraft:sea_lantern", blockRel(tourney, 0, 16, -34), "Crossed-Swords backdrop center");
        assertEquals("minecraft:gold_block", blockRel(tourney, 0, 26, -34), "Crossed-Swords victory crown");
        assertEquals("minecraft:smooth_quartz", blockRel(tourney, 0, 10, 48), "Upper VIP Spectator Mezzanine deck");
        assertAreaAir("tourney.mezzanine.headroom", tourney, 0, 48, 11, 14);
        assertEquals("minecraft:waxed_oxidized_copper", blockRel(tourney, 0, 31, 0), "Jumbotron Cube base");
        assertEquals("minecraft:gold_block", blockRel(tourney, 7, 35, 7), "Jumbotron Cube corner frame");
        for (int deg : new int[]{45, 135, 225, 315}) {
            int tx = (int) Math.round(52.0 * Math.cos(Math.toRadians(deg)));
            int tz = (int) Math.round(52.0 * Math.sin(Math.toRadians(deg)));
            assertEquals("minecraft:sea_lantern", blockRel(tourney, tx, 48, tz), "Corner Beacon Obelisk height=48");
        }
        assertAreaAir("tourney.holo.banner", tourney, 0, -14, 8, 12);
        assertAreaAir("tourney.holo.squads", tourney, -15, -11, 5, 9);
        assertAreaAir("tourney.holo.bracket", tourney, 15, -11, 5, 9);

        // 4. Verify ClasherEventsPlugin.bundledAssets() covers 100% of arenas.yml schematics + all 3 Hubs
        //    AND zero bounding-box overlap across ALL 54 structures (51 arenas + 3 hubs)!
        List<String> bundled = network.clasher.events.ClasherEventsPlugin.bundledAssets();
        assertTrue(bundled.contains("schematics/lobby.schem"));
        assertTrue(bundled.contains("schematics/winner-podium.schem"));
        assertTrue(bundled.contains("schematics/tournament-lobby.schem"));
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(new File(resourcesDir, "arenas.yml"));
        ConfigurationSection arenas = yml.getConfigurationSection("arenas");
        assertNotNull(arenas);

        List<int[]> all54Boxes = new ArrayList<>();
        List<String> all54Names = new ArrayList<>();
        all54Boxes.add(schematicBoundsXZ(ArenaManager.LOBBY_ORIGIN_X, ArenaManager.LOBBY_ORIGIN_Z, lobby));
        all54Names.add("hub:lobby");
        all54Boxes.add(schematicBoundsXZ(ArenaManager.WINNER_ORIGIN_X, ArenaManager.WINNER_ORIGIN_Z, winner));
        all54Names.add("hub:winner-podium");
        all54Boxes.add(schematicBoundsXZ(ArenaManager.TOURNAMENT_LOBBY_ORIGIN_X, ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Z, tourney));
        all54Names.add("hub:tournament-lobby");

        for (String arenaId : arenas.getKeys(false)) {
            String schem = arenas.getString(arenaId + ".schematic");
            assertTrue(bundled.contains("schematics/" + schem),
                    "ClasherEventsPlugin.BUNDLED_ASSETS is missing schematics/" + schem);
            ConfigurationSection sec = arenas.getConfigurationSection(arenaId);
            assertNotNull(sec);
            Arena arena = new Arena(arenaId, sec.getString("display-name", arenaId), schem,
                    sec.getInt("paste.x"), sec.getInt("paste.y"), sec.getInt("paste.z"), sec);
            all54Boxes.add(new int[]{arena.minX(), arena.maxX(), arena.minZ(), arena.maxZ()});
            all54Names.add("arena:" + arenaId);
        }
        assertEquals(54, all54Boxes.size(), "Must verify all 54 structures (51 arenas + 3 hubs)");
        assertBoundingBoxesDisjoint(all54Boxes, all54Names);
    }
}
