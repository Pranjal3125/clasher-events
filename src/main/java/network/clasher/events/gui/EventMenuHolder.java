package network.clasher.events.gui;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.jetbrains.annotations.NotNull;

/**
 * Secure InventoryHolder marker for all Clasher Events Admin & Player GUIs.
 */
public final class EventMenuHolder implements InventoryHolder {
    public enum ViewType {
        // Admin Control Center & Dedicated Sub-GUIs
        ADMIN_HUB,
        ADMIN_FFA_MODES,
        ADMIN_TEAM_DUEL,
        ADMIN_BRACKET_TOURNEY,
        ADMIN_FFA_TOURNEY,
        ADMIN_MATCH_CONTROLS,
        ADMIN_ARENAS_SETUP,
        ADMIN_ARENA_TP,
        ADMIN_ARENA_PICKER,
        ADMIN_SETTINGS,
        EVENT_MODIFIERS,
        COUNTDOWN,
        KIT_PICKER,

        // Player GUIs
        PLAYER_HUB,
        PARTY_MANAGER,
        MATCH_HISTORY,
        DUEL_QUEUE,
        FFA_SELECTOR,
        KIT_PREVIEW,
        KIT_EDITOR,
        KIT_EDITOR_SELECTOR,
        POST_DUEL_INV,
        SQUAD_MANAGER,
        BRACKET_VIEWER,
        KIT_VOTE,
        VOTE_PREDICTION,
        SPECTATE_FIGHTER,
        MODE_VOTE,
        LEADERBOARD
    }

    private final ViewType viewType;
    private Inventory inventory;

    public EventMenuHolder(ViewType viewType) {
        this.viewType = viewType;
    }

    public ViewType viewType() {
        return viewType;
    }

    public void setInventory(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }
}
