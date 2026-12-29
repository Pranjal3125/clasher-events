package network.clasher.events.gui;

import network.clasher.events.ClasherEventsPlugin;
import network.clasher.events.arena.ArenaManager;
import network.clasher.events.hook.EssentialsHook;
import network.clasher.events.kit.KitManager;
import network.clasher.events.match.EventManager;
import network.clasher.events.match.TournamentSquadManager;
import network.clasher.events.model.Arena;
import network.clasher.events.model.EventMode;
import network.clasher.events.model.EventModifier;
import network.clasher.events.util.FormatUtil;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Modular Executive Admin Control Center (v3.1.0):
 * Clean Main Hub divided into dedicated Sub-GUIs for FFA Events, Duels & Team Wars,
 * Bracket Tournaments (1v1/2v2/3v3/4v4), FFA Squads Tournaments (Solo/Duo/Trio/Squad),
 * Live Match Controls, Event Modifiers, Arenas & Setup, and Server/Essentials Settings.
 */
final class AdminGuiPanel {
    private final ClasherEventsPlugin plugin;
    private final ArenaManager arenas;
    private final EventManager events;
    private final KitManager kits;
    private final EventGui root;

    AdminGuiPanel(ClasherEventsPlugin plugin, ArenaManager arenas, EventManager events, KitManager kits, EventGui root) {
        this.plugin = plugin;
        this.arenas = arenas;
        this.events = events;
        this.kits = kits;
        this.root = root;
    }

    // -------------------------------------------------------------------------
    // 1. Main Admin Control Center Hub (45 slots)
    // -------------------------------------------------------------------------

    void openAdminHub(Player admin) {
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.ADMIN_HUB);
        Inventory inv = Bukkit.createInventory(holder, 45,
                FormatUtil.mm("<dark_gray><bold>Clasher Events</bold></dark_gray> <gray>│</gray> <gold><bold>Admin Hub</bold></gold>"));
        holder.setInventory(inv);
        root.fillDarkBorder(inv, 45);

        boolean active = events.isEventOpen() || events.isEventRunning();
        String modeSummary = active
                ? (events.eventMode() == EventMode.TOURNAMENT ? events.squads().formatLabel() + " Tournament" : events.eventMode().displayName())
                : "Idle (No Active Event)";
        int borderInt = (int) Math.round(events.currentBorderSize());
        EssentialsHook ess = plugin.essentialsHook();

        // Top Center: Live Event Dashboard (Slot 4)
        ItemStack statusBtn = root.button(
                active ? Material.NETHER_STAR : Material.BOOK,
                "<gold><bold>★ LIVE SERVER DASHBOARD ★</bold></gold>",
                List.of(
                        "<dark_gray>⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯</dark_gray>",
                        "<gray>Status:</gray> " + (events.isEventRunning() ? "<green><bold>LIVE COMBAT</bold></green>"
                                : (events.isEventOpen() ? "<yellow><bold>REGISTRATION (" + FormatUtil.formatDuration(events.countdownRemaining()) + ")</bold></yellow>"
                                : (events.isModeVoteOpen() ? "<aqua><bold>MODE VOTE (" + events.modeVoteRemaining() + "s)</bold></aqua>" : "<gray>Idle</gray>"))),
                        "<gray>Mode:</gray> <yellow>" + FormatUtil.escape(modeSummary) + "</yellow>",
                        "<gray>Arena / Kit:</gray> <white>" + FormatUtil.escape(events.selectedArena()) + "</white> <dark_gray>/</dark_gray> <aqua>" + FormatUtil.escape(events.selectedKit()) + "</aqua>",
                        "<gray>Players:</gray> <green>" + events.participants().size() + " joined</green> <dark_gray>│</dark_gray> <green>" + events.alive().size() + " alive</green>",
                        "<gray>Border:</gray> " + (borderInt > 0 ? "<red>" + borderInt + "x" + borderInt + "</red>" : "<gray>Inactive</gray>")
                                + (events.isPaused() ? " <yellow>[PAUSED]</yellow>" : ""),
                        "<gray>Modifiers:</gray> <light_purple>" + FormatUtil.escape(events.modifiersSummary()) + "</light_purple>",
                        "<gray>EssentialsX:</gray> " + (ess != null && ess.isDetected() ? "<green>Hooked ✔</green>" : "<gray>Not Installed</gray>"),
                        "<dark_gray>⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯</dark_gray>",
                        "<yellow>Click to print full status in chat</yellow>"
                ),
                "status",
                ""
        );
        if (active) EventGui.setGlint(statusBtn);
        inv.setItem(4, statusBtn);

        // Row 1 — Event Launch Sub-GUIs (Slots 10, 12, 14, 16)
        inv.setItem(10, root.button(
                Material.NETHERITE_SWORD,
                "<yellow><bold>⚔ FFA Events</bold></yellow>",
                List.of(
                        "<gray>Launch any classic Free-For-All event:</gray>",
                        "<white>• NethPot, Crystal Flat & Crystal Terrain</white>",
                        "<white>• Sword, Axe & Shield, Build UHC, UHC</white>",
                        "<white>• Diamond Pot, SMP & Random Kit</white>",
                        "",
                        "<green>▶ Click to open FFA Events GUI</green>"
                ),
                "admin-sub-ffa",
                ""
        ));

        inv.setItem(12, root.button(
                Material.RED_BANNER,
                "<aqua><bold>🛡 Duels & Team Wars</bold></aqua>",
                List.of(
                        "<gray>Launch multi-kit competitive formats:</gray>",
                        "<white>• Official 1v1 Duel (Any Kit)</white>",
                        "<white>• Team Wars — Red vs Blue (Any Kit)</white>",
                        "",
                        "<green>▶ Click to open Duels & Teams GUI</green>"
                ),
                "admin-sub-teamduel",
                ""
        ));

        ItemStack bracketBtn = root.button(
                Material.GOLDEN_HELMET,
                "<gold><bold>🏆 Bracket Tournament</bold></gold>",
                List.of(
                        "<gray>Single-elimination esports brackets:</gray>",
                        "<white>• <yellow>1v1</yellow>, <aqua>2v2</aqua>, <gold>3v3</gold>, <light_purple>4v4</light_purple> formats</white>",
                        "<white>• Up-Next Queue, Bo3 Finals & Parallel</white>",
                        "<white>• Squad Shuffle, Lock, Disband & Kit Vote</white>",
                        "",
                        "<green>▶ Click to open Bracket Tournament GUI</green>"
                ),
                "admin-sub-bracket-tourney",
                ""
        );
        if (active && events.eventMode() == EventMode.TOURNAMENT && events.squads().isBracketStyle()) EventGui.setGlint(bracketBtn);
        inv.setItem(14, bracketBtn);

        ItemStack ffaTourneyBtn = root.button(
                Material.TOTEM_OF_UNDYING,
                "<light_purple><bold>🔥 FFA Squads Tournament</bold></light_purple>",
                List.of(
                        "<gray>Battle Royale Squads in ONE arena:</gray>",
                        "<white>• <yellow>Solo</yellow>, <aqua>Duo (2s)</aqua>, <gold>Trio (3s)</gold>, <light_purple>Squad (4s)</light_purple></white>",
                        "<white>• Friendly-fire OFF + Green [ALLY] tags</white>",
                        "<white>• Dynamic border + 1st/2nd/3rd Podium</white>",
                        "",
                        "<green>▶ Click to open FFA Tournament GUI</green>"
                ),
                "admin-sub-ffa-tourney",
                ""
        );
        if (active && events.eventMode() == EventMode.TOURNAMENT && events.squads().isFfaStyle()) EventGui.setGlint(ffaTourneyBtn);
        inv.setItem(16, ffaTourneyBtn);

        // Center Spotlight — Dedicated Arena & Hub Teleporter Sub-GUI (Slot 22)
        inv.setItem(22, root.button(
                Material.ENDER_PEARL,
                "<aqua><bold>📍 Arena & Hub Teleporter</bold></aqua>",
                List.of(
                        "<gray>Dedicated 1-click Teleporter GUI:</gray>",
                        "<white>• Main Lobby, Tournament Hall & Winner Podium</white>",
                        "<white>• Browse all Main/FFA & 1v1 Duel Maps</white>",
                        "<white>• Left: Floor │ Right: Spectator │ Shift: Skybox</white>",
                        "",
                        "<green>▶ Click to open Teleporter GUI</green>"
                ),
                "admin-sub-tp",
                ""
        ));

        // Row 3 — Management & Utility Sub-GUIs (Slots 28, 30, 32, 34)
        ItemStack controlsBtn = root.button(
                Material.COMPARATOR,
                "<green><bold>🎮 Live Match Controls</bold></green>",
                List.of(
                        "<gray>Control running & open events:</gray>",
                        "<white>• Start Now, Skip Timer, Countdown</white>",
                        "<white>• Pause / Resume, Stop, Mode Vote</white>",
                        "<white>• Host Auto-Cam & Live Spectate</white>",
                        "",
                        "<green>▶ Click to open Match Controls GUI</green>"
                ),
                "admin-sub-controls",
                ""
        );
        if (active) EventGui.setGlint(controlsBtn);
        inv.setItem(28, controlsBtn);

        ItemStack modBtn = root.button(
                Material.BREWING_STAND,
                "<light_purple><bold>⚡ Event Modifiers</bold></light_purple>",
                List.of(
                        "<gray>Active:</gray> <yellow>" + FormatUtil.escape(events.modifiersSummary()) + "</yellow>",
                        "<white>• Double HP, Vampire, Low Gravity</white>",
                        "<white>• Speed Chaos, No Pearls, One-Hit Bow</white>",
                        "",
                        "<green>▶ Click to open Modifiers GUI</green>"
                ),
                "open-modifiers",
                ""
        );
        if (!events.activeModifiers().isEmpty()) EventGui.setGlint(modBtn);
        inv.setItem(30, modBtn);

        inv.setItem(32, root.button(
                Material.GRASS_BLOCK,
                "<green><bold>🌍 Arenas & Setup</bold></green>",
                List.of(
                        "<gray>Manage hubs & all <gold>" + arenas.arenaIds().size() + "</gold> pro arenas:</gray>",
                        "<white>• " + arenas.mainArenaIds().size() + " Main/FFA + " + arenas.duelArenaIds().size() + " Dedicated 1v1 Duels</white>",
                        "<white>• Refresh All, Hubs Only, or Arenas Only</white>",
                        "<white>• Teleport, Reset & Lock Custom Builds</white>",
                        "",
                        "<green>▶ Click to open Arenas & Setup GUI</green>"
                ),
                "admin-sub-arenas",
                ""
        ));

