package network.clasher.events.match;

import network.clasher.events.arena.ArenaManager;
import network.clasher.events.command.EventCommands;
import network.clasher.events.hud.EventHudManager;
import network.clasher.events.model.Arena;
import network.clasher.events.notify.DiscordWebhookNotifier;
import network.clasher.events.schedule.EventScheduler;
import network.clasher.events.stats.EloCalculator;
import network.clasher.events.storage.DataStore;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class EloAndSecurityTest {

    @Test
    void eloCalculatorRewardsUpsetsAndClampsFloor() {
        EloCalculator.EloDelta even = EloCalculator.calculateKill(1000, 1000);
        assertEquals(16, even.gained());
        assertEquals(1016, even.newWinnerElo());
        assertEquals(984, even.newLoserElo());

        // Underdog defeating higher-rated opponent earns bigger gain
        EloCalculator.EloDelta upset = EloCalculator.calculateKill(900, 1400);
        assertTrue(upset.gained() > even.gained());

        // Floor clamp prevents negative or sub-100 Elo
        EloCalculator.EloDelta floor = EloCalculator.calculateKill(1200, 102);
        assertEquals(EloCalculator.MIN_ELO, floor.newLoserElo());

        assertEquals(1020, EloCalculator.applyWinBonus(1000));
        assertEquals("2.50", EloCalculator.formatKd(5, 2));
        assertEquals("3.00", EloCalculator.formatKd(3, 0));

        // Rank tiers
        assertEquals("Bronze", EloCalculator.rankName(900));
        assertEquals("Silver", EloCalculator.rankName(1000));
        assertEquals("Gold", EloCalculator.rankName(1150));
        assertEquals("Diamond", EloCalculator.rankName(1300));
        assertEquals("Master", EloCalculator.rankName(1450));
        assertEquals("Clasher", EloCalculator.rankName(1650));
    }

    @Test
    void commandGuardBlocksSmugglingAndNamespacedBypassCommands() {
        List<String> allowed = List.of("event", "ce", "msg", "r", "help");

        assertTrue(CommandGuard.isCommandAllowed("/event join", allowed));
        assertTrue(CommandGuard.isCommandAllowed("/Event Leave", allowed));
        assertTrue(CommandGuard.isCommandAllowed("/msg Steve gg", allowed));

        // Blocks economy/kit smuggling and namespaced bypasses!
        assertFalse(CommandGuard.isCommandAllowed("/ec", allowed));
        assertFalse(CommandGuard.isCommandAllowed("/essentials:enderchest", allowed));
        assertFalse(CommandGuard.isCommandAllowed("/ah sell 1000", allowed));
        assertFalse(CommandGuard.isCommandAllowed("/pv 1", allowed));
        assertFalse(CommandGuard.isCommandAllowed("/home base", allowed));
        assertFalse(CommandGuard.isCommandAllowed("/minecraft:tp Steve", allowed));
        assertFalse(CommandGuard.isCommandAllowed("/spawn", allowed));
        // Blocks EssentialsX combat/teleport escape commands & namespaced variants!
        assertFalse(CommandGuard.isCommandAllowed("/god", allowed));
        assertFalse(CommandGuard.isCommandAllowed("/essentials:god", allowed));
        assertFalse(CommandGuard.isCommandAllowed("/heal", allowed));
        assertFalse(CommandGuard.isCommandAllowed("/essentials:heal", allowed));
        assertFalse(CommandGuard.isCommandAllowed("/feed", allowed));
        assertFalse(CommandGuard.isCommandAllowed("/fly", allowed));
        assertFalse(CommandGuard.isCommandAllowed("/essentials:back", allowed));
        assertFalse(CommandGuard.isCommandAllowed("/tpa Alex", allowed));
        assertFalse(CommandGuard.isCommandAllowed("/essentials:vanish", allowed));
        assertFalse(CommandGuard.isCommandAllowed("/speed 5", allowed));
    }

    @Test
    void arenaComputesTrueBoundsCenterAndContainment() {
        YamlConfiguration yml = new YamlConfiguration();
        yml.set("bounds.min-x", 260);
        yml.set("bounds.max-x", 340);
        yml.set("bounds.min-y", 79);
        yml.set("bounds.max-y", 120);
        yml.set("bounds.min-z", -40);
        yml.set("bounds.max-z", 40);

        Arena arena = new Arena("axe-shield", "Ironkeep", "axe-shield.schem", 260, 80, -40, yml);
        // Even if paste origin is a corner, centerX/centerZ use the true bounds center!
        assertEquals(300.5, arena.centerX(), 0.001);
        assertEquals(0.5, arena.centerZ(), 0.001);
        assertTrue(arena.contains(300, 85, 0));
        assertFalse(arena.contains(100, 85, 0));
        assertFalse(arena.contains(300, 150, 0));
    }

    @Test
    void schedulerMatchesFixedTimesAndRotatesModes() {
        assertTrue(EventScheduler.matchesFixedTime(LocalTime.of(18, 0), List.of("14:00", "18:00", "21:30")));
        assertFalse(EventScheduler.matchesFixedTime(LocalTime.of(18, 1), List.of("14:00", "18:00")));

        List<String> rot = List.of("nethpot", "crystal", "build-uhc");
        assertEquals("nethpot", EventScheduler.selectNextMode(rot, 0));
        assertEquals("crystal", EventScheduler.selectNextMode(rot, 1));
        assertEquals("build-uhc", EventScheduler.selectNextMode(rot, 2));
        assertEquals("nethpot", EventScheduler.selectNextMode(rot, 3));

        assertEquals("hello \\\"world\\\"\\nline2", DiscordWebhookNotifier.esc("hello \"world\"\nline2"));
    }

    @Test
    void configAndPomAlignOnVersionAndLobbyProtectionRadius() throws Exception {
        File pomFile = new File("pom.xml");
        assertTrue(pomFile.isFile());
        String pomText = Files.readString(pomFile.toPath());
        assertTrue(pomText.contains("<version>3.1.1</version>"), "pom.xml must specify version 3.1.1");

        File configFile = new File("src/main/resources/config.yml");
        assertTrue(configFile.isFile());
        String configText = Files.readString(configFile.toPath());
        assertTrue(configText.contains("v3.1.1"), "config.yml header must align with v3.1.1");

        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(configFile);
        assertEquals(74, cfg.getInt("lobby-protection.radius"),
                "lobby-protection.radius must be 74 to cover the 144x144 Celestial Zenith Citadel");
        assertEquals(ArenaManager.LOBBY_ORIGIN_X + 0.5, cfg.getDouble("locations.lobby.x"), 1e-6);
        assertEquals(ArenaManager.LOBBY_ORIGIN_Y + 2.0, cfg.getDouble("locations.lobby.y"), 1e-6);
        assertEquals(ArenaManager.LOBBY_ORIGIN_Z + 0.5, cfg.getDouble("locations.lobby.z"), 1e-6);
        assertEquals(180.0, cfg.getDouble("locations.lobby.yaw"), 1e-6);
        assertEquals(ArenaManager.TOURNAMENT_LOBBY_ORIGIN_X + 0.5, cfg.getDouble("locations.tournament-lobby.x"), 1e-6);
        assertEquals(ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Y + 2.0, cfg.getDouble("locations.tournament-lobby.y"), 1e-6);
        assertEquals(ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Z + 0.5, cfg.getDouble("locations.tournament-lobby.z"), 1e-6);
        assertEquals(180.0, cfg.getDouble("locations.tournament-lobby.yaw"), 1e-6);
    }

    @Test
    void normalizesHubAndArenaStructureIds() {
        assertEquals("lobby", ArenaManager.normalizeStructureId("spawn"));
        assertEquals("lobby", ArenaManager.normalizeStructureId("lobby.schem"));
        assertEquals("tournament-lobby", ArenaManager.normalizeStructureId("tourney"));
        assertEquals("tournament-lobby", ArenaManager.normalizeStructureId("tlobby"));
        assertEquals("tournament-lobby", ArenaManager.normalizeStructureId("tournament-lobby.schem"));
        assertEquals("winner-podium", ArenaManager.normalizeStructureId("podium"));
        assertEquals("winner-podium", ArenaManager.normalizeStructureId("winner"));
        assertEquals("nethpot", ArenaManager.normalizeStructureId("nethpot.schem"));
        assertEquals("", ArenaManager.normalizeStructureId(null));
    }

    @Test
    void hudLobbySidebarAndEventParkourTabCompletionContractsWork() {
        EventHudManager hud = new EventHudManager(null);
        DataStore.PlayerStats stats = new DataStore.PlayerStats(3, 12, 4, 1140, 2, 3);
        // Null and offline players return cleanly without touching Bukkit server globals
        assertDoesNotThrow(() -> hud.updateLobbySidebar(null, false, "<gray>Idle</gray>", 10, 2, 1, 14_500L, stats));
        Player offlineProxy = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(),
                new Class<?>[]{Player.class}, (p, method, args) -> switch (method.getName()) {
                    case "isOnline" -> false;
                    default -> throw new AssertionError("Unexpected Player call: " + method.getName());
                });
        assertDoesNotThrow(() -> hud.updateLobbySidebar(offlineProxy, true, "<green>Event Open</green>", 15, 3, 2, 0L, stats));

        EventCommands cmds = new EventCommands(null, null, null, null, null);
        CommandSender sender = (CommandSender) Proxy.newProxyInstance(CommandSender.class.getClassLoader(),
                new Class<?>[]{CommandSender.class}, (p, method, args) -> switch (method.getName()) {
                    case "hasPermission" -> false;
                    default -> null;
                });
        Command eventCmd = new Command("event") {
            @Override
            public boolean execute(@NotNull CommandSender s, @NotNull String label, @NotNull String[] args) {
                return false;
            }
        };

        List<String> rootSubs = cmds.onTabComplete(sender, eventCmd, "event", new String[]{"p"});
        assertTrue(rootSubs.contains("parkour"), "/event tab completion must include parkour");
        assertEquals(List.of("restart"), cmds.onTabComplete(sender, eventCmd, "event", new String[]{"parkour", ""}));
        assertEquals(List.of("sword", "crystal", "leave"), cmds.onTabComplete(sender, eventCmd, "event", new String[]{"ffa", ""}));
    }
}
