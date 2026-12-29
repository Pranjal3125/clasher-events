package network.clasher.events.hud;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import network.clasher.events.hook.EssentialsHook;
import network.clasher.events.storage.DataStore;
import network.clasher.events.util.FormatUtil;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.ScoreboardManager;
import org.bukkit.scoreboard.Team;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Clasher Events v3.1.0 Flicker-Free Esports HUD Engine:
 * - Adventure BossBars & Titles
 * - Gradient-branded zero-flicker Team-prefix Sidebars for Main/Tournament Lobbies, Events, Bracket/FFA Tournaments, Casual Duels & Warmup FFA
 * - Crisp Tablist Header & Footer with live Mode, Ping, Rank, Elo, K/D & Wins (EssentialsX-safe cleanup on exit!)
 * - Live Below-Name Health (❤) & Hit Health ActionBar
 * - Colored Team Wars nametags ([RED]/[BLUE]) + FFA Squads Ally/Rival nametags ([ALLY]/[S#])
 */
public final class EventHudManager {
    private static final int MAX_LINES = 15;
    private static final String[] LINE_KEYS = {
            "§0§r", "§1§r", "§2§r", "§3§r", "§4§r", "§5§r", "§6§r",
            "§7§r", "§8§r", "§9§r", "§a§r", "§b§r", "§c§r", "§d§r", "§e§r"
    };
    private static final String DIVIDER = "<dark_gray><st>                      </st></dark_gray>";

    private final JavaPlugin plugin;
    private final BossBar bossBar;
    private EssentialsHook essentials;
    private final Map<UUID, Scoreboard> previousBoards = new HashMap<>();
    private final Map<UUID, Scoreboard> activeBoards = new HashMap<>();
    private final Map<UUID, String> activeBoardTitle = new HashMap<>();
    private final Map<UUID, String[]> lastSidebarLines = new HashMap<>();
    private final Map<UUID, Integer> lastSidebarCount = new HashMap<>();
    private final Map<UUID, String> lastTabState = new HashMap<>();

    public EventHudManager(JavaPlugin plugin) {
        this.plugin = plugin;
        this.bossBar = BossBar.bossBar(
                FormatUtil.mm("<gradient:#FFD700:#FF8C00><bold>✦ CLASHER EVENTS ✦</bold></gradient>"),
                1.0f,
                BossBar.Color.YELLOW,
                BossBar.Overlay.NOTCHED_10
        );
    }

    public void setEssentialsHook(EssentialsHook essentials) {
        this.essentials = essentials;
    }

    public boolean isBossBarEnabled() { return plugin.getConfig().getBoolean("hud.bossbar", true); }
    public boolean isScoreboardEnabled() { return plugin.getConfig().getBoolean("hud.scoreboard", true); }
    public boolean isBelowNameHealthEnabled() { return plugin.getConfig().getBoolean("hud.below-name-health", true); }
    public boolean isTablistEnabled() { return plugin.getConfig().getBoolean("hud.tablist", true); }
    public boolean isHitActionBarEnabled() { return plugin.getConfig().getBoolean("hud.hit-actionbar", true); }
    public boolean isTitlesEnabled() { return plugin.getConfig().getBoolean("hud.titles", true); }

    public void updateBossBar(String miniText, float progress, BossBar.Color color, Set<UUID> viewers) {
        if (!isBossBarEnabled()) return;
        bossBar.name(FormatUtil.mm(miniText));
        bossBar.progress(Math.max(0.0f, Math.min(1.0f, progress)));
        bossBar.color(color);
        for (UUID id : viewers) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) p.showBossBar(bossBar);
        }
    }

    public void updateSidebar(
            Player player,
            String modeName,
            String arenaName,
            String phase,
            int aliveCount,
            int totalParticipants,
            int matchKills,
            DataStore.PlayerStats stats,
            Integer team,
            int countdownSec,
            boolean isOpen,
            long elapsedSec,
            int borderSize,
            Map<UUID, Integer> allTeams
    ) {
        updateSidebar(player, modeName, arenaName, phase, aliveCount, totalParticipants, matchKills,
                stats, team, countdownSec, isOpen, elapsedSec, borderSize, allTeams, List.of(), false);
    }

    public void updateSidebar(
            Player player,
            String modeName,
            String arenaName,
            String phase,
            int aliveCount,
            int totalParticipants,
            int matchKills,
            DataStore.PlayerStats stats,
            Integer team,
            int countdownSec,
            boolean isOpen,
            long elapsedSec,
            int borderSize,
            Map<UUID, Integer> allTeams,
            List<String> extraLines
    ) {
        updateSidebar(player, modeName, arenaName, phase, aliveCount, totalParticipants, matchKills,
                stats, team, countdownSec, isOpen, elapsedSec, borderSize, allTeams, extraLines, false);
    }

    public void updateSidebar(
            Player player,
            String modeName,
            String arenaName,
            String phase,
            int aliveCount,
            int totalParticipants,
            int matchKills,
            DataStore.PlayerStats stats,
            Integer team,
            int countdownSec,
            boolean isOpen,
            long elapsedSec,
            int borderSize,
            Map<UUID, Integer> allTeams,
            List<String> extraLines,
            boolean multiSquadMode
    ) {
        if (player == null || !player.isOnline()) return;
        String serverIp = plugin.getConfig().getString("branding.server-ip", "play.clashernetwork.fun");
        int ping = Math.max(0, player.getPing());

        if (isTablistEnabled()) {
            String statusPill = isOpen
                    ? "<yellow>Starts in <gold><bold>" + FormatUtil.formatDuration(countdownSec) + "</bold></gold> <dark_gray>•</dark_gray> <green>" + totalParticipants + " Joined</green></yellow>"
                    : "<green><bold>" + aliveCount + "</bold> Alive</green> <dark_gray>•</dark_gray> <aqua>" + phase.toUpperCase(Locale.ROOT)
                    + "</aqua> <dark_gray>•</dark_gray> <yellow>" + FormatUtil.formatDuration(elapsedSec) + "</yellow>"
                    + (borderSize > 0 ? " <dark_gray>•</dark_gray> " + borderColor(borderSize) + borderSize + "x" + borderSize + "</" + borderColorTag(borderSize) + ">" : "");
            sendBrandedTab(player,
                    "<gradient:#FFD700:#FF8C00><bold>✦ CLASHER EVENTS ✦</bold></gradient>",
                    "<gray>Mode:</gray> <white><bold>" + FormatUtil.escape(modeName) + "</bold></white> <dark_gray>│</dark_gray> " + statusPill,
                    stats, ping, serverIp);
        }

        if (!isScoreboardEnabled()) return;
        String boardTitle = modeName.toLowerCase(Locale.ROOT).contains("tourney")
                ? "<gradient:#FFD700:#FFA500><bold>🏆 TOURNAMENT 🏆</bold></gradient>"
                : "<gradient:#FFD700:#FF8C00><bold>✦ CLASHER EVENTS ✦</bold></gradient>";
        Scoreboard board = ensureBoard(player, boardTitle);
        if (board == null) return;
        Objective obj = board.getObjective("ce_hud");
        if (obj == null) return;

        if (allTeams != null && !allTeams.isEmpty()) {
            if (multiSquadMode) {
                syncMultiSquadNametags(board, player.getUniqueId(), allTeams);
            } else {
                syncTeamNametags(board, allTeams);
            }
        } else {
            pruneAllNametagTeams(board);
        }

        List<String> lines = new ArrayList<>(MAX_LINES);
        lines.add(DIVIDER);
        lines.add("<gold>▏</gold> <gray>Mode:</gray> <yellow><bold>" + FormatUtil.escape(trim(modeName, 15)) + "</bold></yellow>");
        lines.add("<gold>▏</gold> <gray>Arena:</gray> <white>" + FormatUtil.escape(trim(arenaName, 15)) + "</white>");

        if (isOpen) {
            String cdColor = countdownSec <= 10 ? "<red><bold>" : (countdownSec <= 30 ? "<yellow><bold>" : "<green><bold>");
            String cdClose = countdownSec <= 10 ? "</bold></red>" : (countdownSec <= 30 ? "</bold></yellow>" : "</bold></green>");
            lines.add("<gold>▏</gold> <gray>Starts:</gray> " + cdColor + FormatUtil.formatDuration(countdownSec) + cdClose);
            lines.add("<gold>▏</gold> <gray>Joined:</gray> <aqua><bold>" + totalParticipants + "</bold></aqua>");
        } else {
            lines.add("<gold>▏</gold> <gray>Time:</gray> <aqua>" + FormatUtil.formatDuration(elapsedSec) + "</aqua> <dark_gray>(" + phase.toUpperCase(Locale.ROOT) + ")</dark_gray>");
            lines.add("<gold>▏</gold> <gray>Alive:</gray> <green><bold>" + aliveCount + "</bold></green><dark_gray>/" + totalParticipants + "</dark_gray> <dark_gray>│</dark_gray> <red>⚔ " + matchKills + "</red>");
            if (borderSize > 0) {
                lines.add("<gold>▏</gold> <gray>Border:</gray> " + borderColor(borderSize) + "<bold>" + borderSize + "x" + borderSize + "</bold></" + borderColorTag(borderSize) + ">");
            }
            if (!multiSquadMode && team != null && (team == 1 || team == 2)) {
                lines.add("<gold>▏</gold> <gray>Side:</gray> " + (team == 1 ? "<red><bold>RED TEAM</bold></red>" : "<blue><bold>BLUE TEAM</bold></blue>"));
            }
        }

        if (extraLines != null && !extraLines.isEmpty()) {
            for (String extra : extraLines) {
                if (lines.size() < MAX_LINES - 4) lines.add(extra);
            }
        }

        lines.add("");
        lines.add("<aqua>▏</aqua> " + stats.rankBadgeMini() + " <gold>" + stats.elo() + "</gold> <dark_gray>│</dark_gray> " + pingMini(ping));
        lines.add("<aqua>▏</aqua> <gray>Wins:</gray> <yellow>" + stats.wins() + "</yellow> <dark_gray>│</dark_gray> <gray>Streak:</gray> <green>" + stats.winStreak() + "</green>");
        lines.add("<gradient:#00E5FF:#38BDF8>" + FormatUtil.escape(trim(serverIp, 24)) + "</gradient>");

        applySidebarDiff(player.getUniqueId(), board, obj, lines);
    }

    /**
     * Crisp live Casual 1v1 & Party Duel Sidebar + Tablist with Live Border, Color-Coded Pings & Sudden Death timer.
     */
    public void updateDuelSidebar(
            Player player,
            String titleLabel,
            String kitLabel,
            String opponentLabel,
            int opponentPingMs,
            long elapsedSec,
            boolean suddenDeath,
            int suddenDeathRemainSec,
            Map<UUID, Integer> sideTeams
    ) {
        updateDuelSidebar(player, titleLabel, kitLabel, opponentLabel, opponentPingMs, elapsedSec,
                suddenDeath, suddenDeathRemainSec, sideTeams, 0, null);
    }

    public void updateDuelSidebar(
            Player player,
            String titleLabel,
            String kitLabel,
            String opponentLabel,
            int opponentPingMs,
            long elapsedSec,
            boolean suddenDeath,
            int suddenDeathRemainSec,
            Map<UUID, Integer> sideTeams,
            int borderSize,
            DataStore.PlayerStats stats
    ) {
        if (player == null || !player.isOnline()) return;
        String serverIp = plugin.getConfig().getString("branding.server-ip", "play.clashernetwork.fun");
        int myPing = Math.max(0, player.getPing());

        if (isTablistEnabled() && stats != null) {
            String duelStatus = "<aqua>" + FormatUtil.escape(titleLabel) + "</aqua> <dark_gray>•</dark_gray> <yellow>"
                    + FormatUtil.escape(kitLabel) + "</yellow> <dark_gray>•</dark_gray> <white>" + FormatUtil.formatDuration(elapsedSec) + "</white>";
            sendBrandedTab(player,
                    "<gradient:#00E5FF:#3B82F6><bold>⚔ CLASHER DUELS ⚔</bold></gradient>",
                    duelStatus, stats, myPing, serverIp);
        }

        if (!isScoreboardEnabled()) return;
        Scoreboard board = ensureBoard(player, "<gradient:#00E5FF:#3B82F6><bold>⚔ CLASHER DUELS ⚔</bold></gradient>");
        if (board == null) return;
        Objective obj = board.getObjective("ce_hud");
        if (obj == null) return;

        if (sideTeams != null && !sideTeams.isEmpty()) {
            syncTeamNametags(board, sideTeams);
        }

        List<String> lines = new ArrayList<>(MAX_LINES);
        lines.add(DIVIDER);
        lines.add("<aqua>▏</aqua> <gray>Match:</gray> <yellow><bold>" + FormatUtil.escape(trim(titleLabel, 14)) + "</bold></yellow>");
        lines.add("<aqua>▏</aqua> <gray>Kit:</gray> <aqua>" + FormatUtil.escape(trim(kitLabel, 16)) + "</aqua>");
        lines.add("<aqua>▏</aqua> <gray>Vs:</gray> <white><bold>" + FormatUtil.escape(trim(opponentLabel, 14)) + "</bold></white>");
        lines.add("");
        lines.add("<gold>▏</gold> <gray>Your Ping:</gray> " + pingMini(myPing));
        if (opponentPingMs >= 0) {
            lines.add("<gold>▏</gold> <gray>Opp Ping:</gray> " + pingMini(opponentPingMs));
        }
        lines.add("<gold>▏</gold> <gray>Time:</gray> <white>" + FormatUtil.formatDuration(elapsedSec) + "</white>");
        if (borderSize > 0) {
            lines.add("<gold>▏</gold> <gray>Border:</gray> " + borderColor(borderSize) + "<bold>" + borderSize + "x" + borderSize + "</bold></" + borderColorTag(borderSize) + ">");
        }
        if (suddenDeath) {
            lines.add("<red><bold>⚡ SUDDEN DEATH: " + suddenDeathRemainSec + "s</bold></red>");
        }
        lines.add("");
        lines.add("<gradient:#00E5FF:#38BDF8>" + FormatUtil.escape(trim(serverIp, 24)) + "</gradient>");

        applySidebarDiff(player.getUniqueId(), board, obj, lines);
    }

    /**
     * Brand-new live Warmup FFA Pit Sidebar + Tablist (Sword FFA & Deep Crystal Terrain FFA)!
     */
    public void updateWarmupFfaSidebar(
            Player player,
            String pitName,
            int pitPlayers,
            int streak,
            int borderSize,
            boolean crystalPit,
            int crystalResetSec,
            DataStore.PlayerStats stats
    ) {
        if (player == null || !player.isOnline()) return;
        String serverIp = plugin.getConfig().getString("branding.server-ip", "play.clashernetwork.fun");
        int ping = Math.max(0, player.getPing());

        if (isTablistEnabled() && stats != null) {
            String ffaStatus = "<red><bold>" + FormatUtil.escape(pitName) + "</bold></red> <dark_gray>•</dark_gray> <green>"
                    + pitPlayers + " Fighting</green> <dark_gray>•</dark_gray> <gold>Streak: " + streak + "</gold>";
            sendBrandedTab(player,
                    "<gradient:#FF512F:#F09819><bold>🔥 WARMUP FFA 🔥</bold></gradient>",
                    ffaStatus, stats, ping, serverIp);
        }

        if (!isScoreboardEnabled()) return;
        Scoreboard board = ensureBoard(player, "<gradient:#FF512F:#F09819><bold>🔥 WARMUP FFA 🔥</bold></gradient>");
        if (board == null) return;
        Objective obj = board.getObjective("ce_hud");
        if (obj == null) return;

        List<String> lines = new ArrayList<>(MAX_LINES);
        lines.add(DIVIDER);
        lines.add("<red>▏</red> <gray>Pit:</gray> <yellow><bold>" + FormatUtil.escape(trim(pitName, 16)) + "</bold></yellow>");
        lines.add("<red>▏</red> <gray>Fighting:</gray> <green><bold>" + pitPlayers + "</bold></green>");
        lines.add("<red>▏</red> <gray>Streak:</gray> <gold><bold>🔥 " + streak + "</bold></gold>");
        if (borderSize > 0) {
            lines.add("<red>▏</red> <gray>Border:</gray> <aqua>" + borderSize + "x" + borderSize + "</aqua>");
        }
        if (crystalPit) {
            lines.add("<red>▏</red> <gray>Reset In:</gray> <aqua><bold>" + FormatUtil.formatDuration(crystalResetSec) + "</bold></aqua>");
        }
        lines.add("");
        if (stats != null) {
            lines.add("<gold>▏</gold> " + stats.rankBadgeMini() + " <gold>" + stats.elo() + "</gold> <dark_gray>│</dark_gray> " + pingMini(ping));
        }
        lines.add("<gray>▏ Exit:</gray> <yellow>/event leave</yellow>");
        lines.add("<gradient:#00E5FF:#38BDF8>" + FormatUtil.escape(trim(serverIp, 24)) + "</gradient>");

        applySidebarDiff(player.getUniqueId(), board, obj, lines);
    }

    /**
     * Flicker-free Main Lobby & Tournament Hall Sidebar + Branded Tablist.
     */
    public void updateLobbySidebar(
            Player player,
            boolean inTournamentLobby,
            String statusMini,
            int onlineCount,
            int queuedCount,
            int ffaCount,
            long parkourBestMs,
            DataStore.PlayerStats stats
    ) {
        if (player == null || !player.isOnline()) return;
        String serverIp = plugin.getConfig().getString("branding.server-ip", "play.clashernetwork.fun");
        int ping = Math.max(0, player.getPing());
        DataStore.PlayerStats safeStats = stats != null
                ? stats
                : new DataStore.PlayerStats(0, 0, 0, 1000, 0, 0);

        if (isTablistEnabled()) {
            String tabSub = buildLobbyTabSubLine(statusMini, queuedCount, ffaCount);
            String tabTitle = inTournamentLobby
                    ? "<gradient:#FFD700:#FFA500><bold>🏆 TOURNAMENT HALL 🏆</bold></gradient>"
                    : "<gradient:#FFD700:#FF8C00><bold>✦ CLASHER EVENTS ✦</bold></gradient>";
            sendBrandedTab(player, tabTitle, tabSub, safeStats, ping, serverIp, onlineCount);
        }

        if (!isScoreboardEnabled()) return;
        String boardTitle = inTournamentLobby
                ? "<gradient:#FFD700:#FFA500><bold>🏆 TOURNAMENT HALL 🏆</bold></gradient>"
                : "<gradient:#FFD700:#FF8C00><bold>✦ CLASHER EVENTS ✦</bold></gradient>";
        Scoreboard board = ensureBoard(player, boardTitle);
        if (board == null) return;
        Objective obj = board.getObjective("ce_hud");
        if (obj == null) return;

        List<String> lines = buildLobbySidebarLines(
                statusMini, onlineCount, ping, queuedCount, ffaCount, parkourBestMs, safeStats, serverIp
        );

        applySidebarDiff(player.getUniqueId(), board, obj, lines);
    }

    static String buildLobbyTabSubLine(String statusMini, int queuedCount, int ffaCount) {
        String safeStatus = (statusMini == null || statusMini.isBlank()) ? "<gray>Idle</gray>" : statusMini;
        return safeStatus
                + " <dark_gray>•</dark_gray> <yellow>" + queuedCount + " Duels</yellow>"
                + " <dark_gray>•</dark_gray> <red>" + ffaCount + " FFA</red>";
    }

    static List<String> buildLobbySidebarLines(
            String statusMini,
            int onlineCount,
            int pingMs,
            int queuedCount,
            int ffaCount,
            long parkourBestMs,
            DataStore.PlayerStats stats,
            String serverIp
    ) {
        DataStore.PlayerStats safeStats = stats != null
                ? stats
                : new DataStore.PlayerStats(0, 0, 0, 1000, 0, 0);
        String safeStatus = (statusMini == null || statusMini.isBlank()) ? "<gray>Idle</gray>" : statusMini;
        String parkourPb = parkourBestMs <= 0L ? "--" : DataStore.formatParkourTime(parkourBestMs);
        String safeIp = (serverIp == null || serverIp.isBlank()) ? "play.clashernetwork.fun" : serverIp;
        int safePing = Math.max(0, pingMs);

        List<String> lines = new ArrayList<>(MAX_LINES);
        lines.add(DIVIDER);
        lines.add("<gold>▏</gold> <gray>Status:</gray> " + safeStatus);
        lines.add("<gold>▏</gold> <gray>Online:</gray> <green>" + onlineCount + "</green> <dark_gray>│</dark_gray> <gray>Ping:</gray> " + pingMini(safePing));
        lines.add("<gold>▏</gold> <gray>Duels:</gray> <yellow>" + queuedCount + "</yellow> <dark_gray>│</dark_gray> <gray>FFA:</gray> <red>" + ffaCount + "</red>");
        lines.add("");
        lines.add("<aqua>▏</aqua> " + safeStats.rankBadgeMini() + " <gold>" + safeStats.elo() + "</gold> <dark_gray>│</dark_gray> <gray>PB:</gray> <green>" + FormatUtil.escape(parkourPb) + "</green>");
        lines.add("<aqua>▏</aqua> <gray>Wins:</gray> <yellow>" + safeStats.wins() + "</yellow> <dark_gray>│</dark_gray> <gray>Streak:</gray> <green>" + safeStats.winStreak() + "</green>");
        lines.add("");
        lines.add("<gradient:#00E5FF:#38BDF8>" + FormatUtil.escape(trim(safeIp, 24)) + "</gradient>");
        return lines;
    }

    private void sendBrandedTab(Player player, String titleMini, String subLineMini, DataStore.PlayerStats stats, int pingMs, String serverIp) {
        sendBrandedTab(player, titleMini, subLineMini, stats, pingMs, serverIp, Bukkit.getOnlinePlayers().size());
    }

    private void sendBrandedTab(Player player, String titleMini, String subLineMini, DataStore.PlayerStats stats, int pingMs, String serverIp, int onlineCount) {
        String tabHeader = "\n" + titleMini + "\n"
                + subLineMini + "\n"
                + "<dark_gray>⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯</dark_gray>\n";
        String tabFooter = "\n<dark_gray>⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯</dark_gray>\n"
                + stats.rankBadgeMini() + " <dark_gray>│</dark_gray> <gray>Elo:</gray> <gold><bold>" + stats.elo() + "</bold></gold>"
                + " <dark_gray>│</dark_gray> <gray>Wins:</gray> <yellow>" + stats.wins() + "</yellow>"
                + " <dark_gray>│</dark_gray> <gray>K/D:</gray> <aqua>" + stats.kdFormatted() + "</aqua>\n"
                + "<gray>Ping:</gray> " + pingMini(pingMs) + " <dark_gray>│</dark_gray> <gray>Online:</gray> <green>" + onlineCount + "</green>"
                + " <dark_gray>│</dark_gray> <gradient:#00E5FF:#38BDF8>" + FormatUtil.escape(serverIp) + "</gradient>\n";
        String tabKey = tabHeader + "\0" + tabFooter;
        if (!tabKey.equals(lastTabState.get(player.getUniqueId()))) {
            lastTabState.put(player.getUniqueId(), tabKey);
            player.sendPlayerListHeaderAndFooter(FormatUtil.mm(tabHeader), FormatUtil.mm(tabFooter));
        }
    }

    private Scoreboard ensureBoard(Player player, String titleMini) {
        ScoreboardManager mgr = Bukkit.getScoreboardManager();
        if (mgr == null) return null;
        UUID id = player.getUniqueId();
        Scoreboard board = activeBoards.get(id);
        if (board == null) {
            previousBoards.putIfAbsent(id, player.getScoreboard());
            board = mgr.getNewScoreboard();
            Objective obj = board.registerNewObjective("ce_hud", Criteria.DUMMY, FormatUtil.mm(titleMini));
            obj.setDisplaySlot(DisplaySlot.SIDEBAR);
            for (int i = 0; i < MAX_LINES; i++) {
                Team t = board.registerNewTeam("ce_l" + i);
                t.addEntry(LINE_KEYS[i]);
            }
            if (isBelowNameHealthEnabled()) {
                Objective hp = board.registerNewObjective("ce_hp", Criteria.HEALTH, FormatUtil.mm("<red>❤</red>"));
                hp.setDisplaySlot(DisplaySlot.BELOW_NAME);
            }
            activeBoards.put(id, board);
            activeBoardTitle.put(id, titleMini);
            player.setScoreboard(board);
        } else {
            Objective obj = board.getObjective("ce_hud");
            if (obj == null) return null;
            if (!Objects.equals(activeBoardTitle.get(id), titleMini)) {
                obj.displayName(FormatUtil.mm(titleMini));
                activeBoardTitle.put(id, titleMini);
            }
            if (player.getScoreboard() != board) {
                player.setScoreboard(board);
            }
        }
        return board;
    }

    private void applySidebarDiff(UUID id, Scoreboard board, Objective obj, List<String> lines) {
        int activeCount = Math.min(lines.size(), MAX_LINES);
        String[] prev = lastSidebarLines.computeIfAbsent(id, k -> new String[MAX_LINES]);
        int prevCount = lastSidebarCount.getOrDefault(id, -1);
        boolean countChanged = prevCount != activeCount;
        lastSidebarCount.put(id, activeCount);

        for (int i = 0; i < MAX_LINES; i++) {
            if (i < activeCount) {
                String next = lines.get(i);
                if (!next.equals(prev[i])) {
                    Team t = board.getTeam("ce_l" + i);
                    if (t != null) t.prefix(FormatUtil.mm(next));
                    prev[i] = next;
                }
                if (countChanged) {
                    obj.getScore(LINE_KEYS[i]).setScore(activeCount - i);
                }
            } else if (prev[i] != null || countChanged) {
                board.resetScores(LINE_KEYS[i]);
                prev[i] = null;
            }
        }
    }

    private void syncTeamNametags(Scoreboard board, Map<UUID, Integer> allTeams) {
        syncTeamNametags(board, allTeams, EventHudManager::onlinePlayerName);
    }

    static void syncTeamNametags(
            Scoreboard board,
            Map<UUID, Integer> allTeams,
            Function<UUID, String> nameLookup
    ) {
        if (board == null) return;
        Team red = board.getTeam("ce_red");
        if (red == null) {
            red = board.registerNewTeam("ce_red");
            red.color(NamedTextColor.RED);
            red.prefix(FormatUtil.mm("<red><bold>[RED] </bold></red>"));
            red.setAllowFriendlyFire(false);
        }
        Team blue = board.getTeam("ce_blue");
        if (blue == null) {
            blue = board.registerNewTeam("ce_blue");
            blue.color(NamedTextColor.BLUE);
            blue.prefix(FormatUtil.mm("<blue><bold>[BLUE] </bold></blue>"));
            blue.setAllowFriendlyFire(false);
        }

        Set<String> expectedRed = new HashSet<>();
        Set<String> expectedBlue = new HashSet<>();
        if (allTeams != null && nameLookup != null) {
            for (Map.Entry<UUID, Integer> e : allTeams.entrySet()) {
                Integer teamId = e.getValue();
                if (teamId == null) continue;
                String name = nameLookup.apply(e.getKey());
                if (name == null || name.isBlank()) continue;
                if (teamId == 1) {
                    expectedRed.add(name);
                } else if (teamId == 2) {
                    expectedBlue.add(name);
                }
            }
        }

        pruneStaleTeamEntries(red, expectedRed);
        pruneStaleTeamEntries(blue, expectedBlue);
        for (String name : expectedRed) {
            if (!red.hasEntry(name)) red.addEntry(name);
        }
        for (String name : expectedBlue) {
            if (!blue.hasEntry(name)) blue.addEntry(name);
        }
    }

    /**
     * FFA Squads Tournament nametags: highlights your Duo/Trio/Squad teammates in bright GREEN [ALLY]
     * and marks rival squads with crisp RED [S#] badges so teammates are instantly recognizable!
     */
    private void syncMultiSquadNametags(Scoreboard board, UUID viewerId, Map<UUID, Integer> allTeams) {
        syncMultiSquadNametags(board, viewerId, allTeams, EventHudManager::onlinePlayerName);
    }

    static void syncMultiSquadNametags(
            Scoreboard board,
            UUID viewerId,
            Map<UUID, Integer> allTeams,
            Function<UUID, String> nameLookup
    ) {
        if (board == null) return;
        Integer mySquadId = (allTeams == null || viewerId == null) ? null : allTeams.get(viewerId);
        Team ally = board.getTeam("ce_ally");
        if (ally == null) {
            ally = board.registerNewTeam("ce_ally");
            ally.color(NamedTextColor.GREEN);
            ally.prefix(FormatUtil.mm("<green><bold>[ALLY] </bold></green>"));
            ally.setAllowFriendlyFire(false);
        }

        Set<String> expectedAllies = new HashSet<>();
        Map<String, Set<String>> expectedRivals = new HashMap<>();
        Map<String, Integer> rivalDisplayIds = new HashMap<>();
        if (allTeams != null && nameLookup != null) {
            for (Map.Entry<UUID, Integer> e : allTeams.entrySet()) {
                Integer tid = e.getValue();
                if (tid == null) continue;
                String name = nameLookup.apply(e.getKey());
                if (name == null || name.isBlank()) continue;
                if (mySquadId != null && mySquadId.equals(tid)) {
                    expectedAllies.add(name);
                } else {
                    String rivalKey = "ce_s" + Math.abs(tid % 99);
                    expectedRivals.computeIfAbsent(rivalKey, k -> new HashSet<>()).add(name);
                    rivalDisplayIds.putIfAbsent(rivalKey, tid);
                }
            }
        }

        pruneStaleTeamEntries(ally, expectedAllies);
        for (String name : expectedAllies) {
            if (!ally.hasEntry(name)) ally.addEntry(name);
        }

        Set<Team> existingTeams = board.getTeams();
        if (existingTeams != null) {
            for (Team team : existingTeams) {
                if (team == null) continue;
                String tName = team.getName();
                if (tName != null && tName.startsWith("ce_s")) {
                    pruneStaleTeamEntries(team, expectedRivals.getOrDefault(tName, Set.of()));
                }
            }
        }

        for (Map.Entry<String, Set<String>> rivalEntry : expectedRivals.entrySet()) {
            String rivalKey = rivalEntry.getKey();
            Set<String> expected = rivalEntry.getValue();
            Team rival = board.getTeam(rivalKey);
            if (rival == null) {
                rival = board.registerNewTeam(rivalKey);
                rival.color(NamedTextColor.RED);
                rival.prefix(FormatUtil.mm("<red>[S" + rivalDisplayIds.get(rivalKey) + "] </red>"));
            }
            pruneStaleTeamEntries(rival, expected);
            for (String name : expected) {
                if (!rival.hasEntry(name)) rival.addEntry(name);
            }
        }
    }

    static void pruneAllNametagTeams(Scoreboard board) {
        if (board == null) return;
        pruneStaleTeamEntries(board.getTeam("ce_red"), Set.of());
        pruneStaleTeamEntries(board.getTeam("ce_blue"), Set.of());
        pruneStaleTeamEntries(board.getTeam("ce_ally"), Set.of());
        Set<Team> existingTeams = board.getTeams();
        if (existingTeams != null) {
            for (Team team : existingTeams) {
                if (team == null) continue;
                String name = team.getName();
                if (name != null && name.startsWith("ce_s")) {
                    pruneStaleTeamEntries(team, Set.of());
                }
            }
        }
    }

    private static void pruneStaleTeamEntries(Team team, Set<String> expectedEntries) {
        if (team == null) return;
        Set<String> entries = team.getEntries();
        if (entries == null || entries.isEmpty()) return;
        for (String existing : new ArrayList<>(entries)) {
            if (!expectedEntries.contains(existing)) {
                team.removeEntry(existing);
            }
        }
    }

    private static String onlinePlayerName(UUID uuid) {
        Player member = uuid == null ? null : Bukkit.getPlayer(uuid);
        return member == null ? null : member.getName();
    }

    public void sendHitHealth(Player attacker, Player victim, double remainingHp, double maxHp) {
        if (!isHitActionBarEnabled() || attacker == null || victim == null) return;
        String hpFmt = String.format(Locale.ROOT, "%.1f", Math.max(0.0, remainingHp));
        String maxFmt = String.format(Locale.ROOT, "%.0f", Math.max(1.0, maxHp));
        String tag = remainingHp > maxHp * 0.6 ? "green" : (remainingHp > maxHp * 0.3 ? "yellow" : "red");
        attacker.sendActionBar(FormatUtil.mm("<yellow>" + FormatUtil.escape(victim.getName()) + "</yellow> "
                + "<" + tag + "><bold>❤ " + hpFmt + "/" + maxFmt + "</bold></" + tag + ">"));
    }

    public void showTitle(Player player, String titleMini, String subtitleMini, long fadeInMs, long stayMs, long fadeOutMs) {
        if (!isTitlesEnabled() || player == null || !player.isOnline()) return;
        Title title = Title.title(
                FormatUtil.mm(titleMini),
                FormatUtil.mm(subtitleMini),
                Title.Times.times(Duration.ofMillis(fadeInMs), Duration.ofMillis(stayMs), Duration.ofMillis(fadeOutMs))
        );
        player.showTitle(title);
    }

    public void broadcastTitle(Set<UUID> viewers, String titleMini, String subtitleMini, long fadeInMs, long stayMs, long fadeOutMs) {
        if (!isTitlesEnabled()) return;
        for (UUID id : viewers) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) showTitle(p, titleMini, subtitleMini, fadeInMs, stayMs, fadeOutMs);
        }
    }

    public void clearForPlayer(Player player) {
        if (player == null) return;
        UUID uid = player.getUniqueId();
        player.hideBossBar(bossBar);
        boolean hadHud = activeBoards.remove(uid) != null;
        activeBoardTitle.remove(uid);
        lastSidebarLines.remove(uid);
        lastSidebarCount.remove(uid);
        boolean hadTab = lastTabState.remove(uid) != null;
        if (player.isOnline() && isTablistEnabled() && hadTab) {
            player.sendPlayerListHeaderAndFooter(Component.empty(), Component.empty());
        }
        Scoreboard prev = previousBoards.remove(uid);
        if (player.isOnline() && (hadHud || prev != null)) {
            if (prev != null) {
                player.setScoreboard(prev);
            } else if (Bukkit.getScoreboardManager() != null) {
                player.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
            }
        }
    }

    public void clearAll() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.hideBossBar(bossBar);
            if (isTablistEnabled() && lastTabState.containsKey(p.getUniqueId())) {
                p.sendPlayerListHeaderAndFooter(Component.empty(), Component.empty());
            }
        }
        activeBoards.clear();
        activeBoardTitle.clear();
        lastSidebarLines.clear();
        lastSidebarCount.clear();
        lastTabState.clear();
        for (Map.Entry<UUID, Scoreboard> entry : new HashMap<>(previousBoards).entrySet()) {
            Player p = Bukkit.getPlayer(entry.getKey());
            if (p != null && p.isOnline()) {
                p.setScoreboard(entry.getValue());
            }
        }
        previousBoards.clear();
    }

    private static String pingMini(int pingMs) {
        if (pingMs < 80) return "<green>" + pingMs + "ms</green>";
        if (pingMs < 150) return "<yellow>" + pingMs + "ms</yellow>";
        return "<red>" + pingMs + "ms</red>";
    }

    private static String borderColorTag(int size) {
        if (size <= 28) return "red";
        if (size <= 54) return "yellow";
        return "aqua";
    }

    private static String borderColor(int size) {
        return "<" + borderColorTag(size) + ">";
    }

    private static String trim(String raw, int max) {
        if (raw == null) return "";
        return raw.length() <= max ? raw : raw.substring(0, Math.max(1, max - 1)) + "…";
    }
}
