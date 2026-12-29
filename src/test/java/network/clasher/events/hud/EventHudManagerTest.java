package network.clasher.events.hud;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import network.clasher.events.storage.DataStore;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

final class EventHudManagerTest {

    private static final class FakeTeamState {
        final String name;
        final Set<String> entries = new LinkedHashSet<>();
        NamedTextColor color;
        Component prefix;
        boolean allowFriendlyFire = true;

        FakeTeamState(String name) {
            this.name = name;
        }
    }

    private static final class FakeScoreboardHarness {
        final Map<String, FakeTeamState> teamStates = new LinkedHashMap<>();
        final Map<String, Team> teamProxies = new LinkedHashMap<>();
        final Scoreboard board;

        FakeScoreboardHarness() {
            this.board = (Scoreboard) Proxy.newProxyInstance(
                    Scoreboard.class.getClassLoader(),
                    new Class<?>[]{Scoreboard.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "getTeam" -> teamProxies.get((String) args[0]);
                        case "registerNewTeam" -> {
                            String name = (String) args[0];
                            FakeTeamState state = new FakeTeamState(name);
                            Team teamProxy = newTeamProxy(state);
                            teamStates.put(name, state);
                            teamProxies.put(name, teamProxy);
                            yield teamProxy;
                        }
                        case "getTeams" -> new LinkedHashSet<>(teamProxies.values());
                        case "equals" -> proxy == args[0];
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "toString" -> "FakeScoreboard";
                        default -> throw new AssertionError("Unexpected Scoreboard call: " + method.getName());
                    }
            );
        }

        private static Team newTeamProxy(FakeTeamState state) {
            return (Team) Proxy.newProxyInstance(
                    Team.class.getClassLoader(),
                    new Class<?>[]{Team.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "getName" -> state.name;
                        case "getEntries" -> new LinkedHashSet<>(state.entries);
                        case "hasEntry" -> state.entries.contains((String) args[0]);
                        case "addEntry" -> {
                            state.entries.add((String) args[0]);
                            yield null;
                        }
                        case "removeEntry" -> state.entries.remove((String) args[0]);
                        case "color" -> {
                            if (args != null && args.length == 1) {
                                state.color = (NamedTextColor) args[0];
                                yield null;
                            }
                            yield state.color;
                        }
                        case "prefix" -> {
                            if (args != null && args.length == 1) {
                                state.prefix = (Component) args[0];
                                yield null;
                            }
                            yield state.prefix;
                        }
                        case "setAllowFriendlyFire" -> {
                            state.allowFriendlyFire = (boolean) args[0];
                            yield null;
                        }
                        case "equals" -> proxy == args[0];
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "toString" -> "FakeTeam(" + state.name + ")";
                        default -> throw new AssertionError("Unexpected Team call: " + method.getName());
                    }
            );
        }
    }

    private static void assertNoHubBranding(String text) {
        assertFalse(text.toLowerCase(Locale.ROOT).contains("hub:"), "Unexpected 'Hub:' in: " + text);
        assertFalse(text.contains("Colosseum Stadium"), "Unexpected 'Colosseum Stadium' in: " + text);
        assertFalse(text.contains("Celestial Zenith"), "Unexpected 'Celestial Zenith' in: " + text);
        assertFalse(text.contains("hubName"), "Unexpected 'hubName' in: " + text);
    }

    @Test
    void lobbyTabSubLineOmitsHubNameAcrossAllStates() {
        List<String> states = List.of(
                "",
                "<gray>Idle</gray>",
                "<green>NethPot Open (00:30)</green>",
                "<yellow>Sword Running (8 Alive)</yellow>",
                "<gold>Tournament Hall • 2v2</gold>"
        );

        for (String status : states) {
            String sub = EventHudManager.buildLobbyTabSubLine(status, 4, 7);
            assertNoHubBranding(sub);
            assertTrue(sub.contains("4 Duels"), "Tab subtitle must preserve queued duel count: " + sub);
            assertTrue(sub.contains("7 FFA"), "Tab subtitle must preserve FFA count: " + sub);
        }

        String nullStatusSub = EventHudManager.buildLobbyTabSubLine(null, 0, 0);
        assertNoHubBranding(nullStatusSub);
        assertTrue(nullStatusSub.contains("Idle"));
        assertTrue(nullStatusSub.contains("0 Duels"));
        assertTrue(nullStatusSub.contains("0 FFA"));
    }

