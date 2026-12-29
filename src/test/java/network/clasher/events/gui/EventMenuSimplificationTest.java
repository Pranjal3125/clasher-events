package network.clasher.events.gui;

import network.clasher.events.model.EventMode;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

final class EventMenuSimplificationTest {

    @Test
    void obsoletePlayerSubmenuViewTypesAreRemovedWhileCoreAndAdminViewsRemain() {
        Set<String> viewNames = Arrays.stream(EventMenuHolder.ViewType.values())
                .map(Enum::name)
                .collect(Collectors.toSet());

        // Removed redundant player submenus (R2)
        for (String removed : List.of("DUEL_QUEUE", "FFA_SELECTOR", "KIT_EDITOR_SELECTOR", "MATCH_HISTORY")) {
            assertFalse(viewNames.contains(removed), "Obsolete ViewType should be removed: " + removed);
        }

        // Retained player, shared, and admin ViewTypes
        for (String retained : List.of(
                "PLAYER_HUB", "LEADERBOARD", "PARTY_MANAGER", "KIT_EDITOR",
                "BRACKET_VIEWER", "SQUAD_MANAGER", "SPECTATE_FIGHTER",
                "MODE_VOTE", "KIT_VOTE", "VOTE_PREDICTION", "KIT_PREVIEW",
                "POST_DUEL_INV", "KIT_PICKER",
                "ADMIN_HUB", "ADMIN_FFA_MODES", "ADMIN_TEAM_DUEL",
                "ADMIN_BRACKET_TOURNEY", "ADMIN_FFA_TOURNEY", "ADMIN_MATCH_CONTROLS",
                "ADMIN_ARENAS_SETUP", "ADMIN_ARENA_TP", "ADMIN_ARENA_PICKER",
                "ADMIN_SETTINGS", "EVENT_MODIFIERS", "COUNTDOWN"
        )) {
            assertTrue(viewNames.contains(retained), "Expected ViewType missing: " + retained);
        }
    }

    @Test
    void playerHubCoreSlotsAreCollisionFreeAndExposeAllUnifiedActions() {
        Map<Integer, String> coreSlots = EventGui.playerHubCoreSlots();

        // All slot indices must fit cleanly inside the 54-slot inventory
        for (Integer slot : coreSlots.keySet()) {
            assertTrue(slot >= 0 && slot < 54, "Invalid PLAYER_HUB slot index: " + slot);
        }

        // All 8 kits mapped to "hub-kit-card" at slots 19..25 and 31
        List<Integer> expectedKitSlots = List.of(19, 20, 21, 22, 23, 24, 25, 31);
        assertEquals(EventMode.kitModes().size(), expectedKitSlots.size());
        for (int kitSlot : expectedKitSlots) {
            assertEquals("hub-kit-card", coreSlots.get(kitSlot), "Slot " + kitSlot + " must map to hub-kit-card");
        }
        long totalKitCardSlots = coreSlots.values().stream().filter("hub-kit-card"::equals).count();
        assertEquals(8, totalKitCardSlots);

        // Unified core action slots
        assertEquals("player-event-card", coreSlots.get(10));
        assertEquals("join-ffa-sword", coreSlots.get(12));
        assertEquals("join-ffa-crystal", coreSlots.get(13));
        assertEquals("open-party", coreSlots.get(14));
        assertEquals("open-leaderboard", coreSlots.get(16));
        assertEquals("player-tourney-card", coreSlots.get(38));
        assertEquals("queue-leave", coreSlots.get(40));
        assertEquals("player-help", coreSlots.get(42));
        assertEquals("close", coreSlots.get(49));
        assertEquals("open-admin", coreSlots.get(51));
    }

    @Test
    void leaderboardIncludesMergedMatchHistoryTab() {
        assertEquals(List.of("elo", "wins", "kills", "points", "history"), EventGui.leaderboardTabIds());
    }
}