        inv.setItem(34, root.button(
                Material.REDSTONE,
                "<aqua><bold>⚙ Server & Essentials</bold></aqua>",
                List.of(
                        "<gray>Plugin & EssentialsX integration:</gray>",
                        "<white>• Auto-Scheduler & Dedicated Mode</white>",
                        "<white>• EssentialsX Spawn / Tab / Shield</white>",
                        "<white>• Refresh Kits & Full Config Reload</white>",
                        "",
                        "<green>▶ Click to open Settings GUI</green>"
                ),
                "admin-sub-settings",
                ""
        ));

        // Bottom Bar — Quick Actions (Slots 38, 40, 42)
        inv.setItem(38, root.button(
                Material.BELL,
                "<aqua><bold>🗳 Quick Mode Vote</bold></aqua>",
                List.of("<gray>Let players vote for the next mode right now!</gray>"),
                "start-mode-vote",
                ""
        ));
        inv.setItem(40, root.button(Material.DARK_OAK_DOOR, "<red><bold>✖ Close Panel</bold></red>", List.of(), "close", ""));
        ItemStack stopBtn = root.button(
                Material.BARRIER,
                "<red><bold>🛑 Quick Stop Event</bold></red>",
                List.of(active ? "<gray>Stop the active event & restore players.</gray>" : "<dark_gray>No event currently running.</dark_gray>"),
                "stop",
                ""
        );
        if (active) EventGui.setGlint(stopBtn);
        inv.setItem(42, stopBtn);

