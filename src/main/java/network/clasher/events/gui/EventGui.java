package network.clasher.events.gui;

import net.kyori.adventure.text.Component;
import network.clasher.events.ClasherEventsPlugin;
import network.clasher.events.arena.ArenaManager;
import network.clasher.events.kit.KitManager;
import network.clasher.events.match.CasualDuelManager;
import network.clasher.events.match.DuelSnapshotStore;
import network.clasher.events.match.EventManager;
import network.clasher.events.match.PartyManager;
import network.clasher.events.match.TournamentSquadManager;
import network.clasher.events.match.WarmupFfaManager;
import network.clasher.events.model.EventMode;
import network.clasher.events.storage.DataStore;
import network.clasher.events.util.FormatUtil;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Clasher Events v3.1.0 Secure InventoryHolder GUI Suite:
 * - Delegates modular Admin Hub + 8 dedicated Admin Sub-GUIs to {@link AdminGuiPanel}
 * - Provides refined Player Event Hub, Party Manager, Match History, 1v1 Duel Queue, Warmup FFA Selector,
 *   Kit Layout Editor, Kit Preview, Live Bracket & Upcoming Fights Queue / FFA Squads Standings,
 *   Squad Manager, Mode/Kit/Prediction Votes, Multi-Tab Leaderboards, Spectator Picker & Post-Duel Analytics!
 */
public final class EventGui implements Listener {
    private static final String PREFIX = "<gold><bold>CLASHER EVENTS</bold></gold> <dark_gray>»</dark_gray> ";

    private static final class EditorSession {
        final String kitId;
        final Inventory inventory;
        int selectedGuiSlot = -1;
        EditorSession(String kitId, Inventory inventory) {
            this.kitId = kitId;
            this.inventory = inventory;
        }
    }

    private final ClasherEventsPlugin plugin;
    private final ArenaManager arenas;
    private final EventManager events;
    private final KitManager kits;
    private final AdminGuiPanel adminPanel;
    private final NamespacedKey actionKey;
    private final NamespacedKey valueKey;
    private final NamespacedKey origSlotKey;
    private final Map<UUID, EditorSession> editorSessions = new HashMap<>();

    public EventGui(ClasherEventsPlugin plugin, ArenaManager arenas, EventManager events, KitManager kits) {
        this.plugin = plugin;
        this.arenas = arenas;
        this.events = events;
        this.kits = kits;
        this.actionKey = new NamespacedKey(plugin, "ce-gui-action");
        this.valueKey = new NamespacedKey(plugin, "ce-gui-value");
        this.origSlotKey = new NamespacedKey(plugin, "ce-kit-orig-slot");
        this.adminPanel = new AdminGuiPanel(plugin, arenas, events, kits, this);
    }

    // -------------------------------------------------------------------------
    // Public Admin GUI entry points (delegating to modular AdminGuiPanel)
    // -------------------------------------------------------------------------

    public void openAdminGui(Player admin) { adminPanel.openAdminHub(admin); }
    public void openAdminFfaModesGui(Player admin) { adminPanel.openFfaModesGui(admin); }
    public void openAdminTeamDuelGui(Player admin) { adminPanel.openTeamDuelGui(admin); }
    public void openAdminTournamentGui(Player admin) {
        if (events.eventMode() == EventMode.TOURNAMENT && events.squads().isFfaStyle()) {
            adminPanel.openFfaTourneyGui(admin);
        } else {
            adminPanel.openBracketTourneyGui(admin);
        }
    }
    public void openAdminBracketTourneyGui(Player admin) { adminPanel.openBracketTourneyGui(admin); }
    public void openAdminFfaTourneyGui(Player admin) { adminPanel.openFfaTourneyGui(admin); }
    public void openAdminMatchControlsGui(Player admin) { adminPanel.openMatchControlsGui(admin); }
    public void openAdminArenasGui(Player admin) { adminPanel.openArenasSetupGui(admin); }
    public void openAdminArenaTpGui(Player admin) { adminPanel.openArenaTpGui(admin); }
    public void openAdminSettingsGui(Player admin) { adminPanel.openSettingsGui(admin); }
    public void openEventModifiersGui(Player admin) { adminPanel.openEventModifiersGui(admin); }
    public void openCountdownGui(Player admin) { adminPanel.openCountdownGui(admin); }

    // -------------------------------------------------------------------------
    // 1. Unified Player Event Hub GUI (45 slots — /event or /event menu)
    // -------------------------------------------------------------------------

    public void openPlayerHub(Player player) {
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.PLAYER_HUB);
        Inventory inv = Bukkit.createInventory(holder, 45,
                FormatUtil.mm("<dark_gray><bold>Clasher Events</bold></dark_gray> <gray>│</gray> <gold><bold>Player Hub</bold></gold>"));
        holder.setInventory(inv);
        fillDarkBorder(inv, 45);

        // Slot 4: Player Profile Skull
        DataStore.PlayerStats s = events.data().stats(player.getUniqueId());
        int pts = events.data().audiencePoints(player.getUniqueId());
        long pkBest = events.data().parkourBestMs(player.getUniqueId());
        ItemStack profile = new ItemStack(Material.PLAYER_HEAD);
        if (profile.getItemMeta() instanceof SkullMeta meta) {
            meta.setOwningPlayer(player);
            meta.displayName(FormatUtil.noItalic(FormatUtil.mm("<gold><bold>★ " + FormatUtil.escape(player.getName()) + "</bold></gold> " + s.rankBadgeMini())));
            meta.lore(List.of(
                    FormatUtil.noItalic(FormatUtil.mm("<dark_gray>⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯</dark_gray>")),
                    FormatUtil.noItalic(FormatUtil.mm("<gray>Elo Rating:</gray> <gold><bold>" + s.elo() + "</bold></gold>")),
                    FormatUtil.noItalic(FormatUtil.mm("<gray>Wins:</gray> <yellow>" + s.wins() + "</yellow> <dark_gray>│</dark_gray> <gray>Streak:</gray> <green>" + s.winStreak() + "</green> <gray>(Best " + s.bestStreak() + ")</gray>")),
                    FormatUtil.noItalic(FormatUtil.mm("<gray>Kills / Deaths:</gray> <white>" + s.kills() + "</white><dark_gray>/</dark_gray><white>" + s.deaths() + "</white> <dark_gray>│</dark_gray> <aqua>K/D " + s.kdFormatted() + "</aqua>")),
                    FormatUtil.noItalic(FormatUtil.mm("<gray>Audience Pts:</gray> <light_purple>" + pts + "</light_purple> <dark_gray>│</dark_gray> <gray>Parkour:</gray> <green>" + DataStore.formatParkourTime(pkBest) + "</green>"))
            ));
            meta.getPersistentDataContainer().set(actionKey, PersistentDataType.STRING, "noop");
            profile.setItemMeta(meta);
        }
        inv.setItem(4, profile);

        // Slot 10: Dynamic Active Event Card
        ItemStack eventCard;
        if (events.isEventOpen()) {
            String modeLabel = events.eventMode() == EventMode.TOURNAMENT
                    ? events.squads().formatLabel() + " Tournament"
                    : events.eventMode().displayName();
            boolean joined = events.isParticipant(player.getUniqueId());
            eventCard = button(
                    joined ? Material.LIME_CONCRETE : Material.NETHER_STAR,
                    joined ? "<green><bold>✔ Registered in Event</bold></green>" : "<gold><bold>⚔ JOIN LIVE REGISTRATION!</bold></gold>",
                    List.of(
                            "<gray>Mode:</gray> <yellow><bold>" + FormatUtil.escape(modeLabel) + "</bold></yellow>",
                            "<gray>Starts In:</gray> <green>" + FormatUtil.formatDuration(events.countdownRemaining()) + "</green>",
                            "<gray>Joined:</gray> <aqua>" + events.participants().size() + " fighters</aqua>",
                            "",
                            joined ? "<red>▶ Click to leave registration</red>" : "<green>▶ Click to join now!</green>"
                    ),
                    joined ? "player-leave-event" : "player-join-event",
                    ""
            );
            setGlint(eventCard);
        } else if (events.isWatchable()) {
            eventCard = button(
                    Material.ENDER_EYE,
                    "<aqua><bold>👁 Spectate Live Event</bold></aqua>",
                    List.of(
                            "<gray>Mode:</gray> <yellow>" + FormatUtil.escape(events.eventMode().displayName()) + "</yellow>",
                            "<gray>Alive:</gray> <green>" + events.alive().size() + " fighters</green>",
                            "",
                            "<aqua>▶ Click to watch live!</aqua>"
                    ),
                    "player-spectate-event",
                    ""
            );
            setGlint(eventCard);
        } else if (events.isModeVoteOpen()) {
            eventCard = button(
                    Material.BELL,
                    "<aqua><bold>🗳 Vote Next Event Mode!</bold></aqua>",
                    List.of(
                            "<gray>Time Left:</gray> <yellow>" + FormatUtil.formatDuration(events.modeVoteRemaining()) + "</yellow>",
                            "<gray>Votes Cast:</gray> <green>" + events.totalModeVotes() + "</green>",
                            "",
                            "<green>▶ Click to cast your vote!</green>"
                    ),
                    "open-smart-vote",
                    ""
            );
            setGlint(eventCard);
        } else {
            eventCard = button(
                    Material.CLOCK,
                    "<gray><bold>⚔ Server Events</bold></gray>",
                    List.of(
                            "<gray>No official event is open right now.</gray>",
                            "<gray>Jump into <aqua>1v1 Duels</aqua> or <red>Warmup FFA</red> while waiting!</gray>"
                    ),
                    "noop",
                    ""
            );
        }
        inv.setItem(10, eventCard);

        // Slot 12: 1v1 Duel Queue
        CasualDuelManager duels = events.casualDuels();
        int qTotal = duels != null ? duels.totalQueuedCount() : 0;
        int qFight = duels != null ? duels.activeDuelPlayerCount() : 0;
        inv.setItem(12, button(
                Material.DIAMOND_SWORD,
                "<aqua><bold>🎯 1v1 Duel Queue</bold></aqua>",
                List.of(
                        "<gray>Auto-matchmaking across 8 duel kits!</gray>",
                        "<gray>Queued:</gray> <yellow>" + qTotal + "</yellow> <dark_gray>│</dark_gray> <gray>Fighting:</gray> <green>" + qFight + "</green>",
                        "",
                        "<green>▶ Click to pick a 1v1 Kit</green>"
                ),
                "open-duel-queue",
                ""
        ));

        // Slot 14: Warmup FFA Pits
        WarmupFfaManager ffa = events.warmupFfa();
        int ffaTotal = ffa != null ? ffa.playerCount() : 0;
        inv.setItem(14, button(
                Material.RESPAWN_ANCHOR,
                "<red><bold>🔥 Warmup FFA Pits</bold></red>",
                List.of(
                        "<gray>Always-open Sword FFA & Deep Crystal Terrain!</gray>",
                        "<gray>Kill Reward:</gray> <aqua>Full Heal + Instant Refill</aqua>",
                        "<gray>Fighting Now:</gray> <green>" + ffaTotal + "</green>",
                        "",
                        "<green>▶ Click to choose FFA Pit</green>"
                ),
                "open-ffa-picker",
                ""
        ));

        // Slot 16: Party Manager
        PartyManager.Party party = duels != null ? duels.parties().partyOf(player.getUniqueId()) : null;
        inv.setItem(16, button(
                Material.CAKE,
                "<light_purple><bold>👥 Party Manager</bold></light_purple>",
                List.of(
                        "<gray>Create a party for 2v2/3v3/4v4 Party Duels</gray>",
                        "<gray>or Red vs Blue Party Split fights!</gray>",
                        "<gray>Status:</gray> " + (party != null ? "<green>In Party (" + party.size() + " players)</green>" : "<yellow>Not in a party</yellow>"),
                        "",
                        "<green>▶ Click to open Party GUI</green>"
                ),
                "open-party-gui",
                ""
        ));