    @Test
    void lobbySidebarLinesOmitHubNameAndPreserveCoreHudLines() {
        DataStore.PlayerStats stats = new DataStore.PlayerStats(12, 4, 30, 1280, 3, 5);
        List<String> statuses = List.of(
                "<gray>Idle</gray>",
                "<green>Event Open (00:45)</green>",
                "<yellow>Match Running</yellow>",
                "<gold>Tournament Bracket</gold>"
        );

        for (String status : statuses) {
            List<String> lines = EventHudManager.buildLobbySidebarLines(
                    status, 42, 35, 3, 9, 14_250L, stats, "play.clashernetwork.fun"
            );
            assertFalse(lines.isEmpty());
            for (String line : lines) {
                assertNoHubBranding(line);
            }
            String joined = String.join("\n", lines);
            assertTrue(joined.contains("Status:"));
            assertTrue(joined.contains("Online:"));
            assertTrue(joined.contains("Ping:"));
            assertTrue(joined.contains("Duels:"));
            assertTrue(joined.contains("FFA:"));
            assertTrue(joined.contains("Wins:"));
            assertTrue(joined.contains("Streak:"));
            assertTrue(joined.contains("PB:"));
            assertTrue(joined.contains("play.clashernetwork.fun"));
        }

        List<String> fallbackLines = EventHudManager.buildLobbySidebarLines(
                null, 0, -5, 0, 0, 0L, null, null
        );
        for (String line : fallbackLines) {
            assertNoHubBranding(line);
        }
        String joinedFallback = String.join("\n", fallbackLines);
        assertTrue(joinedFallback.contains("--"));
        assertTrue(joinedFallback.contains("play.clashernetwork.fun"));
    }

    @Test
    void syncTeamNametagsPrunesStaleEntriesOnRemovalAndTeamSwitch() {
        FakeScoreboardHarness harness = new FakeScoreboardHarness();
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        UUID charlie = UUID.randomUUID();
        Map<UUID, String> names = Map.of(alice, "Alice", bob, "Bob", charlie, "Charlie");
        Function<UUID, String> lookup = names::get;

        // Round 1: Alice & Charlie on Red (1), Bob on Blue (2)
        EventHudManager.syncTeamNametags(harness.board, Map.of(alice, 1, charlie, 1, bob, 2), lookup);
        assertEquals(Set.of("Alice", "Charlie"), harness.teamStates.get("ce_red").entries);
        assertEquals(Set.of("Bob"), harness.teamStates.get("ce_blue").entries);

        // Charlie becomes spectator (removed from allTeams), Alice switches to Blue (2)
        EventHudManager.syncTeamNametags(harness.board, Map.of(alice, 2, bob, 2), lookup);
        assertEquals(Set.of(), harness.teamStates.get("ce_red").entries, "Stale Red entries must be pruned");
        assertEquals(Set.of("Alice", "Bob"), harness.teamStates.get("ce_blue").entries);

        // End of match: empty map prunes all remaining entries
        EventHudManager.syncTeamNametags(harness.board, Map.of(), lookup);
        assertTrue(harness.teamStates.get("ce_red").entries.isEmpty());
        assertTrue(harness.teamStates.get("ce_blue").entries.isEmpty());
    }

    @Test
    void syncMultiSquadNametagsPrunesStaleAlliesAndEliminatedRivals() {
        FakeScoreboardHarness harness = new FakeScoreboardHarness();
        UUID viewer = UUID.randomUUID();
        UUID ally = UUID.randomUUID();
        UUID rival1 = UUID.randomUUID();
        UUID rival2 = UUID.randomUUID();
        Map<UUID, String> names = Map.of(
                viewer, "Viewer",
                ally, "AllyPlayer",
                rival1, "RivalOne",
                rival2, "RivalTwo"
        );
        Function<UUID, String> lookup = names::get;

        // Initial: Viewer + Ally in squad 1, RivalOne in squad 2, RivalTwo in squad 3
        EventHudManager.syncMultiSquadNametags(
                harness.board,
                viewer,
                Map.of(viewer, 1, ally, 1, rival1, 2, rival2, 3),
                lookup
        );
        assertEquals(Set.of("Viewer", "AllyPlayer"), harness.teamStates.get("ce_ally").entries);
        assertEquals(Set.of("RivalOne"), harness.teamStates.get("ce_s2").entries);
        assertEquals(Set.of("RivalTwo"), harness.teamStates.get("ce_s3").entries);

        // Ally leaves/eliminated, RivalTwo switches to squad 2, squad 3 is now empty
        EventHudManager.syncMultiSquadNametags(
                harness.board,
                viewer,
                Map.of(viewer, 1, rival1, 2, rival2, 2),
                lookup
        );
        assertEquals(Set.of("Viewer"), harness.teamStates.get("ce_ally").entries, "Eliminated ally must be pruned");
        assertEquals(Set.of("RivalOne", "RivalTwo"), harness.teamStates.get("ce_s2").entries);
        assertTrue(harness.teamStates.get("ce_s3").entries.isEmpty(), "Emptied rival squad must be pruned");

        // Spectator cleanup via pruneAllNametagTeams clears everything
        EventHudManager.pruneAllNametagTeams(harness.board);
        assertTrue(harness.teamStates.get("ce_ally").entries.isEmpty());
        assertTrue(harness.teamStates.get("ce_s2").entries.isEmpty());
    }
}