        admin.openInventory(inv);
    }

    // -------------------------------------------------------------------------
    // 2. FFA Events Sub-GUI (45 slots)
    // -------------------------------------------------------------------------

    void openFfaModesGui(Player admin) {
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.ADMIN_FFA_MODES);
        Inventory inv = Bukkit.createInventory(holder, 45,
                FormatUtil.mm("<dark_gray><bold>Admin</bold></dark_gray> <gray>│</gray> <yellow><bold>⚔ FFA Events</bold></yellow>"));
        holder.setInventory(inv);
        root.fillDarkBorder(inv, 45);

        inv.setItem(4, root.button(
                Material.NETHERITE_SWORD,
                "<yellow><bold>FFA Event Modes</bold></yellow>",
                List.of(
                        "<gray>Every FFA mode rotates across <gold>3 Pro Arenas</gold>,</gray>",
                        "<gray>with shrinking combat border & block rollback!</gray>",
                        "",
                        "<green>Left-Click:</green> <white>Launch (Auto-Rotate Map)</white>",
                        "<gold>Shift-Click:</gold> <white>Pick Specific Map Variant</white>",
                        "<aqua>Right-Click:</aqua> <white>Preview Mode Kit</white>"
                ),
                "noop",
                ""
        ));

        EventMode[] row1 = {
                EventMode.NETHPOT, EventMode.CRYSTAL, EventMode.CRYSTAL_FFA,
                EventMode.SWORD, EventMode.AXE_SHIELD, EventMode.BUILD_UHC, EventMode.DIAMOND_POT
        };
        for (int i = 0; i < row1.length; i++) {
            inv.setItem(10 + i, buildFfaModeCard(row1[i]));
        }
        EventMode[] row2 = {EventMode.UHC, EventMode.SMP, EventMode.RANDOM_KIT};
        int[] row2Slots = {20, 22, 24};
        for (int i = 0; i < row2.length; i++) {
            inv.setItem(row2Slots[i], buildFfaModeCard(row2[i]));
        }

        inv.setItem(38, root.button(Material.CLOCK, "<yellow><bold>⏱ Set Countdown</bold></yellow>",
                List.of("<gray>Current default:</gray> <gold>" + plugin.getConfig().getInt("default-registration-seconds", 120) + "s</gold>"),
                "countdown", ""));
        inv.setItem(40, root.button(Material.ARROW, "<yellow><bold>← Back to Admin Hub</bold></yellow>", List.of(), "open-admin", ""));
        inv.setItem(42, root.button(Material.BELL, "<aqua><bold>🗳 Open Mode Vote</bold></aqua>",
                List.of("<gray>Let players vote for their favorite mode!</gray>"), "start-mode-vote", ""));
        admin.openInventory(inv);
    }

    private ItemStack buildFfaModeCard(EventMode mode) {
        boolean destructible = mode == EventMode.BUILD_UHC || mode == EventMode.CRYSTAL
                || mode == EventMode.CRYSTAL_FFA || mode == EventMode.UHC || mode == EventMode.SMP;
        List<String> pool = mode.defaultArenaId() != null ? arenas.mainArenasForGroup(mode.defaultArenaId()) : List.of();
        String desc = switch (mode) {
            case CRYSTAL_FFA -> "<light_purple>15-block deep diggable ground → Bedrock!</light_purple>";
            case CRYSTAL -> "<gray>Flat blast-proof Crystal PvP arenas</gray>";
            case RANDOM_KIT -> "<gray>Picks a random arena & matching kit!</gray>";
            default -> "<gray>Arena Pool:</gray> <white>" + Math.max(1, pool.size()) + " Pro Maps (Auto-Rotate)</white>";
        };
        List<String> lore = new ArrayList<>();
        lore.add(desc);
        if (!pool.isEmpty()) {
            for (String aid : pool) {
                Arena a = arenas.get(aid);
                if (a != null) lore.add("  <dark_gray>• </dark_gray><gray>" + FormatUtil.escape(a.displayName()) + "</gray>");
            }
        }
        lore.add("<gray>Kit:</gray> <aqua>" + (mode.defaultKitId() == null ? "Random" : mode.defaultKitId()) + "</aqua>");
        lore.add("<gray>Blocks:</gray> " + (destructible ? "<yellow>Destructible + Auto-Rollback</yellow>" : "<green>Protected Arena</green>"));
        lore.add("");
        lore.add("<green>▶ Left-Click: Launch (Random Map)</green>");
        if (pool.size() > 1) {
            lore.add("<gold>▶ Shift-Click: Choose Specific Map</gold>");
        }
        if (mode.defaultKitId() != null) {
            lore.add("<aqua>▶ Right-Click: Preview Kit</aqua>");
        }
        return root.button(mode.icon(), "<yellow><bold>" + mode.displayName() + "</bold></yellow>", lore, "create-ffa", mode.id());
    }

    void openArenaVariantPicker(Player admin, EventMode mode) {
        List<String> pool = mode.defaultArenaId() != null ? arenas.mainArenasForGroup(mode.defaultArenaId()) : List.of();
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.ADMIN_ARENA_PICKER);
        Inventory inv = Bukkit.createInventory(holder, 27,
                FormatUtil.mm("<dark_gray>Pick Map:</dark_gray> <gold><bold>" + mode.displayName() + "</bold></gold>"));
        holder.setInventory(inv);
        root.fillDarkBorder(inv, 27);

        inv.setItem(10, root.button(
                Material.NETHER_STAR,
                "<gold><bold>🎲 Random Map (Auto-Rotate)</bold></gold>",
                List.of(
                        "<gray>Automatically picks a fresh map from</gray>",
                        "<gray>all <yellow>" + pool.size() + "</yellow> " + mode.displayName() + " arenas!</gray>",
                        "",
                        "<green>▶ Click to Launch</green>"
                ),
                "create-exact",
                mode.id() + ":"
        ));

        int[] mapSlots = {12, 14, 16};
        for (int i = 0; i < pool.size() && i < mapSlots.length; i++) {
            String aid = pool.get(i);
            Arena a = arenas.get(aid);
            if (a == null) continue;
            inv.setItem(mapSlots[i], root.button(
                    mode.icon(),
                    "<yellow><bold>" + FormatUtil.escape(a.displayName()) + "</bold></yellow>",
                    List.of(
                            "<gray>Arena ID:</gray> <white>" + FormatUtil.escape(aid) + "</white>",
                            "<gray>Combat Floor:</gray> <aqua>" + ((int) a.playableRadius() * 2) + "x" + ((int) a.playableRadius() * 2) + " (0 Holes)</aqua>",
                            "",
                            "<green>▶ Click to Launch on this Map!</green>"
                    ),
                    "create-exact",
                    mode.id() + ":" + aid
            ));
        }

        inv.setItem(22, root.button(Material.ARROW, "<yellow><bold>← Back to FFA Modes</bold></yellow>", List.of(), "admin-sub-ffa", ""));
        admin.openInventory(inv);
    }

    // -------------------------------------------------------------------------
    // 3. Duels & Team Wars Sub-GUI (36 slots)
    // -------------------------------------------------------------------------

    void openTeamDuelGui(Player admin) {
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.ADMIN_TEAM_DUEL);
        Inventory inv = Bukkit.createInventory(holder, 36,
                FormatUtil.mm("<dark_gray><bold>Admin</bold></dark_gray> <gray>│</gray> <aqua><bold>🛡 Duels & Team Wars</bold></aqua>"));
        holder.setInventory(inv);
        root.fillDarkBorder(inv, 36);

        inv.setItem(11, root.button(
                Material.IRON_SWORD,
                "<yellow><bold>⚔ Official 1v1 Duel</bold></yellow>",
                List.of(
                        "<gray>Dedicated 1v1 Duel Event for 2 players.</gray>",
                        "<gray>Runs inside the dedicated 1v1 Duel Arena</gray>",
                        "<gray>with shrinking combat border & Elo!</gray>",
                        "",
                        "<green>▶ Click to pick Kit & Launch</green>"
                ),
                "pick-admin-kit",
                EventMode.DUEL.id()
        ));

        inv.setItem(15, root.button(
                Material.RED_BANNER,
                "<red><bold>🚩 Official Team Wars</bold></red>",
                List.of(
                        "<gray>Massive <red>RED TEAM</red> vs <blue>BLUE TEAM</blue> war!</gray>",
                        "<gray>Auto-balanced teams, friendly-fire OFF,</gray>",
                        "<gray>team chat (@msg) & dynamic shrinking border!</gray>",
                        "",
                        "<green>▶ Click to pick Kit & Launch</green>"
                ),
                "pick-admin-kit",
                EventMode.TEAM_WARS.id()
        ));

        inv.setItem(31, root.button(Material.ARROW, "<yellow><bold>← Back to Admin Hub</bold></yellow>", List.of(), "open-admin", ""));
        admin.openInventory(inv);
    }

    // -------------------------------------------------------------------------
    // 4. Bracket Tournament Sub-GUI (1v1 / 2v2 / 3v3 / 4v4 — 54 slots)
    // -------------------------------------------------------------------------

    void openBracketTourneyGui(Player admin) {
        TournamentSquadManager sqMgr = events.squads();
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.ADMIN_BRACKET_TOURNEY);
        Inventory inv = Bukkit.createInventory(holder, 54,
                FormatUtil.mm("<dark_gray><bold>Admin</bold></dark_gray> <gray>│</gray> <gold><bold>🏆 Bracket Tournament</bold></gold>"));
        holder.setInventory(inv);
        root.fillDarkBorder(inv, 54);

        boolean activeBracket = events.eventMode() == EventMode.TOURNAMENT
                && (events.isEventOpen() || events.isEventRunning())
                && sqMgr.isBracketStyle();

        // Top Center Info
        inv.setItem(4, root.button(
                Material.GOLDEN_HELMET,
                "<gold><bold>🏆 Bracket Tournament Control</bold></gold>",
                List.of(
                        "<gray>Format:</gray> " + (activeBracket ? "<yellow><bold>" + sqMgr.formatLabel() + " Bracket</bold></yellow>" : "<gray>Select 1v1 / 2v2 / 3v3 / 4v4 below</gray>"),
                        "<gray>Squads:</gray> <green>" + sqMgr.allTeams().size() + "</green> <gray>(" + sqMgr.readyTeamCount() + " full)</gray>",
                        "<gray>Finals:</gray> <gold>" + (sqMgr.isBo3Finals() ? "Best-of-3" : "Best-of-1") + "</gold> <dark_gray>│</dark_gray> <gray>Parallel:</gray> " + (sqMgr.isParallelRounds() ? "<aqua>ON</aqua>" : "<yellow>OFF</yellow>"),
                        "<gray>Up-Next Queue:</gray> <green>Shown on Scoreboard, Chat & Bracket GUI</green>"
                ),
                "noop",
                ""
        ));

        // Row 1 (Slots 10, 12, 14, 16): Launch New 1v1 / 2v2 / 3v3 / 4v4 Bracket Tournament!
        inv.setItem(10, root.button(Material.IRON_SWORD, "<yellow><bold>1v1 Solo Bracket</bold></yellow>", List.of(
                "<gray>Solo single-elimination bracket</gray>",
                "<gray>Arena:</gray> <aqua>Dedicated 1v1 Duel Arena</aqua>",
                "", "<green>▶ Click to pick Kit & Open</green>"
        ), "pick-tourney-kit", "BRACKET:1"));

        inv.setItem(12, root.button(Material.DIAMOND_SWORD, "<aqua><bold>2v2 Duo Bracket</bold></aqua>", List.of(
                "<gray>Teams of 2 • Timed Squad Invites</gray>",
                "<gray>Arena:</gray> <aqua>Grand Main Arena</aqua>",
                "", "<green>▶ Click to pick Kit & Open</green>"
        ), "pick-tourney-kit", "BRACKET:2"));

        inv.setItem(14, root.button(Material.NETHERITE_SWORD, "<gold><bold>3v3 Trio Bracket</bold></gold>", List.of(
                "<gray>Teams of 3 • Timed Squad Invites</gray>",
                "<gray>Arena:</gray> <aqua>Grand Main Arena</aqua>",
                "", "<green>▶ Click to pick Kit & Open</green>"
        ), "pick-tourney-kit", "BRACKET:3"));

        inv.setItem(16, root.button(Material.GOLDEN_HELMET, "<light_purple><bold>4v4 Squad Bracket</bold></light_purple>", List.of(
                "<gray>Teams of 4 • Timed Squad Invites</gray>",
                "<gray>Arena:</gray> <aqua>Grand Main Arena</aqua>",
                "", "<green>▶ Click to pick Kit & Open</green>"
        ), "pick-tourney-kit", "BRACKET:4"));

        // Row 2 (Slots 19..25): Live Bracket & Squad Controls
        boolean autoFill = plugin.getConfig().getBoolean("tournament.auto-fill-solos", true);
        inv.setItem(19, root.button(Material.ENDER_EYE, "<aqua><bold>🔀 Auto-Shuffle Squads</bold></aqua>",
                List.of("<gray>Randomly packs all registered players</gray>", "<gray>into balanced squads.</gray>"), "tourney-shuffle", "bracket"));
        inv.setItem(20, root.button(sqMgr.isInvitesLocked() ? Material.REDSTONE_TORCH : Material.LEVER,
                sqMgr.isInvitesLocked() ? "<red><bold>🔒 Squads: LOCKED</bold></red>" : "<green><bold>🔓 Squads: UNLOCKED</bold></green>",
                List.of("<gray>Toggle player squad invites/leaves.</gray>"), "tourney-toggle-lock", "bracket"));
        inv.setItem(21, root.button(Material.GOLDEN_APPLE,
                "<gold><bold>Finals: " + (sqMgr.isBo3Finals() ? "Best-of-3" : "Best-of-1") + "</bold></gold>",
                List.of("<gray>Toggle Bo3 vs Bo1 Grand Finals.</gray>"), "tourney-toggle-bo3", "bracket"));
        inv.setItem(22, root.button(Material.POWERED_RAIL,
                sqMgr.isParallelRounds() ? "<aqua><bold>⚡ Parallel: ON</bold></aqua>" : "<yellow><bold>⚡ Parallel: OFF</bold></yellow>",
                List.of("<gray>Run early rounds simultaneously</gray>", "<gray>across multiple arenas.</gray>"), "tourney-toggle-parallel", "bracket"));
        inv.setItem(23, root.button(autoFill ? Material.LIME_DYE : Material.GRAY_DYE,
                autoFill ? "<green><bold>Auto-Fill Solos: ON</bold></green>" : "<yellow><bold>Auto-Fill Solos: OFF</bold></yellow>",
                List.of("<gray>Auto-pair solo players when match starts.</gray>"), "tourney-toggle-autofill", "bracket"));
        inv.setItem(24, root.button(Material.BELL, "<yellow><bold>🗳 Start Kit Vote (30s)</bold></yellow>",
                List.of("<gray>Let registered players vote for the kit!</gray>"), "tourney-kitvote", ""));
        inv.setItem(25, root.button(Material.LIME_CONCRETE, "<green><bold>▶ Start Bracket Now</bold></green>",
                List.of("<gray>Start Round 1 immediately!</gray>"), "tourney-start-now", ""));

        // Row 3–4 (Slots 28..43): Registered Squads (Click to disband during registration)
        populateAdminSquadRoster(inv, activeBracket, "bracket", 28, 44);

        inv.setItem(47, root.button(Material.FILLED_MAP, "<aqua><bold>📋 Open Live Bracket & Queue</bold></aqua>",
                List.of("<gray>Inspect Live Fight, Up Next & all squads.</gray>"), "open-bracket", ""));
        inv.setItem(49, root.button(Material.ARROW, "<yellow><bold>← Back to Admin Hub</bold></yellow>", List.of(), "open-admin", ""));
        inv.setItem(51, root.button(Material.TOTEM_OF_UNDYING, "<light_purple><bold>🔥 Switch to FFA Tournament</bold></light_purple>",
                List.of("<gray>Open Solo / Duo / Trio / Squad FFA Tournament GUI</gray>"), "admin-sub-ffa-tourney", ""));
        admin.openInventory(inv);
    }

    // -------------------------------------------------------------------------
    // 5. FFA Squads Tournament Sub-GUI (Solo / Duo / Trio / Squad — 54 slots)
    // -------------------------------------------------------------------------

    void openFfaTourneyGui(Player admin) {
        TournamentSquadManager sqMgr = events.squads();
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.ADMIN_FFA_TOURNEY);
        Inventory inv = Bukkit.createInventory(holder, 54,
                FormatUtil.mm("<dark_gray><bold>Admin</bold></dark_gray> <gray>│</gray> <light_purple><bold>🔥 FFA Tournament</bold></light_purple>"));
        holder.setInventory(inv);
        root.fillDarkBorder(inv, 54);

        boolean activeFfa = events.eventMode() == EventMode.TOURNAMENT
                && (events.isEventOpen() || events.isEventRunning())
                && sqMgr.isFfaStyle();

        inv.setItem(4, root.button(
                Material.TOTEM_OF_UNDYING,
                "<light_purple><bold>🔥 FFA Squads Tournament</bold></light_purple>",
                List.of(
                        "<gray>All squads drop into ONE grand arena together!</gray>",
                        "<gray>Squadmates spawn together with friendly-fire OFF,</gray>",
                        "<gray>green <green>[ALLY]</green> nametags & shrinking combat border!</gray>",
                        "",
                        "<gray>Active:</gray> " + (activeFfa ? "<green><bold>" + sqMgr.formatLabel() + " (" + sqMgr.allTeams().size() + " squads)</bold></green>" : "<gray>Select Solo / Duo / Trio / Squad below</gray>")
                ),
                "noop",
                ""
        ));

        // Row 1 (Slots 10, 12, 14, 16): Launch Solo / Duo / Trio / Squad FFA Tournament!
        inv.setItem(10, root.button(Material.IRON_SWORD, "<yellow><bold>⚔ Solo FFA Tournament</bold></yellow>", List.of(
                "<gray>Format:</gray> <white>Solo Battle Royale Tournament (1s)</white>",
                "<gray>Arena:</gray> <aqua>Grand Main Arena (Any Kit)</aqua>",
                "<gray>Podium:</gray> <gold>1st / 2nd / 3rd Place Celebration</gold>",
                "", "<green>▶ Click to pick Kit & Open</green>"
        ), "pick-tourney-kit", "FFA:1"));

        inv.setItem(12, root.button(Material.DIAMOND_SWORD, "<aqua><bold>👥 Duo FFA Tournament</bold></aqua>", List.of(
                "<gray>Format:</gray> <white>2-Player Squads Battle Royale (2v2v2...)</white>",
                "<gray>Squads:</gray> <gold>Form Duos via /event squad or Auto-Fill</gold>",
                "<gray>Protection:</gray> <green>Friendly-Fire OFF + [ALLY] tags</green>",
                "", "<green>▶ Click to pick Kit & Open</green>"
        ), "pick-tourney-kit", "FFA:2"));

        inv.setItem(14, root.button(Material.NETHERITE_SWORD, "<gold><bold>🔱 Trio FFA Tournament</bold></gold>", List.of(
                "<gray>Format:</gray> <white>3-Player Squads Battle Royale (3v3v3...)</white>",
                "<gray>Squads:</gray> <gold>Form Trios via /event squad or Auto-Fill</gold>",
                "<gray>Protection:</gray> <green>Friendly-Fire OFF + [ALLY] tags</green>",
                "", "<green>▶ Click to pick Kit & Open</green>"
        ), "pick-tourney-kit", "FFA:3"));

        inv.setItem(16, root.button(Material.GOLDEN_HELMET, "<light_purple><bold>🛡 Squad FFA Tournament</bold></light_purple>", List.of(
                "<gray>Format:</gray> <white>4-Player Squads Battle Royale (4v4v4...)</white>",
                "<gray>Squads:</gray> <gold>Form Squads via /event squad or Auto-Fill</gold>",
                "<gray>Protection:</gray> <green>Friendly-Fire OFF + [ALLY] tags</green>",
                "", "<green>▶ Click to pick Kit & Open</green>"
        ), "pick-tourney-kit", "FFA:4"));

        // Row 2 (Slots 20..24): Live FFA Tournament Controls
        boolean autoFill = plugin.getConfig().getBoolean("tournament.auto-fill-solos", true);
        inv.setItem(20, root.button(Material.ENDER_EYE, "<aqua><bold>🔀 Auto-Shuffle Squads</bold></aqua>",
                List.of("<gray>Randomly packs all registered players</gray>", "<gray>into even Duo/Trio/Squad teams!</gray>"), "tourney-shuffle", "ffa"));
        inv.setItem(21, root.button(sqMgr.isInvitesLocked() ? Material.REDSTONE_TORCH : Material.LEVER,
                sqMgr.isInvitesLocked() ? "<red><bold>🔒 Squads: LOCKED</bold></red>" : "<green><bold>🔓 Squads: UNLOCKED</bold></green>",
                List.of("<gray>Toggle player squad invites/leaves.</gray>"), "tourney-toggle-lock", "ffa"));
        inv.setItem(22, root.button(autoFill ? Material.LIME_DYE : Material.GRAY_DYE,
                autoFill ? "<green><bold>Auto-Fill Solos: ON</bold></green>" : "<yellow><bold>Auto-Fill Solos: OFF</bold></yellow>",
                List.of("<gray>Auto-pair solo players into full squads</gray>", "<gray>without splitting existing friends!</gray>"), "tourney-toggle-autofill", "ffa"));
        inv.setItem(23, root.button(Material.BELL, "<yellow><bold>🗳 Start Kit Vote (30s)</bold></yellow>",
                List.of("<gray>Let registered players vote for the kit!</gray>"), "tourney-kitvote", ""));
        inv.setItem(24, root.button(Material.LIME_CONCRETE, "<green><bold>▶ Start FFA Tournament Now</bold></green>",
                List.of("<gray>Drop all squads into the arena now!</gray>"), "tourney-start-now", ""));

        // Row 3–4 (Slots 28..43): Registered Squads
        populateAdminSquadRoster(inv, activeFfa, "ffa", 28, 44);

        inv.setItem(47, root.button(Material.FILLED_MAP, "<aqua><bold>📋 Live Squads & Standings</bold></aqua>",
                List.of("<gray>View all alive & eliminated squads.</gray>"), "open-bracket", ""));
        inv.setItem(49, root.button(Material.ARROW, "<yellow><bold>← Back to Admin Hub</bold></yellow>", List.of(), "open-admin", ""));
        inv.setItem(51, root.button(Material.GOLDEN_HELMET, "<gold><bold>🏆 Switch to Bracket Tourney</bold></gold>",
                List.of("<gray>Open 1v1 / 2v2 / 3v3 / 4v4 Bracket GUI</gray>"), "admin-sub-bracket-tourney", ""));
        admin.openInventory(inv);
    }

    private void populateAdminSquadRoster(Inventory inv, boolean showSquads, String returnTab, int startSlot, int maxExclusive) {
        TournamentSquadManager sqMgr = events.squads();
        List<TournamentSquadManager.TournamentTeam> allTeams = sqMgr.allTeams();
        if (!showSquads || allTeams.isEmpty()) {
            inv.setItem(31, root.button(
                    Material.PAPER,
                    "<gray>No Active " + (returnTab.equals("ffa") ? "FFA" : "Bracket") + " Tournament</gray>",
                    List.of("<yellow>Pick a format card on Row 1 above to open registration!</yellow>"),
                    "noop",
                    ""
            ));
            return;
        }
        boolean hasOverflow = allTeams.size() > 14;
        int renderLimit = hasOverflow ? 13 : allTeams.size();
        int slot = startSlot;
        for (int i = 0; i < renderLimit; i++) {
            TournamentSquadManager.TournamentTeam team = allTeams.get(i);
            slot = EventGui.nextInteriorSlot(slot, maxExclusive);
            if (slot < 0) break;
            List<String> lore = new ArrayList<>();
            lore.add("<gray>Size:</gray> <yellow>" + team.size() + "/" + sqMgr.teamSize() + "</yellow>"
                    + (team.isEliminated() ? " <red>[ELIMINATED]</red>" : " <green>[ACTIVE]</green>"));
            for (UUID m : team.members()) {
                lore.add("  <white>• " + FormatUtil.escape(EventGui.safeName(m)) + "</white>");
            }
            boolean canDisband = events.isEventOpen() && team.size() > 1;
            if (canDisband) {
                lore.add("");
                lore.add("<red>Click to Disband Squad</red>");
            }
            inv.setItem(slot++, root.button(
                    team.isEliminated() ? Material.RED_BANNER : (team.size() >= sqMgr.teamSize() ? Material.LIME_BANNER : Material.YELLOW_BANNER),
                    "<gold>#" + team.id() + "</gold> <yellow><bold>" + FormatUtil.escape(team.name()) + "</bold></yellow>",
                    lore,
                    canDisband ? "tourney-disband" : "noop",
                    returnTab + ":" + team.id()
            ));
        }
        if (hasOverflow) {
            int moreCount = allTeams.size() - 13;
            inv.setItem(43, root.button(
                    Material.PAPER,
                    "<yellow><bold>+" + moreCount + " more squads</bold></yellow>",
                    List.of(
                            "<gray>Showing 13 of <gold>" + allTeams.size() + "</gold> registered squads.</gray>",
                            "<gray>+" + moreCount + " more squads — use <yellow>/ce tournament teams</yellow></gray>",
                            "<gray>or <yellow>/event bracket</yellow> to inspect all teams!</gray>",
                            "",
                            "<aqua>▶ Click to open Live Bracket & Squads</aqua>"
                    ),
                    "open-bracket",
                    ""
            ));
        }
    }

    // -------------------------------------------------------------------------
    // 6. Tournament & Mode Kit Pickers (36 slots)
    // -------------------------------------------------------------------------

    void openTournamentKitPicker(Player admin, int teamSize, TournamentSquadManager.TournamentStyle style) {
        int clamped = Math.max(1, Math.min(4, teamSize));
        boolean isFfa = style == TournamentSquadManager.TournamentStyle.FFA;
        String fmt = isFfa
                ? switch (clamped) { case 2 -> "Duo FFA"; case 3 -> "Trio FFA"; case 4 -> "Squad FFA"; default -> "Solo FFA"; }
                : clamped + "v" + clamped + " Bracket";
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.KIT_PICKER);
        Inventory inv = Bukkit.createInventory(holder, 36,
                FormatUtil.mm("<dark_gray>" + fmt + ":</dark_gray> <gold><bold>Pick Kit</bold></gold>"));
        holder.setInventory(inv);
        root.fillDarkBorder(inv, 36);

        int[] slots = {10, 11, 12, 13, 14, 15, 16, 21, 23};
        List<EventMode> kitModes = new ArrayList<>(EventMode.kitModes());
        kitModes.add(EventMode.CRYSTAL_FFA);
        for (int i = 0; i < kitModes.size() && i < slots.length; i++) {
            EventMode km = kitModes.get(i);
            String arenaLabel = km == EventMode.CRYSTAL_FFA
                    ? "Deep Bedrock Crystal Pit"
                    : (!isFfa && clamped == 1 ? "Dedicated 1v1 Duel Arena" : "Grand Main Arena");
            inv.setItem(slots[i], root.button(
                    km.icon(),
                    "<yellow><bold>" + km.displayName() + "</bold></yellow>",
                    List.of(
                            "<gray>Format:</gray> <gold>" + fmt + " Tournament</gold>",
                            "<gray>Kit:</gray> <white>" + km.defaultKitId() + "</white>",
                            "<gray>Arena:</gray> <aqua>" + arenaLabel + "</aqua>",
                            "",
                            "<green>▶ Click to open registration!</green>"
                    ),
                    "create-tourney",
                    style.name() + ":" + clamped + ":" + km.id()
            ));
        }
        inv.setItem(31, root.button(Material.ARROW, "<yellow><bold>← Back</bold></yellow>",
                List.of("<gray>Return to " + (isFfa ? "FFA" : "Bracket") + " Tournament GUI</gray>"),
                isFfa ? "admin-sub-ffa-tourney" : "admin-sub-bracket-tourney", ""));
        admin.openInventory(inv);
    }

    void openAdminKitPicker(Player admin, EventMode parentMode) {
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.KIT_PICKER);
        Inventory inv = Bukkit.createInventory(holder, 36,
                FormatUtil.mm("<dark_gray>Pick Kit:</dark_gray> <gold><bold>" + parentMode.displayName() + "</bold></gold>"));
        holder.setInventory(inv);
        root.fillDarkBorder(inv, 36);

        int[] slots = {10, 11, 12, 13, 14, 15, 16, 21, 23};
        List<EventMode> kitModes = new ArrayList<>(EventMode.kitModes());
        kitModes.add(EventMode.CRYSTAL_FFA);
        for (int i = 0; i < kitModes.size() && i < slots.length; i++) {
            EventMode km = kitModes.get(i);
            inv.setItem(slots[i], root.button(
                    km.icon(),
                    "<yellow><bold>" + km.displayName() + "</bold></yellow>",
                    List.of(
                            "<gray>Format:</gray> <aqua>" + parentMode.displayName() + "</aqua>",
                            "<gray>Kit & Arena:</gray> <white>" + km.id() + "</white>",
                            "",
                            "<green>▶ Click to open registration!</green>"
                    ),
                    "create-with-kit",
                    parentMode.id() + ":" + km.id()
            ));
        }
        inv.setItem(31, root.button(Material.ARROW, "<yellow><bold>← Back</bold></yellow>",
                List.of("<gray>Return to Duels & Team Wars</gray>"), "admin-sub-teamduel", ""));
        admin.openInventory(inv);
    }

    // -------------------------------------------------------------------------
    // 7. Live Match Controls Sub-GUI (36 slots)
    // -------------------------------------------------------------------------

    void openMatchControlsGui(Player admin) {
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.ADMIN_MATCH_CONTROLS);
        Inventory inv = Bukkit.createInventory(holder, 36,
                FormatUtil.mm("<dark_gray><bold>Admin</bold></dark_gray> <gray>│</gray> <green><bold>🎮 Match Controls</bold></green>"));
        holder.setInventory(inv);
        root.fillDarkBorder(inv, 36);

        inv.setItem(10, root.button(Material.LIME_CONCRETE, "<green><bold>▶ Start Event Now</bold></green>",
                List.of("<gray>Start registration immediately without waiting.</gray>"), "start-now", ""));
        inv.setItem(11, root.button(Material.FEATHER, "<aqua><bold>⏩ Skip Timer (5s)</bold></aqua>",
                List.of("<gray>Jump registration countdown to 5 seconds</gray>", "<gray>(or tally active mode vote now).</gray>"), "skip-timer", ""));
        inv.setItem(12, root.button(Material.CLOCK, "<yellow><bold>⏱ Set Countdown</bold></yellow>",
                List.of("<gray>Choose 1 / 2 / 3 / 5 / 10 min registration.</gray>"), "countdown", ""));
        inv.setItem(13, root.button(
                events.isPaused() ? Material.EMERALD_BLOCK : Material.GOLD_BLOCK,
                events.isPaused() ? "<green><bold>▶ Resume Event</bold></green>" : "<yellow><bold>⏸ Pause Event</bold></yellow>",
                List.of("<gray>Pauses countdown, combat, border shrink,</gray>", "<gray>AFK timer & Sudden Death timer.</gray>"),
                "toggle-pause",
                "controls"
        ));
        inv.setItem(14, root.button(Material.BARRIER, "<red><bold>🛑 Stop Event</bold></red>",
                List.of("<gray>End active event, rollback blocks,</gray>", "<gray>clear borders & restore all players.</gray>"), "stop", ""));
        inv.setItem(15, root.button(Material.BELL, "<aqua><bold>🗳 Open Mode Vote</bold></aqua>",
                List.of("<gray>Start an interactive server-wide mode vote!</gray>"), "start-mode-vote", ""));

        boolean camOn = events.isAutoCamEnabled(admin.getUniqueId());
        ItemStack camBtn = root.button(
                Material.ENDER_EYE,
                camOn ? "<green><bold>🎥 Host Auto-Cam: ON</bold></green>" : "<yellow><bold>🎥 Host Auto-Cam: OFF</bold></yellow>",
                List.of("<gray>Automatically tracks live PvP fights</gray>", "<gray>every 4 seconds for streaming/hosting!</gray>"),
                "toggle-autocam",
                "controls"
        );
        if (camOn) EventGui.setGlint(camBtn);
        inv.setItem(16, camBtn);

        inv.setItem(22, root.button(Material.COMPASS, "<aqua><bold>👁 Spectate Live Fight</bold></aqua>",
                List.of("<gray>Open fighter selector to watch live combat.</gray>"), "open-spectate", ""));
        inv.setItem(31, root.button(Material.ARROW, "<yellow><bold>← Back to Admin Hub</bold></yellow>", List.of(), "open-admin", ""));
        admin.openInventory(inv);
    }

    // -------------------------------------------------------------------------
    // 8. Event Modifiers Sub-GUI (36 slots)
    // -------------------------------------------------------------------------

    void openEventModifiersGui(Player admin) {
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.EVENT_MODIFIERS);
        Inventory inv = Bukkit.createInventory(holder, 36,
                FormatUtil.mm("<dark_gray><bold>Admin</bold></dark_gray> <gray>│</gray> <light_purple><bold>⚡ Event Modifiers</bold></light_purple>"));
        holder.setInventory(inv);
        root.fillDarkBorder(inv, 36);

        int[] slots = {10, 11, 12, 14, 15, 16};
        EventModifier[] mods = EventModifier.values();
        for (int i = 0; i < mods.length && i < slots.length; i++) {
            EventModifier m = mods[i];
            boolean on = events.hasModifier(m);
            ItemStack item = root.button(
                    m.icon(),
                    (on ? "<green><bold>● " : "<yellow><bold>") + m.displayName() + (on ? " [ON]</bold></green>" : " [OFF]</bold></yellow>"),
                    List.of(
                            "<gray>" + m.description() + "</gray>",
                            "",
                            on ? "<red>▶ Click to disable</red>" : "<green>▶ Click to enable!</green>"
                    ),
                    "toggle-modifier",
                    m.id()
            );
            if (on) EventGui.setGlint(item);
            inv.setItem(slots[i], item);
        }
        inv.setItem(29, root.button(Material.BARRIER, "<red><bold>Clear All Modifiers</bold></red>",
                List.of("<gray>Reset back to pure competitive rules.</gray>"), "clear-modifiers", ""));
        inv.setItem(31, root.button(Material.ARROW, "<yellow><bold>← Back to Admin Hub</bold></yellow>", List.of(), "open-admin", ""));
        admin.openInventory(inv);
    }

    // -------------------------------------------------------------------------
    // 9. Arenas & Setup Sub-GUI (54 slots, Paginated + Main/Duel Filter!)
    // -------------------------------------------------------------------------

    void openArenasSetupGui(Player admin) {
        openArenasSetupGui(admin, false, 0);
    }

    void openArenasSetupGui(Player admin, boolean showDuels, int page) {
        List<String> allIds = showDuels ? arenas.duelArenaIds() : arenas.mainArenaIds();
        int perPage = 21; // 3 full interior rows (slots 19..25, 28..34, 37..43)
        int totalPages = Math.max(1, (allIds.size() + perPage - 1) / perPage);
        int safePage = Math.max(0, Math.min(page, totalPages - 1));

        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.ADMIN_ARENAS_SETUP);
        Inventory inv = Bukkit.createInventory(holder, 54,
                FormatUtil.mm("<dark_gray><bold>Admin</bold></dark_gray> <gray>│</gray> <green><bold>🌍 "
                        + (showDuels ? "1v1 Duels" : "Main Arenas") + " (" + (safePage + 1) + "/" + totalPages + ")</bold></green>"));
        holder.setInventory(inv);
        root.fillDarkBorder(inv, 54);

        String nextReset = events.warmupFfa() != null
                ? FormatUtil.formatDuration(events.warmupFfa().crystalResetRemainingSec()) : "05:00";

        // Row 1: Hub & Global Tools
        inv.setItem(10, root.button(Material.GRASS_BLOCK, "<green><bold>🌍 Full Server Setup</bold></green>", List.of(
                "<gray>Left-Click: Paste 3 Hubs + all <gold>" + arenas.arenaIds().size() + "</gold> arenas</gray>",
                "<yellow>Shift-Click: Refresh unlocked v" + plugin.getPluginMeta().getVersion() + " builds from JAR</yellow>"
        ), "full-setup", ""));
        inv.setItem(11, root.button(Material.QUARTZ_BLOCK, "<gold><bold>🏛 Refresh 3 Hubs Only</bold></gold>", List.of(
                "<gray>Re-extract & paste Lobby, Tourney Hall</gray>",
                "<gray>& Winner Podium + Holograms/NPCs!</gray>",
                "<green>NEVER touches PvP arenas!</green>"
        ), "setup-hubs-only", ""));
        inv.setItem(12, root.button(Material.BRICKS, "<aqua><bold>🏟 Refresh Arenas Only</bold></aqua>", List.of(
                "<gray>Re-extract & paste all <gold>" + arenas.arenaIds().size() + "</gold> PvP arenas.</gray>",
                "<green>NEVER touches Lobby, Tourney Hall or Podium!</green>"
        ), "setup-arenas-only", ""));
        inv.setItem(13, root.button(Material.ARMOR_STAND, "<gold><bold>✨ Refresh Holograms & NPCs</bold></gold>", List.of(
                "<gray>Respawn 3D Holograms, Floating Trophies</gray>",
                "<gray>& 6 Lobby + 4 Tourney Hero NPCs.</gray>",
                "<dark_gray>Crystal Pit Auto-Reset: " + nextReset + "</dark_gray>"
        ), "refresh-holograms", ""));
        inv.setItem(14, root.button(Material.BEACON, "<yellow><bold>📍 TP: Main Lobby</bold></yellow>",
                List.of("<gray>Teleport to Imperial Event Spawn Lobby.</gray>"), "admin-tp-hub", "lobby"));
        inv.setItem(15, root.button(Material.GOLDEN_HELMET, "<gold><bold>📍 TP: Tournament Hall</bold></gold>",
                List.of("<gray>Teleport to Grand Esports Tournament Hall.</gray>"), "admin-tp-hub", "tournament-lobby"));
        inv.setItem(16, root.button(Material.GOLD_BLOCK, "<yellow><bold>📍 TP: Winner Podium</bold></yellow>",
                List.of("<gray>Teleport to Royal Olympic Winner Podium.</gray>"), "admin-tp-hub", "winner"));

        // Rows 2–4: Paginated Arena Cards (Left-Click TP, Right-Click Reset/Paste, Shift-Click Lock/Unlock!)
        int start = safePage * perPage;
        int end = Math.min(allIds.size(), start + perPage);
        int slot = 19;
        for (int i = start; i < end; i++) {
            String id = allIds.get(i);
            slot = EventGui.nextInteriorSlot(slot, 44);
            if (slot < 0) break;
            Arena a = arenas.get(id);
            if (a == null) continue;
            boolean locked = arenas.isStructureLocked(id);
            boolean inUse = events.isArenaInUse(id);
            String modeKey = a.modeGroup().startsWith("duel-") ? a.modeGroup().substring("duel-".length()) : a.modeGroup();
            Material icon = EventMode.fromInput(modeKey).map(EventMode::icon).orElse(Material.MAP);
            ItemStack card = root.button(
                    icon,
                    "<yellow><bold>" + FormatUtil.escape(a.displayName()) + "</bold></yellow>",
                    List.of(
                            "<gray>ID:</gray> <white>" + FormatUtil.escape(id) + "</white> <dark_gray>│</dark_gray> <gray>Floor:</gray> <aqua>" + ((int) a.playableRadius() * 2) + "b</aqua>",
                            "<gray>Group:</gray> <yellow>" + FormatUtil.escape(a.modeGroup()) + "</yellow> <dark_gray>│</dark_gray> " + (inUse ? "<red>In Use</red>" : "<green>Ready</green>")
                                    + (locked ? " <gold>🔒</gold>" : ""),
                            "",
                            "<green>▶ Left-Click: Teleport Here</green>",
                            "<aqua>▶ Right-Click: Reset / Paste Arena</aqua>",
                            "<yellow>▶ Shift-Click: " + (locked ? "Unlock Build" : "Lock Custom Build") + "</yellow>"
                    ),
                    "admin-arena-card",
                    id + ":" + (showDuels ? "1" : "0") + ":" + safePage
            );
            if (locked) EventGui.setGlint(card);
            inv.setItem(slot++, card);
        }

        // Bottom Bar: Filter Toggle, Reset Crystal Pit, Prev/Back/Next
        inv.setItem(45, root.button(
                showDuels ? Material.DIAMOND_SWORD : Material.IRON_SWORD,
                showDuels ? "<aqua><bold>⚔ Showing: 1v1 Duels (" + arenas.duelArenaIds().size() + ")</bold></aqua>"
                        : "<yellow><bold>🏟 Showing: Main/FFA (" + arenas.mainArenaIds().size() + ")</bold></yellow>",
                List.of("<green>▶ Click to switch to " + (showDuels ? "Main/FFA Arenas" : "1v1 Duel Arenas") + "</green>"),
                "admin-arenas-page",
                (showDuels ? "0" : "1") + ":0"
        ));
        if (safePage > 0) {
            inv.setItem(47, root.button(Material.SPECTRAL_ARROW, "<yellow><bold>◀ Previous Page</bold></yellow>",
                    List.of("<gray>Page " + safePage + " of " + totalPages + "</gray>"),
                    "admin-arenas-page", (showDuels ? "1" : "0") + ":" + (safePage - 1)));
        }
        inv.setItem(49, root.button(Material.ARROW, "<yellow><bold>← Back to Admin Hub</bold></yellow>", List.of(), "open-admin", ""));
        if (safePage + 1 < totalPages) {
            inv.setItem(51, root.button(Material.SPECTRAL_ARROW, "<yellow><bold>Next Page ▶</bold></yellow>",
                    List.of("<gray>Page " + (safePage + 2) + " of " + totalPages + "</gray>"),
                    "admin-arenas-page", (showDuels ? "1" : "0") + ":" + (safePage + 1)));
        }
        inv.setItem(53, root.button(Material.RESPAWN_ANCHOR, "<light_purple><bold>♻ Reset Crystal FFA Pit</bold></light_purple>", List.of(
                "<gray>Regenerate the 15-block Deep Crystal pit!</gray>",
                "<gray>Next Auto-Reset:</gray> <yellow>" + nextReset + "</yellow>"
        ), "reset-crystal-ffa", ""));

        admin.openInventory(inv);
    }

    // -------------------------------------------------------------------------
    // 9B. Dedicated Arena & Hub Teleporter Sub-GUI (54 slots, Paginated!)
    // -------------------------------------------------------------------------

    void openArenaTpGui(Player admin) {
        openArenaTpGui(admin, false, 0);
    }

    void openArenaTpGui(Player admin, boolean showDuels, int page) {
        List<String> allIds = showDuels ? arenas.duelArenaIds() : arenas.mainArenaIds();
        int perPage = 21;
        int totalPages = Math.max(1, (allIds.size() + perPage - 1) / perPage);
        int safePage = Math.max(0, Math.min(page, totalPages - 1));

        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.ADMIN_ARENA_TP);
        Inventory inv = Bukkit.createInventory(holder, 54,
                FormatUtil.mm("<dark_gray><bold>Admin</bold></dark_gray> <gray>│</gray> <aqua><bold>📍 Arena TP ("
                        + (showDuels ? "Duels" : "Main/FFA") + " " + (safePage + 1) + "/" + totalPages + ")</bold></aqua>"));
        holder.setInventory(inv);
        root.fillDarkBorder(inv, 54);

        // Row 1: Direct Hub Teleports + Category Filter Tabs
        inv.setItem(10, root.button(Material.CHERRY_SAPLING, "<gold><bold>📍 Main Event Lobby</bold></gold>",
                List.of("<gray>Celestial Sakura Imperial Palace</gray>", "", "<green>▶ Click to Teleport</green>"), "admin-tp-hub", "lobby"));
        inv.setItem(11, root.button(Material.GOLDEN_HELMET, "<aqua><bold>📍 Tournament Hall</bold></aqua>",
                List.of("<gray>Colosseum of Champions Stadium</gray>", "", "<green>▶ Click to Teleport</green>"), "admin-tp-hub", "tournament-lobby"));
        inv.setItem(12, root.button(Material.GOLD_BLOCK, "<yellow><bold>📍 Winner Podium</bold></yellow>",
                List.of("<gray>Royal Olympic Champions Stage</gray>", "", "<green>▶ Click to Teleport</green>"), "admin-tp-hub", "winner"));
        inv.setItem(13, root.button(Material.RED_BANNER, "<light_purple><bold>📍 Winner Crowd Gallery</bold></light_purple>",
                List.of("<gray>Champions Hall Spectator Deck</gray>", "", "<green>▶ Click to Teleport</green>"), "admin-tp-hub", "crowd"));

        ItemStack mainTab = root.button(
                Material.GRASS_BLOCK,
                (!showDuels ? "<green><bold>● " : "<yellow><bold>") + "Main / FFA Maps" + (!showDuels ? " [ACTIVE]</bold></green>" : "</bold></yellow>"),
                List.of("<gray>Browse all Main & FFA Event arenas.</gray>", "", "<green>▶ Click to view Main/FFA</green>"),
                "admin-tp-page",
                "0:0"
        );
        if (!showDuels) EventGui.setGlint(mainTab);
        inv.setItem(15, mainTab);

        ItemStack duelTab = root.button(
                Material.DIAMOND_SWORD,
                (showDuels ? "<green><bold>● " : "<aqua><bold>") + "1v1 Duel Maps" + (showDuels ? " [ACTIVE]</bold></green>" : "</bold></aqua>"),
                List.of("<gray>Browse all Dedicated 1v1 Duel arenas.</gray>", "", "<green>▶ Click to view 1v1 Duels</green>"),
                "admin-tp-page",
                "1:0"
        );
        if (showDuels) EventGui.setGlint(duelTab);
        inv.setItem(16, duelTab);

        // Rows 2–4: Paginated Arena TP Cards
        int start = safePage * perPage;
        int end = Math.min(allIds.size(), start + perPage);
        int slot = 19;
        for (int i = start; i < end; i++) {
            String id = allIds.get(i);
            slot = EventGui.nextInteriorSlot(slot, 44);
            if (slot < 0) break;
            Arena a = arenas.get(id);
            if (a == null) continue;
            String modeKey = a.modeGroup().startsWith("duel-") ? a.modeGroup().substring("duel-".length()) : a.modeGroup();
            Material icon = EventMode.fromInput(modeKey).map(EventMode::icon).orElse(Material.ENDER_PEARL);
            inv.setItem(slot++, root.button(
                    icon,
                    "<aqua><bold>📍 " + FormatUtil.escape(a.displayName()) + "</bold></aqua>",
                    List.of(
                            "<gray>Arena ID:</gray> <white>" + FormatUtil.escape(id) + "</white> <dark_gray>│</dark_gray> <gray>Group:</gray> <yellow>" + FormatUtil.escape(a.modeGroup()) + "</yellow>",
                            "",
                            "<green>▶ Left-Click: Combat Floor (wave1)</green>",
                            "<aqua>▶ Right-Click: Spectator Pavilion (audience)</aqua>",
                            showDuels
                                    ? "<gold>▶ Shift-Click: 1v1 Duel Spawn (final)</gold>"
                                    : "<gold>▶ Shift-Click: Waiting Skybox (waiting)</gold>"
                    ),
                    "admin-tp-arena",
                    id + ":" + (showDuels ? "1" : "0")
            ));
        }

        // Bottom Navigation Bar
        if (safePage > 0) {
            inv.setItem(47, root.button(Material.SPECTRAL_ARROW, "<yellow><bold>◀ Previous Page</bold></yellow>",
                    List.of("<gray>Page " + safePage + " of " + totalPages + "</gray>"),
                    "admin-tp-page", (showDuels ? "1" : "0") + ":" + (safePage - 1)));
        }
        inv.setItem(49, root.button(Material.ARROW, "<yellow><bold>← Back to Admin Hub</bold></yellow>", List.of(), "open-admin", ""));
        if (safePage + 1 < totalPages) {
            inv.setItem(51, root.button(Material.SPECTRAL_ARROW, "<yellow><bold>Next Page ▶</bold></yellow>",
                    List.of("<gray>Page " + (safePage + 2) + " of " + totalPages + "</gray>"),
                    "admin-tp-page", (showDuels ? "1" : "0") + ":" + (safePage + 1)));
        }
        admin.openInventory(inv);
    }

    // -------------------------------------------------------------------------
    // 10. Server & EssentialsX Settings Sub-GUI (36 slots)
    // -------------------------------------------------------------------------

    void openSettingsGui(Player admin) {
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.ADMIN_SETTINGS);
        Inventory inv = Bukkit.createInventory(holder, 36,
                FormatUtil.mm("<dark_gray><bold>Admin</bold></dark_gray> <gray>│</gray> <aqua><bold>⚙ Server & Essentials</bold></aqua>"));
        holder.setInventory(inv);
        root.fillDarkBorder(inv, 36);

        boolean autoSched = plugin.getConfig().getBoolean("auto-scheduler.enabled", false);
        boolean dedicated = plugin.getConfig().getBoolean("dedicated-server-mode", true);
        boolean respectEssSpawn = plugin.getConfig().getBoolean("essentials-compat.respect-essentials-spawn-on-join", false);
        boolean preserveTab = plugin.getConfig().getBoolean("essentials-compat.preserve-tab-outside-events", true);
        EssentialsHook ess = plugin.essentialsHook();
        boolean essFound = ess != null && ess.isDetected();
        boolean essSpawnFound = ess != null && ess.isEssentialsSpawnDetected();

        ItemStack schedBtn = root.button(
                autoSched ? Material.LIME_CONCRETE : Material.GRAY_CONCRETE,
                autoSched ? "<green><bold>🔄 Auto-Scheduler: ON</bold></green>" : "<yellow><bold>🔄 Auto-Scheduler: OFF</bold></yellow>",
                List.of(
                        "<gray>Automatically hosts events on schedule</gray>",
                        "<gray>when staff are offline.</gray>",
                        "<gray>Interval:</gray> <white>" + plugin.getConfig().getInt("auto-scheduler.interval-minutes", 60) + "m</white>",
                        "",
                        "<green>▶ Click to toggle ON/OFF</green>"
                ),
                "toggle-setting",
                "auto-scheduler.enabled"
        );
        if (autoSched) EventGui.setGlint(schedBtn);
        inv.setItem(10, schedBtn);

        inv.setItem(11, root.button(
                dedicated ? Material.ENDER_CHEST : Material.GRASS_BLOCK,
                dedicated ? "<aqua><bold>Mode: Dedicated Event Server</bold></aqua>" : "<green><bold>Mode: Single-Server SMP</bold></green>",
                List.of(
                        dedicated ? "<gray>Players return to Event Lobby after matches.</gray>"
                                : "<gray>Players return to exact pre-event SMP location!</gray>",
                        "",
                        "<yellow>▶ Click to toggle Dedicated / SMP Mode</yellow>"
                ),
                "toggle-setting",
                "dedicated-server-mode"
        ));

        ItemStack essCard = root.button(
                essFound ? Material.EMERALD : Material.REDSTONE,
                essFound ? "<green><bold>🔌 EssentialsX: HOOKED ✔</bold></green>" : "<gray><bold>🔌 EssentialsX: Not Installed</bold></gray>",
                List.of(
                        "<gray>EssentialsSpawn:</gray> " + (essSpawnFound ? "<green>Detected ✔</green>" : "<gray>Not Found</gray>"),
                        "<gray>Combat Shield:</gray> <green>/god, /vanish, /fly, /speed stripped</green>",
                        "<gray>/back Protection:</gray> <green>Blocks /back into arenas</green>",
                        "<gray>Command Guard:</gray> <green>Events, Duels & Warmup FFA</green>",
                        "<gray>TP Shield:</gray> <green>Blocks /tpa into live arenas</green>"
                ),
                "noop",
                ""
        );
        if (essFound) EventGui.setGlint(essCard);
        inv.setItem(12, essCard);

        inv.setItem(13, root.button(
                respectEssSpawn ? Material.LIME_DYE : Material.ORANGE_DYE,
                respectEssSpawn ? "<green><bold>EssentialsSpawn Join: ON</bold></green>" : "<yellow><bold>EssentialsSpawn Join: OFF</bold></yellow>",
                List.of(
                        "<gray>When ON, ClasherEvents will NOT teleport</gray>",
                        "<gray>joining players away from EssentialsSpawn!</gray>",
                        "",
                        "<green>▶ Click to toggle</green>"
                ),
                "toggle-setting",
                "essentials-compat.respect-essentials-spawn-on-join"
        ));

        inv.setItem(14, root.button(
                preserveTab ? Material.LIME_DYE : Material.GRAY_DYE,
                preserveTab ? "<green><bold>Preserve External Tab: ON</bold></green>" : "<yellow><bold>Preserve External Tab: OFF</bold></yellow>",
                List.of(
                        "<gray>Restores EssentialsX/TAB header & scoreboard</gray>",
                        "<gray>cleanly when leaving events!</gray>",
                        "",
                        "<green>▶ Click to toggle</green>"
                ),
                "toggle-setting",
                "essentials-compat.preserve-tab-outside-events"
        ));

        inv.setItem(15, root.button(
                Material.CHEST,
                "<gold><bold>📦 Refresh Default Kits</bold></gold>",
                List.of("<gray>Re-extract all 8 bundled PvP kits.</gray>"),
                "refresh-kits",
                ""
        ));

        inv.setItem(16, root.button(
                Material.REPEATER,
                "<aqua><bold>♻ Reload Plugin</bold></aqua>",
                List.of("<gray>Reload config.yml, arenas, kits & hooks.</gray>"),
                "admin-reload",
                ""
        ));

        inv.setItem(31, root.button(Material.ARROW, "<yellow><bold>← Back to Admin Hub</bold></yellow>", List.of(), "open-admin", ""));
        admin.openInventory(inv);
    }

    // -------------------------------------------------------------------------
    // 11. Countdown Selector Sub-GUI (27 slots)
    // -------------------------------------------------------------------------

    void openCountdownGui(Player admin) {
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.COUNTDOWN);
        Inventory inv = Bukkit.createInventory(holder, 27,
                FormatUtil.mm("<dark_gray><bold>Admin</bold></dark_gray> <gray>│</gray> <yellow><bold>⏱ Set Countdown</bold></yellow>"));
        holder.setInventory(inv);
        root.fillDarkBorder(inv, 27);

        int[] slots = {11, 12, 13, 14, 15};
        int[] minutes = {1, 2, 3, 5, 10};
        for (int i = 0; i < minutes.length; i++) {
            inv.setItem(slots[i], root.button(
                    Material.CLOCK,
                    "<yellow><bold>" + minutes[i] + (minutes[i] == 1 ? " Minute" : " Minutes") + "</bold></yellow>",
                    List.of(
                            "<gray>Sets registration timer to <gold>" + (minutes[i] * 60) + "s</gold>.</gray>",
                            "<gray>(Updates default & active registration)</gray>",
                            "",
                            "<green>▶ Click to apply</green>"
                    ),
                    "set-countdown",
                    String.valueOf(minutes[i] * 60)
            ));
        }
        inv.setItem(22, root.button(Material.ARROW, "<yellow><bold>← Back to Match Controls</bold></yellow>", List.of(), "admin-sub-controls", ""));
        admin.openInventory(inv);
    }

    // -------------------------------------------------------------------------
    // Admin Action Router (returns true if handled)
    // -------------------------------------------------------------------------

    boolean handleAdminAction(Player player, String action, String value, ClickType clickType) {
        switch (action) {
            case "open-admin" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                openAdminHub(player);
                return true;
            }
            case "admin-sub-ffa" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                openFfaModesGui(player);
                return true;
            }
            case "admin-sub-teamduel" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                openTeamDuelGui(player);
                return true;
            }
            case "admin-sub-bracket-tourney", "open-admin-tourney" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                openBracketTourneyGui(player);
                return true;
            }
            case "admin-sub-ffa-tourney" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                openFfaTourneyGui(player);
                return true;
            }
            case "admin-sub-controls" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                openMatchControlsGui(player);
                return true;
            }
            case "admin-sub-arenas" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                openArenasSetupGui(player);
                return true;
            }
            case "admin-sub-tp" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                openArenaTpGui(player);
                return true;
            }
            case "admin-tp-page" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                String[] parts = value.split(":", 2);
                boolean showDuels = parts.length >= 1 && "1".equals(parts[0]);
                int page = 0;
                if (parts.length >= 2) {
                    try { page = Integer.parseInt(parts[1]); } catch (NumberFormatException ignored) {}
                }
                openArenaTpGui(player, showDuels, page);
                return true;
            }
            case "admin-tp-arena" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                String[] parts = value.split(":", 2);
                String arenaId = parts[0];
                boolean isDuel = parts.length >= 2 && "1".equals(parts[1]);
                String phase = clickType.isShiftClick()
                        ? (isDuel ? "final" : "waiting")
                        : (clickType.isRightClick() ? "audience" : "wave1");
                player.closeInventory();
                arenas.teleportAdminToArena(player, arenaId, phase);
                return true;
            }
            case "admin-sub-settings" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                openSettingsGui(player);
                return true;
            }
            case "create-ffa", "create" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                if (clickType.isShiftClick()) {
                    EventMode.fromInput(value).ifPresent(m -> {
                        if (m.defaultArenaId() != null && arenas.mainArenasForGroup(m.defaultArenaId()).size() > 1) {
                            openArenaVariantPicker(player, m);
                        } else {
                            player.closeInventory();
                            events.createEvent(value);
                        }
                    });
                    return true;
                }
                if (clickType.isRightClick()) {
                    EventMode.fromInput(value).ifPresent(m -> {
                        if (m.defaultKitId() != null) root.openKitPreview(player, m.defaultKitId());
                    });
                    return true;
                }
                player.closeInventory();
                events.createEvent(value);
                return true;
            }
            case "create-exact" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                String[] parts = value.split(":", 2);
                player.closeInventory();
                if (parts.length == 2 && !parts[1].isBlank()) events.createEvent(parts[0], parts[1]);
                else events.createEvent(parts[0]);
                return true;
            }
            case "pick-tourney-kit" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                String[] parts = value.split(":", 2);
                try {
                    if (parts.length == 2) {
                        TournamentSquadManager.TournamentStyle style = TournamentSquadManager.TournamentStyle.valueOf(parts[0]);
                        openTournamentKitPicker(player, Integer.parseInt(parts[1]), style);
                    } else {
                        openTournamentKitPicker(player, Integer.parseInt(value), TournamentSquadManager.TournamentStyle.BRACKET);
                    }
                } catch (IllegalArgumentException ignored) {}
                return true;
            }
            case "create-tourney" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                String[] parts = value.split(":", 3);
                player.closeInventory();
                try {
                    if (parts.length == 3) {
                        TournamentSquadManager.TournamentStyle style = TournamentSquadManager.TournamentStyle.valueOf(parts[0]);
                        events.createEvent("tournament", parts[2], Integer.parseInt(parts[1]), style);
                    } else if (parts.length == 2) {
                        events.createEvent("tournament", parts[1], Integer.parseInt(parts[0]), TournamentSquadManager.TournamentStyle.BRACKET);
                    }
                } catch (IllegalArgumentException ignored) {}
                return true;
            }
            case "pick-admin-kit" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                EventMode.fromInput(value).ifPresent(m -> openAdminKitPicker(player, m));
                return true;
            }
            case "create-with-kit" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                String[] parts = value.split(":", 2);
                player.closeInventory();
                if (parts.length == 2) events.createEvent(parts[0], parts[1]);
                else events.createEvent(value);
                return true;
            }
            case "tourney-shuffle" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                events.adminShuffleSquads(player);
                if ("ffa".equals(value)) openFfaTourneyGui(player);
                else openBracketTourneyGui(player);
                return true;
            }
            case "tourney-toggle-lock" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                events.adminSetInvitesLocked(player, !events.squads().isInvitesLocked());
                if ("ffa".equals(value)) openFfaTourneyGui(player);
                else openBracketTourneyGui(player);
                return true;
            }
            case "tourney-toggle-bo3" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                events.adminSetBo3Finals(player, !events.squads().isBo3Finals());
                openBracketTourneyGui(player);
                return true;
            }
            case "tourney-toggle-parallel" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                events.adminSetParallelRounds(player, !events.squads().isParallelRounds());
                openBracketTourneyGui(player);
                return true;
            }
            case "tourney-toggle-autofill" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                events.adminToggleAutoFillSolos(player);
                if ("ffa".equals(value)) openFfaTourneyGui(player);
                else openBracketTourneyGui(player);
                return true;
            }
            case "tourney-disband" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                String[] parts = value.split(":", 2);
                String tab = parts.length == 2 ? parts[0] : "bracket";
                String idRaw = parts.length == 2 ? parts[1] : value;
                try {
                    events.adminDisbandTeam(player, Integer.parseInt(idRaw));
                } catch (NumberFormatException ignored) {}
                if ("ffa".equals(tab)) openFfaTourneyGui(player);
                else openBracketTourneyGui(player);
                return true;
            }
            case "tourney-kitvote" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                player.closeInventory();
                events.startTournamentKitVote(player, 30);
                return true;
            }
            case "tourney-start-now", "start-now" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                player.closeInventory();
                events.skipTimer(player, 0, true);
                return true;
            }
            case "open-modifiers" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                openEventModifiersGui(player);
                return true;
            }
            case "toggle-modifier" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                EventModifier.fromInput(value).ifPresent(m -> {
                    boolean nowOn = events.toggleModifier(m);
                    player.sendMessage(FormatUtil.mm("<gold><bold>CLASHER EVENTS</bold></gold> <dark_gray>»</dark_gray> <light_purple>Modifier <gold>" + m.displayName() + "</gold>: " + (nowOn ? "<green><bold>ON</bold></green>" : "<red><bold>OFF</bold></red>") + "</light_purple>"));
                });
                openEventModifiersGui(player);
                return true;
            }
            case "clear-modifiers" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                events.clearModifiers();
                player.sendMessage(FormatUtil.mm("<gold><bold>CLASHER EVENTS</bold></gold> <dark_gray>»</dark_gray> <yellow>Cleared all active event modifiers.</yellow>"));
                openEventModifiersGui(player);
                return true;
            }
            case "toggle-autocam" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                events.toggleAutoCam(player);
                openMatchControlsGui(player);
                return true;
            }
            case "toggle-pause" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                boolean next = !events.isPaused();
                events.setPaused(next);
                player.sendMessage(FormatUtil.mm("<gold><bold>CLASHER EVENTS</bold></gold> <dark_gray>»</dark_gray> "
                        + (next ? "<yellow>Event paused (countdown, border & combat frozen).</yellow>" : "<green>Event resumed!</green>")));
                openMatchControlsGui(player);
                return true;
            }
            case "countdown" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                openCountdownGui(player);
                return true;
            }
            case "set-countdown" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                try {
                    int seconds = Integer.parseInt(value);
                    events.setCountdownSeconds(seconds);
                    player.sendMessage(FormatUtil.mm("<gold><bold>CLASHER EVENTS</bold></gold> <dark_gray>»</dark_gray> <green>Registration countdown set to <gold>" + (seconds / 60) + " min</gold>.</green>"));
                } catch (NumberFormatException ignored) {}
                openMatchControlsGui(player);
                return true;
            }
            case "skip-timer" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                player.closeInventory();
                events.skipTimer(player, null, false);
                return true;
            }
            case "stop" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                player.closeInventory();
                events.stopEvent("Event stopped by admin");
                return true;
            }
            case "start-mode-vote" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                player.closeInventory();
                events.startModeVote(plugin.getConfig().getInt("mode-vote.duration-seconds", 45));
                return true;
            }
            case "full-setup" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                player.closeInventory();
                arenas.runFullSetup(player, events::isArenaInUse, clickType.isShiftClick());
                return true;
            }
            case "setup-hubs-only" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                player.closeInventory();
                arenas.runHubsOnlySetup(player);
                return true;
            }
            case "setup-arenas-only" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                player.closeInventory();
                arenas.runArenasOnlySetup(player, events::isArenaInUse);
                return true;
            }
            case "admin-arenas-page" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                String[] parts = value.split(":", 2);
                boolean showDuels = parts.length >= 1 && "1".equals(parts[0]);
                int page = 0;
                if (parts.length >= 2) {
                    try { page = Integer.parseInt(parts[1]); } catch (NumberFormatException ignored) {}
                }
                openArenasSetupGui(player, showDuels, page);
                return true;
            }
            case "reset-crystal-ffa" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                if (events.warmupFfa() != null) events.warmupFfa().resetCrystalPitNow(player);
                openArenasSetupGui(player);
                return true;
            }
            case "refresh-holograms" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                plugin.refreshHolograms();
                player.sendMessage(FormatUtil.mm("<gold><bold>CLASHER EVENTS</bold></gold> <dark_gray>»</dark_gray> <green>Refreshed all 3D Holograms & Clickable Lobby NPCs!</green>"));
                openArenasSetupGui(player);
                return true;
            }
            case "admin-tp-hub" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                player.closeInventory();
                arenas.teleportAdminToArena(player, value, null);
                return true;
            }
            case "admin-arena-card" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                String[] parts = value.split(":", 3);
                String arenaId = parts[0];
                boolean showDuels = parts.length >= 2 && "1".equals(parts[1]);
                int page = 0;
                if (parts.length >= 3) {
                    try { page = Integer.parseInt(parts[2]); } catch (NumberFormatException ignored) {}
                }
                if (clickType.isShiftClick()) {
                    String norm = ArenaManager.normalizeStructureId(arenaId);
                    if (arenas.isStructureLocked(norm)) {
                        arenas.unlockStructure(norm);
                        player.sendMessage(FormatUtil.mm("<gold><bold>CLASHER EVENTS</bold></gold> <dark_gray>»</dark_gray> <green>Unlocked <gold>" + FormatUtil.escape(norm) + "</gold>.</green>"));
                    } else {
                        arenas.lockStructure(norm);
                        player.sendMessage(FormatUtil.mm("<gold><bold>CLASHER EVENTS</bold></gold> <dark_gray>»</dark_gray> <gold>🔒 Locked <yellow>" + FormatUtil.escape(norm) + "</yellow> against setup refreshes!</gold>"));
                    }
                    openArenasSetupGui(player, showDuels, page);
                } else if (clickType.isRightClick()) {
                    player.closeInventory();
                    arenas.resetArena(player, arenaId, events.isArenaInUse(arenaId));
                } else {
                    player.closeInventory();
                    arenas.teleportAdminToArena(player, arenaId, "wave1");
                }
                return true;
            }
            case "toggle-setting" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                boolean cur = plugin.getConfig().getBoolean(value, false);
                plugin.getConfig().set(value, !cur);
                plugin.saveConfig();
                player.sendMessage(FormatUtil.mm("<gold><bold>CLASHER EVENTS</bold></gold> <dark_gray>»</dark_gray> <aqua>" + FormatUtil.escape(value) + "</aqua> set to " + (!cur ? "<green><bold>TRUE</bold></green>" : "<red><bold>FALSE</bold></red>")));
                openSettingsGui(player);
                return true;
            }
            case "refresh-kits" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                int count = plugin.refreshBundledKits();
                player.sendMessage(FormatUtil.mm("<gold><bold>CLASHER EVENTS</bold></gold> <dark_gray>»</dark_gray> <green>Refreshed <gold>" + count + "</gold> bundled competitive PvP kits!</green>"));
                openSettingsGui(player);
                return true;
            }
            case "admin-reload" -> {
                if (!player.hasPermission("clasherevents.admin")) return true;
                plugin.reloadAll();
                player.sendMessage(FormatUtil.mm("<gold><bold>CLASHER EVENTS</bold></gold> <dark_gray>»</dark_gray> <green>Reloaded config, arenas, kits & EssentialsX hook!</green>"));
                openSettingsGui(player);
                return true;
            }
            case "status" -> {
                player.sendMessage(FormatUtil.mm("<gold><bold>CLASHER EVENTS</bold></gold> <dark_gray>»</dark_gray> <gold>Mode:</gold> <white>" + events.eventMode().displayName()
                        + "</white> <dark_gray>│</dark_gray> <gold>Phase:</gold> <yellow>" + events.phase()
                        + "</yellow> <dark_gray>│</dark_gray> <gold>Alive:</gold> <green>" + events.alive().size()
                        + "</green> <dark_gray>│</dark_gray> <gold>Joined:</gold> <green>" + events.participants().size() + "</green>"));
                return true;
            }
            default -> {
                return false;
            }
        }
    }
}