        // Row 3: Utility & Competitive Tools (Slots 28, 30, 32, 34)
        inv.setItem(28, button(
                Material.ANVIL,
                "<green><bold>🛠 Kit Layout Editor</bold></green>",
                List.of(
                        "<gray>Customize your hotbar & offhand order</gray>",
                        "<gray>for every competitive PvP kit!</gray>",
                        "",
                        "<green>▶ Click to edit kits</green>"
                ),
                "open-kiteditor-picker",
                ""
        ));

        inv.setItem(30, button(
                Material.GOLDEN_HELMET,
                "<gold><bold>🏆 Leaderboards</bold></gold>",
                List.of(
                        "<gray>View Top Elo, Top Wins, Top Kills</gray>",
                        "<gray>and Top Audience Prediction Points!</gray>",
                        "",
                        "<green>▶ Click to open Leaderboards</green>"
                ),
                "lb-tab",
                "elo"
        ));

        inv.setItem(32, button(
                Material.WRITABLE_BOOK,
                "<yellow><bold>📜 Match History</bold></yellow>",
                List.of(
                        "<gray>Browse recent official event winners,</gray>",
                        "<gray>match MVPs, kill counts & durations!</gray>",
                        "",
                        "<green>▶ Click to view History</green>"
                ),
                "open-match-history",
                ""
        ));

        boolean tourneyActive = events.eventMode() == EventMode.TOURNAMENT && (events.isEventOpen() || events.isEventRunning());
        ItemStack tourneyCard = button(
                Material.FILLED_MAP,
                tourneyActive
                        ? "<gold><bold>🏆 " + events.squads().formatLabel() + " Bracket & Squads</bold></gold>"
                        : "<gray><bold>🏆 Tournament Bracket</bold></gray>",
                tourneyActive
                        ? List.of(
                                "<gray>Style:</gray> <aqua>" + (events.squads().isFfaStyle() ? "FFA Squads Battle Royale" : "Elimination Bracket + Up-Next Queue") + "</aqua>",
                                "<gray>Squads:</gray> <green>" + events.squads().allTeams().size() + "</green>",
                                "",
                                "<green>▶ Left-Click: Live Bracket / Upcoming Fights</green>",
                                "<yellow>▶ Right-Click: Manage My Squad</yellow>"
                        )
                        : List.of("<gray>No tournament is currently active.</gray>"),
                "player-tourney-card",
                ""
        );
        if (tourneyActive) setGlint(tourneyCard);
        inv.setItem(34, tourneyCard);

        // Bottom bar
        inv.setItem(38, button(Material.BOOK, "<aqua><bold>📖 Commands Help</bold></aqua>",
                List.of("<gray>Print clickable player commands in chat.</gray>"), "player-help", ""));
        inv.setItem(40, button(Material.DARK_OAK_DOOR, "<red><bold>✖ Close</bold></red>", List.of(), "close", ""));
        if (player.hasPermission("clasherevents.admin")) {
            ItemStack adminShortcut = button(Material.BLAZE_ROD, "<gold><bold>⚡ Admin Control Hub</bold></gold>",
                    List.of("<gray>Open the modular Admin Control Center.</gray>"), "open-admin", "");
            setGlint(adminShortcut);
            inv.setItem(42, adminShortcut);
        }
        player.openInventory(inv);
    }

    // -------------------------------------------------------------------------
    // 2. Player Party Manager GUI (54 slots — /event party)
    // -------------------------------------------------------------------------

    public void openPartyGui(Player player) {
        CasualDuelManager duels = events.casualDuels();
        if (duels == null) return;
        PartyManager pm = duels.parties();
        PartyManager.Party party = pm.partyOf(player.getUniqueId());
        boolean isLeader = party == null || player.getUniqueId().equals(party.leader());

        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.PARTY_MANAGER);
        Inventory inv = Bukkit.createInventory(holder, 54,
                FormatUtil.mm("<dark_gray><bold>Party Manager</bold></dark_gray> <gray>│</gray> <light_purple>"
                        + (party != null ? party.size() + "/" + PartyManager.MAX_PARTY_SIZE + " Members" : "Create Party") + "</light_purple>"));
        holder.setInventory(inv);
        fillDarkBorder(inv, 54);

        List<String> infoLore = new ArrayList<>();
        if (party != null) {
            infoLore.add("<gray>Leader:</gray> <gold>" + FormatUtil.escape(safeName(party.leader())) + "</gold>");
            infoLore.add("<gray>Members:</gray> <green>" + party.size() + "/" + PartyManager.MAX_PARTY_SIZE + "</green>");
            infoLore.add("");
            infoLore.add("<yellow>Party vs Party:</yellow> <gray>/event party duel <player> [kit]</gray>");
            infoLore.add("<yellow>Accept Invite:</yellow> <gray>/event party accept</gray>");
        } else {
            infoLore.add("<gray>You are not in a party yet!</gray>");
            infoLore.add("<green>Click any online player head below</green>");
            infoLore.add("<green>to auto-create a party & invite them!</green>");
        }
        inv.setItem(4, button(Material.CAKE, "<light_purple><bold>👥 Your Party</bold></light_purple>", infoLore, "noop", ""));

        int slot = 10;
        if (party != null) {
            for (UUID mid : party.members()) {
                slot = nextInteriorSlot(slot, 44);
                if (slot < 0) break;
                Player mp = Bukkit.getPlayer(mid);
                String name = safeName(mid);
                boolean mLeader = mid.equals(party.leader());
                ItemStack head = new ItemStack(Material.PLAYER_HEAD);
                if (head.getItemMeta() instanceof SkullMeta meta) {
                    if (mp != null) meta.setOwningPlayer(mp);
                    meta.displayName(FormatUtil.noItalic(FormatUtil.mm((mLeader ? "<gold><bold>★ " : "<green><bold>• ")
                            + FormatUtil.escape(name) + (mLeader ? " (Leader)</bold></gold>" : "</bold></green>"))));
                    List<Component> lore = new ArrayList<>();
                    lore.add(FormatUtil.noItalic(FormatUtil.mm("<gray>Party Member</gray>")));
                    if (isLeader && !mid.equals(player.getUniqueId())) {
                        lore.add(FormatUtil.noItalic(FormatUtil.mm("<red>▶ Click to kick from party</red>")));
                        meta.getPersistentDataContainer().set(actionKey, PersistentDataType.STRING, "party-kick");
                        meta.getPersistentDataContainer().set(valueKey, PersistentDataType.STRING, name);
                    } else {
                        meta.getPersistentDataContainer().set(actionKey, PersistentDataType.STRING, "noop");
                    }
                    meta.lore(lore);
                    head.setItemMeta(meta);
                }
                inv.setItem(slot++, head);
            }
        }

        // Show invitable online players
        if (isLeader && (party == null || party.size() < PartyManager.MAX_PARTY_SIZE)) {
            for (Player other : Bukkit.getOnlinePlayers()) {
                if (other.getUniqueId().equals(player.getUniqueId())) continue;
                if (party != null && party.contains(other.getUniqueId())) continue;
                if (pm.partyOf(other.getUniqueId()) != null) continue;
                slot = nextInteriorSlot(slot, 44);
                if (slot < 0) break;
                ItemStack head = new ItemStack(Material.PLAYER_HEAD);
                if (head.getItemMeta() instanceof SkullMeta meta) {
                    meta.setOwningPlayer(other);
                    meta.displayName(FormatUtil.noItalic(FormatUtil.mm("<aqua><bold>+ Invite " + FormatUtil.escape(other.getName()) + "</bold></aqua>")));
                    meta.lore(List.of(
                            FormatUtil.noItalic(FormatUtil.mm("<gray>Available to join your party!</gray>")),
                            FormatUtil.noItalic(FormatUtil.mm("<green>▶ Click to send Party Invite</green>"))
                    ));
                    meta.getPersistentDataContainer().set(actionKey, PersistentDataType.STRING, "party-invite");
                    meta.getPersistentDataContainer().set(valueKey, PersistentDataType.STRING, other.getName());
                    head.setItemMeta(meta);
                }
                inv.setItem(slot++, head);
            }
        }

        if (party != null && isLeader && party.size() >= 2) {
            ItemStack splitBtn = button(Material.DIAMOND_SWORD, "<gold><bold>⚔ Start Party Split Fight</bold></gold>",
                    List.of("<gray>Splits your party into <red>Red</red> vs <blue>Blue</blue></gray>",
                            "<gray>and launches a live duel immediately!</gray>", "", "<green>▶ Click to pick Kit</green>"),
                    "open-party-split-kit", "");
            setGlint(splitBtn);
            inv.setItem(46, splitBtn);
        }
        if (party != null) {
            inv.setItem(47, button(Material.RED_WOOL,
                    isLeader ? "<red><bold>Disband Party</bold></red>" : "<red><bold>Leave Party</bold></red>",
                    List.of(isLeader ? "<gray>Dissolve this party for all members.</gray>" : "<gray>Leave your current party.</gray>"),
                    isLeader ? "party-disband" : "party-leave", ""));
        } else {
            inv.setItem(47, button(Material.LIME_WOOL, "<green><bold>Accept Pending Invite</bold></green>",
                    List.of("<gray>Accept the latest party invite sent to you.</gray>"), "party-accept", ""));
        }
        inv.setItem(49, button(Material.ARROW, "<yellow><bold>← Back to Player Hub</bold></yellow>", List.of(), "open-player-hub", ""));
        inv.setItem(51, button(Material.CLOCK, "<aqua><bold>🔄 Refresh</bold></aqua>", List.of(), "open-party-gui", ""));
        player.openInventory(inv);
    }

    public void openPartySplitKitPicker(Player leader) {
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.KIT_PICKER);
        Inventory inv = Bukkit.createInventory(holder, 36,
                FormatUtil.mm("<dark_gray>Party Split:</dark_gray> <light_purple><bold>Pick Kit</bold></light_purple>"));
        holder.setInventory(inv);
        fillDarkBorder(inv, 36);

        int[] slots = {10, 11, 12, 13, 14, 15, 16, 22};
        List<EventMode> kitModes = EventMode.kitModes();
        for (int i = 0; i < kitModes.size() && i < slots.length; i++) {
            EventMode km = kitModes.get(i);
            inv.setItem(slots[i], button(
                    km.icon(),
                    "<yellow><bold>" + km.displayName() + "</bold></yellow>",
                    List.of("<gray>Splits your party into Red vs Blue!</gray>", "", "<green>▶ Click to start!</green>"),
                    "party-split-start",
                    km.id()
            ));
        }
        inv.setItem(31, button(Material.ARROW, "<yellow><bold>← Back to Party</bold></yellow>", List.of(), "open-party-gui", ""));
        leader.openInventory(inv);
    }

    // -------------------------------------------------------------------------
    // 3. Match History GUI (45 slots — /event history)
    // -------------------------------------------------------------------------

    public void openMatchHistoryGui(Player viewer) {
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.MATCH_HISTORY);
        Inventory inv = Bukkit.createInventory(holder, 45,
                FormatUtil.mm("<dark_gray><bold>Clasher Events</bold></dark_gray> <gray>│</gray> <yellow><bold>📜 Match History</bold></yellow>"));
        holder.setInventory(inv);
        fillDarkBorder(inv, 45);

        List<DataStore.MatchSummary> recent = events.data().recentMatches(14);
        int slot = 10;
        for (DataStore.MatchSummary m : recent) {
            slot = nextInteriorSlot(slot, 35);
            if (slot < 0) break;
            Material icon = EventMode.fromInput(m.mode()).map(EventMode::icon).orElse(Material.PAPER);
            inv.setItem(slot++, button(
                    icon,
                    "<gold><bold>Match #" + m.id() + "</bold></gold> <gray>│</gray> <yellow>" + FormatUtil.escape(m.mode()) + "</yellow>",
                    List.of(
                            "<gray>Winner:</gray> <green><bold>" + FormatUtil.escape(m.winner()) + "</bold></green>",
                            "<gray>MVP:</gray> <aqua>" + FormatUtil.escape(m.mvp()) + "</aqua> <gray>(" + m.mvpKills() + " kills)</gray>",
                            "<gray>Duration:</gray> <white>" + FormatUtil.formatDuration(m.durationSeconds()) + "</white>"
                    ),
                    "noop",
                    ""
            ));
        }
        if (recent.isEmpty()) {
            inv.setItem(22, button(Material.BARRIER, "<gray>No Completed Matches Yet</gray>",
                    List.of("<dark_gray>Play an official event to record match history!</dark_gray>"), "noop", ""));
        }
        inv.setItem(40, button(Material.ARROW, "<yellow><bold>← Back to Player Hub</bold></yellow>", List.of(), "open-player-hub", ""));
        viewer.openInventory(inv);
    }

    // -------------------------------------------------------------------------
    // 4. Casual 1v1 Kit Picker, Auto-Queue GUI, Warmup FFA Selector, Kit Editor
    // -------------------------------------------------------------------------

    public void openCasualDuelKitPicker(Player challenger, Player target) {
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.KIT_PICKER);
        Inventory inv = Bukkit.createInventory(holder, 36,
                FormatUtil.mm("<dark_gray>1v1 Duel</dark_gray> <yellow>" + FormatUtil.escape(target.getName()) + "</yellow> <gray>│ Pick Kit</gray>"));
        holder.setInventory(inv);
        fillDarkBorder(inv, 36);

        int[] slots = {10, 11, 12, 13, 14, 15, 16, 22};
        List<EventMode> kitModes = EventMode.kitModes();
        int freeSlots = events.casualDuels() != null ? events.casualDuels().freeDuelArenaCount() : 0;
        for (int i = 0; i < kitModes.size() && i < slots.length; i++) {
            EventMode km = kitModes.get(i);
            inv.setItem(slots[i], button(
                    km.icon(),
                    "<yellow><bold>" + km.displayName() + "</bold></yellow>",
                    List.of(
                            "<gray>Opponent:</gray> <white>" + FormatUtil.escape(target.getName()) + "</white>",
                            "<gray>Duel Status:</gray> " + (freeSlots > 0 ? "<green>Open & Ready</green>" : "<red>Currently Busy</red>"),
                            "",
                            freeSlots > 0 ? "<green>▶ Click to send duel invite!</green>" : "<red>All duel arenas busy</red>"
                    ),
                    "casual-duel-send",
                    target.getName() + ":" + km.id()
            ));
        }
        inv.setItem(31, button(Material.DARK_OAK_DOOR, "<red>Cancel</red>", List.of(), "close", ""));
        challenger.openInventory(inv);
    }

    public void openDuelQueueGui(Player player) {
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.DUEL_QUEUE);
        Inventory inv = Bukkit.createInventory(holder, 36,
                FormatUtil.mm("<dark_gray><bold>🎯 1v1 Duel Queue</bold></dark_gray> <gray>│</gray> <aqua>Pick Kit</aqua>"));
        holder.setInventory(inv);
        fillDarkBorder(inv, 36);

        String myQueue = events.casualDuels() != null ? events.casualDuels().queuedKitOf(player.getUniqueId()) : null;
        int freeSlots = events.casualDuels() != null ? events.casualDuels().freeDuelArenaCount() : 0;
        int[] slots = {10, 11, 12, 13, 14, 15, 16, 22};
        List<EventMode> kitModes = EventMode.kitModes();
        for (int i = 0; i < kitModes.size() && i < slots.length; i++) {
            EventMode km = kitModes.get(i);
            int qCount = events.casualDuels() != null ? events.casualDuels().queueCount(km.id()) : 0;
            boolean inThis = km.id().equalsIgnoreCase(myQueue);
            ItemStack item = button(
                    km.icon(),
                    (inThis ? "<green><bold>✔ " : "<yellow><bold>") + km.displayName() + (inThis ? " (QUEUED)</bold></green>" : "</bold></yellow>"),
                    List.of(
                            "<gray>In Queue:</gray> <aqua><bold>" + qCount + "</bold></aqua>",
                            "<gray>Matchmaking:</gray> " + (freeSlots > 0 ? "<green>Instant Match</green>" : "<yellow>Queue Open</yellow>"),
                            "",
                            inThis ? "<red>▶ Click to leave queue</red>" : "<green>▶ Click to join 1v1 Queue!</green>"
                    ),
                    inThis ? "queue-leave" : "queue-join",
                    km.id()
            );
            if (inThis) setGlint(item);
            inv.setItem(slots[i], item);
        }

        if (myQueue != null) {
            inv.setItem(28, button(Material.RED_WOOL, "<red><bold>Leave 1v1 Queue</bold></red>",
                    List.of("<gray>Queued for <gold>" + FormatUtil.escape(myQueue) + "</gold></gray>"), "queue-leave", ""));
        } else {
            inv.setItem(28, button(Material.CAKE, "<light_purple><bold>👥 Party Duels</bold></light_purple>",
                    List.of("<gray>Manage your Party for 2v2/3v3/4v4 fights!</gray>"), "open-party-gui", ""));
        }
        inv.setItem(30, button(Material.RESPAWN_ANCHOR, "<red><bold>🔥 Warmup FFA Pits</bold></red>",
                List.of("<gray>Sword FFA & Deep Crystal Terrain!</gray>",
                        "<yellow>" + (events.warmupFfa() != null ? events.warmupFfa().playerCount() : 0) + " fighting now</yellow>"), "open-ffa-picker", ""));
        inv.setItem(31, button(Material.ARROW, "<yellow><bold>← Player Hub</bold></yellow>", List.of(), "open-player-hub", ""));
        inv.setItem(33, button(Material.ANVIL, "<green><bold>🛠 Edit Kit Layout</bold></green>",
                List.of("<gray>Customize your hotbar & offhand!</gray>"), "open-kiteditor-picker", ""));
        player.openInventory(inv);
    }

    public void openFfaSelectorGui(Player player) {
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.FFA_SELECTOR);
        Inventory inv = Bukkit.createInventory(holder, 27,
                FormatUtil.mm("<dark_gray><bold>🔥 Warmup FFA</bold></dark_gray> <gray>│</gray> <gold>Select Pit</gold>"));
        holder.setInventory(inv);
        fillDarkBorder(inv, 27);

        WarmupFfaManager ffa = events.warmupFfa();
        int swordCount = ffa != null ? ffa.playerCount(WarmupFfaManager.PitType.SWORD) : 0;
        int crystalCount = ffa != null ? ffa.playerCount(WarmupFfaManager.PitType.CRYSTAL) : 0;
        String resetIn = ffa != null ? FormatUtil.formatDuration(ffa.crystalResetRemainingSec()) : "05:00";

        inv.setItem(11, button(Material.DIAMOND_SWORD, "<yellow><bold>⚔ Sword FFA Pit</bold></yellow>", List.of(
                "<gray>Pure melee Sword warmup in the Grand Colosseum!</gray>",
                "<gray>Fighting Now:</gray> <green>" + swordCount + "</green>",
                "<gray>Kill Reward:</gray> <aqua>Full Heal + Instant Kit Refill</aqua>",
                "<gray>Live HUD:</gray> <gold>Streak, Border & Ping Sidebar</gold>",
                "",
                "<green>▶ Click to drop in!</green>"
        ), "join-ffa-sword", ""));

        ItemStack crystalItem = button(Material.RESPAWN_ANCHOR, "<light_purple><bold>💎 Deep Crystal Terrain FFA</bold></light_purple>", List.of(
                "<gray>15-block DEEP diggable earth down to Bedrock!</gray>",
                "<gray>Crystal, Anchor & Terrain PvP with auto-reset!</gray>",
                "<gray>Fighting Now:</gray> <green>" + crystalCount + "</green>",
                "<gray>Terrain Auto-Reset:</gray> <aqua>" + resetIn + "</aqua>",
                "",
                "<green>▶ Click to drop into the Crystal Pit!</green>"
        ), "join-ffa-crystal", "");
        setGlint(crystalItem);
        inv.setItem(15, crystalItem);

        if (ffa != null && ffa.isInFfa(player.getUniqueId())) {
            inv.setItem(21, button(Material.RED_BED, "<red><bold>Leave FFA Pit</bold></red>",
                    List.of("<gray>Current Streak: <gold>" + ffa.streakOf(player.getUniqueId()) + "</gold></gray>",
                            "<gray>Return cleanly to Lobby</gray>"), "leave-ffa", ""));
        }
        inv.setItem(22, button(Material.ARROW, "<yellow><bold>← Player Hub</bold></yellow>", List.of(), "open-player-hub", ""));
        player.openInventory(inv);
    }

    public void openKitEditorSelectorGui(Player player) {
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.KIT_EDITOR_SELECTOR);
        Inventory inv = Bukkit.createInventory(holder, 36,
                FormatUtil.mm("<dark_gray><bold>🛠 Kit Editor</bold></dark_gray> <gray>│</gray> <gold>Select Kit</gold>"));
        holder.setInventory(inv);
        fillDarkBorder(inv, 36);

        int[] slots = {10, 11, 12, 13, 14, 15, 16, 22};
        List<EventMode> kitModes = EventMode.kitModes();
        for (int i = 0; i < kitModes.size() && i < slots.length; i++) {
            EventMode km = kitModes.get(i);
            boolean hasCustom = !events.data().kitLayout(player.getUniqueId(), km.id()).isEmpty();
            ItemStack item = button(
                    km.icon(),
                    "<yellow><bold>" + km.displayName() + "</bold></yellow>" + (hasCustom ? " <green>[Custom]</green>" : ""),
                    List.of(
                            "<gray>Customize your hotbar, main inventory</gray>",
                            "<gray>& offhand layout for this kit!</gray>",
                            "",
                            "<green>▶ Click to open Editor</green>"
                    ),
                    "open-kit-editor",
                    km.id()
            );
            if (hasCustom) setGlint(item);
            inv.setItem(slots[i], item);
        }
        inv.setItem(31, button(Material.ARROW, "<yellow><bold>← Player Hub</bold></yellow>", List.of(), "open-player-hub", ""));
        player.openInventory(inv);
    }

    // -------------------------------------------------------------------------
    // 5. Post-Duel Inventory & Combat Analytics Viewer GUI (54 slots)
    // -------------------------------------------------------------------------

    public void openPostDuelInventoryGui(Player viewer, String token) {
        DuelSnapshotStore.PostDuelSnapshot snap = events.casualDuels() != null ? events.casualDuels().snapshots().get(token) : null;
        if (snap == null) {
            viewer.sendMessage(FormatUtil.mm(PREFIX + "<red>That post-duel inventory snapshot has expired (snapshots last 5 minutes).</red>"));
            return;
        }
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.POST_DUEL_INV);
        Inventory inv = Bukkit.createInventory(holder, 54,
                FormatUtil.mm("<dark_gray>Duel Inv:</dark_gray> " + (snap.winner() ? "<green><bold>" : "<red><bold>")
                        + FormatUtil.escape(snap.playerName()) + (snap.winner() ? "</bold></green>" : "</bold></red>")));
        holder.setInventory(inv);

        for (int i = 0; i < 4; i++) {
            if (snap.armor()[i] != null) inv.setItem(i, snap.armor()[i].clone());
        }
        if (snap.offhand() != null) inv.setItem(4, snap.offhand().clone());
        inv.setItem(5, button(Material.DIAMOND_SWORD, "<gold><bold>⚔ Combat Analytics</bold></gold>", List.of(
                "<gray>Health Left:</gray> <red>" + String.format(Locale.ROOT, "%.1f / %.0f ❤", snap.remainingHp(), snap.maxHp()) + "</red>",
                "<gray>Hits Landed:</gray> <yellow>" + snap.hitsLanded() + "</yellow> <gray>(Crits: <aqua>" + snap.critPercent() + "%</aqua>)</gray>",
                "<gray>Longest Combo:</gray> <green>" + snap.longestCombo() + " hits</green>",
                "<gray>Total Damage:</gray> <red>" + String.format(Locale.ROOT, "%.1f DMG", snap.damageDealt()) + "</red>",
                "<gray>Kit:</gray> <white>" + FormatUtil.escape(snap.kitId()) + "</white>"
        ), "noop", ""));
        inv.setItem(6, button(snap.winner() ? Material.GOLD_BLOCK : Material.RED_CONCRETE,
                snap.winner() ? "<gold><bold>🏆 MATCH WINNER</bold></gold>" : "<red><bold>💀 DEFEATED</bold></red>",
                List.of("<gray>Player:</gray> <white>" + FormatUtil.escape(snap.playerName()) + "</white>"), "noop", ""));
        inv.setItem(7, button(Material.COMPARATOR, "<aqua><bold>Ping Snapshot</bold></aqua>",
                List.of("<green>" + snap.pingMs() + "ms</green>"), "noop", ""));
        inv.setItem(8, button(Material.BARRIER, "<red>✖ Close</red>", List.of(), "close", ""));

        for (int i = 0; i < Math.min(36, snap.contents().length); i++) {
            if (snap.contents()[i] != null) inv.setItem(9 + i, snap.contents()[i].clone());
        }
        ItemStack bottom = pane(Material.BLACK_STAINED_GLASS_PANE);
        for (int s = 45; s < 54; s++) inv.setItem(s, bottom);
        viewer.openInventory(inv);
    }

    // -------------------------------------------------------------------------
    // 6. Smart Voting Router, Mode Vote & Tournament Kit Vote
    // -------------------------------------------------------------------------

    public void openSmartVoteGui(Player player) {
        if (events.isModeVoteOpen()) {
            openModeVoteGui(player);
        } else if (events.isKitVoteOpen()) {
            openKitVoteGui(player);
        } else if (events.isEventRunning() && events.isSpectator(player.getUniqueId())) {
            openVoteGui(player);
        } else {
            player.sendMessage(FormatUtil.mm(PREFIX + "<yellow>No vote is open right now! Staff can open one with <gold>/ce voteopen</gold> or <gold>/ce tournament kitvote</gold>.</yellow>"));
        }
    }

    public void openModeVoteGui(Player player) {
        if (!events.isModeVoteOpen()) {
            player.sendMessage(FormatUtil.mm(PREFIX + "<red>Mode voting is not currently open.</red>"));
            return;
        }
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.MODE_VOTE);
        Inventory inv = Bukkit.createInventory(holder, 45,
                FormatUtil.mm("<dark_gray><bold>🗳 Vote Next Mode</bold></dark_gray> <gray>(" + events.modeVoteRemaining() + "s)</gray>"));
        holder.setInventory(inv);
        fillDarkBorder(inv, 45);

        Map<String, Integer> counts = events.modeVoteCounts();
        int totalVotes = Math.max(0, events.totalModeVotes());
        String myVote = events.playerModeVote(player.getUniqueId());

        int slot = 10;
        for (EventMode mode : events.modeVoteOptions()) {
            slot = nextInteriorSlot(slot, 35);
            if (slot < 0) break;
            int votes = counts.getOrDefault(mode.id(), 0);
            boolean picked = mode.id().equalsIgnoreCase(myVote);
            int pct = totalVotes > 0 ? (int) Math.round((votes * 100.0) / totalVotes) : 0;
            ItemStack item = button(
                    mode.icon(),
                    (picked ? "<green><bold>✔ " : "<yellow><bold>") + mode.displayName() + (picked ? "</bold></green>" : "</bold></yellow>"),
                    List.of(
                            "<gray>Votes:</gray> <green><bold>" + votes + "</bold></green> <gray>(" + pct + "%)</gray>",
                            progressBarMini(pct),
                            "",
                            picked ? "<green><bold>★ YOUR CURRENT VOTE ★</bold></green>" : "<aqua>▶ Click to vote for this mode!</aqua>"
                    ),
                    "mode-vote",
                    mode.id()
            );
            if (picked) setGlint(item);
            inv.setItem(slot++, item);
        }
        inv.setItem(38, button(Material.CLOCK, "<gold><bold>Time Remaining</bold></gold>",
                List.of("<yellow>" + FormatUtil.formatDuration(events.modeVoteRemaining()) + "</yellow>"), "noop", ""));
        inv.setItem(40, button(Material.ARROW, "<yellow><bold>← Player Hub</bold></yellow>", List.of(), "open-player-hub", ""));
        inv.setItem(42, button(Material.PAPER, "<aqua><bold>Total Votes Cast</bold></aqua>",
                List.of("<green>" + totalVotes + " players voted</green>", "<gray>Click any mode to switch your vote!</gray>"), "noop", ""));
        player.openInventory(inv);
    }

    public void openKitVoteGui(Player player) {
        if (!events.isKitVoteOpen()) {
            player.sendMessage(FormatUtil.mm(PREFIX + "<red>Tournament kit voting is not currently open.</red>"));
            return;
        }
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.KIT_VOTE);
        Inventory inv = Bukkit.createInventory(holder, 36,
                FormatUtil.mm("<dark_gray><bold>🗳 Vote Tourney Kit</bold></dark_gray> <gray>(" + events.kitVoteRemaining() + "s)</gray>"));
        holder.setInventory(inv);
        fillDarkBorder(inv, 36);

        Map<String, Integer> counts = events.kitVoteCounts();
        int totalVotes = Math.max(0, events.totalKitVotes());
        String myVote = events.playerKitVote(player.getUniqueId());
        int[] slots = {10, 11, 12, 13, 14, 15, 16, 22};
        List<EventMode> kitModes = EventMode.kitModes();
        for (int i = 0; i < kitModes.size() && i < slots.length; i++) {
            EventMode km = kitModes.get(i);
            int votes = counts.getOrDefault(km.id(), 0);
            boolean picked = km.id().equalsIgnoreCase(myVote);
            int pct = totalVotes > 0 ? (int) Math.round((votes * 100.0) / totalVotes) : 0;
            ItemStack item = button(
                    km.icon(),
                    (picked ? "<green><bold>✔ " : "<yellow><bold>") + km.displayName() + (picked ? "</bold></green>" : "</bold></yellow>"),
                    List.of(
                            "<gray>Votes:</gray> <green><bold>" + votes + "</bold></green> <gray>(" + pct + "%)</gray>",
                            progressBarMini(pct),
                            "",
                            picked ? "<green><bold>★ YOUR CURRENT VOTE ★</bold></green>" : "<aqua>▶ Click to vote for this kit!</aqua>"
                    ),
                    "kit-vote",
                    km.id()
            );
            if (picked) setGlint(item);
            inv.setItem(slots[i], item);
        }
        inv.setItem(31, button(Material.CLOCK, "<gold><bold>Kit Vote Timer</bold></gold>",
                List.of("<yellow>" + FormatUtil.formatDuration(events.kitVoteRemaining()) + " left</yellow>",
                        "<gray>Total Votes: <green>" + totalVotes + "</green></gray>"), "noop", ""));
        player.openInventory(inv);
    }

    // -------------------------------------------------------------------------
    // 7. Tournament Squad Manager GUI (Works for Bracket & FFA Squads!)
    // -------------------------------------------------------------------------

    public void openSquadManagerGui(Player viewer) {
        if ((!events.isEventOpen() && !events.isEventRunning()) || events.eventMode() != EventMode.TOURNAMENT) {
            viewer.sendMessage(FormatUtil.mm(PREFIX + "<red>No tournament is currently active.</red>"));
            return;
        }
        TournamentSquadManager sqMgr = events.squads();
        TournamentSquadManager.TournamentTeam myTeam = sqMgr.teamOf(viewer.getUniqueId());
        if (myTeam == null) {
            viewer.sendMessage(FormatUtil.mm(PREFIX + "<red>Join the tournament first with <yellow>/event join</yellow>!</red>"));
            return;
        }
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.SQUAD_MANAGER);
        Inventory inv = Bukkit.createInventory(holder, 54,
                FormatUtil.mm("<dark_gray><bold>Squad Manager</bold></dark_gray> <gray>│</gray> <gold>" + FormatUtil.escape(myTeam.name()) + "</gold>"));
        holder.setInventory(inv);
        fillDarkBorder(inv, 54);

        boolean isLeader = viewer.getUniqueId().equals(myTeam.leader());
        List<String> myLore = new ArrayList<>();
        myLore.add("<gray>Format:</gray> <aqua>" + sqMgr.formatLabel() + " Tournament</aqua>");
        myLore.add("<gray>Style:</gray> <light_purple>" + (sqMgr.isFfaStyle() ? "Battle Royale Squads (1 Arena)" : "Single-Elimination Bracket") + "</light_purple>");
        myLore.add("<gray>Size:</gray> <green>" + myTeam.size() + "/" + sqMgr.teamSize() + "</green>");
        myLore.add("<gray>Members:</gray>");
        for (UUID m : myTeam.members()) {
            String n = safeName(m);
            myLore.add("  " + (m.equals(myTeam.leader()) ? "<gold>★ " : "<white>• ") + FormatUtil.escape(n) + (m.equals(myTeam.leader()) ? " (Leader)</gold>" : "</white>"));
        }
        myLore.add("");
        myLore.add("<yellow>Rename:</yellow> <gray>/event squad name <TeamName></gray>");
        myLore.add("<yellow>Squad Chat:</yellow> <gray>@message or /event tc <msg></gray>");
        inv.setItem(4, button(Material.TOTEM_OF_UNDYING, "<gold><bold>Squad #" + myTeam.id() + " — " + FormatUtil.escape(myTeam.name()) + "</bold></gold>", myLore, "noop", ""));

        if (myTeam.size() > 1 && events.isEventOpen() && !sqMgr.isInvitesLocked()) {
            inv.setItem(47, button(Material.RED_WOOL, "<red><bold>Leave Squad</bold></red>",
                    List.of("<gray>Leave this squad and become solo</gray>", "<gray>(you stay registered in the tournament).</gray>"), "squad-leave", ""));
        }
        inv.setItem(49, button(Material.FILLED_MAP, "<aqua><bold>Live " + (sqMgr.isFfaStyle() ? "Squads & Standings" : "Bracket & Up Next") + "</bold></aqua>",
                List.of("<gray>View all " + sqMgr.allTeams().size() + " registered squads & matchups!</gray>"), "open-bracket", ""));
        inv.setItem(51, button(Material.CLOCK, "<yellow><bold>🔄 Refresh Roster</bold></yellow>",
                List.of("<gray>Reload available players to invite.</gray>"), "open-squad", ""));

        int slot = 10;
        for (UUID m : myTeam.members()) {
            if (m.equals(viewer.getUniqueId())) continue;
            slot = nextInteriorSlot(slot, 44);
            if (slot < 0) break;
            Player mp = Bukkit.getPlayer(m);
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            if (head.getItemMeta() instanceof SkullMeta meta) {
                if (mp != null) meta.setOwningPlayer(mp);
                String n = safeName(m);
                meta.displayName(FormatUtil.noItalic(FormatUtil.mm("<green><bold>★ Teammate: " + FormatUtil.escape(n) + "</bold></green>")));
                List<Component> lore = new ArrayList<>();
                lore.add(FormatUtil.noItalic(FormatUtil.mm("<gray>In your squad (" + FormatUtil.escape(myTeam.name()) + ")</gray>")));
                if (isLeader && events.isEventOpen() && !sqMgr.isInvitesLocked()) {
                    lore.add(FormatUtil.noItalic(FormatUtil.mm("<red>▶ Click to kick from squad</red>")));
                    meta.getPersistentDataContainer().set(actionKey, PersistentDataType.STRING, "squad-kick");
                    meta.getPersistentDataContainer().set(valueKey, PersistentDataType.STRING, n);
                } else {
                    meta.getPersistentDataContainer().set(actionKey, PersistentDataType.STRING, "noop");
                }
                meta.lore(lore);
                head.setItemMeta(meta);
            }
            inv.setItem(slot++, head);
        }

        if (events.isEventOpen() && sqMgr.isTeamMode() && isLeader && myTeam.size() < sqMgr.teamSize() && !sqMgr.isInvitesLocked()) {
            for (UUID pid : events.participants()) {
                if (myTeam.contains(pid)) continue;
                TournamentSquadManager.TournamentTeam other = sqMgr.teamOf(pid);
                if (other == null || other.size() > 1) continue;
                Player target = Bukkit.getPlayer(pid);
                if (target == null) continue;
                slot = nextInteriorSlot(slot, 44);
                if (slot < 0) break;
                ItemStack head = new ItemStack(Material.PLAYER_HEAD);
                if (head.getItemMeta() instanceof SkullMeta meta) {
                    meta.setOwningPlayer(target);
                    meta.displayName(FormatUtil.noItalic(FormatUtil.mm("<aqua><bold>+ Invite " + FormatUtil.escape(target.getName()) + "</bold></aqua>")));
                    meta.lore(List.of(
                            FormatUtil.noItalic(FormatUtil.mm("<gray>Solo player in Tournament Hall</gray>")),
                            FormatUtil.noItalic(FormatUtil.mm("<green>▶ Click to send Squad Invite!</green>"))
                    ));
                    meta.getPersistentDataContainer().set(actionKey, PersistentDataType.STRING, "squad-invite");
                    meta.getPersistentDataContainer().set(valueKey, PersistentDataType.STRING, target.getName());
                    head.setItemMeta(meta);
                }
                inv.setItem(slot++, head);
            }
        }
        viewer.openInventory(inv);
    }

    // -------------------------------------------------------------------------
    // 8. UPGRADED Live Bracket & Upcoming Fights / FFA Squads Standings GUI (54 slots)
    // -------------------------------------------------------------------------

    public void openBracketViewerGui(Player viewer) {
        if ((!events.isEventOpen() && !events.isEventRunning()) || events.eventMode() != EventMode.TOURNAMENT) {
            viewer.sendMessage(FormatUtil.mm(PREFIX + "<red>No tournament is currently active.</red>"));
            return;
        }
        TournamentSquadManager sqMgr = events.squads();
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.BRACKET_VIEWER);
        String guiTitle = sqMgr.isFfaStyle()
                ? "<dark_gray><bold>🔥 " + sqMgr.formatLabel() + " Standings</bold></dark_gray>"
                : "<dark_gray><bold>🏆 " + sqMgr.formatLabel().toUpperCase(Locale.ROOT) + " Bracket & Up Next</bold></dark_gray>";
        Inventory inv = Bukkit.createInventory(holder, 54, FormatUtil.mm(guiTitle));
        holder.setInventory(inv);
        fillDarkBorder(inv, 54);

        if (sqMgr.isFfaStyle()) {
            renderFfaTournamentStandings(inv, viewer, sqMgr);
        } else {
            renderBracketAndUpcomingQueue(inv, viewer, sqMgr);
        }

        if (events.isEventOpen() && sqMgr.isTeamMode() && events.participants().contains(viewer.getUniqueId())) {
            inv.setItem(46, button(Material.TOTEM_OF_UNDYING, "<gold><bold>Manage My Squad</bold></gold>",
                    List.of("<gray>Invite friends or leave your squad</gray>"), "open-squad", ""));
        }
        if (viewer.hasPermission("clasherevents.admin")) {
            inv.setItem(48, button(Material.COMMAND_BLOCK, "<red><bold>Admin Tourney Controls</bold></red>",
                    List.of("<gray>Open Admin " + (sqMgr.isFfaStyle() ? "FFA" : "Bracket") + " Tournament GUI</gray>"),
                    sqMgr.isFfaStyle() ? "admin-sub-ffa-tourney" : "admin-sub-bracket-tourney", ""));
        }
        inv.setItem(50, button(Material.ARROW, "<yellow><bold>← Player Hub</bold></yellow>", List.of(), "open-player-hub", ""));
        inv.setItem(52, button(Material.CLOCK, "<aqua><bold>🔄 Refresh</bold></aqua>", List.of(), "open-bracket", ""));
        viewer.openInventory(inv);
    }

    private void renderBracketAndUpcomingQueue(Inventory inv, Player viewer, TournamentSquadManager sqMgr) {
        TournamentSquadManager.ActiveMatchup cur = sqMgr.currentMatchup();
        List<TournamentSquadManager.MatchPair> upcoming = sqMgr.upcomingMatchups();
        TournamentSquadManager.MatchPair nextUp = sqMgr.peekNextMatchup();

        // Top Row Spotlight: Slot 2 = LIVE NOW | Slot 4 = UP NEXT #1 | Slot 6 = ON DECK / ROUND INFO
        if (cur != null) {
            List<String> liveLore = new ArrayList<>();
            liveLore.add("<gold><bold>" + cur.seriesBadge() + "</bold></gold>");
            liveLore.add("<gray>Kit:</gray> <aqua>" + FormatUtil.escape(events.selectedKit()) + "</aqua>");
            liveLore.add("");
            liveLore.add("<red><bold>" + FormatUtil.escape(cur.teamA().name()) + ":</bold></red> <white>" + FormatUtil.escape(rosterNames(cur.teamA())) + "</white>");
            liveLore.add("<blue><bold>" + FormatUtil.escape(cur.teamB().name()) + ":</bold></blue> <white>" + FormatUtil.escape(rosterNames(cur.teamB())) + "</white>");
            ItemStack liveCard = button(Material.DIAMOND_SWORD,
                    "<red><bold>⚔ FIGHTING NOW</bold></red>",
                    liveLore, "noop", "");
            setGlint(liveCard);
            inv.setItem(2, liveCard);
        } else {
            inv.setItem(2, button(Material.GOLDEN_HELMET,
                    "<gold><bold>" + sqMgr.formatLabel().toUpperCase(Locale.ROOT) + " — " + (events.isEventOpen() ? "Registration" : "Round " + sqMgr.currentRound()) + "</bold></gold>",
                    List.of(
                            "<gray>Kit:</gray> <aqua>" + FormatUtil.escape(events.selectedKit()) + "</aqua>",
                            "<gray>Squads:</gray> <yellow>" + sqMgr.allTeams().size() + "</yellow> <gray>(" + sqMgr.readyTeamCount() + " full)</gray>",
                            "<gray>Finals:</gray> <gold>" + (sqMgr.isBo3Finals() ? "Best-of-3" : "Best-of-1") + "</gold>"
                    ), "noop", ""));
        }

        if (nextUp != null) {
            boolean viewerInNext = nextUp.teamA().contains(viewer.getUniqueId()) || nextUp.teamB().contains(viewer.getUniqueId());
            List<String> nextLore = new ArrayList<>();
            if (viewerInNext) nextLore.add("<gold><bold>⚡ YOU ARE UP NEXT! GET READY! ⚡</bold></gold>");
            nextLore.add("<red><bold>" + FormatUtil.escape(nextUp.teamA().name()) + "</bold></red> <gray>vs</gray> <blue><bold>" + FormatUtil.escape(nextUp.teamB().name()) + "</bold></blue>");
            nextLore.add("<gray>Red:</gray> <white>" + FormatUtil.escape(rosterNames(nextUp.teamA())) + "</white>");
            nextLore.add("<gray>Blue:</gray> <white>" + FormatUtil.escape(rosterNames(nextUp.teamB())) + "</white>");
            ItemStack upNextCard = button(
                    Material.EMERALD,
                    "<green><bold>⏭ UP NEXT FIGHT</bold></green>",
                    nextLore, "noop", "");
            setGlint(upNextCard);
            inv.setItem(4, upNextCard);
        } else {
            inv.setItem(4, button(Material.PAPER, "<gray><bold>⏭ UP NEXT</bold></gray>",
                    List.of(events.isEventOpen() ? "<yellow>Bracket seeds when registration starts!</yellow>"
                            : (sqMgr.championTeam() != null ? "<gold>🏆 Champion: " + FormatUtil.escape(sqMgr.championTeam().name()) + "</gold>"
                            : "<gray>Next round seeds after this match!</gray>")), "noop", ""));
        }

        List<String> deckLore = new ArrayList<>();
        deckLore.add("<gray>Round:</gray> <yellow>" + sqMgr.currentRound() + "</yellow>");
        deckLore.add("<gray>Queued Fights:</gray> <aqua>" + upcoming.size() + "</aqua>");
        deckLore.add("<gray>Advanced:</gray> <green>" + sqMgr.roundWinners().size() + " squad(s)</green>");
        if (sqMgr.lastByeTeam() != null) {
            deckLore.add("<gray>Round Bye:</gray> <gold>" + FormatUtil.escape(sqMgr.lastByeTeam().name()) + "</gold>");
        }
        inv.setItem(6, button(Material.COMPASS, "<aqua><bold>📋 Round Overview</bold></aqua>", deckLore, "noop", ""));

        // Row 1 (Slots 10..16): Dedicated UPCOMING FIGHTS QUEUE STRIP!
        if (!upcoming.isEmpty()) {
            for (int i = 0; i < Math.min(7, upcoming.size()); i++) {
                TournamentSquadManager.MatchPair mp = upcoming.get(i);
                boolean isNext = (i == 0);
                boolean mine = mp.teamA().contains(viewer.getUniqueId()) || mp.teamB().contains(viewer.getUniqueId());
                List<String> mLore = new ArrayList<>();
                if (mine) mLore.add("<gold><bold>★ YOUR UPCOMING FIGHT! ★</bold></gold>");
                mLore.add("<red>" + FormatUtil.escape(mp.teamA().name()) + "</red> <gray>(" + FormatUtil.escape(rosterNames(mp.teamA())) + ")</gray>");
                mLore.add("<gray>  vs</gray>");
                mLore.add("<blue>" + FormatUtil.escape(mp.teamB().name()) + "</blue> <gray>(" + FormatUtil.escape(rosterNames(mp.teamB())) + ")</gray>");
                ItemStack matchCard = button(
                        isNext ? Material.EMERALD_BLOCK : Material.PAPER,
                        (isNext ? "<green><bold>⏭ NEXT #" : "<yellow><bold>Fight #") + (i + 1) + ": "
                                + FormatUtil.escape(mp.teamA().name()) + " vs " + FormatUtil.escape(mp.teamB().name())
                                + (isNext ? "</bold></green>" : "</bold></yellow>"),
                        mLore, "noop", "");
                if (isNext || mine) setGlint(matchCard);
                inv.setItem(10 + i, matchCard);
            }
        } else {
            inv.setItem(13, button(Material.LIGHT_GRAY_STAINED_GLASS_PANE,
                    "<gray>Upcoming Fights Queue</gray>",
                    List.of(events.isEventOpen()
                            ? "<yellow>Matchups will appear here as soon as the tournament starts!</yellow>"
                            : "<gray>No more fights queued in Round " + sqMgr.currentRound() + ".</gray>"),
                    "noop", ""));
        }

        // Rows 2–4 (Slots 19..43): All Registered Squads / Players
        int slot = 19;
        for (TournamentSquadManager.TournamentTeam team : sqMgr.allTeams()) {
            slot = nextInteriorSlot(slot, 44);
            if (slot < 0) break;
            boolean isChamp = sqMgr.championTeam() != null && sqMgr.championTeam().id() == team.id();
            boolean isFighting = cur != null && (cur.teamA().id() == team.id() || cur.teamB().id() == team.id());
            boolean isUpNext = nextUp != null && (nextUp.teamA().id() == team.id() || nextUp.teamB().id() == team.id());
            Material mat = isChamp ? Material.GOLD_BLOCK
                    : isFighting ? Material.DIAMOND_SWORD
                    : isUpNext ? Material.EMERALD_BLOCK
                    : team.isEliminated() ? Material.RED_STAINED_GLASS
                    : team.size() >= sqMgr.teamSize() ? Material.LIME_CONCRETE
                    : Material.YELLOW_CONCRETE;
            String stateTag = isChamp ? "<gold><bold>🏆 CHAMPION</bold></gold>"
                    : isFighting ? "<red><bold>⚔ FIGHTING NOW</bold></red>"
                    : isUpNext ? "<green><bold>⏭ UP NEXT</bold></green>"
                    : team.isEliminated() ? "<red>✖ Eliminated</red>"
                    : team.size() >= sqMgr.teamSize() ? "<green>✔ Ready (" + team.size() + "/" + sqMgr.teamSize() + ")</green>"
                    : "<yellow>⏳ Forming (" + team.size() + "/" + sqMgr.teamSize() + ")</yellow>";
            List<String> lore = new ArrayList<>();
            lore.add(stateTag);
            lore.add("<gray>Roster:</gray>");
            for (UUID m : team.members()) {
                lore.add("  " + (m.equals(team.leader()) ? "<gold>★ " : "<white>• ") + FormatUtil.escape(safeName(m)) + (m.equals(team.leader()) ? "</gold>" : "</white>"));
            }
            ItemStack card = button(mat, "<gold>#" + team.id() + "</gold> <yellow><bold>" + FormatUtil.escape(team.name()) + "</bold></yellow>", lore, "noop", "");
            if (isChamp || isFighting || isUpNext) setGlint(card);
            inv.setItem(slot++, card);
        }
    }

    private void renderFfaTournamentStandings(Inventory inv, Player viewer, TournamentSquadManager sqMgr) {
        int bInt = (int) Math.round(events.currentBorderSize());
        inv.setItem(4, button(Material.TOTEM_OF_UNDYING,
                "<light_purple><bold>🔥 " + sqMgr.formatLabel().toUpperCase(Locale.ROOT) + " TOURNAMENT</bold></light_purple>",
                List.of(
                        "<gray>Kit:</gray> <aqua>" + FormatUtil.escape(events.selectedKit()) + "</aqua>",
                        "<gray>Squads Alive:</gray> <green><bold>" + sqMgr.aliveTeamCount() + "</bold></green><gray>/" + sqMgr.allTeams().size() + "</gray>",
                        "<gray>Fighters Alive:</gray> <yellow>" + events.alive().size() + "</yellow>",
                        "<gray>Border:</gray> " + (bInt > 0 ? "<red>" + bInt + "x" + bInt + "</red>" : "<gray>Registration</gray>")
                ), "noop", ""));

        List<TournamentSquadManager.TournamentTeam> sorted = new ArrayList<>(sqMgr.allTeams());
        sorted.sort(Comparator.comparing(TournamentSquadManager.TournamentTeam::isEliminated)
                .thenComparingInt(TournamentSquadManager.TournamentTeam::id));

        int slot = 10;
        for (TournamentSquadManager.TournamentTeam team : sorted) {
            slot = nextInteriorSlot(slot, 44);
            if (slot < 0) break;
            boolean isChamp = sqMgr.championTeam() != null && sqMgr.championTeam().id() == team.id();
            boolean isMine = team.contains(viewer.getUniqueId());
            int aliveCount = 0;
            for (UUID m : team.members()) if (events.isAlive(m)) aliveCount++;

            Material mat = isChamp ? Material.GOLD_BLOCK
                    : team.isEliminated() ? Material.RED_STAINED_GLASS
                    : isMine ? Material.EMERALD_BLOCK
                    : Material.LIME_CONCRETE;
            String badge = isChamp ? "<gold><bold>🏆 CHAMPION SQUAD</bold></gold>"
                    : team.isEliminated() ? "<red>✖ Eliminated</red>"
                    : events.isEventRunning() ? "<green>✔ Alive (" + aliveCount + "/" + team.size() + ")</green>"
                    : (team.size() >= sqMgr.teamSize() ? "<green>✔ Ready (" + team.size() + "/" + sqMgr.teamSize() + ")</green>"
                    : "<yellow>⏳ Forming (" + team.size() + "/" + sqMgr.teamSize() + ")</yellow>");
            List<String> lore = new ArrayList<>();
            lore.add(badge);
            if (isMine) lore.add("<aqua><bold>★ YOUR SQUAD ★</bold></aqua>");
            lore.add("<gray>Members:</gray>");
            for (UUID m : team.members()) {
                boolean mAlive = !events.isEventRunning() || events.isAlive(m);
                lore.add("  " + (mAlive ? "<green>• " : "<dark_gray><st>• ") + FormatUtil.escape(safeName(m)) + (mAlive ? "</green>" : "</st></dark_gray>"));
            }
            ItemStack card = button(mat, "<gold>#" + team.id() + "</gold> <yellow><bold>" + FormatUtil.escape(team.name()) + "</bold></yellow>", lore, "noop", "");
            if (isChamp || isMine) setGlint(card);
            inv.setItem(slot++, card);
        }
    }

    // -------------------------------------------------------------------------
    // 9. Multi-Tab Leaderboard GUI (45 slots — with Personal Stats Card!)
    // -------------------------------------------------------------------------

    public void openLeaderboardGui(Player viewer, String tabRaw) {
        String tab = tabRaw == null ? "elo" : tabRaw.toLowerCase(Locale.ROOT);
        if (!List.of("elo", "wins", "kills", "points").contains(tab)) tab = "elo";

        String titleLabel = switch (tab) {
            case "wins" -> "Top Wins";
            case "kills" -> "Top Kills";
            case "points" -> "Audience Points";
            default -> "Top Elo";
        };
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.LEADERBOARD);
        Inventory inv = Bukkit.createInventory(holder, 45,
                FormatUtil.mm("<dark_gray><bold>🏆 Leaderboards</bold></dark_gray> <gray>│</gray> <gold>" + titleLabel + "</gold>"));
        holder.setInventory(inv);
        fillDarkBorder(inv, 45);

        // Top Center: Viewer's own quick stats!
        DataStore.PlayerStats my = events.data().stats(viewer.getUniqueId());
        inv.setItem(4, button(Material.NETHER_STAR,
                "<gold><bold>Your Stats — " + FormatUtil.escape(viewer.getName()) + "</bold></gold>",
                List.of(
                        "<gray>Rank:</gray> " + my.rankBadgeMini() + " <gold>(" + my.elo() + " Elo)</gold>",
                        "<gray>Wins:</gray> <yellow>" + my.wins() + "</yellow> <dark_gray>│</dark_gray> <gray>Kills:</gray> <red>" + my.kills() + "</red> <dark_gray>│</dark_gray> <aqua>K/D " + my.kdFormatted() + "</aqua>",
                        "<gray>Audience Points:</gray> <light_purple>" + events.data().audiencePoints(viewer.getUniqueId()) + "</light_purple>"
                ), "noop", ""));

        List<DataStore.LeaderboardEntry> entries = switch (tab) {
            case "wins" -> events.data().topWins(14);
            case "kills" -> events.data().topKills(14);
            case "points" -> events.data().topAudiencePoints(14);
            default -> events.data().topElo(14);
        };

        int slot = 10;
        for (int i = 0; i < entries.size(); i++) {
            slot = nextInteriorSlot(slot, 35);
            if (slot < 0) break;
            DataStore.LeaderboardEntry e = entries.get(i);
            Material mat = i == 0 ? Material.GOLD_BLOCK : i == 1 ? Material.IRON_BLOCK : i == 2 ? Material.COPPER_BLOCK : Material.PAPER;
            String valueLine = switch (tab) {
                case "wins" -> "<yellow><bold>" + e.value() + " Wins</bold></yellow> <gray>(Elo " + e.secondary() + ")</gray>";
                case "kills" -> "<red><bold>" + e.value() + " Kills</bold></red> <gray>(" + e.secondary() + " Deaths)</gray>";
                case "points" -> "<aqua><bold>" + e.value() + " Audience Points</bold></aqua>";
                default -> "<gold><bold>" + e.value() + " Elo</bold></gold> <gray>(" + e.secondary() + " Wins)</gray>";
            };
            ItemStack item = button(mat,
                    "<gold><bold>#" + (i + 1) + "</bold></gold> <white>" + FormatUtil.escape(e.name()) + "</white>",
                    List.of(valueLine), "noop", "");
            if (i < 3) setGlint(item);
            inv.setItem(slot++, item);
        }

        if (entries.isEmpty()) {
            inv.setItem(22, button(Material.BARRIER, "<gray>No leaderboard data yet</gray>", List.of("<dark_gray>Play an event to rank up!</dark_gray>"), "noop", ""));
        }

        inv.setItem(38, button(Material.NETHER_STAR, (tab.equals("elo") ? "<green><bold>● " : "<yellow>") + "Top Elo" + (tab.equals("elo") ? "</bold></green>" : "</yellow>"), List.of("<gray>Sort by Elo rating</gray>"), "lb-tab", "elo"));
        inv.setItem(39, button(Material.GOLDEN_HELMET, (tab.equals("wins") ? "<green><bold>● " : "<yellow>") + "Top Wins" + (tab.equals("wins") ? "</bold></green>" : "</yellow>"), List.of("<gray>Sort by Event Wins</gray>"), "lb-tab", "wins"));
        inv.setItem(40, button(Material.ARROW, "<yellow><bold>← Player Hub</bold></yellow>", List.of(), "open-player-hub", ""));
        inv.setItem(41, button(Material.DIAMOND_SWORD, (tab.equals("kills") ? "<green><bold>● " : "<yellow>") + "Top Kills" + (tab.equals("kills") ? "</bold></green>" : "</yellow>"), List.of("<gray>Sort by PvP Kills</gray>"), "lb-tab", "kills"));
        inv.setItem(42, button(Material.GOLD_INGOT, (tab.equals("points") ? "<green><bold>● " : "<yellow>") + "Audience Points" + (tab.equals("points") ? "</bold></green>" : "</yellow>"), List.of("<gray>Sort by Prediction Points</gray>"), "lb-tab", "points"));
        viewer.openInventory(inv);
    }

    // -------------------------------------------------------------------------
    // 10. Kit Preview, Personal Kit Layout Editor, Winner Prediction & Spectate
    // -------------------------------------------------------------------------

    public void openKitPreview(Player viewer, String kitId) {
        YamlConfiguration kit = kits.get(kitId);
        if (kit == null) {
            viewer.sendMessage(FormatUtil.mm(PREFIX + "<red>Unknown kit: " + FormatUtil.escape(kitId) + "</red>"));
            return;
        }
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.KIT_PREVIEW);
        Inventory inv = Bukkit.createInventory(holder, 54,
                FormatUtil.mm("<dark_gray>Kit Preview:</dark_gray> <gold><bold>" + FormatUtil.escape(kitId) + "</bold></gold>"));
        holder.setInventory(inv);

        ItemStack[] armor = kits.buildArmor(kit);
        for (int i = 0; i < 4; i++) {
            if (armor[i] != null) inv.setItem(i, armor[i]);
        }
        ItemStack offhand = kits.buildOffhand(kit);
        if (offhand != null) inv.setItem(4, offhand);
        ItemStack divider = pane(Material.BLACK_STAINED_GLASS_PANE);
        for (int s = (offhand != null ? 5 : 4); s < 8; s++) inv.setItem(s, divider);
        inv.setItem(8, button(Material.BARRIER, "<red>✖ Close</red>", List.of(), "close", ""));

        for (var entry : kits.buildItems(kit).entrySet()) {
            int slot = Math.min(44, 9 + Math.max(0, Math.min(35, entry.getKey())));
            inv.setItem(slot, entry.getValue());
        }
        for (int s = 45; s < 54; s++) inv.setItem(s, divider);
        viewer.openInventory(inv);
    }

    public void openKitLayoutEditor(Player viewer, String kitId) {
        YamlConfiguration kit = kits.get(kitId);
        if (kit == null) {
            viewer.sendMessage(FormatUtil.mm(PREFIX + "<red>Unknown kit: " + FormatUtil.escape(kitId) + "</red>"));
            return;
        }
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.KIT_EDITOR);
        Inventory inv = Bukkit.createInventory(holder, 54,
                FormatUtil.mm("<dark_gray>Kit Editor:</dark_gray> <gold><bold>" + FormatUtil.escape(kitId) + "</bold></gold>"));
        holder.setInventory(inv);

        ItemStack[] armor = kits.buildArmor(kit);
        for (int i = 0; i < 4; i++) {
            if (armor[i] != null) inv.setItem(i, armor[i]);
        }
        inv.setItem(5, button(Material.BOOK, "<aqua><bold>How To Customize</bold></aqua>", List.of(
                "<gray>1. Click any item slot to select it</gray>",
                "<gray>2. Click a 2nd slot to <yellow>SWAP</yellow> them</gray>",
                "<gray>3. Click <green>Save Layout</green> to lock it in!</gray>",
                "",
                "<yellow>Slot 5 (top):</yellow> <gray>Offhand</gray>",
                "<yellow>Row 2:</yellow> <gray>Hotbar (1-9)</gray>",
                "<yellow>Rows 3-5:</yellow> <gray>Main Inventory</gray>"
        ), "noop", ""));
        inv.setItem(6, button(Material.RED_DYE, "<red><bold>Reset Default</bold></red>",
                List.of("<gray>Restore default slot order for this kit.</gray>"), "kit-reset", kitId));
        inv.setItem(7, button(Material.LIME_WOOL, "<green><bold>✔ Save Layout</bold></green>",
                List.of("<gray>Save your custom hotbar & offhand order!</gray>"), "kit-save", kitId));
        inv.setItem(8, button(Material.BARRIER, "<gray>✖ Close</gray>", List.of(), "close", ""));

        Map<Integer, ItemStack> rawDefaults = kits.buildAllInventorySlots(kit);
        Map<Integer, ItemStack> tagged = new LinkedHashMap<>();
        for (Map.Entry<Integer, ItemStack> e : rawDefaults.entrySet()) {
            ItemStack copy = e.getValue().clone();
            ItemMeta meta = copy.getItemMeta();
            if (meta != null) {
                meta.getPersistentDataContainer().set(origSlotKey, PersistentDataType.INTEGER, e.getKey());
                copy.setItemMeta(meta);
            }
            tagged.put(e.getKey(), copy);
        }

        Map<Integer, Integer> saved = events.data().kitLayout(viewer.getUniqueId(), kitId);
        Map<Integer, ItemStack> arranged = KitManager.applyCustomLayout(tagged, saved);
        for (Map.Entry<Integer, ItemStack> e : arranged.entrySet()) {
            int invSlot = e.getKey();
            int guiSlot = (invSlot == KitManager.OFFHAND_SLOT) ? 4 : (9 + invSlot);
            if (guiSlot == 4 || (guiSlot >= 9 && guiSlot <= 44)) {
                inv.setItem(guiSlot, e.getValue());
            }
        }
        ItemStack bottomPane = pane(Material.BLACK_STAINED_GLASS_PANE);
        for (int s = 45; s < 54; s++) inv.setItem(s, bottomPane);

        viewer.openInventory(inv);
        editorSessions.put(viewer.getUniqueId(), new EditorSession(kitId, inv));
    }

    private static boolean isEditableKitGuiSlot(int guiSlot) {
        return guiSlot == 4 || (guiSlot >= 9 && guiSlot <= 44);
    }

    private static int guiSlotToInvSlot(int guiSlot) {
        return guiSlot == 4 ? KitManager.OFFHAND_SLOT : (guiSlot - 9);
    }

    public void openVoteGui(Player viewer) {
        if (!events.isSpectator(viewer.getUniqueId())) {
            viewer.sendMessage(FormatUtil.mm(PREFIX + "<red>Spectate the live event before predicting a winner.</red>"));
            return;
        }
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.VOTE_PREDICTION);
        Inventory inv = Bukkit.createInventory(holder, 45, FormatUtil.mm("<dark_gray><bold>🎯 Predict the Winner</bold></dark_gray>"));
        holder.setInventory(inv);
        fillDarkBorder(inv, 45);

        int slot = 10;
        Map<UUID, Integer> crowdVotes = events.predictionVoteCounts();
        UUID myPick = events.playerPredictionVote(viewer.getUniqueId());
        for (UUID id : events.alive()) {
            Player fighter = Bukkit.getPlayer(id);
            if (fighter == null) continue;
            slot = nextInteriorSlot(slot, 35);
            if (slot < 0) break;

            boolean isMine = id.equals(myPick);
            int voteCount = crowdVotes.getOrDefault(id, 0);
            TournamentSquadManager.TournamentTeam sq = events.eventMode() == EventMode.TOURNAMENT ? events.squads().teamOf(id) : null;
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            if (head.getItemMeta() instanceof SkullMeta meta) {
                meta.setOwningPlayer(fighter);
                meta.displayName(FormatUtil.noItalic(FormatUtil.mm((isMine ? "<green><bold>✔ " : "<yellow><bold>")
                        + FormatUtil.escape(fighter.getName()) + (isMine ? "</bold></green>" : "</bold></yellow>"))));
                List<Component> lore = new ArrayList<>();
                if (sq != null && events.squads().isTeamMode()) {
                    lore.add(FormatUtil.noItalic(FormatUtil.mm("<gray>Squad:</gray> <gold>" + FormatUtil.escape(sq.name()) + "</gold>")));
                }
                lore.add(FormatUtil.noItalic(FormatUtil.mm("<gray>Crowd Votes:</gray> <aqua><bold>" + voteCount + "</bold></aqua>")));
                lore.add(FormatUtil.noItalic(FormatUtil.mm(isMine ? "<green><bold>★ YOUR PREDICTION ★</bold></green>" : "<gray>▶ Click to predict as winner!</gray>")));
                lore.add(FormatUtil.noItalic(FormatUtil.mm("<green>Correct predictions earn audience points.</green>")));
                meta.lore(lore);
                if (isMine) meta.setEnchantmentGlintOverride(true);
                meta.getPersistentDataContainer().set(actionKey, PersistentDataType.STRING, "vote");
                meta.getPersistentDataContainer().set(valueKey, PersistentDataType.STRING, fighter.getName());
                head.setItemMeta(meta);
            }
            inv.setItem(slot++, head);
        }
        viewer.openInventory(inv);
    }

    public void openSpectateGui(Player viewer) {
        openSpectateGui(viewer, 0);
    }

    private void openSpectateGui(Player viewer, int requestedPage) {
        if (!events.isWatchable()) {
            viewer.sendMessage(FormatUtil.mm(PREFIX + "<yellow>There is no live event to spectate.</yellow>"));
            return;
        }
        List<Player> targets = new ArrayList<>();
        for (UUID id : events.alive()) {
            Player target = Bukkit.getPlayer(id);
            if (target != null && !target.equals(viewer)) targets.add(target);
        }
        if (targets.isEmpty()) {
            viewer.sendMessage(FormatUtil.mm(PREFIX + "<red>No active fighters to spectate.</red>"));
            return;
        }
        EventMenuHolder holder = new EventMenuHolder(EventMenuHolder.ViewType.SPECTATE_FIGHTER);
        Inventory inv = Bukkit.createInventory(holder, 45, FormatUtil.mm("<dark_gray><bold>👁 Spectate Fighter</bold></dark_gray>"));
        holder.setInventory(inv);
        fillDarkBorder(inv, 45);

        int perPage = 21;
        int lastPage = (targets.size() - 1) / perPage;
        int page = Math.clamp(requestedPage, 0, lastPage);
        if (page > 0) inv.setItem(36, button(Material.ARROW, "<yellow>← Previous Page</yellow>", List.of(), "spec-page", String.valueOf(page - 1)));
        if (page < lastPage) inv.setItem(44, button(Material.ARROW, "<yellow>Next Page →</yellow>", List.of(), "spec-page", String.valueOf(page + 1)));
        int slot = 10;
        for (Player target : targets.subList(page * perPage, Math.min((page + 1) * perPage, targets.size()))) {
            slot = nextInteriorSlot(slot, 35);
            TournamentSquadManager.TournamentTeam sq = events.eventMode() == EventMode.TOURNAMENT ? events.squads().teamOf(target.getUniqueId()) : null;
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            if (head.getItemMeta() instanceof SkullMeta meta) {
                meta.setOwningPlayer(target);
                meta.displayName(FormatUtil.noItalic(FormatUtil.mm("<yellow><bold>" + FormatUtil.escape(target.getName()) + "</bold></yellow>")));
                List<Component> lore = new ArrayList<>();
                lore.add(FormatUtil.noItalic(FormatUtil.mm("<gray>Health:</gray> <red>" + (int) Math.ceil(target.getHealth()) + " ❤</red>")));
                if (sq != null && events.squads().isTeamMode()) {
                    lore.add(FormatUtil.noItalic(FormatUtil.mm("<gray>Squad:</gray> <gold>" + FormatUtil.escape(sq.name()) + "</gold>")));
                }
                lore.add(FormatUtil.noItalic(FormatUtil.mm("<green>▶ Click to teleport & spectate</green>")));
                meta.lore(lore);
                meta.getPersistentDataContainer().set(actionKey, PersistentDataType.STRING, "spectate");
                meta.getPersistentDataContainer().set(valueKey, PersistentDataType.STRING, target.getName());
                head.setItemMeta(meta);
            }
            inv.setItem(slot++, head);
        }
        viewer.openInventory(inv);
    }

    // -------------------------------------------------------------------------
    // Central Click, Drag & Close Handlers
    // -------------------------------------------------------------------------

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof EventMenuHolder holder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (event.getClickedInventory() != event.getView().getTopInventory()) return;
        if (holder.viewType() == EventMenuHolder.ViewType.KIT_PREVIEW || holder.viewType() == EventMenuHolder.ViewType.POST_DUEL_INV) {
            ItemStack clickedItem = event.getCurrentItem();
            if (clickedItem != null && clickedItem.hasItemMeta()
                    && "close".equals(clickedItem.getItemMeta().getPersistentDataContainer().get(actionKey, PersistentDataType.STRING))) {
                player.closeInventory();
            }
            return;
        }
        if (holder.viewType() == EventMenuHolder.ViewType.KIT_EDITOR) {
            handleKitEditorClick(player, event.getView().getTopInventory(), event.getSlot());
            return;
        }

        ItemStack clicked = event.getCurrentItem();
        if (clicked == null || !clicked.hasItemMeta()) return;
        ItemMeta meta = clicked.getItemMeta();
        if (meta == null) return;
        String action = meta.getPersistentDataContainer().get(actionKey, PersistentDataType.STRING);
        if (action == null || action.isEmpty() || action.equals("noop")) return;
        String value = meta.getPersistentDataContainer().getOrDefault(valueKey, PersistentDataType.STRING, "");

        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.2f);
        if (adminPanel.handleAdminAction(player, action, value, event.getClick())) {
            return;
        }

        switch (action) {
            case "open-player-hub" -> openPlayerHub(player);
            case "player-join-event" -> {
                player.closeInventory();
                events.joinEvent(player);
            }
            case "player-leave-event" -> {
                player.closeInventory();
                events.leaveEvent(player);
            }
            case "player-spectate-event" -> {
                player.closeInventory();
                events.spectateEvent(player);
            }
            case "open-smart-vote" -> openSmartVoteGui(player);
            case "open-duel-queue" -> openDuelQueueGui(player);
            case "open-ffa-picker" -> openFfaSelectorGui(player);
            case "open-party-gui" -> openPartyGui(player);
            case "open-party-split-kit" -> openPartySplitKitPicker(player);
            case "open-match-history" -> openMatchHistoryGui(player);
            case "open-spectate" -> openSpectateGui(player);
            case "player-tourney-card" -> {
                if (event.getClick().isRightClick() && events.squads().isTeamMode() && events.isParticipant(player.getUniqueId())) {
                    openSquadManagerGui(player);
                } else {
                    openBracketViewerGui(player);
                }
            }
            case "player-help" -> {
                player.closeInventory();
                player.performCommand("event help");
            }
            case "party-invite" -> {
                if (events.casualDuels() != null) events.casualDuels().partyInvite(player, value);
                openPartyGui(player);
            }
            case "party-kick" -> {
                if (events.casualDuels() != null) events.casualDuels().partyKick(player, value);
                openPartyGui(player);
            }
            case "party-accept" -> {
                if (events.casualDuels() != null) events.casualDuels().partyAccept(player, null);
                openPartyGui(player);
            }
            case "party-leave" -> {
                if (events.casualDuels() != null) events.casualDuels().partyLeave(player);
                openPartyGui(player);
            }
            case "party-disband" -> {
                if (events.casualDuels() != null) events.casualDuels().partyDisband(player);
                openPartyGui(player);
            }
            case "party-split-start" -> {
                player.closeInventory();
                if (events.casualDuels() != null) events.casualDuels().startPartySplit(player, value);
            }
            case "open-squad" -> openSquadManagerGui(player);
            case "open-bracket" -> openBracketViewerGui(player);
            case "squad-invite" -> {
                events.handleSquadInvite(player, value);
                openSquadManagerGui(player);
            }
            case "squad-kick" -> {
                events.handleSquadKick(player, value);
                openSquadManagerGui(player);
            }
            case "squad-leave" -> {
                events.handleSquadLeave(player);
                openSquadManagerGui(player);
            }
            case "queue-join" -> {
                player.closeInventory();
                if (events.casualDuels() != null) events.casualDuels().joinQueue(player, value);
            }
            case "queue-leave" -> {
                if (events.casualDuels() != null) events.casualDuels().leaveQueue(player);
                openDuelQueueGui(player);
            }
            case "join-ffa", "join-ffa-sword" -> {
                player.closeInventory();
                if (events.warmupFfa() != null) events.warmupFfa().joinFfa(player, WarmupFfaManager.PitType.SWORD);
            }
            case "join-ffa-crystal" -> {
                player.closeInventory();
                if (events.warmupFfa() != null) events.warmupFfa().joinFfa(player, WarmupFfaManager.PitType.CRYSTAL);
            }
            case "leave-ffa" -> {
                player.closeInventory();
                if (events.warmupFfa() != null) events.warmupFfa().leaveFfa(player, true);
            }
            case "open-kiteditor-picker" -> openKitEditorSelectorGui(player);
            case "open-kit-editor" -> openKitLayoutEditor(player, value);
            case "close" -> player.closeInventory();
            case "kit-vote" -> {
                events.castTournamentKitVote(player, value);
                openKitVoteGui(player);
            }
            case "casual-duel-send" -> {
                String[] parts = value.split(":", 2);
                player.closeInventory();
                if (parts.length == 2 && events.casualDuels() != null) {
                    Player target = Bukkit.getPlayerExact(parts[0]);
                    if (target == null) player.sendMessage(FormatUtil.mm(PREFIX + "<red>That player is no longer online.</red>"));
                    else events.casualDuels().sendRequest(player, target, parts[1]);
                }
            }
            case "vote" -> {
                events.handleVote(player, value);
                player.closeInventory();
            }
            case "mode-vote" -> {
                events.castModeVote(player, value);
                openModeVoteGui(player);
            }
            case "lb-tab" -> openLeaderboardGui(player, value);
            case "spec-page" -> {
                if (events.isSpectator(player.getUniqueId()) || player.hasPermission("clasherevents.admin")) {
                    try {
                        openSpectateGui(player, Integer.parseInt(value));
                    } catch (NumberFormatException ignored) {}
                }
            }
            case "spectate" -> {
                Player target = Bukkit.getPlayerExact(value);
                if (target == null || !events.isWatchable() || !events.isAlive(target.getUniqueId())) {
                    player.closeInventory();
                    player.sendMessage(FormatUtil.mm(PREFIX + "<yellow>That fighter is no longer in the match. Choose another target.</yellow>"));
                    return;
                }
                if (events.isSpectator(player.getUniqueId()) || player.getGameMode() == GameMode.SPECTATOR || player.hasPermission("clasherevents.admin")) {
                    if (!player.teleport(target.getLocation().add(0.0, 3.0, 0.0))) return;
                    player.sendMessage(FormatUtil.mm(PREFIX + "<aqua>Spectating <yellow>" + FormatUtil.escape(target.getName()) + "</yellow>!</aqua>"));
                    player.closeInventory();
                }
            }
            default -> {}
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof EventMenuHolder) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (event.getInventory().getHolder() instanceof EventMenuHolder holder
                && holder.viewType() == EventMenuHolder.ViewType.KIT_EDITOR) {
            UUID uid = event.getPlayer().getUniqueId();
            EditorSession session = editorSessions.get(uid);
            if (session != null && session.inventory == event.getInventory()) {
                editorSessions.remove(uid);
            }
        }
    }

    private void handleKitEditorClick(Player player, Inventory top, int slot) {
        EditorSession session = editorSessions.get(player.getUniqueId());
        if (session == null) return;

        if (slot == 8) {
            player.closeInventory();
            return;
        }
        if (slot == 6) {
            events.data().clearKitLayout(player.getUniqueId(), session.kitId);
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 0.9f);
            player.sendMessage(FormatUtil.mm(PREFIX + "<yellow>Reset your custom layout for <gold>" + FormatUtil.escape(session.kitId) + "</gold> to defaults.</yellow>"));
            openKitLayoutEditor(player, session.kitId);
            return;
        }
        if (slot == 7) {
            Map<Integer, Integer> layout = new LinkedHashMap<>();
            for (int g = 4; g <= 44; g++) {
                if (!isEditableKitGuiSlot(g)) continue;
                ItemStack item = top.getItem(g);
                if (item == null || !item.hasItemMeta()) continue;
                Integer orig = item.getItemMeta().getPersistentDataContainer().get(origSlotKey, PersistentDataType.INTEGER);
                if (orig != null) {
                    layout.put(orig, guiSlotToInvSlot(g));
                }
            }
            events.data().saveKitLayout(player.getUniqueId(), session.kitId, layout);
            player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 1.3f);
            player.sendMessage(FormatUtil.mm(PREFIX + "<green><bold>Saved!</bold></green> <gray>Your custom <gold>" + FormatUtil.escape(session.kitId)
                    + "</gold> hotbar layout will be used automatically in events & duels!</gray>"));
            player.closeInventory();
            return;
        }
        if (!isEditableKitGuiSlot(slot)) return;

        if (session.selectedGuiSlot < 0) {
            ItemStack picked = top.getItem(slot);
            if (picked == null || picked.getType().isAir()) return;
            session.selectedGuiSlot = slot;
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.4f);
            player.sendActionBar(FormatUtil.mm("<yellow>Selected slot — click a second slot to <green><bold>SWAP</bold></green>!</yellow>"));
        } else {
            int first = session.selectedGuiSlot;
            session.selectedGuiSlot = -1;
            if (first != slot) {
                ItemStack a = top.getItem(first);
                ItemStack b = top.getItem(slot);
                top.setItem(first, b);
                top.setItem(slot, a);
                player.playSound(player.getLocation(), Sound.ITEM_ARMOR_EQUIP_GENERIC, 0.6f, 1.2f);
                player.sendActionBar(FormatUtil.mm("<green>Swapped slots! Click <bold>Save Layout</bold> when done.</green>"));
            }
        }
    }

    // -------------------------------------------------------------------------
    // Shared Package-Private UI Builders
    // -------------------------------------------------------------------------

    private static String rosterNames(TournamentSquadManager.TournamentTeam team) {
        List<String> names = new ArrayList<>();
        for (UUID m : team.members()) names.add(safeName(m));
        return String.join(", ", names);
    }

    static String progressBarMini(int percent) {
        int filled = Math.max(0, Math.min(10, (int) Math.round(percent / 10.0)));
        StringBuilder sb = new StringBuilder("<green>");
        for (int i = 0; i < filled; i++) sb.append("█");
        sb.append("</green><dark_gray>");
        for (int i = filled; i < 10; i++) sb.append("░");
        sb.append("</dark_gray>");
        return sb.toString();
    }

    static void setGlint(ItemStack item) {
        if (item == null) return;
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setEnchantmentGlintOverride(true);
            item.setItemMeta(meta);
        }
    }

    static String safeName(UUID id) {
        Player p = Bukkit.getPlayer(id);
        if (p != null) return p.getName();
        String n = Bukkit.getOfflinePlayer(id).getName();
        return n != null ? n : id.toString().substring(0, 8);
    }

    static int nextInteriorSlot(int slot, int maxExclusive) {
        while (slot < maxExclusive) {
            int col = slot % 9;
            if (col != 0 && col != 8) return slot;
            slot++;
        }
        return -1;
    }

    void fillDarkBorder(Inventory inv, int size) {
        ItemStack dark = pane(Material.BLACK_STAINED_GLASS_PANE);
        ItemStack gold = pane(Material.ORANGE_STAINED_GLASS_PANE);
        int rows = size / 9;
        for (int slot = 0; slot < size; slot++) {
            int row = slot / 9;
            int col = slot % 9;
            boolean border = row == 0 || row == rows - 1 || col == 0 || col == 8;
            if (!border) continue;
            boolean corner = (row == 0 || row == rows - 1) && (col == 0 || col == 8);
            inv.setItem(slot, corner ? gold : dark);
        }
    }

    ItemStack pane(Material material) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.empty());
            meta.setHideTooltip(true);
            item.setItemMeta(meta);
        }
        return item;
    }

    ItemStack button(Material material, String nameMini, List<String> loreMini, String action, String value) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(FormatUtil.noItalic(FormatUtil.mm(nameMini)));
            if (loreMini != null && !loreMini.isEmpty()) {
                List<Component> lore = new ArrayList<>(loreMini.size());
                for (String line : loreMini) {
                    lore.add(line.isEmpty() ? Component.empty() : FormatUtil.noItalic(FormatUtil.mm(line)));
                }
                meta.lore(lore);
            }
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
            meta.getPersistentDataContainer().set(actionKey, PersistentDataType.STRING, action);
            meta.getPersistentDataContainer().set(valueKey, PersistentDataType.STRING, value == null ? "" : value);
            item.setItemMeta(meta);
        }
        return item;
    }
}
