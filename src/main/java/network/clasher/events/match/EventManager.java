package network.clasher.events.match;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import network.clasher.events.arena.ArenaBlockTracker;
import network.clasher.events.arena.ArenaManager;
import network.clasher.events.gui.EventGui;
import network.clasher.events.gui.EventMenuHolder;
import network.clasher.events.hook.EssentialsHook;
import network.clasher.events.hud.EventHudManager;
import network.clasher.events.hud.HologramManager;
import network.clasher.events.hud.LobbyNpcManager;
import network.clasher.events.kit.KitManager;
import network.clasher.events.model.Arena;
import network.clasher.events.model.EventMode;
import network.clasher.events.model.EventModifier;
import network.clasher.events.model.PlayerSnapshot;
import network.clasher.events.notify.DiscordWebhookNotifier;
import network.clasher.events.stats.EloCalculator;
import network.clasher.events.storage.DataStore;
import network.clasher.events.util.FormatUtil;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.util.Vector;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerAttemptPickupItemEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Core PvP event lifecycle engine (v2.0): auto-pasting arenas, tick-batched rollback,
 * mode voting, tournament brackets, Team Wars, strict command/container shields,
 * bounds-centered WorldBorders, celebration podiums, live HUD, Elo stats, and Discord embeds.
 */
public final class EventManager implements Listener {
    private static final String PREFIX = "<gold><bold>CLASHER EVENTS</bold></gold> <dark_gray>»</dark_gray> ";
    private Set<InventoryType> blockedContainers;

    private final JavaPlugin plugin;
    private final CombatBorders borders;
    private CombatAttribution combatAttribution = new CombatAttribution();
    private EssentialsHook essentials;
    private final ArenaManager arenaManager;
    private final KitManager kitManager;
    private final DataStore data;
    private final ArenaBlockTracker blockTracker;
    private final EventHudManager hud;
    private final DiscordWebhookNotifier discord;
    private final NamespacedKey rulesBookKey;
    private final NamespacedKey lobbyItemKey;
    private final Random random = new Random();
    private EventGui gui;
    private HologramManager holograms;
    private LobbyNpcManager lobbyNpcs;
    private CasualDuelManager casualDuels;
    private WarmupFfaManager warmupFfa;

    private static final class ParallelMatch {
        final String arenaId;
        final TournamentSquadManager.TournamentTeam teamA;
        final TournamentSquadManager.TournamentTeam teamB;
        final Set<UUID> aliveA = new LinkedHashSet<>();
        final Set<UUID> aliveB = new LinkedHashSet<>();
        final Map<UUID, Double> matchDamage = new HashMap<>();
        final ArenaBlockTracker tracker = new ArenaBlockTracker();
        long startedAtMs;
        boolean suddenDeathActive;
        long suddenDeathStartedMs;
        boolean finished;
        CombatBorders.Boundary border;

        ParallelMatch(String arenaId, TournamentSquadManager.TournamentTeam a, TournamentSquadManager.TournamentTeam b) {
            this.arenaId = arenaId;
            this.teamA = a;
            this.teamB = b;
        }
    }

    private final Set<EventModifier> activeModifiers = EnumSet.noneOf(EventModifier.class);
    private final Set<UUID> autoCamHosts = new HashSet<>();
    private Location lastHotFightLocation;
    private long lastAutoCamAtMs;
    private long tournamentMatchStartedAtMs;
    private boolean tournamentSuddenDeathActive;
    private long tournamentSdStartedMs;
    private final Map<UUID, Double> tournamentMatchDamage = new HashMap<>();
    private final List<ParallelMatch> activeParallelMatches = new ArrayList<>();
    private final Map<UUID, ParallelMatch> parallelByPlayer = new HashMap<>();

    private final Set<UUID> participants = new LinkedHashSet<>();
    private final Set<UUID> alive = new LinkedHashSet<>();
    private final Set<UUID> spectators = ConcurrentHashMap.newKeySet();
    private final Map<UUID, PlayerSnapshot> snapshots = new HashMap<>();
    private final Map<UUID, UUID> votes = new HashMap<>();
    private final Map<UUID, String> modeVotes = new LinkedHashMap<>();
    private final Map<UUID, Integer> teams = new HashMap<>();
    private final TournamentSquadManager squads = new TournamentSquadManager();
    private final Map<UUID, BukkitTask> disconnectTasks = new HashMap<>();
    private final Set<UUID> disconnectedFighters = new HashSet<>();
    private final Set<UUID> kitDelivered = new HashSet<>();
    private final Map<UUID, UUID> lastDamager = new HashMap<>();
    private final Map<UUID, Long> lastCombatAt = new HashMap<>();
    private final Map<UUID, Long> lastMovementAt = new HashMap<>();
    private final Set<UUID> afkWarned = new HashSet<>();
    private static final EnumSet<PlayerTeleportEvent.TeleportCause> GUARDED_TP_CAUSES = EnumSet.of(
            PlayerTeleportEvent.TeleportCause.ENDER_PEARL,
            PlayerTeleportEvent.TeleportCause.CONSUMABLE_EFFECT,
            PlayerTeleportEvent.TeleportCause.NETHER_PORTAL,
            PlayerTeleportEvent.TeleportCause.END_PORTAL,
            PlayerTeleportEvent.TeleportCause.END_GATEWAY,
            PlayerTeleportEvent.TeleportCause.SPECTATE
    );

    private final Map<UUID, Long> lastBoundaryWarnAt = new HashMap<>();
    private final Map<UUID, Integer> matchKills = new HashMap<>();
    private final Map<UUID, Double> matchDamageDealt = new HashMap<>();
    private final List<UUID> eliminationOrder = new ArrayList<>();
    private final Map<UUID, Long> parkourStartedAt = new HashMap<>();
    private final Map<UUID, Integer> parkourCheckpoint = new HashMap<>();
    private final Map<UUID, Long> jumpPadCooldown = new HashMap<>();
    private final Map<UUID, Long> jumpPadFallImmuneUntil = new HashMap<>();
    private final Set<UUID> lobbyHudPlayers = new HashSet<>();

    private final Set<UUID> podiumFirst = new HashSet<>();
    private final Set<UUID> podiumSecond = new HashSet<>();
    private final Set<UUID> podiumThird = new HashSet<>();
    private Location podiumFirstLoc;
    private Location podiumSecondLoc;
    private Location podiumThirdLoc;
    private Location podiumCrowdLoc;

    private String selectedArena = "nethpot";
    private String selectedKit = "nethpot";
    private EventMode eventMode = EventMode.NETHPOT;
    private boolean eventOpen;
    private boolean eventRunning;
    private boolean startingArena;
    private boolean celebrating;
    private boolean paused;
    private long pausedAtMs;
    private boolean gracePeriodActive;
    private String phase = "idle";
    private int countdownRemaining;
    private int countdownInitial = 120;
    private int initialFighters;
    private boolean eventCompleted;
    private boolean firstBloodClaimed;
    private UUID eventWinner;
    private long matchStartedAt;
    private long eventGeneration;

    private CombatBorders.Boundary activeBorder;

    // Pre-event Mode Vote & Tournament Kit Vote state
    private boolean modeVoteOpen;
    private int modeVoteRemaining;
    private BukkitTask modeVoteTask;
    private boolean kitVoteOpen;
    private int kitVoteRemaining;
    private BukkitTask kitVoteTask;
    private final Map<UUID, String> kitVotes = new LinkedHashMap<>();

    private BukkitTask countdownTask;
    private BukkitTask statusTask;
    private BukkitTask celebrationTask;
    private BukkitTask graceTask;

    public EventManager(
            JavaPlugin plugin,
            ArenaManager arenaManager,
            KitManager kitManager,
            DataStore data,
            ArenaBlockTracker blockTracker,
            EventHudManager hud,
            DiscordWebhookNotifier discord,
            CombatBorders borders
    ) {
        this.plugin = plugin;
        this.borders = borders;
        this.arenaManager = arenaManager;
        this.kitManager = kitManager;
        this.data = data;
        this.blockTracker = blockTracker;
        this.hud = hud;
        this.discord = discord;
        this.rulesBookKey = new NamespacedKey(plugin, "rules-book");
        this.lobbyItemKey = new NamespacedKey(plugin, "lobby-item");
        startStatusLoop();
    }

    public void setGui(EventGui gui) {
        this.gui = gui;
    }

    public void setHolograms(HologramManager holograms) {
        this.holograms = holograms;
    }

    public void setLobbyNpcs(LobbyNpcManager lobbyNpcs) {
        this.lobbyNpcs = lobbyNpcs;
    }

    public void setCasualDuels(CasualDuelManager casualDuels) {
        this.casualDuels = casualDuels;
    }

    public CasualDuelManager casualDuels() {
        return casualDuels;
    }

    public void setWarmupFfa(WarmupFfaManager warmupFfa) {
        this.warmupFfa = warmupFfa;
    }

    public WarmupFfaManager warmupFfa() {
        return warmupFfa;
    }

    public void setCombatAttribution(CombatAttribution combatAttribution) {
        if (combatAttribution != null) {
            this.combatAttribution = combatAttribution;
        }
    }

    public void setEssentialsHook(EssentialsHook essentials) {
        this.essentials = essentials;
    }

    public EssentialsHook essentialsHook() {
        return essentials;
    }

    public void adminToggleAutoFillSolos(CommandSender sender) {
        boolean next = !plugin.getConfig().getBoolean("tournament.auto-fill-solos", true);
        plugin.getConfig().set("tournament.auto-fill-solos", next);
        plugin.saveConfig();
        broadcast("<gold>Tournament Auto-Fill Solos:</gold> "
                + (next ? "<green><bold>ENABLED</bold></green> <gray>(Solo players auto-pair at start)</gray>"
                : "<red><bold>DISABLED</bold></red> <gray>(Squads keep their exact lobby roster)</gray>"));
        refreshHologramsSafe();
    }

    public Set<EventModifier> activeModifiers() {
        return Collections.unmodifiableSet(activeModifiers);
    }

    public boolean hasModifier(EventModifier modifier) {
        return activeModifiers.contains(modifier);
    }

    public boolean toggleModifier(EventModifier modifier) {
        if (activeModifiers.contains(modifier)) {
            activeModifiers.remove(modifier);
            return false;
        }
        activeModifiers.add(modifier);
        return true;
    }

    public void clearModifiers() {
        activeModifiers.clear();
    }

    public String modifiersSummary() {
        if (activeModifiers.isEmpty()) return "None";
        List<String> names = new ArrayList<>();
        for (EventModifier m : activeModifiers) names.add(m.displayName());
        return String.join(", ", names);
    }

    public boolean isAutoCamEnabled(UUID id) {
        return autoCamHosts.contains(id);
    }

    public boolean toggleAutoCam(Player host) {
        UUID id = host.getUniqueId();
        if (autoCamHosts.remove(id)) {
            host.sendMessage(FormatUtil.mm(PREFIX + "<yellow>Host Auto-Cam <red>DISABLED</red>.</yellow>"));
            return false;
        }
        autoCamHosts.add(id);
        host.sendMessage(FormatUtil.mm(PREFIX + "<green><bold>🎥 HOST AUTO-CAM ENABLED!</bold></green> <gray>Your camera will automatically track the hottest live PvP fights every 4s!</gray>"));
        return true;
    }

    public void adminSetParallelRounds(CommandSender sender, boolean enabled) {
        squads.setParallelRounds(enabled);
        plugin.getConfig().set("tournament.parallel-rounds", enabled);
        plugin.saveConfig();
        broadcast("<gold>Tournament Early Rounds Mode:</gold> "
                + (enabled ? "<aqua><bold>PARALLEL (Fast Multi-Arena Early Rounds!)</bold></aqua>" : "<yellow><bold>CENTER-STAGE (1 Match at a Time)</bold></yellow>"));
    }

    private boolean insideSpectatorArea(Location to, Arena main) {
        if (to.getWorld() == null || !to.getWorld().getName().equalsIgnoreCase(arenaManager.sharedWorldName())) return false;
        if (main != null && main.isInsideSpectatorBounds(to.getX(), to.getY(), to.getZ())) return true;
        Arena selected = arenaManager.get(selectedArena);
        if (selected != null && selected != main && selected.isInsideSpectatorBounds(to.getX(), to.getY(), to.getZ())) return true;
        for (ParallelMatch match : activeParallelMatches) {
            if (match.border != null && match.border.arena.isInsideSpectatorBounds(to.getX(), to.getY(), to.getZ())) return true;
        }
        return false;
    }

    private void syncParallelSpectatorBorder(Player player, Location to) {
        if (player == null || to == null || to.getWorld() == null
                || !to.getWorld().getName().equalsIgnoreCase(arenaManager.sharedWorldName())) {
            return;
        }
        CombatBorders.Boundary targetBorder = null;
        for (ParallelMatch pm : activeParallelMatches) {
            if (pm.border == null) continue;
            Arena pmArena = arenaManager.get(pm.arenaId);
            if (pmArena == null) pmArena = pm.border.arena;
            if (pmArena != null && pmArena.isInsideSpectatorBounds(to.getX(), to.getY(), to.getZ())) {
                targetBorder = pm.border;
                break;
            }
        }
        if (targetBorder == null) {
            Arena mainArena = arenaManager.get(selectedArena);
            if (mainArena != null && mainArena.isInsideSpectatorBounds(to.getX(), to.getY(), to.getZ())) {
                targetBorder = activeBorder;
            }
        }
        if (targetBorder != null) {
            borders.show(player, targetBorder);
        }
    }

    private boolean isPodiumHonoree(UUID id) {
        return id != null && (podiumFirst.contains(id) || podiumSecond.contains(id) || podiumThird.contains(id));
    }

    private static Arena winnerPodiumArena() {
        return new Arena("winner-podium", "Champions Winner Podium", "winner-podium.schem",
                ArenaManager.WINNER_ORIGIN_X, ArenaManager.WINNER_ORIGIN_Y, ArenaManager.WINNER_ORIGIN_Z, null);
    }

    private boolean insideWinnerPodiumArea(Location to) {
        if (to == null || to.getWorld() == null || !to.getWorld().getName().equalsIgnoreCase(arenaManager.sharedWorldName())) {
            return false;
        }
        double dx = Math.abs(to.getX() - (ArenaManager.WINNER_ORIGIN_X + 0.5));
        double dz = Math.abs(to.getZ() - (ArenaManager.WINNER_ORIGIN_Z + 0.5));
        return dx <= 48.0 && dz <= 48.0
                && to.getY() >= ArenaManager.WINNER_ORIGIN_Y - 10.0
                && to.getY() <= ArenaManager.WINNER_ORIGIN_Y + 68.0;
    }

    public void spectateTarget(Player spectator, Player target) {
        if (spectator == null || target == null || !spectator.isOnline() || !target.isOnline()) return;
        spectator.setFallDistance(0f);
        if (!spectator.teleport(target.getLocation().add(0.0, 3.0, 0.0))) return;
        CombatBorders.Boundary targetBorder = borders.of(target.getUniqueId());
        if (targetBorder != null) {
            borders.show(spectator, targetBorder);
        } else {
            applyCurrentBorderToPlayer(spectator);
        }
    }

    private String arenaIdForPlayer(UUID id) {
        ParallelMatch pm = parallelByPlayer.get(id);
        return pm != null ? pm.arenaId : selectedArena;
    }

    private void applyModifiersToFighter(Player p) {
        applyModifiersToFighter(p, true);
    }

    private void applyModifiersToFighter(Player p, boolean healToFull) {
        if (p == null) return;
        AttributeInstance maxHp = p.getAttribute(Attribute.MAX_HEALTH);
        if (maxHp != null) {
            double target = hasModifier(EventModifier.DOUBLE_HP) ? 40.0 : 20.0;
            maxHp.setBaseValue(target);
            if (healToFull) {
                p.setHealth(target);
            } else if (!p.isDead() && p.getHealth() > target) {
                p.setHealth(target);
            }
        }
        if (hasModifier(EventModifier.LOW_GRAVITY)) {
            p.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, 20 * 600, 2, false, false, true));
        }
        if (hasModifier(EventModifier.SPEED_CHAOS)) {
            p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 20 * 600, 1, false, false, true));
        }
    }

    private void clearModifiersOnPlayer(Player p) {
        if (p == null) return;
        AttributeInstance maxHp = p.getAttribute(Attribute.MAX_HEALTH);
        if (maxHp != null && maxHp.getBaseValue() != 20.0) {
            maxHp.setBaseValue(20.0);
            if (!p.isDead() && p.getHealth() > 20.0) p.setHealth(20.0);
        }
    }

    /**
     * Pro Spectator Mode: invisible to alive fighters, native GameMode.SPECTATOR,
     * visible combat WorldBorder, and clickable Spectator chat controls!
     */
    private void enterProSpectatorMode(Player p, Location dest) {
        enterProSpectatorMode(p, dest, true);
    }

    private void enterProSpectatorMode(Player p, Location dest, boolean sendControls) {
        if (p == null || !p.isOnline()) return;
        boolean wasSpectatorMode = p.getGameMode() == GameMode.SPECTATOR;
        if (participants.contains(p.getUniqueId())) clearModifiersOnPlayer(p);
        p.setFireTicks(0);
        p.setFallDistance(0f);
        p.getInventory().clear();
        p.setGameMode(GameMode.SPECTATOR);
        p.setAllowFlight(true);
        p.setFlying(true);
        p.setInvulnerable(true);
        p.setCollidable(false);
        for (UUID fid : alive) {
            Player fighter = Bukkit.getPlayer(fid);
            if (fighter != null && !fighter.equals(p)) {
                fighter.hidePlayer(plugin, p);
            }
        }
        if (dest != null) p.teleport(dest);
        applyCurrentBorderToPlayer(p);
        if (sendControls && !wasSpectatorMode) {
            sendSpectatorChatControls(p);
        }
    }

    private void sendSpectatorChatControls(Player p) {
        if (p == null || !p.isOnline()) return;
        StringBuilder msg = new StringBuilder(PREFIX)
                .append("<gray>Spectator Tools:</gray> ")
                .append("<aqua><click:run_command:'/event spectate'><hover:show_text:'<aqua>Teleport to any alive fighter</aqua>'>[👁 Spectate]</hover></click></aqua> ")
                .append("<gold><click:run_command:'/event vote'><hover:show_text:'<gold>Predict winner for Audience Points</gold>'>[🎯 Predict Winner]</hover></click></gold> ");
        if (eventMode == EventMode.TOURNAMENT) {
            msg.append("<light_purple><click:run_command:'/event bracket'><hover:show_text:'<light_purple>View live tournament bracket</light_purple>'>[🏆 Bracket]</hover></click></light_purple> ");
        }
        msg.append("<yellow><click:run_command:'/event top'><hover:show_text:'<yellow>Open Leaderboards</yellow>'>[🏆 Top]</hover></click></yellow> ")
                .append("<red><click:run_command:'/event leave'><hover:show_text:'<red>Leave the event</red>'>[🚪 Leave]</hover></click></red>");
        p.sendMessage(FormatUtil.mm(msg.toString()));
    }

    private void exitProSpectatorMode(Player p) {
        if (p == null) return;
        p.setInvulnerable(false);
        p.setCollidable(true);
        if (p.getGameMode() == GameMode.SPECTATOR) {
            p.setSpectatorTarget(null);
            p.setGameMode(GameMode.SURVIVAL);
        }
        if (p.getGameMode() != GameMode.CREATIVE && p.getGameMode() != GameMode.SPECTATOR) {
            p.setFlying(false);
            p.setAllowFlight(false);
        }
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (!online.equals(p)) online.showPlayer(plugin, p);
        }
    }

    private void hideAllSpectatorsFrom(Player fighter) {
        if (fighter == null || !fighter.isOnline()) return;
        for (UUID specId : spectators) {
            if (specId.equals(fighter.getUniqueId())) continue;
            Player spec = Bukkit.getPlayer(specId);
            if (spec != null && spec.isOnline()) {
                fighter.hidePlayer(plugin, spec);
            }
        }
    }

    public TournamentSquadManager squads() {
        return squads;
    }

    public int tournamentTeamSize() {
        return squads.teamSize();
    }

    public void refreshHologramsSafe() {
        if (holograms == null) return;
        String summary = null;
        if (eventOpen) {
            String modeLabel = eventMode == EventMode.TOURNAMENT
                    ? squads.formatLabel() + " " + eventMode.displayName()
                    : eventMode.displayName();
            summary = "<green>OPEN: " + modeLabel + " (" + participants.size() + " joined)</green>";
        } else if (eventRunning) {
            String modeLabel = eventMode == EventMode.TOURNAMENT
                    ? squads.formatLabel() + " " + eventMode.displayName()
                    : eventMode.displayName();
            summary = "<red>LIVE: " + modeLabel + " (" + alive.size() + " alive)</red>";
        }
        String tourneyBanner = null;
        String tourneySquads = null;
        String tourneyBracket = null;
        if (eventMode == EventMode.TOURNAMENT && (eventOpen || eventRunning || celebrating)) {
            tourneyBanner = buildTournamentBannerHolo();
            tourneySquads = buildTournamentSquadsHolo();
            tourneyBracket = buildTournamentBracketHolo();
        }
        holograms.refreshAll(summary, tourneyBanner, tourneySquads, tourneyBracket);
    }

    private String buildTournamentBannerHolo() {
        String ip = plugin.getConfig().getString("branding.server-ip", "play.clashernetwork.fun");
        String kitLabel = EventMode.fromInput(selectedKit).map(EventMode::displayName).orElse(selectedKit);
        String statusLine;
        if (eventOpen) {
            statusLine = "<green><bold>REGISTRATION OPEN</bold></green> <dark_gray>•</dark_gray> <yellow>"
                    + FormatUtil.formatDuration(countdownRemaining) + "</yellow>";
        } else if (celebrating && squads.championTeam() != null) {
            statusLine = "<gold><bold>🏆 CHAMPIONS: " + FormatUtil.escape(squads.championTeam().name()) + "</bold></gold>";
        } else if (squads.isFfaStyle()) {
            statusLine = "<red><bold>🔥 LIVE FFA:</bold></red> <green>" + squads.aliveTeamCount() + " Squads</green> <dark_gray>•</dark_gray> <yellow>" + alive.size() + " Alive</yellow>";
        } else {
            TournamentSquadManager.ActiveMatchup m = squads.currentMatchup();
            statusLine = m != null ? "<red><bold>LIVE: " + m.seriesBadge() + "</bold></red>" : "<aqua><bold>ROUND " + squads.currentRound() + "</bold></aqua>";
        }
        String modeExtra = squads.isFfaStyle()
                ? " <dark_gray>•</dark_gray> <light_purple>Battle Royale Squads</light_purple>"
                : (squads.isBo3Finals() ? " <dark_gray>•</dark_gray> <yellow>Bo3 Grand Finals</yellow>" : "");
        return "<gradient:#FFD700:#FF8C00><bold>⚔ " + squads.formatLabel().toUpperCase(Locale.ROOT) + " TOURNAMENT HALL ⚔</bold></gradient>\n"
                + "<gray>Kit:</gray> <aqua><bold>" + FormatUtil.escape(kitLabel) + "</bold></aqua>"
                + modeExtra + "\n"
                + "<dark_gray>⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯</dark_gray>\n"
                + statusLine + "\n"
                + "<gray>Players:</gray> <white>" + participants.size() + "</white> <dark_gray>│</dark_gray> <gray>Squads:</gray> <green>"
                + squads.allTeams().size() + "</green> <gray>(" + squads.readyTeamCount() + " full)</gray>\n"
                + "<gradient:#38BDF8:#A855F7><bold>" + FormatUtil.escape(ip) + "</bold></gradient>";
    }

    private String buildTournamentSquadsHolo() {
        StringBuilder sb = new StringBuilder("<gradient:#38BDF8:#22D3EE><bold>👥 REGISTERED SQUADS (" + squads.allTeams().size() + ")</bold></gradient>\n"
                + "<dark_gray>⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯</dark_gray>");
        List<TournamentSquadManager.TournamentTeam> all = squads.allTeams();
        if (all.isEmpty()) {
            sb.append("\n<gray>Waiting for players to join...</gray>");
            return sb.toString();
        }
        int shown = Math.min(8, all.size());
        for (int i = 0; i < shown; i++) {
            TournamentSquadManager.TournamentTeam t = all.get(i);
            String badge = t.isEliminated() ? "<dark_gray><st>" : (t.size() >= squads.teamSize() ? "<green>" : "<yellow>");
            String endBadge = t.isEliminated() ? "</st></dark_gray>" : (t.size() >= squads.teamSize() ? "</green>" : "</yellow>");
            sb.append("\n<gold>#").append(t.id()).append("</gold> ")
                    .append(badge).append(FormatUtil.escape(t.name())).append(endBadge)
                    .append(" <gray>(").append(t.size()).append("/").append(squads.teamSize()).append(")</gray>");
        }
        if (all.size() > shown) {
            sb.append("\n<gray>+ ").append(all.size() - shown).append(" more squads (/event bracket)</gray>");
        }
        return sb.toString();
    }

    private String buildTournamentBracketHolo() {
        if (eventOpen) {
            boolean autoFill = plugin.getConfig().getBoolean("tournament.auto-fill-solos", true);
            StringBuilder sb = new StringBuilder("<gradient:#FFD700:#F59E0B><bold>📋 FORM YOUR SQUAD</bold></gradient>\n<dark_gray>⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯</dark_gray>");
            if (squads.isTeamMode()) {
                sb.append("\n<yellow>/event squad invite <player></yellow>")
                        .append("\n<yellow>/event squad name <TeamName></yellow>")
                        .append("\n<yellow>/event bracket</yellow> <gray>— View Teams</gray>")
                        .append("\n<gray>Solos:</gray> ").append(autoFill ? "<green>Auto-Matched at Start</green>" : "<yellow>Play Solo</yellow>");
            } else {
                sb.append("\n<gray>Solo 1v1 Bracket — Fight to the Crown!</gray>")
                        .append("\n<yellow>/event kiteditor</yellow> <gray>— Custom Hotbar</gray>")
                        .append("\n<yellow>/event bracket</yellow> <gray>— View Bracket</gray>");
            }
            if (squads.isInvitesLocked()) {
                sb.append("\n<red><bold>🔒 Squads Locked by Admin</bold></red>");
            }
            return sb.toString();
        }
        if (squads.isFfaStyle()) {
            StringBuilder sb = new StringBuilder("<gradient:#FFD700:#F97316><bold>🔥 LIVE " + squads.formatLabel().toUpperCase(Locale.ROOT)
                    + " STANDINGS</bold></gradient>\n<dark_gray>⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯</dark_gray>");
            sb.append("\n<green>Squads Alive:</green> <white><bold>").append(squads.aliveTeamCount())
                    .append("</bold></white><gray>/").append(squads.allTeams().size()).append("</gray>");
            sb.append("\n<yellow>Fighters Alive:</yellow> <white>").append(alive.size()).append("</white>");
            int shown = 0;
            for (TournamentSquadManager.TournamentTeam t : squads.aliveTeams()) {
                if (shown++ >= 5) break;
                int aliveMembers = 0;
                for (UUID m : t.members()) if (alive.contains(m)) aliveMembers++;
                sb.append("\n<green>●</green> <white>").append(FormatUtil.escape(t.name()))
                        .append("</white> <gray>(").append(aliveMembers).append("/").append(t.size()).append(")</gray>");
            }
            return sb.toString();
        }
        StringBuilder sb = new StringBuilder("<gradient:#FFD700:#F59E0B><bold>🏆 LIVE BRACKET — R" + squads.currentRound() + "</bold></gradient>\n<dark_gray>⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯</dark_gray>");
        TournamentSquadManager.ActiveMatchup cur = squads.currentMatchup();
        if (cur != null) {
            sb.append("\n<red><bold>⚔ NOW:</bold></red> <white>").append(FormatUtil.escape(cur.teamA().name()))
                    .append("</white> <gray>vs</gray> <white>").append(FormatUtil.escape(cur.teamB().name())).append("</white>");
            if (cur.bo3Series()) {
                sb.append("\n<gold>Series: ").append(cur.winsA()).append(" - ").append(cur.winsB()).append(" (Bo3)</gold>");
            }
        }
        List<TournamentSquadManager.MatchPair> next = squads.upcomingMatchups();
        int maxNext = Math.min(4, next.size());
        for (int i = 0; i < maxNext; i++) {
            TournamentSquadManager.MatchPair mp = next.get(i);
            String tag = i == 0 ? "<gold><bold>⏭ UP NEXT:</bold></gold> " : "<yellow>#" + (i + 1) + ":</yellow> ";
            sb.append("\n").append(tag).append("<white>").append(FormatUtil.escape(mp.teamA().name()))
                    .append("</white> <gray>vs</gray> <white>").append(FormatUtil.escape(mp.teamB().name())).append("</white>");
        }
        if (squads.lastByeTeam() != null) {
            sb.append("\n<aqua>Bye:</aqua> <gray>").append(FormatUtil.escape(squads.lastByeTeam().name())).append("</gray>");
        }
        if (!squads.roundWinners().isEmpty()) {
            sb.append("\n<green>Advanced:</green> <white>").append(squads.roundWinners().size()).append(" squad(s)</white>");
        }
        return sb.toString();
    }

    public void shutdown() {
        cancelCountdown();
        cancelModeVote();
        cancelKitVote();
        cancelCelebration();
        cancelGrace();
        if (statusTask != null) {
            statusTask.cancel();
            statusTask = null;
        }
        if (blockTracker.isTracking()) {
            blockTracker.rollbackImmediate();
        }
        hud.clearAll();
        stopEventInternal("Server shutting down", true);
    }

    // -------------------------------------------------------------------------
    // Read-only state accessors
    // -------------------------------------------------------------------------

    public boolean isEventOpen() { return eventOpen; }
    public boolean isEventRunning() { return eventRunning; }
    public boolean isCelebrating() { return celebrating; }
    public boolean isPaused() { return paused; }
    public boolean isModeVoteOpen() { return modeVoteOpen; }
    public int modeVoteRemaining() { return modeVoteRemaining; }
    public String playerModeVote(UUID id) { return modeVotes.get(id); }
    public int totalModeVotes() { return modeVotes.size(); }
    public UUID playerPredictionVote(UUID id) { return votes.get(id); }
    public Map<UUID, Integer> predictionVoteCounts() {
        Map<UUID, Integer> counts = new HashMap<>();
        for (UUID pick : votes.values()) counts.merge(pick, 1, Integer::sum);
        return counts;
    }
    public boolean isKitVoteOpen() { return kitVoteOpen; }
    public int kitVoteRemaining() { return kitVoteRemaining; }
    public String playerKitVote(UUID id) { return kitVotes.get(id); }
    public int totalKitVotes() { return kitVotes.size(); }
    public Map<String, Integer> kitVoteCounts() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (EventMode km : EventMode.kitModes()) counts.put(km.id(), 0);
        for (String v : kitVotes.values()) counts.merge(v, 1, Integer::sum);
        return counts;
    }
    public String selectedArena() { return selectedArena; }
    public String selectedKit() { return selectedKit; }
    public EventMode eventMode() { return eventMode; }
    public String phase() { return phase; }
    public int countdownRemaining() { return countdownRemaining; }
    public Set<UUID> participants() { return Collections.unmodifiableSet(participants); }
    public Set<UUID> alive() { return Collections.unmodifiableSet(alive); }
    public boolean isParticipant(UUID id) { return participants.contains(id); }
    public boolean isAlive(UUID id) { return alive.contains(id); }
    public boolean isSpectator(UUID id) { return eventRunning && !alive.contains(id) && isInEventSession(id); }
    public boolean isInEventSession(UUID id) { return participants.contains(id) || spectators.contains(id); }
    public boolean isWatchable() { return eventRunning && !celebrating; }

    private Set<UUID> eventViewers() {
        Set<UUID> viewers = new LinkedHashSet<>(participants);
        viewers.addAll(spectators);
        return viewers;
    }
    public boolean isArenaInUse(String arenaId) {
        if ((eventOpen || eventRunning || celebrating) && selectedArena.equalsIgnoreCase(arenaId)) return true;
        return activeParallelMatches.stream().anyMatch(match -> match.arenaId.equalsIgnoreCase(arenaId));
    }
    public DataStore data() { return data; }

    public void setPaused(boolean paused) {
        if (this.paused == paused) return;
        this.paused = paused;
        if (paused) {
            pausedAtMs = System.currentTimeMillis();
            if (activeBorder != null) borders.setPaused(activeBorder, true);
            for (ParallelMatch pm : activeParallelMatches) {
                if (pm.border != null) borders.setPaused(pm.border, true);
            }
        } else {
            long pausedFor = pausedAtMs > 0L ? Math.max(0L, System.currentTimeMillis() - pausedAtMs) : 0L;
            pausedAtMs = 0L;
            if (pausedFor > 0L) {
                if (tournamentMatchStartedAtMs > 0L) tournamentMatchStartedAtMs += pausedFor;
                if (tournamentSdStartedMs > 0L) tournamentSdStartedMs += pausedFor;
                for (ParallelMatch pm : activeParallelMatches) {
                    if (pm.startedAtMs > 0L) pm.startedAtMs += pausedFor;
                    if (pm.suddenDeathStartedMs > 0L) pm.suddenDeathStartedMs += pausedFor;
                }
                for (UUID id : new ArrayList<>(lastMovementAt.keySet())) {
                    lastMovementAt.computeIfPresent(id, (k, v) -> v + pausedFor);
                }
            }
            if (activeBorder != null) borders.setPaused(activeBorder, false);
            for (ParallelMatch pm : activeParallelMatches) {
                if (pm.border != null) borders.setPaused(pm.border, false);
            }
        }
    }

    // -------------------------------------------------------------------------
    // Pre-Event Player Mode Voting (/ce voteopen & /event modevote)
    // -------------------------------------------------------------------------

    public List<EventMode> modeVoteOptions() {
        List<String> raw = plugin.getConfig().getStringList("mode-vote.options");
        List<EventMode> modes = new ArrayList<>();
        for (String id : raw) {
            EventMode.fromInput(id).ifPresent(m -> {
                if (!modes.contains(m)) modes.add(m);
            });
        }
        if (modes.isEmpty()) {
            modes.addAll(List.of(EventMode.NETHPOT, EventMode.CRYSTAL, EventMode.BUILD_UHC, EventMode.SWORD, EventMode.AXE_SHIELD, EventMode.DIAMOND_POT, EventMode.TEAM_WARS, EventMode.TOURNAMENT));
        }
        return modes;
    }

    public Map<String, Integer> modeVoteCounts() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (EventMode m : modeVoteOptions()) counts.put(m.id(), 0);
        for (String voted : modeVotes.values()) {
            counts.merge(voted, 1, Integer::sum);
        }
        return counts;
    }

    public void startModeVote(int seconds) {
        if (eventOpen || eventRunning || celebrating) {
            broadcast("<red>Cannot start mode voting while an event is already active.</red>");
            return;
        }
        if (casualDuels != null) casualDuels.forceEndAllForOfficialEvent();
        if (warmupFfa != null) warmupFfa.forceEndAllForOfficialEvent();
        cancelModeVote();
        modeVotes.clear();
        modeVoteOpen = true;
        modeVoteRemaining = Math.max(15, seconds);
        broadcast("<aqua><bold>🗳 MODE VOTING OPEN!</bold></aqua> <gray>Vote for the next PvP event mode within</gray> <yellow>"
                + FormatUtil.formatDuration(modeVoteRemaining) + "</yellow><gray>:</gray> "
                + "<green><click:run_command:'/event vote'><hover:show_text:'<green>Click to open the Voting GUI!</green>'>[🗳 Open Vote GUI]</hover></click></green>");
        discord.notifyModeVoteOpen(modeVoteRemaining);

        modeVoteTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!modeVoteOpen) return;
            if (modeVoteRemaining <= 0) {
                finishModeVote();
                return;
            }
            if (modeVoteRemaining == 15 || modeVoteRemaining <= 5) {
                broadcast("<aqua>Mode voting ends in</aqua> <yellow><bold>" + modeVoteRemaining + "s</bold></yellow><aqua>! Use /event modevote</aqua>");
            }
            modeVoteRemaining--;
        }, 0L, 20L);
    }

    public void castModeVote(Player player, String rawModeId) {
        if (!modeVoteOpen) {
            player.sendMessage(FormatUtil.mm(PREFIX + "<red>Mode voting is not currently open.</red>"));
            return;
        }
        Optional<EventMode> parsed = EventMode.fromInput(rawModeId);
        if (parsed.isEmpty() || !modeVoteOptions().contains(parsed.get())) {
            player.sendMessage(FormatUtil.mm(PREFIX + "<red>That mode is not in the current vote pool.</red>"));
            return;
        }
        modeVotes.put(player.getUniqueId(), parsed.get().id());
        playCue(player, "join");
        player.sendMessage(FormatUtil.mm(PREFIX + "<green>Voted for</green> <yellow><bold>" + FormatUtil.escape(parsed.get().displayName()) + "</bold></yellow><green>!</green>"));
    }

    private void finishModeVote() {
        cancelModeVote();
        Map<String, Integer> counts = modeVoteCounts();
        int best = -1;
        List<String> leaders = new ArrayList<>();
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (e.getValue() > best) {
                best = e.getValue();
                leaders.clear();
                leaders.add(e.getKey());
            } else if (e.getValue() == best) {
                leaders.add(e.getKey());
            }
        }
        String winningMode = leaders.isEmpty() ? "nethpot" : leaders.get(random.nextInt(leaders.size()));
        modeVotes.clear();
        broadcast("<green>Mode vote finished! Winning mode:</green> <gold><bold>" + FormatUtil.escape(winningMode.toUpperCase(Locale.ROOT)) + "</bold></gold> <gray>(" + Math.max(0, best) + " votes)</gray>");
        createEvent(winningMode);
    }

    private void cancelModeVote() {
        modeVoteOpen = false;
        if (modeVoteTask != null) {
            modeVoteTask.cancel();
            modeVoteTask = null;
        }
    }

    public void startTournamentKitVote(CommandSender sender, int seconds) {
        if (!eventOpen || eventMode != EventMode.TOURNAMENT) {
            if (sender != null) sender.sendMessage(FormatUtil.mm(PREFIX + "<red>Kit voting can only be started during Tournament registration!</red>"));
            return;
        }
        cancelKitVote();
        kitVotes.clear();
        kitVoteOpen = true;
        kitVoteRemaining = Math.max(15, Math.min(seconds, Math.max(15, countdownRemaining - 3)));
        broadcast("<aqua><bold>🗳 TOURNAMENT KIT VOTE OPEN!</bold></aqua> <gray>Vote for the " + squads.formatLabel()
                + " Tournament Kit (" + FormatUtil.formatDuration(kitVoteRemaining) + "):</gray> "
                + "<green><click:run_command:'/event vote'><hover:show_text:'<green>Open Kit Voting GUI!</green>'>[🗳 Open Kit Vote GUI]</hover></click></green>");
        for (UUID id : participants) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) playCue(p, "join");
        }
        final long gen = eventGeneration;
        kitVoteTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (gen != eventGeneration || !kitVoteOpen || !eventOpen) {
                cancelKitVote();
                return;
            }
            if (kitVoteRemaining <= 0) {
                finishTournamentKitVote();
                return;
            }
            if (kitVoteRemaining == 10 || kitVoteRemaining <= 5) {
                broadcast("<aqua>Kit vote ends in <yellow><bold>" + kitVoteRemaining + "s</bold></yellow>! Click <green>/event vote</green>!</aqua>");
            }
            kitVoteRemaining--;
        }, 0L, 20L);
    }

    static String resolveTournamentKitVote(String rawKitId) {
        if (rawKitId == null || rawKitId.isBlank()) return null;
        return EventMode.fromInput(rawKitId)
                .map(EventMode::defaultKitId)
                .orElse(rawKitId.trim().toLowerCase(Locale.ROOT));
    }

    public void castTournamentKitVote(Player player, String rawKitId) {
        if (!kitVoteOpen || !eventOpen || eventMode != EventMode.TOURNAMENT) {
            player.sendMessage(FormatUtil.mm(PREFIX + "<red>No tournament kit vote is currently open.</red>"));
            return;
        }
        String resolved = resolveTournamentKitVote(rawKitId);
        if (resolved == null || !kitManager.exists(resolved)) {
            player.sendMessage(FormatUtil.mm(PREFIX + "<red>Unknown kit: " + FormatUtil.escape(rawKitId) + "</red>"));
            return;
        }
        kitVotes.put(player.getUniqueId(), resolved);
        playCue(player, "join");
        String label = EventMode.fromInput(resolved).map(EventMode::displayName).orElse(resolved);
        player.sendMessage(FormatUtil.mm(PREFIX + "<green>Voted for Tournament Kit:</green> <gold><bold>" + FormatUtil.escape(label) + "</bold></gold>!"));
    }

    private void finishTournamentKitVote() {
        cancelKitVote();
        Map<String, Integer> counts = kitVoteCounts();
        int best = -1;
        List<String> leaders = new ArrayList<>();
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (e.getValue() > best) {
                best = e.getValue();
                leaders.clear();
                leaders.add(e.getKey());
            } else if (e.getValue() == best) {
                leaders.add(e.getKey());
            }
        }
        if (best <= 0 || leaders.isEmpty()) {
            kitVotes.clear();
            broadcast("<gray>Kit vote ended with no votes — keeping <gold>" + FormatUtil.escape(selectedKit) + "</gold>.</gray>");
            return;
        }
        String winningKit = leaders.get(random.nextInt(leaders.size()));
        kitVotes.clear();
        applyTournamentKitSelection(winningKit, best);
    }

    private void applyTournamentKitSelection(String kitId, int votesWon) {
        String nextArena = (squads.isBracketStyle() && squads.teamSize() == 1)
                ? arenaManager.pickFreeDuelArena(kitId, null, random)
                : arenaManager.pickRandomMainArena(kitId, random);
        if (nextArena == null || !arenaManager.exists(nextArena) || !kitManager.exists(kitId)) return;
        arenaManager.setArenaBuildAllowed(selectedArena, false);
        selectedKit = kitId;
        selectedArena = nextArena;
        arenaManager.ensureArenaReady(selectedArena, null, null);
        arenaManager.setArenaBuildAllowed(selectedArena, isDestructibleCurrentMatch());
        String label = EventMode.fromInput(kitId).map(EventMode::displayName).orElse(kitId);
        Arena chosen = arenaManager.get(selectedArena);
        broadcast("<green><bold>🗳 KIT VOTE FINISHED!</bold></green> <gray>Winning Tournament Kit:</gray> <gold><bold>"
                + FormatUtil.escape(label) + "</bold></gold> <gray>(" + votesWon + " votes • Arena: "
                + FormatUtil.escape(chosen != null ? chosen.displayName() : selectedArena) + ")</gray>");
        refreshHologramsSafe();
    }

    private void cancelKitVote() {
        kitVoteOpen = false;
        if (kitVoteTask != null) {
            kitVoteTask.cancel();
            kitVoteTask = null;
        }
    }

    // -------------------------------------------------------------------------
    // Event creation, registration countdown, start & stop
    // -------------------------------------------------------------------------

    public void createEvent(String rawMode) {
        createEvent(rawMode, null, null, null);
    }

    public void createEvent(String rawMode, String kitOverride) {
        createEvent(rawMode, kitOverride, null, null);
    }

    public void createEvent(String rawMode, String kitOverride, Integer teamSizeOverride) {
        createEvent(rawMode, kitOverride, teamSizeOverride, null);
    }

    /**
     * Opens registration for an official Server Event, with optional kit/arena override,
     * tournament squad size (1..4: Solo/Duo/Trio/Squad), and tournament style (BRACKET vs FFA).
     * Automatically routes 1v1 Duels & 1v1 Bracket Tournaments to dedicated 1v1 Duel Arenas (`duel-*`),
     * routes Team & FFA Squads Tournaments to grand arenas & the Grand Tournament Hall, and clears casual duels!
     */
    public void createEvent(String rawMode, String kitOverride, Integer teamSizeOverride, TournamentSquadManager.TournamentStyle styleOverride) {
        String normalizedMode = rawMode == null ? "" : rawMode.trim().toLowerCase(Locale.ROOT);
        TournamentSquadManager.TournamentStyle inferredStyle = styleOverride;
        if (normalizedMode.equals("ffa-tournament") || normalizedMode.equals("ffatournament")
                || normalizedMode.equals("ffa-tourney") || normalizedMode.equals("ffatourney")) {
            normalizedMode = "tournament";
            if (inferredStyle == null) inferredStyle = TournamentSquadManager.TournamentStyle.FFA;
        }
        Optional<EventMode> parsed = EventMode.fromInput(normalizedMode);
        if (parsed.isEmpty()) {
            broadcast("<red>Unknown event mode: " + FormatUtil.escape(rawMode) + "</red>");
            return;
        }
        if (casualDuels != null) casualDuels.forceEndAllForOfficialEvent();
        if (warmupFfa != null) warmupFfa.forceEndAllForOfficialEvent();
        cancelModeVote();
        stopEvent("Replaced by a new event");
        eventMode = parsed.get();

        // Resolve arena & kit IDs across the full 51-arena multi-variant pool!
        // Supports: exact arena variant ID (e.g. "nethpot-inferno", "sword-sakura", "crystal-ffa-mesa", "duel-sword-2"),
        // kit/mode override (rotates across its 3 themed arenas!), or default mode (rotates across its 3 themed arenas!).
        String resolvedBaseArena;
        boolean explicitArenaChosen = false;
        if (eventMode == EventMode.RANDOM_KIT) {
            List<String> keys = arenaManager.mainArenaIds();
            if (keys.isEmpty()) {
                broadcast("<red>No arenas are configured for Random Kit mode.</red>");
                return;
            }
            resolvedBaseArena = keys.get(random.nextInt(keys.size()));
            Arena picked = arenaManager.get(resolvedBaseArena);
            selectedKit = picked != null ? picked.kitId() : ("crystal-ffa".equals(resolvedBaseArena) ? "crystal" : resolvedBaseArena);
            explicitArenaChosen = true;
        } else if (kitOverride != null && !kitOverride.isBlank()) {
            String lower = kitOverride.trim().toLowerCase(Locale.ROOT);
            Arena exactArena = arenaManager.get(lower);
            Optional<EventMode> kitMode = EventMode.fromInput(lower);
            boolean allowPrimaryExact = !eventMode.supportsKitSelection();
            if (exactArena != null && (allowPrimaryExact || kitMode.isEmpty() || !exactArena.modeGroup().equals(lower))) {
                // Admin explicitly selected a specific themed arena variant (e.g. sword-sakura, nethpot-inferno, nethpot, duel-sword-2)!
                resolvedBaseArena = exactArena.id().toLowerCase(Locale.ROOT);
                String k = exactArena.kitId();
                selectedKit = kitManager.exists(k) ? k : eventMode.defaultKitId();
                explicitArenaChosen = true;
            } else {
                String arenaGroup = kitMode.map(EventMode::defaultArenaId).orElse(lower);
                String kitCand = kitMode.map(EventMode::defaultKitId).orElse(lower);
                if (arenaGroup != null && arenaGroup.startsWith("duel-")) arenaGroup = arenaGroup.substring("duel-".length());
                if (kitCand != null && kitCand.startsWith("duel-")) kitCand = kitCand.substring("duel-".length());
                if ("crystal-ffa".equals(arenaGroup)) kitCand = "crystal";
                resolvedBaseArena = (arenaGroup != null && !arenaManager.mainArenasForGroup(arenaGroup).isEmpty())
                        ? arenaManager.pickRandomMainArena(arenaGroup, random)
                        : arenaManager.pickRandomMainArena(eventMode.defaultArenaId(), random);
                selectedKit = (kitCand != null && kitManager.exists(kitCand)) ? kitCand : eventMode.defaultKitId();
            }
        } else {
            String baseGroup = eventMode.defaultArenaId();
            resolvedBaseArena = arenaManager.pickRandomMainArena(baseGroup, random);
            selectedKit = eventMode.defaultKitId();
        }

        // Configure tournament squad format & style (BRACKET 1v1-4v4 vs FFA Solo/Duo/Trio/Squad)
        if (eventMode == EventMode.TOURNAMENT) {
            int defaultSize = plugin.getConfig().getInt("tournament.default-team-size", 2);
            int chosenSize = teamSizeOverride != null ? teamSizeOverride : defaultSize;
            TournamentSquadManager.TournamentStyle defaultStyle = TournamentSquadManager.TournamentStyle.fromInput(
                    plugin.getConfig().getString("tournament.default-style", "bracket"),
                    TournamentSquadManager.TournamentStyle.BRACKET);
            TournamentSquadManager.TournamentStyle chosenStyle = inferredStyle != null ? inferredStyle : defaultStyle;
            boolean bo3 = plugin.getConfig().getBoolean("tournament.bo3-finals", true);
            squads.reset(chosenSize, bo3, chosenStyle);
            squads.setParallelRounds(plugin.getConfig().getBoolean("tournament.parallel-rounds", false));
            Arena baseObj = arenaManager.get(resolvedBaseArena);
            boolean isCrystalPit = baseObj != null && baseObj.modeGroup().equals("crystal-ffa");
            if (explicitArenaChosen) {
                selectedArena = resolvedBaseArena;
            } else if (squads.isBracketStyle() && squads.teamSize() == 1 && !isCrystalPit) {
                String duelPick = arenaManager.pickFreeDuelArena(selectedKit, null, random);
                selectedArena = duelPick != null ? duelPick : resolvedBaseArena;
            } else {
                selectedArena = resolvedBaseArena;
            }
        } else if (eventMode == EventMode.DUEL) {
            Arena baseObj = arenaManager.get(resolvedBaseArena);
            boolean isCrystalPit = baseObj != null && baseObj.modeGroup().equals("crystal-ffa");
            if (explicitArenaChosen && (isCrystalPit || (baseObj != null && baseObj.isDuelArena()))) {
                selectedArena = resolvedBaseArena;
            } else if (isCrystalPit) {
                selectedArena = resolvedBaseArena;
            } else {
                String duelPick = arenaManager.pickFreeDuelArena(selectedKit, null, random);
                selectedArena = duelPick != null ? duelPick : resolvedBaseArena;
            }
        } else {
            selectedArena = resolvedBaseArena;
        }

        if (!arenaManager.exists(selectedArena) || !kitManager.exists(selectedKit)) {
            broadcast("<red>Missing arena or kit configuration for " + FormatUtil.escape(selectedArena) + " / " + FormatUtil.escape(selectedKit) + ".</red>");
            return;
        }

        // Plug-and-play: ensure arena, Spawn Lobby, Winner Podium, & Tournament Hall are pasted automatically!
        arenaManager.ensureArenaReady(selectedArena, null, null);
        arenaManager.ensureLobbyReady(null);
        arenaManager.ensureWinnerPodiumReady(null);
        if (eventMode == EventMode.TOURNAMENT) {
            arenaManager.ensureTournamentLobbyReady(null);
        }
        arenaManager.setArenaBuildAllowed(selectedArena, isDestructibleCurrentMatch());

        eventCompleted = false;
        firstBloodClaimed = false;
        celebrating = false;
        gracePeriodActive = false;
        eventWinner = null;
        matchKills.clear();
        matchDamageDealt.clear();
        eliminationOrder.clear();
        matchStartedAt = System.currentTimeMillis();
        eventGeneration++;
        eventOpen = true;
        eventRunning = false;
        paused = false;
        phase = "registration";
        clearCollections();
        countdownRemaining = Math.max(10, plugin.getConfig().getInt("default-registration-seconds", 120));
        countdownInitial = countdownRemaining;

        Arena arena = arenaManager.get(selectedArena);
        String arenaLabel = arena != null ? arena.displayName() : selectedArena;
        String modeHeadline = eventMode == EventMode.TOURNAMENT
                ? squads.formatLabel().toUpperCase(Locale.ROOT) + " " + eventMode.displayName()
                : eventMode.displayName();
        broadcast("<yellow><bold>" + FormatUtil.escape(modeHeadline) + "</bold></yellow> <gray>(</gray><white>"
                + FormatUtil.escape(arenaLabel) + "</white><gray>) registration is open for</gray> <yellow>"
                + FormatUtil.formatDuration(countdownRemaining) + "</yellow><gray>! Use</gray> "
                + "<green><click:run_command:'/event join'><hover:show_text:'<green>Click to join!</green>'>[/event join]</hover></click></green>");
        if (eventMode == EventMode.TOURNAMENT && squads.isTeamMode()) {
            broadcast("<aqua>Grand Tournament Hall is open!</aqua> <gray>Join now and form your <gold>" + squads.formatLabel()
                    + " squad</gold> with <yellow>/event squad invite <player></yellow> before the timer ends!</gray>");
        }
        if (!activeModifiers.isEmpty()) {
            broadcast("<light_purple><bold>⚡ ACTIVE MODIFIERS:</bold></light_purple> <yellow>" + FormatUtil.escape(modifiersSummary()) + "</yellow>");
        }
        discord.notifyEventOpen(modeHeadline, arenaLabel, countdownRemaining);
        refreshHologramsSafe();
        startCountdown();
    }

    public void setCountdownSeconds(int seconds) {
        if (seconds <= 0) return;
        plugin.getConfig().set("default-registration-seconds", seconds);
        plugin.saveConfig();
        if (eventOpen) {
            countdownRemaining = seconds;
            countdownInitial = Math.max(seconds, 1);
            startCountdown();
        }
    }

    /**
     * Admin time-skip helper:
     * - If Mode Voting is open: reduces vote timer by `seconds` (or ends immediately if seconds <= 0 / exceeds remaining).
     * - If Registration is open: reduces countdown by `seconds`, or skips cleanly to 5s (default) / instant start (0).
     *   Ensures fighter kits are still delivered if skipping past the kit-delivery mark!
     */
    public void skipTimer(CommandSender sender, Integer secondsToSkip, boolean instant) {
        if (modeVoteOpen) {
            if (instant || secondsToSkip == null || modeVoteRemaining - secondsToSkip <= 0) {
                if (sender != null) sender.sendMessage(FormatUtil.mm(PREFIX + "<green>Skipped remaining mode-vote timer — tallying votes now!</green>"));
                finishModeVote();
            } else {
                modeVoteRemaining = Math.max(1, modeVoteRemaining - secondsToSkip);
                broadcast("<yellow>Admin skipped " + secondsToSkip + "s! Mode voting ends in <gold>" + FormatUtil.formatDuration(modeVoteRemaining) + "</gold>.</yellow>");
            }
            return;
        }
        if (!eventOpen) {
            if (sender != null) sender.sendMessage(FormatUtil.mm(PREFIX + "<red>No registration countdown or mode vote is currently running.</red>"));
            return;
        }

        int targetRemaining;
        if (instant) {
            targetRemaining = 0;
        } else if (secondsToSkip == null) {
            // Default `/ce skip`: jump cleanly to 5s hype countdown (or 0 if already <= 5s)
            targetRemaining = countdownRemaining > 5 ? 5 : 0;
        } else {
            targetRemaining = Math.max(0, countdownRemaining - secondsToSkip);
        }

        int kitAt = plugin.getConfig().getInt("kit-delivery-seconds-before-start", 60);
        if (targetRemaining <= kitAt && !participants.isEmpty()) {
            deliverPendingKits();
        }

        if (targetRemaining <= 0) {
            cancelCountdown();
            broadcast("<yellow>Admin skipped the remaining countdown — starting event now!</yellow>");
            startEvent();
        } else {
            countdownRemaining = targetRemaining;
            broadcast("<yellow>Admin skipped countdown! Event starts in</yellow> <gold><bold>" + FormatUtil.formatDuration(countdownRemaining) + "</bold></gold><yellow>!</yellow>");
        }
    }

    private void giveKitWithPlayerLayout(Player player, String kitId) {
        kitManager.giveKit(player, kitId, data.kitLayout(player.getUniqueId(), kitId));
    }

    private void deliverPendingKits() {
        // In Tournaments, keep Squad Manager & Bracket Viewer hotbar active in the Tournament Hall;
        // fighters receive fresh kits at the start of every single bracket match!
        if (eventMode == EventMode.TOURNAMENT) return;
        boolean deliveredAny = false;
        for (UUID id : participants) {
            if (kitDelivered.contains(id)) continue;
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                snapshotIfNeeded(p);
                removeRulesBooks(p);
                giveKitWithPlayerLayout(p, selectedKit);
                kitDelivered.add(id);
                playCue(p, "kit");
                p.sendMessage(FormatUtil.mm(PREFIX + "<green>Your event kit has been delivered! Combat begins when the countdown ends.</green>"));
                deliveredAny = true;
            }
        }
        if (deliveredAny) {
            broadcast("<green>Fighter kits delivered!</green>");
        }
    }

    private void startCountdown() {
        cancelCountdown();
        final long gen = eventGeneration;
        countdownTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (gen != eventGeneration || !eventOpen) {
                cancelCountdown();
                return;
            }
            if (paused) return;
            int kitAt = plugin.getConfig().getInt("kit-delivery-seconds-before-start", 60);
            if (countdownRemaining == kitAt && !participants.isEmpty()) {
                deliverPendingKits();
            }
            if (countdownRemaining <= 0) {
                int minPlayers = Math.max(1, plugin.getConfig().getInt("registration.min-players", 2));
                if (participants.size() < minPlayers && eventMode != EventMode.DUEL) {
                    countdownRemaining = 30;
                    countdownInitial = 30;
                    broadcast("<yellow>Waiting for at least <gold>" + minPlayers + "</gold> fighters (" + participants.size()
                            + "/" + minPlayers + ") — registration extended by 30s! Use <green>/event join</green>.</yellow>");
                    return;
                }
                cancelCountdown();
                startEvent();
                return;
            }
            if (countdownRemaining <= 5) {
                hud.broadcastTitle(participants, "<gold><bold>" + countdownRemaining + "</bold></gold>", "<gray>Prepare for battle...</gray>", 50, 750, 150);
                for (UUID id : participants) {
                    Player p = Bukkit.getPlayer(id);
                    if (p != null) playCue(p, "join");
                }
            }
            if (countdownRemaining <= 10 || countdownRemaining % 30 == 0) {
                broadcast("<yellow>Event starts in</yellow> <gold><bold>" + FormatUtil.formatDuration(countdownRemaining) + "</bold></gold><yellow>.</yellow>");
            }
            float progress = countdownInitial > 0 ? (float) countdownRemaining / countdownInitial : 0f;
            hud.updateBossBar("<gold><bold>" + FormatUtil.escape(eventMode.displayName()) + "</bold></gold> <gray>• Starts in</gray> <yellow>"
                    + FormatUtil.formatDuration(countdownRemaining) + "</yellow> <gray>(" + participants.size() + " joined)</gray>",
                    progress, BossBar.Color.YELLOW, participants);
            countdownRemaining--;
        }, 0L, 20L);
    }

    private void cancelCountdown() {
        if (countdownTask != null) {
            countdownTask.cancel();
            countdownTask = null;
        }
    }

    private void cancelCelebration() {
        celebrating = false;
        if (celebrationTask != null) {
            celebrationTask.cancel();
            celebrationTask = null;
        }
    }

    private void cancelGrace() {
        gracePeriodActive = false;
        if (graceTask != null) {
            graceTask.cancel();
            graceTask = null;
        }
    }

    private void startGracePeriod(Set<UUID> targets, String subtitleText) {
        cancelGrace();
        int graceSec = Math.max(0, Math.min(10, plugin.getConfig().getInt("effects.grace-seconds", 3)));
        if (graceSec <= 0) {
            hud.broadcastTitle(targets, "<green><bold>FIGHT!</bold></green>", "<yellow>" + FormatUtil.escape(subtitleText) + "</yellow>", 100, 1000, 300);
            return;
        }
        gracePeriodActive = true;
        final long gen = eventGeneration;
        int[] remain = {graceSec};
        graceTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (gen != eventGeneration || !eventRunning || celebrating) {
                cancelGrace();
                return;
            }
            if (paused) return;
            if (remain[0] <= 0) {
                cancelGrace();
                hud.broadcastTitle(targets, "<green><bold>FIGHT!</bold></green>", "<yellow>" + FormatUtil.escape(subtitleText) + "</yellow>", 50, 900, 250);
                for (UUID id : targets) {
                    Player p = Bukkit.getPlayer(id);
                    if (p != null) playCue(p, "start");
                }
                return;
            }
            hud.broadcastTitle(targets, "<gold><bold>" + remain[0] + "</bold></gold>", "<gray>Grace period — prepare to fight!</gray>", 50, 750, 150);
            for (UUID id : targets) {
                Player p = Bukkit.getPlayer(id);
                if (p != null) playCue(p, "join");
            }
            remain[0]--;
        }, 0L, 20L);
    }

    private void applyFinalDuelGlowIfEnabled() {
        if (!plugin.getConfig().getBoolean("effects.final-duel-glow", true)) return;
        for (UUID id : alive) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 20 * 300, 0, false, false, false));
            }
        }
    }

    public void startEvent() {
        if (!eventOpen || startingArena) return;
        if (eventMode == EventMode.TOURNAMENT) {
            startTournament();
            return;
        }
        if (participants.isEmpty()) {
            broadcast("<red>No event is open or no players joined.</red>");
            stopEvent("No participants");
            return;
        }
        if (eventMode == EventMode.DUEL && participants.size() != 2) {
            broadcast("<red>A 1v1 Duel requires exactly 2 registered players. Current: " + participants.size() + "</red>");
            return;
        }
        if (eventMode == EventMode.TEAM_WARS && participants.size() < 2) {
            broadcast("<red>Team Wars requires at least 2 registered players.</red>");
            return;
        }

        Arena arena = arenaManager.get(selectedArena);
        if (arena == null) {
            broadcast("<red>Arena config missing: " + FormatUtil.escape(selectedArena) + "</red>");
            return;
        }

        cancelCountdown();
        startingArena = true;
        final long gen = eventGeneration;
        arenaManager.ensureArenaReady(selectedArena, null, () -> {
            startingArena = false;
            if (gen != eventGeneration || !eventOpen) return;
            Arena readyArena = arenaManager.get(selectedArena);
            if (readyArena == null) {
                stopEvent("Arena config missing: " + selectedArena);
                return;
            }
            if (eventMode == EventMode.DUEL && participants.size() != 2) {
                broadcast("<red>A 1v1 Duel requires exactly 2 registered players. Current: " + participants.size() + "</red>");
                stopEvent("Not enough players for duel");
                return;
            }
            if (eventMode == EventMode.TEAM_WARS && participants.size() < 2) {
                broadcast("<red>Team Wars requires at least 2 registered players.</red>");
                stopEvent("Not enough players for Team Wars");
                return;
            }

            eventOpen = false;
            eventRunning = true;
            paused = false;
            pausedAtMs = 0L;
            matchStartedAt = System.currentTimeMillis();
            alive.clear();
            spectators.clear();
            for (UUID id : participants) {
                if (Bukkit.getPlayer(id) != null) alive.add(id);
            }
            initialFighters = alive.size();
            if (initialFighters == 0) {
                stopEvent("No online participants");
                return;
            }

            String startingPhase = initialFighters == 2 ? "final" : "wave1";
            List<Location> points = arenaManager.spawns(readyArena, startingPhase);
            if (points.isEmpty()) {
                stopEvent("No " + startingPhase + " spawn points configured for " + selectedArena);
                return;
            }
            phase = startingPhase;
            blockTracker.startTracking(arenaManager.sharedWorldName(), readyArena);
            arenaManager.setArenaBuildAllowed(selectedArena, isDestructibleCurrentMatch());

            int index = 0;
            for (UUID id : new ArrayList<>(alive)) {
                Player fighter = Bukkit.getPlayer(id);
                if (fighter == null) continue;
                snapshotIfNeeded(fighter);
                if (isDestructibleCurrentMatch()) {
                    arenaManager.addArenaBuilder(selectedArena, id);
                }
                fighter.setGameMode(GameMode.SURVIVAL);
                exitProSpectatorMode(fighter);
                if (essentials != null) essentials.prepareForCombat(fighter);
                resetVitals(fighter);
                fighter.teleport(points.get(index++ % points.size()));
                lastMovementAt.put(id, System.currentTimeMillis());
                removeRulesBooks(fighter);
                if (!kitDelivered.contains(id)) {
                    giveKitWithPlayerLayout(fighter, selectedKit);
                    kitDelivered.add(id);
                }
                applyModifiersToFighter(fighter);
            }
            if (eventMode == EventMode.TEAM_WARS) assignTeams();
            if (activeBorder != null) {
                borders.stop(activeBorder);
                activeBorder = null;
            }
            applyPhaseBorder(phase, true);
            if (phase.equals("final")) applyFinalDuelGlowIfEnabled();
            startGracePeriod(alive, readyArena.displayName());
            refreshHologramsSafe();
            broadcast("<green>" + FormatUtil.escape(readyArena.displayName()) + " has started!</green> <yellow>Fighters: " + alive.size() + "</yellow>");

            if (eventMode == EventMode.TEAM_WARS) checkTeamWinner();
            else advancePhaseIfNeeded();
        });
    }

    public void stopEvent(String reason) {
        stopEventInternal(reason, false);
    }

    private void stopEventInternal(String reason, boolean immediateShutdown) {
        cancelCountdown();
        cancelKitVote();
        cancelCelebration();
        cancelGrace();
        startingArena = false;
        pausedAtMs = 0L;
        if (!eventOpen && !eventRunning && !celebrating && participants.isEmpty() && snapshots.isEmpty()) return;
        eventGeneration++;

        if (activeBorder != null) {
            borders.stop(activeBorder);
            activeBorder = null;
        }
        String arenaToClean = selectedArena;
        // Roll back any active parallel early-round arenas cleanly too
        for (ParallelMatch pm : new ArrayList<>(activeParallelMatches)) {
            pm.finished = true;
            if (pm.border != null) {
                borders.stop(pm.border);
                pm.border = null;
            }
            arenaManager.setArenaBuildAllowed(pm.arenaId, false);
            if (immediateShutdown) pm.tracker.rollbackImmediate();
            else pm.tracker.rollbackBatched(plugin, Math.max(100, plugin.getConfig().getInt("arenas.rollback-blocks-per-tick", 300)),
                    () -> arenaManager.clearArenaEntities(pm.arenaId));
        }
        activeParallelMatches.clear();
        parallelByPlayer.clear();
        autoCamHosts.clear();
        lastHotFightLocation = null;
        tournamentSuddenDeathActive = false;
        tournamentMatchDamage.clear();

        for (UUID id : eventViewers()) {
            borders.clear(id);
            Player viewer = Bukkit.getPlayer(id);
            if (viewer != null) hud.clearForPlayer(viewer);
        }
        restoreAllPlayers();
        snapshots.keySet().removeIf(id -> Bukkit.getPlayer(id) == null);
        if (immediateShutdown) {
            hud.clearAll();
        }
        arenaManager.setArenaBuildAllowed(arenaToClean, false);
        clearCollections();
        squads.reset(plugin.getConfig().getInt("tournament.default-team-size", 2),
                plugin.getConfig().getBoolean("tournament.bo3-finals", true));
        eventOpen = false;
        eventRunning = false;
        celebrating = false;
        paused = false;
        gracePeriodActive = false;
        phase = "idle";
        eventWinner = null;

        // Zero-lag automatic arena rollback & entity cleanup!
        boolean autoReset = plugin.getConfig().getBoolean("arenas.auto-reset-after-match", true);
        if (autoReset) {
            if (immediateShutdown) {
                blockTracker.rollbackImmediate();
                arenaManager.clearArenaEntities(arenaToClean);
            } else {
                int batch = Math.max(100, plugin.getConfig().getInt("arenas.rollback-blocks-per-tick", 300));
                int tracked = blockTracker.trackedCount();
                blockTracker.rollbackBatched(plugin, batch, () -> {
                    arenaManager.clearArenaEntities(arenaToClean);
                    if (tracked > 0) {
                        plugin.getLogger().info("Auto-restored " + tracked + " modified blocks in arena '" + arenaToClean + "'.");
                    }
                });
            }
        } else {
            blockTracker.snapshotAndClear();
        }

        if (!Bukkit.getOnlinePlayers().isEmpty() && !"Server shutting down".equals(reason)) {
            broadcast("<gray>" + FormatUtil.escape(reason) + ".</gray>");
        }
        if (!immediateShutdown) refreshHologramsSafe();
    }

    private void clearCollections() {
        participants.clear();
        alive.clear();
        spectators.clear();
        votes.clear();
        teams.clear();
        lastDamager.clear();
        lastCombatAt.clear();
        lastMovementAt.clear();
        lastBoundaryWarnAt.clear();
        matchKills.clear();
        matchDamageDealt.clear();
        eliminationOrder.clear();
        afkWarned.clear();
        kitDelivered.clear();
        disconnectedFighters.clear();
        for (BukkitTask task : disconnectTasks.values()) task.cancel();
        disconnectTasks.clear();
        clearPodiumTargets();
    }

    private void clearPodiumTargets() {
        podiumFirst.clear();
        podiumSecond.clear();
        podiumThird.clear();
        podiumFirstLoc = null;
        podiumSecondLoc = null;
        podiumThirdLoc = null;
        podiumCrowdLoc = null;
    }

    // -------------------------------------------------------------------------
    // Player join / leave / latejoin / team / vote / cheer
    // -------------------------------------------------------------------------

    private void sendEntryInvite(Player player) {
        if (isInEventSession(player.getUniqueId())) return;
        if (eventOpen && player.hasPermission("clasherevents.join")) {
            player.sendMessage(FormatUtil.mm(PREFIX + "<gold>Registration is open!</gold> <green><bold><click:run_command:'/event join'>[Join event]</click></bold></green> <gray>/event join</gray>"));
        } else if (isWatchable()) {
            player.sendMessage(FormatUtil.mm(PREFIX + "<gold>" + FormatUtil.escape(eventMode.displayName())
                    + " is live!</gold> <aqua><bold><click:run_command:'/event spectate'>[Click to spectate]</click></bold></aqua> <gray>/event spectate</gray>"));
        }
    }

    public void spectateEvent(Player player) {
        UUID id = player.getUniqueId();
        if (!isWatchable()) {
            player.sendMessage(FormatUtil.mm(PREFIX + "<yellow>There is no live event to spectate.</yellow>"));
            return;
        }
        if (alive.contains(id)) {
            player.sendMessage(FormatUtil.mm(PREFIX + "<yellow>You are fighting in this event.</yellow>"));
            return;
        }
        if (isSpectator(id)) {
            if (gui != null) gui.openSpectateGui(player);
            return;
        }
        if (player.isDead() || (casualDuels != null && casualDuels.isInCasualDuel(id))
                || (warmupFfa != null && warmupFfa.isInFfa(id))) {
            player.sendMessage(FormatUtil.mm(PREFIX + "<yellow>Return to the lobby before spectating.</yellow>"));
            return;
        }
        Arena arena = arenaManager.get(selectedArena);
        Location gallery = arena == null ? null : arenaManager.firstSpawn(arena, "audience");
        if (gallery == null) {
            player.sendMessage(FormatUtil.mm(PREFIX + "<yellow>This arena has no spectator gallery configured.</yellow>"));
            return;
        }
        if (data.loadPersistedSnapshot(id) != null) {
            player.sendMessage(FormatUtil.mm(PREFIX + "<yellow>Wait for your player state to finish restoring, then try again.</yellow>"));
            return;
        }
        removeLobbyHotbarAndBooks(player);
        snapshotIfNeeded(player);
        if (!player.teleport(gallery)) {
            snapshots.remove(id);
            data.removePersistedSnapshot(id);
            player.sendMessage(FormatUtil.mm(PREFIX + "<yellow>Could not teleport to the spectator gallery.</yellow>"));
            return;
        }
        spectators.add(id);
        parkourStartedAt.remove(id);
        parkourCheckpoint.remove(id);
        if (casualDuels != null) casualDuels.leaveQueueSilent(id);
        enterProSpectatorMode(player, null);
        applyCurrentBorderToPlayer(player);
        player.sendMessage(FormatUtil.mm(PREFIX + "<aqua>You are spectating. Use <yellow>[👁 Spectate]</yellow> or press <white>1</white> to watch a fighter, or <click:run_command:'/event leave'><yellow>click here to leave</yellow></click>.</aqua>"));
    }

    public void joinEvent(Player player) {
        if (!player.hasPermission("clasherevents.join")) {
            player.sendMessage(FormatUtil.mm(PREFIX + "<red>You do not have permission to join events.</red>"));
            return;
        }
        if (startingArena) {
            player.sendMessage(FormatUtil.mm(PREFIX + "<yellow>The event is starting right now — please wait a moment!</yellow>"));
            return;
        }
        if (player.isDead()) {
            player.sendMessage(FormatUtil.mm(PREFIX + "<red>You cannot join an event while dead! Respawn first.</red>"));
            return;
        }
        UUID id = player.getUniqueId();
        if (casualDuels != null && casualDuels.isInCasualDuel(id)) {
            player.sendMessage(FormatUtil.mm(PREFIX + "<red>Finish or leave your current duel before joining the event!</red>"));
            return;
        }
        if (!eventOpen) {
            player.sendMessage(FormatUtil.mm(PREFIX + "<red>No event is accepting registrations right now.</red>"));
            sendEntryInvite(player);
            return;
        }
        int maxPlayers = Math.max(2, plugin.getConfig().getInt("registration.max-players", 32));
        if (eventMode == EventMode.DUEL) maxPlayers = 2;
        if (!participants.contains(id) && participants.size() >= maxPlayers) {
            player.sendMessage(FormatUtil.mm(PREFIX + "<red>This event is currently full (" + maxPlayers + "/" + maxPlayers + ")!</red>"));
            return;
        }
        if (!participants.add(id)) {
            player.sendMessage(FormatUtil.mm(PREFIX + "<yellow>You are already registered for this event!</yellow>"));
            return;
        }
        if (warmupFfa != null && warmupFfa.isInFfa(id)) {
            warmupFfa.leaveFfa(player, false);
        }
        if (casualDuels != null) casualDuels.leaveQueueSilent(id);
        if (eventMode == EventMode.TOURNAMENT) {
            squads.registerPlayer(id, player.getName());
        }
        parkourStartedAt.remove(id);
        parkourCheckpoint.remove(id);
        removeLobbyHotbarAndBooks(player);
        snapshotIfNeeded(player);
        if (isDestructibleCurrentMatch()) {
            arenaManager.addArenaBuilder(selectedArena, player.getUniqueId());
        }
        player.getInventory().clear();
        player.setGameMode(GameMode.ADVENTURE);
        final long joinGen = eventGeneration;
        Runnable finishJoinTp = () -> {
            if (joinGen == eventGeneration && player.isOnline() && participants.contains(player.getUniqueId()) && eventOpen) {
                Location waitLoc = activeWaitingLocation();
                if (waitLoc != null) {
                    player.setFallDistance(0f);
                    player.teleport(waitLoc);
                }
                if (!kitDelivered.contains(player.getUniqueId())) {
                    giveLobbyHotbar(player);
                }
            }
        };
        if (eventMode == EventMode.TOURNAMENT) {
            arenaManager.ensureTournamentLobbyReady(finishJoinTp);
        } else if (isUsingPerArenaWaiting()) {
            arenaManager.ensureArenaReady(selectedArena, null, finishJoinTp);
        } else {
            arenaManager.ensureLobbyReady(finishJoinTp);
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (joinGen == eventGeneration && player.isOnline() && participants.contains(player.getUniqueId()) && eventOpen) {
                giveRulesBook(player);
            }
        }, 40L);
        playCue(player, "join");
        broadcast("<yellow>" + FormatUtil.escape(player.getName()) + "</yellow> <gray>joined the event!</gray> <dark_gray>(</dark_gray><green>"
                + participants.size() + "/" + maxPlayers + "</green><dark_gray>)</dark_gray>");
        if (eventMode == EventMode.TOURNAMENT) {
            if (squads.isTeamMode()) {
                String styleHint = squads.isFfaStyle()
                        ? "All squads fight in ONE Battle Royale arena — last squad standing wins!"
                        : "Single-elimination bracket — check /event bracket for live & upcoming fights!";
                player.sendMessage(FormatUtil.mm(PREFIX + "<gold><bold>Welcome to the " + squads.formatLabel().toUpperCase(Locale.ROOT)
                        + " Tournament Hall!</bold></gold> <gray>" + styleHint + " Form your squad: "
                        + "<yellow>/event squad invite <player></yellow>, <yellow>/event squad name <name></yellow>, or right-click <aqua>Squad Manager</aqua>!</gray>"));
            } else {
                player.sendMessage(FormatUtil.mm(PREFIX + "<gold><bold>Welcome to the " + squads.formatLabel().toUpperCase(Locale.ROOT)
                        + " Tournament Hall!</bold></gold> <gray>Right-click <aqua>Live Bracket / Standings</aqua> or <green>Edit Kit Layout</green> while waiting!</gray>"));
            }
            refreshHologramsSafe();
        }

        int fastStart = Math.max(5, plugin.getConfig().getInt("registration.fast-start-seconds", 10));
        if (participants.size() >= maxPlayers && countdownRemaining > fastStart) {
            countdownRemaining = fastStart;
            deliverPendingKits();
            broadcast("<gold><bold>EVENT FULL!</bold></gold> <yellow>Starting in <gold>" + fastStart + "s</gold>!</yellow>");
        }
    }

    public void leaveEvent(Player player) {
        UUID id = player.getUniqueId();
        boolean registered = participants.remove(id);
        if (!registered && !spectators.contains(id)) {
            player.sendMessage(FormatUtil.mm(PREFIX + "<red>You are not registered in the current event.</red>"));
            return;
        }
        boolean wasAlive = alive.remove(id);
        spectators.remove(id);
        votes.remove(id);
        teams.remove(id);
        if (eventMode == EventMode.TOURNAMENT && eventOpen) {
            squads.unregisterPlayer(id);
            refreshHologramsSafe();
        }
        disconnectedFighters.remove(id);
        BukkitTask dc = disconnectTasks.remove(id);
        if (dc != null) dc.cancel();
        kitDelivered.remove(id);
        lastDamager.remove(id);
        lastCombatAt.remove(id);
        lastMovementAt.remove(id);
        afkWarned.remove(id);

        borders.clear(player);
        if (registered) clearModifiersOnPlayer(player);
        exitProSpectatorMode(player);
        autoCamHosts.remove(id);
        hud.clearForPlayer(player);
        PlayerSnapshot snapshot = snapshots.get(id);
        if (snapshot != null && !player.isDead()) {
            Location ret = resolveReturnLocation();
            snapshot.restore(player, ret);
            snapshots.remove(id);
            data.removePersistedSnapshot(id);
            if (essentials != null) essentials.restoreAfterCombat(player, ret, arenaManager.sharedWorldName());
        } else if (essentials != null) {
            essentials.clearTracking(id);
        }
        player.sendMessage(FormatUtil.mm(PREFIX + "<green>You left the event and your state was restored.</green>"));

        if (eventRunning && wasAlive) {
            processEliminationAfterDisconnect();
        }
    }

    public void forceLateJoin(CommandSender sender, String playerName) {
        if (!eventRunning || eventOpen || celebrating) {
            sender.sendMessage(FormatUtil.mm("<red>Late join is only available while an event is actively running.</red>"));
            return;
        }
        if (eventMode == EventMode.TOURNAMENT) {
            sender.sendMessage(FormatUtil.mm("<yellow>Tournament teams are locked once the bracket starts.</yellow>"));
            return;
        }
        Player target = Bukkit.getPlayerExact(playerName);
        if (target == null) {
            sender.sendMessage(FormatUtil.mm("<red>Player must be online.</red>"));
            return;
        }
        UUID id = target.getUniqueId();
        if (participants.contains(id) || alive.contains(id)) {
            sender.sendMessage(FormatUtil.mm("<red>Player is already in this event.</red>"));
            return;
        }
        if (disconnectedFighters.contains(id)) {
            sender.sendMessage(FormatUtil.mm("<red>This player has an active disconnect record.</red>"));
            return;
        }
        Arena arena = arenaManager.get(selectedArena);
        List<Location> points = arena == null ? List.of() : arenaManager.spawns(arena, phase.equals("final") ? "final" : phase);
        if (points.isEmpty() && arena != null) points = arenaManager.spawns(arena, "wave1");
        if (points.isEmpty()) {
            sender.sendMessage(FormatUtil.mm("<red>No safe fighter spawn configured.</red>"));
            return;
        }

        if (casualDuels != null) casualDuels.leaveQueueSilent(id);
        if (warmupFfa != null && warmupFfa.isInFfa(id)) warmupFfa.leaveFfa(target, false);
        parkourStartedAt.remove(id);
        parkourCheckpoint.remove(id);
        removeLobbyHotbarAndBooks(target);
        snapshotIfNeeded(target);
        participants.add(id);
        alive.add(id);
        if (spectators.remove(id)) exitProSpectatorMode(target);
        lastMovementAt.put(id, System.currentTimeMillis());
        if (isDestructibleCurrentMatch()) arenaManager.addArenaBuilder(selectedArena, id);
        if (eventMode == EventMode.TEAM_WARS) {
            long redCount = teams.values().stream().filter(t -> t == 1).count();
            long blueCount = teams.values().stream().filter(t -> t == 2).count();
            teams.put(id, redCount <= blueCount ? 1 : 2);
        }
        target.getInventory().clear();
        target.setGameMode(GameMode.SURVIVAL);
        if (essentials != null) essentials.prepareForCombat(target);
        resetVitals(target);
        target.teleport(points.get(random.nextInt(points.size())));
        removeRulesBooks(target);
        giveKitWithPlayerLayout(target, selectedKit);
        kitDelivered.add(id);
        applyModifiersToFighter(target);
        hideAllSpectatorsFrom(target);
        applyCurrentBorderToPlayer(target); // Preserves everyone else's active shrink!
        playCue(target, "kit");
        sender.sendMessage(FormatUtil.mm("<green>" + FormatUtil.escape(target.getName()) + " late-joined the event.</green>"));
        broadcast("<yellow>" + FormatUtil.escape(target.getName()) + " joined the event late!</yellow>");
    }

    public void showTeamInfo(Player player) {
        if (eventMode == EventMode.TOURNAMENT && (eventOpen || eventRunning)) {
            TournamentSquadManager.TournamentTeam sq = squads.teamOf(player.getUniqueId());
            if (sq == null) {
                player.sendMessage(FormatUtil.mm(PREFIX + "<gray>You are not in a tournament squad. Join with <yellow>/event join</yellow>!</gray>"));
                return;
            }
            List<String> memberNames = new ArrayList<>();
            for (UUID m : sq.members()) {
                String n = safePlayerName(m);
                boolean isLeader = m.equals(sq.leader());
                memberNames.add((isLeader ? "<gold>★ " : "<green>") + FormatUtil.escape(n) + (isLeader ? "</gold>" : "</green>"));
            }
            player.sendMessage(FormatUtil.mm(PREFIX + "<gold><bold>Squad #" + sq.id() + " — " + FormatUtil.escape(sq.name())
                    + "</bold></gold> <gray>(" + sq.size() + "/" + squads.teamSize() + " • " + squads.formatLabel() + ")</gray>"));
            player.sendMessage(FormatUtil.mm("<gray>Members:</gray> " + String.join("<gray>, </gray>", memberNames)
                    + "  <aqua><click:run_command:'/event squad'><hover:show_text:'<aqua>Open Squad Manager</aqua>'>[Manage Squad]</hover></click></aqua>"));
            return;
        }
        if (!eventRunning || eventMode != EventMode.TEAM_WARS) {
            player.sendMessage(FormatUtil.mm(PREFIX + "<gray>Team Wars or a Team Tournament is not currently active.</gray>"));
            return;
        }
        Integer team = teams.get(player.getUniqueId());
        if (team == null) {
            player.sendMessage(FormatUtil.mm(PREFIX + "<gray>You are not assigned to a team.</gray>"));
            return;
        }
        String teamLabel = team == 1 ? "<red><bold>RED TEAM</bold></red>" : "<blue><bold>BLUE TEAM</bold></blue>";
        List<String> mates = new ArrayList<>();
        int redAlive = 0, blueAlive = 0;
        for (Map.Entry<UUID, Integer> entry : teams.entrySet()) {
            boolean isAlive = alive.contains(entry.getKey());
            if (isAlive) {
                if (entry.getValue() == 1) redAlive++;
                else if (entry.getValue() == 2) blueAlive++;
            }
            if (entry.getValue().equals(team)) {
                OfflinePlayer mate = Bukkit.getOfflinePlayer(entry.getKey());
                String name = mate.getName() != null ? mate.getName() : entry.getKey().toString().substring(0, 8);
                mates.add((isAlive ? "<green>" : "<dark_gray><strikethrough>") + FormatUtil.escape(name) + (isAlive ? "</green>" : "</strikethrough></dark_gray>"));
            }
        }
        player.sendMessage(FormatUtil.mm(PREFIX + "<gray>Your Team:</gray> " + teamLabel
                + " <dark_gray>|</dark_gray> <red>Red Alive: " + redAlive + "</red> <dark_gray>vs</dark_gray> <blue>Blue Alive: " + blueAlive + "</blue>"));
        player.sendMessage(FormatUtil.mm("<gray>Teammates:</gray> " + String.join("<gray>, </gray>", mates)));
    }

    public void handleVote(Player voter, String targetName) {
        if (!isSpectator(voter.getUniqueId())) {
            voter.sendMessage(FormatUtil.mm(PREFIX + "<red>Spectate the live event before predicting a winner.</red>"));
            return;
        }
        Player target = Bukkit.getPlayerExact(targetName);
        if (target == null || !alive.contains(target.getUniqueId())) {
            voter.sendMessage(FormatUtil.mm(PREFIX + "<red>That player is not an active fighter.</red>"));
            return;
        }
        votes.put(voter.getUniqueId(), target.getUniqueId());
        voter.sendMessage(FormatUtil.mm(PREFIX + "<green>Winner prediction locked in for</green> <yellow>" + FormatUtil.escape(target.getName()) + "</yellow><green>!</green>"));
    }

    public void handleCheer(Player spectator, String targetName) {
        if (!isSpectator(spectator.getUniqueId())) {
            spectator.sendMessage(FormatUtil.mm(PREFIX + "<red>Spectate the live event before cheering.</red>"));
            return;
        }
        Player target = Bukkit.getPlayerExact(targetName);
        if (target == null || !alive.contains(target.getUniqueId())) {
            spectator.sendMessage(FormatUtil.mm(PREFIX + "<red>That player is not an active fighter.</red>"));
            return;
        }
        Bukkit.broadcast(FormatUtil.mm("<light_purple>" + FormatUtil.escape(spectator.getName())
                + " cheers for <yellow>" + FormatUtil.escape(target.getName()) + "</yellow>!</light_purple>"));
    }

    // -------------------------------------------------------------------------
    // Phase progression, Team Wars, & Tournament brackets
    // -------------------------------------------------------------------------

    private void transitionToPhase(String nextPhase) {
        if (!eventRunning || eventCompleted || nextPhase == null || nextPhase.equals(phase)) return;
        Arena arena = arenaManager.get(selectedArena);
        if (arena == null) return;
        List<Location> points = arenaManager.spawns(arena, nextPhase);
        if (points.isEmpty()) {
            broadcast("<red>Missing " + nextPhase + " spawns; remaining in " + phase + ".</red>");
            return;
        }
        phase = nextPhase;
        int index = 0;
        for (UUID id : new ArrayList<>(alive)) {
            Player fighter = Bukkit.getPlayer(id);
            if (fighter == null) continue;
            fighter.teleport(points.get(index++ % points.size()));
            resetVitals(fighter);
            lastMovementAt.put(id, System.currentTimeMillis());
        }
        applyPhaseBorder(phase);
        if (nextPhase.equals("final")) applyFinalDuelGlowIfEnabled();
        String label = nextPhase.equals("wave2") ? "WAVE 2" : "FINAL DUEL";
        hud.broadcastTitle(eventViewers(), "<gold><bold>" + label + "</bold></gold>", "<green>" + alive.size() + " fighters remain!</green>", 100, 1400, 300);
        broadcast("<yellow><bold>" + label + "</bold> phase started!</yellow> <green>" + alive.size() + " fighters remain.</green>");
    }

    public void sendTeamChat(Player sender, String message) {
        if (eventMode == EventMode.TOURNAMENT && (eventOpen || eventRunning) && participants.contains(sender.getUniqueId())) {
            TournamentSquadManager.TournamentTeam sq = squads.teamOf(sender.getUniqueId());
            if (sq == null) return;
            Component msg = FormatUtil.mm("<gold><bold>[" + FormatUtil.escape(sq.name()) + "]</bold></gold> <yellow>"
                    + FormatUtil.escape(sender.getName()) + "</yellow><dark_gray>:</dark_gray> <white>" + FormatUtil.escape(message) + "</white>");
            for (UUID m : sq.members()) {
                Player member = Bukkit.getPlayer(m);
                if (member != null) member.sendMessage(msg);
            }
            return;
        }
        if (!eventRunning || eventMode != EventMode.TEAM_WARS || !participants.contains(sender.getUniqueId())) {
            sender.sendMessage(FormatUtil.mm(PREFIX + "<red>Team chat is only available during Team Wars or Team Tournaments.</red>"));
            return;
        }
        Integer team = teams.get(sender.getUniqueId());
        if (team == null) return;
        String badge = team == 1 ? "<red><bold>[RED TEAM]</bold></red>" : "<blue><bold>[BLUE TEAM]</bold></blue>";
        Component msg = FormatUtil.mm(badge + " <yellow>" + FormatUtil.escape(sender.getName())
                + "</yellow><dark_gray>:</dark_gray> <white>" + FormatUtil.escape(message) + "</white>");
        for (Map.Entry<UUID, Integer> e : teams.entrySet()) {
            if (Objects.equals(e.getValue(), team)) {
                Player member = Bukkit.getPlayer(e.getKey());
                if (member != null) member.sendMessage(msg);
            }
        }
    }

    private void advancePhaseIfNeeded() {
        if (!eventRunning || eventCompleted) return;
        int aliveCount = alive.size();
        if (aliveCount <= 1) {
            if (aliveCount == 1) finishWinner(alive.iterator().next());
            else stopEvent("Event ended with no winner");
            return;
        }
        if (phase.equals("final")) {
            shrinkBorderForAliveCount(aliveCount);
            return;
        }
        if (aliveCount == 2) {
            transitionToPhase("final");
            return;
        }
        if (phase.equals("wave1")) {
            int threshold = EventMode.calculateWave2Threshold(initialFighters);
            if (threshold != -1 && aliveCount <= threshold) {
                transitionToPhase("wave2");
                return;
            }
        }
        shrinkBorderForAliveCount(aliveCount);
    }

    private void assignTeams() {
        teams.clear();
        List<UUID> shuffled = new ArrayList<>(participants);
        Collections.shuffle(shuffled, random);
        int red = 0, blue = 0;
        for (UUID id : shuffled) {
            int team = red <= blue ? 1 : 2;
            teams.put(id, team);
            if (team == 1) red++; else blue++;
            Player member = Bukkit.getPlayer(id);
            if (member != null) {
                member.sendMessage(FormatUtil.mm(PREFIX + "<gray>You are on</gray> "
                        + (team == 1 ? "<red><bold>RED TEAM</bold></red>" : "<blue><bold>BLUE TEAM</bold></blue>") + "<gray>!</gray>"));
            }
        }
        broadcast("<yellow>Team Wars:</yellow> <red>Red (" + red + ")</red> <gray>vs</gray> <blue>Blue (" + blue + ")</blue><gray>!</gray>");
    }

    private Integer remainingTeam() {
        Set<Integer> remaining = new HashSet<>();
        for (UUID id : alive) {
            Integer team = teams.get(id);
            if (team != null) remaining.add(team);
        }
        return remaining.size() == 1 ? remaining.iterator().next() : null;
    }

    private void checkTeamWinner() {
        if (!eventRunning || eventMode != EventMode.TEAM_WARS) return;
        Integer team = remainingTeam();
        if (team == null) {
            if (alive.isEmpty()) stopEvent("Team Wars ended in a draw");
            else shrinkBorderForAliveCount(alive.size());
            return;
        }
        if (eventCompleted) return;
        eventCompleted = true;
        celebrating = true;
        cancelGrace();
        String teamName = team == 1 ? "Red Team" : "Blue Team";
        Bukkit.broadcast(FormatUtil.mm(team == 1 ? "<red><bold>RED TEAM WINS!</bold></red>" : "<blue><bold>BLUE TEAM WINS!</bold></blue>"));
        hud.broadcastTitle(eventViewers(), team == 1 ? "<red><bold>RED TEAM WINS!</bold></red>" : "<blue><bold>BLUE TEAM WINS!</bold></blue>",
                "<gold>Congratulations champions!</gold>", 150, 3000, 500);

        List<Player> winners = new ArrayList<>();
        Location winnerLoc = configuredLocation("winner");
        Location crowdLoc = configuredLocation("winner-crowd");
        clearPodiumTargets();
        podiumFirstLoc = winnerLoc;
        podiumCrowdLoc = crowdLoc;
        for (UUID id : eventViewers()) {
            if (Objects.equals(teams.get(id), team)) {
                OfflinePlayer offline = Bukkit.getOfflinePlayer(id);
                String name = offline.getName() != null ? offline.getName() : "Player";
                data.recordWin(id, name);
                runRewardCommands("team-winner", id, name);
                podiumFirst.add(id);
            }
        }
        prepareCelebrationBorders(crowdLoc);
        for (UUID id : eventViewers()) {
            Player online = Bukkit.getPlayer(id);
            if (online == null || !online.isOnline()) continue;
            if (isPodiumHonoree(id)) {
                placePodiumPlayer(online, winnerLoc, true);
                winners.add(online);
            } else if (crowdLoc != null) {
                placePodiumPlayer(online, crowdLoc, false);
            }
        }
        recordMatchSummaryAndNotify(teamName, teamName.toLowerCase(Locale.ROOT));
        scheduleCelebrationAndFinish(winners, "Team Wars finished");
    }

    // -------------------------------------------------------------------------
    // Esports Team Tournament Squads (1v1 / 2v2 / 3v3 / 4v4) & Admin Controls
    // -------------------------------------------------------------------------

    public void handleSquadInvite(Player leader, String targetName) {
        if (!eventOpen || eventMode != EventMode.TOURNAMENT) {
            leader.sendMessage(FormatUtil.mm(PREFIX + "<red>Squad invites are only available during Tournament registration!</red>"));
            return;
        }
        Player target = Bukkit.getPlayerExact(targetName);
        if (target == null) {
            leader.sendMessage(FormatUtil.mm(PREFIX + "<red>Player not found online: " + FormatUtil.escape(targetName) + "</red>"));
            return;
        }
        long expireMs = Math.max(15L, plugin.getConfig().getLong("tournament.invite-expire-seconds", 60L)) * 1000L;
        TournamentSquadManager.ActionResult res = squads.sendInvite(leader.getUniqueId(), target.getUniqueId(), System.currentTimeMillis(), expireMs);
        if (!res.ok()) {
            leader.sendMessage(FormatUtil.mm(PREFIX + "<red>" + FormatUtil.escape(res.message()) + "</red>"));
            return;
        }
        leader.sendMessage(FormatUtil.mm(PREFIX + "<green>Invited <yellow>" + FormatUtil.escape(target.getName())
                + "</yellow> to join <gold>" + FormatUtil.escape(res.team().name()) + "</gold> (" + res.team().size() + "/" + squads.teamSize() + ")!</green>"));
        target.sendMessage(FormatUtil.mm(PREFIX + "<yellow><bold>" + FormatUtil.escape(leader.getName())
                + "</bold></yellow> <gray>invited you to join squad</gray> <gold><bold>" + FormatUtil.escape(res.team().name())
                + "</bold></gold> <gray>(" + squads.formatLabel() + " Tournament)!</gray> "
                + "<green><click:run_command:'/event squad accept " + leader.getName() + "'><hover:show_text:'<green>Join this squad!</green>'>[✔ Accept]</hover></click></green> "
                + "<red><click:run_command:'/event squad decline " + leader.getName() + "'><hover:show_text:'<red>Decline invite</red>'>[✖ Decline]</hover></click></red>"));
        playCue(target, "join");
    }

    public void handleSquadAccept(Player target, String optionalLeaderName) {
        if (!eventOpen || eventMode != EventMode.TOURNAMENT) {
            target.sendMessage(FormatUtil.mm(PREFIX + "<red>No tournament registration is currently open.</red>"));
            return;
        }
        UUID leaderId = null;
        if (optionalLeaderName != null && !optionalLeaderName.isBlank()) {
            Player leader = Bukkit.getPlayerExact(optionalLeaderName);
            if (leader == null) {
                target.sendMessage(FormatUtil.mm(PREFIX + "<red>Leader is no longer online: " + FormatUtil.escape(optionalLeaderName) + "</red>"));
                return;
            }
            leaderId = leader.getUniqueId();
        }
        TournamentSquadManager.ActionResult res = squads.acceptInvite(target.getUniqueId(), leaderId, System.currentTimeMillis());
        if (!res.ok()) {
            target.sendMessage(FormatUtil.mm(PREFIX + "<red>" + FormatUtil.escape(res.message()) + "</red>"));
            return;
        }
        TournamentSquadManager.TournamentTeam team = res.team();
        for (UUID m : team.members()) {
            Player mp = Bukkit.getPlayer(m);
            if (mp != null) {
                mp.sendMessage(FormatUtil.mm(PREFIX + "<green><bold>" + FormatUtil.escape(target.getName())
                        + "</bold></green> <gray>joined squad</gray> <gold><bold>" + FormatUtil.escape(team.name())
                        + "</bold></gold> <gray>(" + team.size() + "/" + squads.teamSize() + ")!</gray>"));
                playCue(mp, "join");
            }
        }
        refreshHologramsSafe();
    }

    public void handleSquadDecline(Player target, String optionalLeaderName) {
        UUID leaderId = null;
        if (optionalLeaderName != null && !optionalLeaderName.isBlank()) {
            Player leader = Bukkit.getPlayerExact(optionalLeaderName);
            if (leader != null) leaderId = leader.getUniqueId();
        }
        TournamentSquadManager.ActionResult res = squads.declineInvite(target.getUniqueId(), leaderId);
        if (!res.ok()) {
            target.sendMessage(FormatUtil.mm(PREFIX + "<red>" + FormatUtil.escape(res.message()) + "</red>"));
            return;
        }
        target.sendMessage(FormatUtil.mm(PREFIX + "<gray>Declined the squad invite.</gray>"));
        if (res.relatedPlayer() != null) {
            Player leader = Bukkit.getPlayer(res.relatedPlayer());
            if (leader != null) {
                leader.sendMessage(FormatUtil.mm(PREFIX + "<red>" + FormatUtil.escape(target.getName()) + " declined your squad invite.</red>"));
            }
        }
    }

    public void handleSquadLeave(Player member) {
        if (!eventOpen || eventMode != EventMode.TOURNAMENT) {
            member.sendMessage(FormatUtil.mm(PREFIX + "<red>You can only leave a squad during Tournament registration.</red>"));
            return;
        }
        TournamentSquadManager.ActionResult res = squads.leaveSquad(member.getUniqueId(), member.getName());
        if (!res.ok()) {
            member.sendMessage(FormatUtil.mm(PREFIX + "<red>" + FormatUtil.escape(res.message()) + "</red>"));
            return;
        }
        member.sendMessage(FormatUtil.mm(PREFIX + "<yellow>" + FormatUtil.escape(res.message()) + "</yellow>"));
        if (res.team() != null) {
            for (UUID m : res.team().members()) {
                Player mp = Bukkit.getPlayer(m);
                if (mp != null) {
                    mp.sendMessage(FormatUtil.mm(PREFIX + "<yellow>" + FormatUtil.escape(member.getName()) + " left your squad.</yellow>"));
                }
            }
        }
        refreshHologramsSafe();
    }

    public void handleSquadKick(Player leader, String targetName) {
        if (!eventOpen || eventMode != EventMode.TOURNAMENT) {
            leader.sendMessage(FormatUtil.mm(PREFIX + "<red>Squad kicks are only available during Tournament registration.</red>"));
            return;
        }
        Player target = Bukkit.getPlayerExact(targetName);
        if (target == null) {
            leader.sendMessage(FormatUtil.mm(PREFIX + "<red>Player not found online: " + FormatUtil.escape(targetName) + "</red>"));
            return;
        }
        TournamentSquadManager.ActionResult res = squads.kickMember(leader.getUniqueId(), target.getUniqueId(), target.getName());
        if (!res.ok()) {
            leader.sendMessage(FormatUtil.mm(PREFIX + "<red>" + FormatUtil.escape(res.message()) + "</red>"));
            return;
        }
        leader.sendMessage(FormatUtil.mm(PREFIX + "<yellow>Removed <white>" + FormatUtil.escape(target.getName()) + "</white> from your squad.</yellow>"));
        target.sendMessage(FormatUtil.mm(PREFIX + "<red>You were removed from squad <gold>" + FormatUtil.escape(res.team().name()) + "</gold> — you are now solo.</red>"));
        refreshHologramsSafe();
    }

    public void handleSquadRename(Player leader, String rawName) {
        if ((!eventOpen && !eventRunning) || eventMode != EventMode.TOURNAMENT) {
            leader.sendMessage(FormatUtil.mm(PREFIX + "<red>No tournament is currently active.</red>"));
            return;
        }
        TournamentSquadManager.ActionResult res = squads.renameSquad(leader.getUniqueId(), rawName);
        if (!res.ok()) {
            leader.sendMessage(FormatUtil.mm(PREFIX + "<red>" + FormatUtil.escape(res.message()) + "</red>"));
            return;
        }
        for (UUID m : res.team().members()) {
            Player mp = Bukkit.getPlayer(m);
            if (mp != null) {
                mp.sendMessage(FormatUtil.mm(PREFIX + "<green>Your squad was renamed to <gold><bold>" + FormatUtil.escape(res.team().name()) + "</bold></gold>!</green>"));
            }
        }
        refreshHologramsSafe();
    }

    public void showSquadList(CommandSender viewer) {
        if ((!eventOpen && !eventRunning) || eventMode != EventMode.TOURNAMENT) {
            viewer.sendMessage(FormatUtil.mm(PREFIX + "<red>No tournament is currently open or running.</red>"));
            return;
        }
        List<TournamentSquadManager.TournamentTeam> all = squads.allTeams();
        viewer.sendMessage(FormatUtil.mm("<dark_gray><st>-----------------------------------------</st></dark_gray>"));
        viewer.sendMessage(FormatUtil.mm("  <gold><bold>⚔ " + squads.formatLabel().toUpperCase(Locale.ROOT)
                + " TOURNAMENT SQUADS (" + all.size() + ")</bold></gold> <gray>• " + squads.readyTeamCount() + " Full</gray>"));
        if (all.isEmpty()) {
            viewer.sendMessage(FormatUtil.mm("  <gray>No squads registered yet.</gray>"));
        } else {
            for (TournamentSquadManager.TournamentTeam t : all) {
                List<String> names = new ArrayList<>();
                for (UUID m : t.members()) {
                    names.add((m.equals(t.leader()) ? "<gold>★" : "<white>") + FormatUtil.escape(safePlayerName(m)) + (m.equals(t.leader()) ? "</gold>" : "</white>"));
                }
                String state = t.isEliminated() ? "<red>[OUT]</red>" : (t.size() >= squads.teamSize() ? "<green>[READY]</green>" : "<yellow>[" + t.size() + "/" + squads.teamSize() + "]</yellow>");
                viewer.sendMessage(FormatUtil.mm("  <gold>#" + t.id() + "</gold> <yellow><bold>" + FormatUtil.escape(t.name())
                        + "</bold></yellow> " + state + " <gray>—</gray> " + String.join("<gray>, </gray>", names)));
            }
        }
        viewer.sendMessage(FormatUtil.mm("<dark_gray><st>-----------------------------------------</st></dark_gray>"));
    }

    public void adminShuffleSquads(CommandSender sender) {
        if (!eventOpen || eventMode != EventMode.TOURNAMENT) {
            sender.sendMessage(FormatUtil.mm(PREFIX + "<red>Squad shuffle is only available during Tournament registration.</red>"));
            return;
        }
        List<UUID> online = new ArrayList<>();
        for (UUID id : participants) {
            if (Bukkit.getPlayer(id) != null) online.add(id);
        }
        int created = squads.shuffleBalancedTeams(online, this::safePlayerName, random);
        broadcast("<aqua><bold>ADMIN SHUFFLED SQUADS!</bold></aqua> <yellow>Created " + created + " balanced " + squads.formatLabel() + " squads!</yellow>");
        for (TournamentSquadManager.TournamentTeam t : squads.allTeams()) {
            List<String> names = new ArrayList<>();
            for (UUID m : t.members()) names.add(safePlayerName(m));
            String line = PREFIX + "<gold>Your new squad:</gold> <yellow><bold>" + FormatUtil.escape(t.name())
                    + "</bold></yellow> <gray>(" + FormatUtil.escape(String.join(", ", names)) + ")</gray>";
            for (UUID m : t.members()) {
                Player p = Bukkit.getPlayer(m);
                if (p != null) p.sendMessage(FormatUtil.mm(line));
            }
        }
        refreshHologramsSafe();
    }

    public void adminForcePair(CommandSender sender, String nameA, String nameB) {
        if (!eventOpen || eventMode != EventMode.TOURNAMENT) {
            sender.sendMessage(FormatUtil.mm(PREFIX + "<red>Force-pairing is only available during Tournament registration.</red>"));
            return;
        }
        Player a = Bukkit.getPlayerExact(nameA);
        Player b = Bukkit.getPlayerExact(nameB);
        if (a == null || b == null) {
            sender.sendMessage(FormatUtil.mm(PREFIX + "<red>Both players must be online.</red>"));
            return;
        }
        TournamentSquadManager.ActionResult res = squads.forcePair(a.getUniqueId(), a.getName(), b.getUniqueId(), b.getName());
        if (!res.ok()) {
            sender.sendMessage(FormatUtil.mm(PREFIX + "<red>" + FormatUtil.escape(res.message()) + "</red>"));
            return;
        }
        sender.sendMessage(FormatUtil.mm(PREFIX + "<green>" + FormatUtil.escape(res.message()) + "</green>"));
        a.sendMessage(FormatUtil.mm(PREFIX + "<aqua>An admin paired you with <yellow>" + FormatUtil.escape(b.getName()) + "</yellow> in <gold>" + FormatUtil.escape(res.team().name()) + "</gold>!</aqua>"));
        b.sendMessage(FormatUtil.mm(PREFIX + "<aqua>An admin paired you with <yellow>" + FormatUtil.escape(a.getName()) + "</yellow> in <gold>" + FormatUtil.escape(res.team().name()) + "</gold>!</aqua>"));
        refreshHologramsSafe();
    }

    public void adminDisbandTeam(CommandSender sender, int teamId) {
        if (!eventOpen || eventMode != EventMode.TOURNAMENT) {
            sender.sendMessage(FormatUtil.mm(PREFIX + "<red>Disbanding is only available during Tournament registration.</red>"));
            return;
        }
        TournamentSquadManager.ActionResult res = squads.disbandTeam(teamId, this::safePlayerName);
        if (!res.ok()) {
            sender.sendMessage(FormatUtil.mm(PREFIX + "<red>" + FormatUtil.escape(res.message()) + "</red>"));
            return;
        }
        sender.sendMessage(FormatUtil.mm(PREFIX + "<green>" + FormatUtil.escape(res.message()) + "</green>"));
        if (res.team() != null) {
            for (UUID m : res.team().members()) {
                Player p = Bukkit.getPlayer(m);
                if (p != null) p.sendMessage(FormatUtil.mm(PREFIX + "<yellow>An admin disbanded your squad — you are now solo.</yellow>"));
            }
        }
        refreshHologramsSafe();
    }

    public void adminSetInvitesLocked(CommandSender sender, boolean locked) {
        if (eventMode != EventMode.TOURNAMENT || (!eventOpen && !eventRunning)) {
            sender.sendMessage(FormatUtil.mm(PREFIX + "<red>No tournament is currently active.</red>"));
            return;
        }
        squads.setInvitesLocked(locked);
        broadcast(locked
                ? "<red><bold>🔒 SQUADS LOCKED!</bold></red> <gray>Tournament rosters are now frozen by staff.</gray>"
                : "<green><bold>🔓 SQUADS UNLOCKED!</bold></green> <gray>Players can invite/edit squads again.</gray>");
        refreshHologramsSafe();
    }

    public void adminSetBo3Finals(CommandSender sender, boolean bo3) {
        squads.setBo3Finals(bo3);
        plugin.getConfig().set("tournament.bo3-finals", bo3);
        plugin.saveConfig();
        broadcast("<gold>Tournament Grand Finals format set to:</gold> "
                + (bo3 ? "<green><bold>Best-of-3 (First to 2 Wins)</bold></green>" : "<yellow><bold>Best-of-1 (Single Decider)</bold></yellow>"));
        refreshHologramsSafe();
    }

    private void startTournament() {
        if (!eventOpen || startingArena) return;
        if (participants.size() < 2) {
            broadcast("<red>Tournament requires at least 2 registered players.</red>");
            stopEvent("Tournament cancelled: not enough players");
            return;
        }
        cancelCountdown();
        startingArena = true;
        final long gen = eventGeneration;
        arenaManager.ensureArenaReady(selectedArena, null, () -> {
            startingArena = false;
            if (gen != eventGeneration || !eventOpen) return;
            Set<UUID> onlineSet = new LinkedHashSet<>();
            for (UUID id : participants) {
                if (Bukkit.getPlayer(id) != null) onlineSet.add(id);
            }
            if (onlineSet.size() < 2) {
                stopEvent("Tournament cancelled: players unavailable");
                return;
            }
            // Auto-fill solos / incomplete squads cleanly if enabled (preserves existing friend pairs!)
            if (squads.isTeamMode() && plugin.getConfig().getBoolean("tournament.auto-fill-solos", true)) {
                int moved = squads.autoFillIncompleteTeams(onlineSet, this::safePlayerName, random);
                if (moved > 0) {
                    broadcast("<aqua>Auto-matched <yellow>" + moved + "</yellow> solo/incomplete players into balanced <gold>"
                            + squads.formatLabel() + "</gold> squads!</aqua>");
                    for (TournamentSquadManager.TournamentTeam t : squads.allTeams()) {
                        List<String> names = new ArrayList<>();
                        for (UUID m : t.members()) names.add(safePlayerName(m));
                        for (UUID m : t.members()) {
                            Player p = Bukkit.getPlayer(m);
                            if (p != null) {
                                p.sendMessage(FormatUtil.mm(PREFIX + "<gold>Finalized Squad:</gold> <yellow><bold>"
                                        + FormatUtil.escape(t.name()) + "</bold></yellow> <gray>("
                                        + FormatUtil.escape(String.join(", ", names)) + ")</gray>"));
                            }
                        }
                    }
                }
            }

            // FFA Squads Tournament (Solo / Duo / Trio / Squad Battle Royale — all squads fight in ONE arena!)
            if (squads.isFfaStyle()) {
                startFfaTournamentMatch(onlineSet);
                return;
            }

            int teamCount = squads.startBracket(onlineSet, random);
            if (teamCount < 2) {
                broadcast("<red>Tournament requires at least 2 teams to start the bracket (currently " + teamCount + ").</red>");
                stopEvent("Tournament cancelled: not enough teams");
                return;
            }

            Arena arena = arenaManager.get(selectedArena);
            if (arena != null) {
                blockTracker.startTracking(arenaManager.sharedWorldName(), arena);
                arenaManager.setArenaBuildAllowed(selectedArena, isDestructibleCurrentMatch());
            }
            eventOpen = false;
            eventRunning = true;
            paused = false;
            pausedAtMs = 0L;
            matchStartedAt = System.currentTimeMillis();
            phase = "tournament";
            initialFighters = onlineSet.size();
            spectators.clear();

            Location audLoc = arena != null ? arenaManager.firstSpawn(arena, "audience") : null;
            for (UUID id : onlineSet) {
                Player p = Bukkit.getPlayer(id);
                if (p != null) {
                    snapshotIfNeeded(p);
                    removeRulesBooks(p);
                    spectators.add(id);
                    enterProSpectatorMode(p, audLoc);
                }
            }

            broadcast("<gold><bold>⚔ " + squads.formatLabel().toUpperCase(Locale.ROOT) + " TOURNAMENT BEGINS! ⚔</bold></gold> <yellow>"
                    + teamCount + " squads competing" + (squads.isBo3Finals() ? " • Best-of-3 Grand Finals!" : "")
                    + (squads.isParallelRounds() ? " • Fast Parallel Early Rounds!" : "") + "</yellow>");
            if (squads.lastByeTeam() != null) {
                broadcast("<aqua>Bye Round:</aqua> <gold><bold>" + FormatUtil.escape(squads.lastByeTeam().name())
                        + "</bold></gold> <gray>advances automatically to Round 2!</gray>");
            }
            sendTournamentRoundWebhook("Round 1");
            refreshHologramsSafe();
            startNextTournamentMatch();
        });
    }

    private void sendTournamentRoundWebhook(String roundLabel) {
        List<String> lines = new ArrayList<>();
        for (TournamentSquadManager.MatchPair mp : squads.upcomingMatchups()) {
            lines.add(mp.teamA().name() + " vs " + mp.teamB().name());
        }
        if (squads.lastByeTeam() != null) {
            lines.add("Bye: " + squads.lastByeTeam().name());
        }
        if (!lines.isEmpty()) {
            discord.notifyTournamentRound(squads.formatLabel().toUpperCase(Locale.ROOT) + " " + selectedKit, roundLabel, lines);
        }
    }

    private void startNextTournamentMatch() {
        if (!eventRunning || eventMode != EventMode.TOURNAMENT || celebrating) return;
        if (!activeParallelMatches.isEmpty()) return; // Wait for parallel batch to finish first!

        // Fast Parallel Early Rounds when enabled & 2+ matchups queued in the same round!
        if (squads.isParallelRounds()) {
            boolean advanced = squads.advanceRoundIfEmpty(random);
            if (advanced) {
                broadcast("<gold><bold>★ TOURNAMENT ROUND " + squads.currentRound() + " BEGINS! ★</bold></gold>");
                sendTournamentRoundWebhook("Round " + squads.currentRound());
            }
            if (squads.upcomingMatchups().size() >= 2) {
                List<String> freeArenas = collectParallelTournamentArenas();
                if (freeArenas.size() >= 2) {
                    List<TournamentSquadManager.MatchPair> batch = squads.pollParallelBatch(Math.min(4, freeArenas.size()));
                    if (batch.size() >= 2) {
                        launchParallelTournamentBatch(batch, freeArenas);
                        return;
                    }
                }
            }
        }

        int prevRound = squads.currentRound();
        TournamentSquadManager.ActiveMatchup match = squads.nextMatchup(random);
        if (match == null) {
            if (squads.championTeam() != null) {
                finishTournamentChampion(squads.championTeam());
            } else {
                stopEvent("Tournament ended without a champion");
            }
            return;
        }
        if (match.round() > prevRound) {
            broadcast("<gold><bold>★ TOURNAMENT ROUND " + match.round() + " BEGINS! ★</bold></gold>");
            if (squads.lastByeTeam() != null) {
                broadcast("<aqua>Bye:</aqua> <gold>" + FormatUtil.escape(squads.lastByeTeam().name()) + "</gold> <gray>advances!</gray>");
            }
            List<String> roundLines = new ArrayList<>();
            roundLines.add(match.teamA().name() + " vs " + match.teamB().name());
            for (TournamentSquadManager.MatchPair mp : squads.upcomingMatchups()) {
                roundLines.add(mp.teamA().name() + " vs " + mp.teamB().name());
            }
            discord.notifyTournamentRound(squads.formatLabel().toUpperCase(Locale.ROOT) + " " + selectedKit,
                    match.grandFinal() ? "GRAND FINAL" : "Round " + match.round(), roundLines);
        }

        List<Player> teamAPlayers = onlineMembers(match.teamA());
        List<Player> teamBPlayers = onlineMembers(match.teamB());
        if (teamAPlayers.isEmpty() || teamBPlayers.isEmpty()) {
            int forfeitWinnerId = !teamAPlayers.isEmpty() ? match.teamA().id()
                    : (!teamBPlayers.isEmpty() ? match.teamB().id() : -1);
            if (forfeitWinnerId > 0) {
                String wName = forfeitWinnerId == match.teamA().id() ? match.teamA().name() : match.teamB().name();
                broadcast("<yellow>" + FormatUtil.escape(wName) + "</yellow> <gray>wins by forfeit (opponent offline)!</gray>");
            }
            completeTournamentMatch(forfeitWinnerId);
            return;
        }

        Arena arena = arenaManager.get(selectedArena);
        List<Location> points = arena == null ? List.of() : arenaManager.spawns(arena, "final");
        if (points.size() < 2) {
            stopEvent("Tournament arena requires at least two final spawn points");
            return;
        }
        if (arena != null && !blockTracker.isTracking()) {
            blockTracker.startTracking(arenaManager.sharedWorldName(), arena);
            arenaManager.setArenaBuildAllowed(selectedArena, isDestructibleCurrentMatch());
        }

        alive.clear();
        teams.clear();
        tournamentMatchDamage.clear();
        tournamentSuddenDeathActive = false;
        tournamentMatchStartedAtMs = System.currentTimeMillis();

        Location spawnA = points.get(0);
        Location spawnB = points.get(1);
        prepareTournamentSide(teamAPlayers, 1, spawnA, arena, selectedArena);
        prepareTournamentSide(teamBPlayers, 2, spawnB, arena, selectedArena);

        Location audLoc = arena != null ? arenaManager.firstSpawn(arena, "audience") : null;
        for (UUID id : participants) {
            if (!alive.contains(id)) {
                spectators.add(id);
                Player spec = Bukkit.getPlayer(id);
                if (spec != null) {
                    enterProSpectatorMode(spec, (audLoc != null && !spec.getWorld().equals(audLoc.getWorld())) ? audLoc : null);
                }
            }
        }

        // Larger border for 2v2/3v3/4v4 team fights vs tight duel border for 1v1
        applyPhaseBorder(squads.isTeamMode() ? "wave2" : "final", true);
        applyFinalDuelGlowIfEnabled();

        String headline = match.grandFinal() ? "<gold><bold>🏆 " + match.seriesBadge() + "</bold></gold>"
                : "<gold><bold>ROUND " + match.round() + "</bold></gold>";
        String matchupLine = "<red><bold>" + FormatUtil.escape(match.teamA().name()) + "</bold></red> <gray>vs</gray> <blue><bold>"
                + FormatUtil.escape(match.teamB().name()) + "</bold></blue>";
        startGracePeriod(alive, match.teamA().name() + " vs " + match.teamB().name());
        hud.broadcastTitle(spectators, headline, matchupLine, 100, 1700, 300);
        broadcast(headline + " <dark_gray>—</dark_gray> " + matchupLine);
        notifyUpcomingTournamentMatch();
        refreshHologramsSafe();
    }

    private void startFfaTournamentMatch(Set<UUID> onlineSet) {
        int squadCount = squads.startFfaTournament(onlineSet);
        if (squadCount < 2) {
            broadcast("<red>" + squads.formatLabel() + " Tournament requires at least 2 squads to start (currently " + squadCount + ").</red>");
            stopEvent("Tournament cancelled: not enough squads");
            return;
        }
        Arena arena = arenaManager.get(selectedArena);
        List<Location> points = arena == null ? List.of() : arenaManager.spawns(arena, "wave1");
        if (points.isEmpty() && arena != null) points = arenaManager.spawns(arena, "final");
        if (arena == null || points.isEmpty()) {
            stopEvent("No wave1 spawn points configured for " + selectedArena);
            return;
        }

        blockTracker.startTracking(arenaManager.sharedWorldName(), arena);
        arenaManager.setArenaBuildAllowed(selectedArena, isDestructibleCurrentMatch());
        eventOpen = false;
        eventRunning = true;
        paused = false;
        pausedAtMs = 0L;
        matchStartedAt = System.currentTimeMillis();
        phase = squadCount == 2 ? "final" : "wave1";
        initialFighters = onlineSet.size();
        alive.clear();
        spectators.clear();
        teams.clear();

        List<TournamentSquadManager.TournamentTeam> activeSquads = squads.aliveTeams();
        Collections.shuffle(activeSquads, random);
        int spawnIdx = 0;
        for (TournamentSquadManager.TournamentTeam team : activeSquads) {
            List<Player> members = onlineMembers(team);
            if (members.isEmpty()) {
                team.setEliminated(true);
                continue;
            }
            Location baseSpawn = points.get(spawnIdx++ % points.size());
            int count = members.size();
            for (int i = 0; i < count; i++) {
                Player fighter = members.get(i);
                UUID id = fighter.getUniqueId();
                snapshotIfNeeded(fighter);
                alive.add(id);
                teams.put(id, team.id());
                if (isDestructibleCurrentMatch()) {
                    arenaManager.addArenaBuilder(selectedArena, id);
                }
                fighter.setGameMode(GameMode.SURVIVAL);
                exitProSpectatorMode(fighter);
                if (essentials != null) essentials.prepareForCombat(fighter);
                resetVitals(fighter);
                Location tpLoc = baseSpawn.clone();
                if (count > 1) {
                    double angle = (2.0 * Math.PI * i) / count;
                    double ox = Math.cos(angle) * 1.25;
                    double oz = Math.sin(angle) * 1.25;
                    if (arena.isInsideCombatBounds(tpLoc.getX() + ox, tpLoc.getY(), tpLoc.getZ() + oz)) {
                        tpLoc.add(ox, 0.0, oz);
                    }
                }
                fighter.setFallDistance(0f);
                fighter.teleport(tpLoc);
                lastMovementAt.put(id, System.currentTimeMillis());
                removeRulesBooks(fighter);
                giveKitWithPlayerLayout(fighter, selectedKit);
                kitDelivered.add(id);
                applyModifiersToFighter(fighter);
                hideAllSpectatorsFrom(fighter);
            }
        }

        if (activeBorder != null) {
            borders.stop(activeBorder);
            activeBorder = null;
        }
        applyPhaseBorder(phase, true);
        if (phase.equals("final")) applyFinalDuelGlowIfEnabled();
        startGracePeriod(alive, squads.formatLabel() + " Tournament");
        refreshHologramsSafe();
        broadcast("<gold><bold>🔥 " + squads.formatLabel().toUpperCase(Locale.ROOT) + " TOURNAMENT BEGINS! 🔥</bold></gold> "
                + "<yellow>" + squads.aliveTeamCount() + " squads (" + alive.size() + " fighters)</yellow> <dark_gray>•</dark_gray> "
                + "<green>Last standing squad wins!</green>");
    }

    private void notifyUpcomingTournamentMatch() {
        if (!squads.isBracketStyle()) return;
        TournamentSquadManager.MatchPair next = squads.peekNextMatchup();
        if (next == null) {
            if (squads.lastByeTeam() != null && squads.upcomingMatchups().isEmpty()) {
                broadcast("<gray>On Deck next round (Bye):</gray> <aqua>" + FormatUtil.escape(squads.lastByeTeam().name()) + "</aqua>");
            }
            return;
        }
        broadcast("<gold><bold>⏭ UP NEXT:</bold></gold> <red>" + FormatUtil.escape(next.teamA().name())
                + "</red> <gray>vs</gray> <blue>" + FormatUtil.escape(next.teamB().name())
                + "</blue> <dark_gray>(Get ready!)</dark_gray>");
        notifyUpNextSide(next.teamA(), next.teamB());
        notifyUpNextSide(next.teamB(), next.teamA());
    }

    private void notifyUpNextSide(TournamentSquadManager.TournamentTeam side, TournamentSquadManager.TournamentTeam opp) {
        for (UUID m : side.members()) {
            Player p = Bukkit.getPlayer(m);
            if (p != null && p.isOnline()) {
                playCue(p, "join");
                p.sendMessage(FormatUtil.mm(PREFIX + "<gold><bold>⚡ YOU ARE UP NEXT!</bold></gold> <gray>Get ready to fight</gray> <yellow><bold>"
                        + FormatUtil.escape(opp.name()) + "</bold></yellow> <gray>right after this match!</gray>"));
                p.sendActionBar(FormatUtil.mm("<gold><bold>⚡ UP NEXT:</bold></gold> <yellow>You vs " + FormatUtil.escape(opp.name()) + "</yellow>"));
            }
        }
    }

    private List<String> collectParallelTournamentArenas() {
        List<String> pool = new ArrayList<>();
        if (selectedArena != null) pool.add(selectedArena);
        // Prioritize all 3 themed arenas matching this tournament's exact kit FIRST!
        List<String> sameKit = squads.isTeamMode()
                ? arenaManager.mainArenasForGroup(selectedKit)
                : arenaManager.duelArenasForKit(selectedKit);
        for (String id : sameKit) {
            if (!pool.contains(id)) pool.add(id);
        }
        // Then allow overflow into other arenas of the same size tier for giant brackets!
        List<String> candidates = squads.isTeamMode() ? arenaManager.mainArenaIds() : arenaManager.duelArenaIds();
        for (String id : candidates) {
            if (!pool.contains(id)) pool.add(id);
        }
        pool.removeIf(id -> {
            Arena arena = arenaManager.get(id);
            return arena == null || arenaManager.spawns(arena, "final").size() < 2;
        });
        return pool;
    }

    private void launchParallelTournamentBatch(List<TournamentSquadManager.MatchPair> batch, List<String> arenaPool) {
        if (blockTracker.isTracking()) {
            blockTracker.snapshotAndClear();
        }
        if (activeBorder != null) {
            borders.stop(activeBorder);
        }
        Arena mainArena = arenaManager.get(selectedArena);
        activeBorder = mainArena != null
                ? borders.create(mainArena, arenaManager.sharedWorldName(), mainArena.playableRadius() * 2.0)
                : null;
        alive.clear();
        teams.clear();
        activeParallelMatches.clear();
        parallelByPlayer.clear();
        tournamentMatchDamage.clear();
        tournamentSuddenDeathActive = false;
        tournamentMatchStartedAtMs = System.currentTimeMillis();

        List<Runnable> launchActions = new ArrayList<>();
        StringBuilder summary = new StringBuilder();
        for (int i = 0; i < batch.size() && i < arenaPool.size(); i++) {
            TournamentSquadManager.MatchPair mp = batch.get(i);
            String aId = arenaPool.get(i);
            Arena a = arenaManager.get(aId);
            if (a == null) continue;
            List<Location> pts = arenaManager.spawns(a, "final");
            if (pts.size() < 2) continue;

            List<Player> pA = onlineMembers(mp.teamA());
            List<Player> pB = onlineMembers(mp.teamB());
            if (pA.isEmpty() || pB.isEmpty()) {
                if (!pA.isEmpty()) {
                    squads.recordParallelWinner(mp.teamA(), mp.teamB());
                } else if (!pB.isEmpty()) {
                    squads.recordParallelWinner(mp.teamB(), mp.teamA());
                } else {
                    squads.recordParallelWinner(null, mp.teamA());
                    squads.recordParallelWinner(null, mp.teamB());
                }
                continue;
            }

            ParallelMatch pm = new ParallelMatch(aId, mp.teamA(), mp.teamB());
            pm.tracker.startTracking(arenaManager.sharedWorldName(), a);
            arenaManager.setArenaBuildAllowed(aId, isDestructibleCurrentMatch());
            activeParallelMatches.add(pm);

            launchActions.add(() -> {
                if (pm.finished) return;
                List<Player> readyA = onlineMembers(mp.teamA());
                List<Player> readyB = onlineMembers(mp.teamB());
                for (Player p : readyA) { pm.aliveA.add(p.getUniqueId()); parallelByPlayer.put(p.getUniqueId(), pm); }
                for (Player p : readyB) { pm.aliveB.add(p.getUniqueId()); parallelByPlayer.put(p.getUniqueId(), pm); }
                if (readyA.isEmpty() || readyB.isEmpty()) {
                    checkParallelMatchEnd(pm);
                    return;
                }
                pm.startedAtMs = System.currentTimeMillis();
                pm.suddenDeathActive = false;
                prepareTournamentSide(readyA, 1, pts.get(0), a, aId);
                prepareTournamentSide(readyB, 2, pts.get(1), a, aId);
                pm.border = createPhaseBorder(a, squads.isTeamMode() ? "wave2" : "final", readyA.size() + readyB.size(), a.playableRadius() * 2.0);
                for (Player player : readyA) borders.show(player, pm.border);
                for (Player player : readyB) borders.show(player, pm.border);
            });
            if (summary.length() > 0) summary.append(" <dark_gray>|</dark_gray> ");
            summary.append("<red>").append(FormatUtil.escape(mp.teamA().name())).append("</red> <gray>vs</gray> <blue>")
                    .append(FormatUtil.escape(mp.teamB().name())).append("</blue>");
        }

        final long gen = eventGeneration;
        if (activeParallelMatches.isEmpty()) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (gen == eventGeneration) startNextTournamentMatch();
            }, 20L);
            return;
        }
        if (activeBorder != null) {
            for (UUID sid : spectators) {
                Player sp = Bukkit.getPlayer(sid);
                if (sp != null && sp.isOnline()) {
                    borders.show(sp, activeBorder);
                }
            }
        }
        List<ParallelMatch> batchMatches = List.copyOf(activeParallelMatches);
        java.util.concurrent.atomic.AtomicInteger pendingArenas = new java.util.concurrent.atomic.AtomicInteger(batchMatches.size());
        for (ParallelMatch pm : batchMatches) {
            arenaManager.ensureArenaReady(pm.arenaId, null, () -> {
                if (gen != eventGeneration || pendingArenas.decrementAndGet() != 0 || !eventRunning || activeParallelMatches.isEmpty()) return;
                launchActions.forEach(Runnable::run);
                if (activeBorder != null) {
                    for (UUID sid : spectators) {
                        if (!parallelByPlayer.containsKey(sid)) {
                            Player sp = Bukkit.getPlayer(sid);
                            if (sp != null && sp.isOnline()) {
                                borders.show(sp, activeBorder);
                            }
                        }
                    }
                }
                if (!alive.isEmpty()) startGracePeriod(alive, "Parallel Round " + squads.currentRound());
            });
        }
        broadcast("<aqua><bold>⚡ PARALLEL ROUND " + squads.currentRound() + " (" + activeParallelMatches.size() + " Matches Live!)</bold></aqua> — " + summary);
        refreshHologramsSafe();
    }

    private void checkParallelMatchEnd(ParallelMatch pm) {
        if (pm == null || pm.finished || !eventRunning) return;
        if (!pm.aliveA.isEmpty() && !pm.aliveB.isEmpty()) return;
        pm.finished = true;
        activeParallelMatches.remove(pm);

        TournamentSquadManager.TournamentTeam winner = !pm.aliveA.isEmpty() ? pm.teamA : (!pm.aliveB.isEmpty() ? pm.teamB : null);
        TournamentSquadManager.TournamentTeam loser = null;
        if (winner == null) {
            squads.recordParallelWinner(null, pm.teamA);
            squads.recordParallelWinner(null, pm.teamB);
        } else {
            loser = (winner == pm.teamA) ? pm.teamB : pm.teamA;
            squads.recordParallelWinner(winner, loser);
        }

        Arena mainArena = arenaManager.get(selectedArena);
        Location audLoc = mainArena != null ? arenaManager.firstSpawn(mainArena, "audience") : null;
        if (mainArena != null && activeBorder == null) {
            activeBorder = borders.create(mainArena, arenaManager.sharedWorldName(), mainArena.playableRadius() * 2.0);
        }
        Set<UUID> all = new LinkedHashSet<>(pm.teamA.members());
        all.addAll(pm.teamB.members());
        if (pm.border != null) {
            for (UUID vid : new ArrayList<>(pm.border.viewers)) {
                if (!all.contains(vid) && spectators.contains(vid)) {
                    Player spec = Bukkit.getPlayer(vid);
                    if (spec != null && spec.isOnline()) {
                        enterProSpectatorMode(spec, audLoc, false);
                    }
                }
            }
            borders.stop(pm.border);
            pm.border = null;
        }
        for (UUID id : all) {
            disconnectedFighters.remove(id);
            BukkitTask dc = disconnectTasks.remove(id);
            if (dc != null) dc.cancel();
            alive.remove(id);
            teams.remove(id);
            parallelByPlayer.remove(id);
            if (!participants.contains(id)) continue;
            spectators.add(id);
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                enterProSpectatorMode(p, audLoc);
            }
        }
        arenaManager.setArenaBuildAllowed(pm.arenaId, false);
        pm.tracker.rollbackBatched(plugin, Math.max(100, plugin.getConfig().getInt("arenas.rollback-blocks-per-tick", 300)),
                () -> arenaManager.clearArenaEntities(pm.arenaId));

        if (winner != null && loser != null) {
            broadcast("<yellow><bold>" + FormatUtil.escape(winner.name()) + "</bold></yellow> <green>defeated</green> <gray>"
                    + FormatUtil.escape(loser.name()) + "</gray> <green>in Parallel Round " + squads.currentRound() + "!</green>");
            discord.notifyTournamentMatchResult(squads.formatLabel().toUpperCase(Locale.ROOT),
                    "Round " + squads.currentRound(), winner.name(), loser.name(), "Parallel Bracket");
        }
        refreshHologramsSafe();
        if (activeParallelMatches.isEmpty()) {
            final long gen = eventGeneration;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (gen == eventGeneration) startNextTournamentMatch();
            }, 50L);
        }
    }

    private List<Player> onlineMembers(TournamentSquadManager.TournamentTeam team) {
        List<Player> out = new ArrayList<>();
        for (UUID m : team.members()) {
            Player p = Bukkit.getPlayer(m);
            if (p != null && p.isOnline() && participants.contains(m)) out.add(p);
        }
        return out;
    }

    private void prepareTournamentSide(List<Player> sidePlayers, int sideNum, Location baseSpawn, Arena arena, String targetArenaId) {
        int count = sidePlayers.size();
        for (int i = 0; i < count; i++) {
            Player p = sidePlayers.get(i);
            UUID id = p.getUniqueId();
            alive.add(id);
            teams.put(id, sideNum);
            spectators.remove(id);
            p.setGameMode(GameMode.SURVIVAL);
            exitProSpectatorMode(p);
            if (isDestructibleCurrentMatch()) {
                arenaManager.addArenaBuilder(targetArenaId, id);
            }
            if (essentials != null) essentials.prepareForCombat(p);
            resetVitals(p);
            Location tpLoc = baseSpawn.clone();
            if (count > 1 && arena != null) {
                double offsetZ = (i - (count - 1) / 2.0) * 1.5;
                if (arena.isInsideCombatBounds(tpLoc.getX(), tpLoc.getY(), tpLoc.getZ() + offsetZ)) {
                    tpLoc.add(0.0, 0.0, offsetZ);
                }
            }
            p.setFallDistance(0f);
            p.teleport(tpLoc);
            lastMovementAt.put(id, System.currentTimeMillis());
            removeRulesBooks(p);
            giveKitWithPlayerLayout(p, selectedKit);
            applyModifiersToFighter(p);
            hideAllSpectatorsFrom(p);
        }
    }

    private void checkTournamentMatchEnd() {
        if (!eventRunning || eventMode != EventMode.TOURNAMENT || celebrating) return;
        // FFA Squads Tournament (Solo / Duo / Trio / Squad Battle Royale)
        if (squads.isFfaStyle()) {
            checkFfaTournamentState();
            return;
        }
        // Check any active parallel matches first!
        if (!activeParallelMatches.isEmpty()) {
            for (ParallelMatch pm : new ArrayList<>(activeParallelMatches)) {
                if (pm.border == null) continue;
                pm.aliveA.removeIf(uid -> !alive.contains(uid));
                pm.aliveB.removeIf(uid -> !alive.contains(uid));
                checkParallelMatchEnd(pm);
            }
            return;
        }
        TournamentSquadManager.ActiveMatchup match = squads.currentMatchup();
        if (match == null) return;
        int aliveA = 0;
        int aliveB = 0;
        for (UUID id : alive) {
            Integer side = teams.get(id);
            if (side == null) continue;
            if (side == 1) aliveA++;
            else if (side == 2) aliveB++;
        }
        if (aliveA > 0 && aliveB > 0) return; // Match still going in 2v2/3v3/4v4!
        int winnerTeamId = aliveA > 0 ? match.teamA().id() : (aliveB > 0 ? match.teamB().id() : -1);
        final long gen = eventGeneration;
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (gen == eventGeneration && match.equals(squads.currentMatchup())) completeTournamentMatch(winnerTeamId);
        });
    }

    private void checkFfaTournamentState() {
        if (!eventRunning || eventCompleted || celebrating || !squads.isFfaStyle()) return;
        for (TournamentSquadManager.TournamentTeam team : new ArrayList<>(squads.aliveTeams())) {
            boolean anyAlive = false;
            for (UUID m : team.members()) {
                if (alive.contains(m)) {
                    anyAlive = true;
                    break;
                }
            }
            if (!anyAlive) {
                TournamentSquadManager.TournamentTeam champ = squads.markFfaTeamEliminated(team.id());
                int leftSquads = squads.aliveTeamCount();
                if (squads.isTeamMode()) {
                    broadcast("<red><bold>☠ SQUAD WIPED!</bold></red> <gray>" + FormatUtil.escape(team.name())
                            + " has been eliminated!</gray> <yellow>(" + leftSquads + " squads left)</yellow>");
                }
                refreshHologramsSafe();
                if (champ != null) {
                    TournamentSquadManager.TournamentTeam winner = champ;
                    final long gen = eventGeneration;
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        if (gen == eventGeneration) finishTournamentChampion(winner);
                    });
                    return;
                }
            }
        }
        int remainingSquads = squads.aliveTeamCount();
        if (remainingSquads == 1) {
            TournamentSquadManager.TournamentTeam sole = squads.aliveTeams().get(0);
            final long gen = eventGeneration;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (gen == eventGeneration) finishTournamentChampion(sole);
            });
            return;
        }
        if (remainingSquads == 0 || alive.isEmpty()) {
            stopEvent("FFA Tournament ended with no winner");
            return;
        }
        // Smooth border progression without disruptive mid-fight teleports in Squad FFA!
        if (remainingSquads == 2 && !phase.equals("final")) {
            phase = "final";
            applyPhaseBorder("final");
            applyFinalDuelGlowIfEnabled();
            List<TournamentSquadManager.TournamentTeam> finalTwo = squads.aliveTeams();
            String vsLine = "<red>" + FormatUtil.escape(finalTwo.get(0).name()) + "</red> <gray>vs</gray> <blue>"
                    + FormatUtil.escape(finalTwo.get(1).name()) + "</blue>";
            hud.broadcastTitle(eventViewers(), "<gold><bold>⚔ FINAL 2 SQUADS! ⚔</bold></gold>", vsLine, 100, 1600, 300);
            broadcast("<gold><bold>⚔ FINAL 2 SQUADS:</bold></gold> " + vsLine + " <dark_gray>•</dark_gray> <red>Border closing to final zone!</red>");
        } else if (phase.equals("wave1")) {
            int threshold = EventMode.calculateWave2Threshold(initialFighters);
            if (threshold != -1 && alive.size() <= threshold) {
                phase = "wave2";
                applyPhaseBorder("wave2");
                hud.broadcastTitle(eventViewers(), "<gold><bold>WAVE 2</bold></gold>",
                        "<green>" + remainingSquads + " squads • " + alive.size() + " fighters remain!</green>", 100, 1400, 300);
                broadcast("<yellow><bold>WAVE 2!</bold></yellow> <green>" + remainingSquads + " squads (" + alive.size() + " fighters) remain — border shrinking!</green>");
            } else {
                shrinkBorderForAliveCount(alive.size());
            }
        } else {
            shrinkBorderForAliveCount(alive.size());
        }
    }

    private void completeTournamentMatch(int winningTeamId) {
        if (!eventRunning || eventMode != EventMode.TOURNAMENT || celebrating) return;
        TournamentSquadManager.ActiveMatchup active = squads.currentMatchup();
        if (active == null) return;
        cancelGrace();
        tournamentSuddenDeathActive = false;
        if (activeBorder != null) {
            borders.stop(activeBorder);
        }

        // Move active fighters back to spectator gallery while retaining the frozen arena border
        Arena arena = arenaManager.get(selectedArena);
        Location audLoc = arena != null ? arenaManager.firstSpawn(arena, "audience") : null;
        Set<UUID> matchPlayers = new LinkedHashSet<>();
        matchPlayers.addAll(active.teamA().members());
        matchPlayers.addAll(active.teamB().members());
        alive.clear();
        teams.clear();
        for (UUID id : matchPlayers) {
            disconnectedFighters.remove(id);
            BukkitTask dc = disconnectTasks.remove(id);
            if (dc != null) dc.cancel();
            if (!participants.contains(id)) continue;
            spectators.add(id);
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                enterProSpectatorMode(p, audLoc);
            }
        }

        TournamentSquadManager.MatchResult res = squads.recordMatchWinner(winningTeamId);
        refreshHologramsSafe();

        if (res.winner() != null && res.loser() != null) {
            String scoreNote = res.grandFinal() && squads.isBo3Finals()
                    ? ("Bo3 Series: " + res.winsA() + "-" + res.winsB()) : "";
            discord.notifyTournamentMatchResult(squads.formatLabel().toUpperCase(Locale.ROOT),
                    active.seriesBadge(), res.winner().name(), res.loser().name(), scoreNote);
        }

        if (res.outcome() == TournamentSquadManager.MatchOutcome.TOURNAMENT_CHAMPION && res.winner() != null) {
            finishTournamentChampion(res.winner());
            return;
        }

        if (res.outcome() == TournamentSquadManager.MatchOutcome.SERIES_CONTINUES && res.winner() != null) {
            broadcast("<gold><bold>🏆 GRAND FINAL — GAME " + res.gameNumber() + ":</bold></gold> <yellow><bold>"
                    + FormatUtil.escape(res.winner().name()) + "</bold></yellow> <green>wins the game!</green> "
                    + "<dark_gray>|</dark_gray> <gray>Series:</gray> <red><bold>" + res.winsA()
                    + "</bold></red><gray>-</gray><blue><bold>" + res.winsB() + "</bold></blue> <gray>(First to 2)</gray>");
        } else if (res.outcome() == TournamentSquadManager.MatchOutcome.TEAM_ADVANCES && res.winner() != null) {
            broadcast("<yellow><bold>" + FormatUtil.escape(res.winner().name()) + "</bold></yellow> <green>defeated</green> <gray>"
                    + FormatUtil.escape(res.loser() != null ? res.loser().name() : "Opponent")
                    + "</gray> <green>and advances!</green>");
        } else {
            broadcast("<gray>Match ended in a draw — advancing bracket.</gray>");
        }

        // Roll back arena edits & wipe drops/crystals cleanly between tournament rounds/games!
        int batch = Math.max(100, plugin.getConfig().getInt("arenas.rollback-blocks-per-tick", 300));
        final long gen = eventGeneration;
        blockTracker.rollbackBatched(plugin, batch, () -> {
            if (gen != eventGeneration || !eventRunning) return;
            arenaManager.clearArenaEntities(selectedArena);
            if (arena != null) {
                blockTracker.startTracking(arenaManager.sharedWorldName(), arena);
            }
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (gen == eventGeneration) startNextTournamentMatch();
            }, 60L);
        });
    }

    private void prepareCelebrationBorders(Location crowdLoc) {
        if (activeBorder != null) {
            borders.stop(activeBorder);
        }
        for (ParallelMatch pm : activeParallelMatches) {
            if (pm.border != null) {
                borders.stop(pm.border);
                pm.border = null;
            }
        }
        if (crowdLoc != null) {
            activeBorder = borders.create(winnerPodiumArena(), arenaManager.sharedWorldName(), 96.0);
        } else if (activeBorder == null) {
            Arena arena = arenaManager.get(selectedArena);
            if (arena != null) {
                activeBorder = borders.create(arena, arenaManager.sharedWorldName(), arena.playableRadius() * 2.0);
            }
        }
        for (UUID id : eventViewers()) {
            if (isPodiumHonoree(id)) {
                borders.clear(id);
            } else {
                spectators.add(id);
                Player spec = Bukkit.getPlayer(id);
                if (spec != null && spec.isOnline() && activeBorder != null) {
                    borders.show(spec, activeBorder);
                }
            }
        }
    }

    private void finishTournamentChampion(TournamentSquadManager.TournamentTeam champion) {
        if (!eventRunning || eventCompleted || champion == null) return;
        // 1v1 solo tournament delegates cleanly to finishWinner so 1v1 Elo/predictions/podium match identically!
        if (!squads.isTeamMode() && champion.size() == 1) {
            finishWinner(champion.leader());
            return;
        }
        eventCompleted = true;
        celebrating = true;
        cancelGrace();
        eventWinner = champion.leader();

        String champLabel = champion.name();
        String secondLabel = squads.runnerUpTeam() != null ? squads.runnerUpTeam().name() : "---";
        String thirdLabel = squads.thirdPlaceTeam() != null ? squads.thirdPlaceTeam().name() : "---";

        // Reward audience prediction voters who picked ANY member of the winning squad!
        int rewardPts = plugin.getConfig().getInt("audience-correct-prediction-points", 10);
        for (Map.Entry<UUID, UUID> vote : votes.entrySet()) {
            if (champion.contains(vote.getValue())) {
                String voterName = Bukkit.getOfflinePlayer(vote.getKey()).getName();
                data.addAudiencePoints(vote.getKey(), voterName, rewardPts);
                Player onlineVoter = Bukkit.getPlayer(vote.getKey());
                if (onlineVoter != null) {
                    onlineVoter.sendMessage(FormatUtil.mm(PREFIX + "<green>Your winner prediction was correct! +" + rewardPts + " audience points.</green>"));
                }
            }
        }

        List<String> champMembers = new ArrayList<>();
        for (UUID m : champion.members()) {
            String n = safePlayerName(m);
            champMembers.add(n);
            data.recordWin(m, n);
            runRewardCommands("team-winner", m, n);
        }

        recordMatchSummaryAndNotify(champLabel + " (" + String.join(", ", champMembers) + ")", champion.leader().toString(), secondLabel, thirdLabel);
        broadcast("<gold><bold>🏆 " + squads.formatLabel().toUpperCase(Locale.ROOT) + " TOURNAMENT CHAMPIONS:</bold></gold> <yellow><bold>"
                + FormatUtil.escape(champLabel) + "</bold></yellow> <gray>(" + FormatUtil.escape(String.join(", ", champMembers)) + ") (+20 Elo)</gray>");
        hud.broadcastTitle(eventViewers(), "<gold><bold>🏆 CHAMPIONS! 🏆</bold></gold>",
                "<yellow>" + FormatUtil.escape(champLabel) + " wins the " + squads.formatLabel() + " Tournament!</yellow>", 150, 3400, 500);

        List<Player> celebrateList = new ArrayList<>();
        Location winnerLoc = configuredLocation("winner");
        Location crowdLoc = configuredLocation("winner-crowd");
        World podiumWorld = winnerLoc != null ? winnerLoc.getWorld() : arenaManager.getOrCreateSharedWorld(null);
        Location secondLoc = podiumWorld != null ? new Location(podiumWorld, ArenaManager.WINNER_ORIGIN_X - 7.5, ArenaManager.WINNER_ORIGIN_Y + 4.0, ArenaManager.WINNER_ORIGIN_Z - 5.5, 0.0f, 0.0f) : null;
        Location thirdLoc = podiumWorld != null ? new Location(podiumWorld, ArenaManager.WINNER_ORIGIN_X + 8.5, ArenaManager.WINNER_ORIGIN_Y + 3.0, ArenaManager.WINNER_ORIGIN_Z - 5.5, 0.0f, 0.0f) : null;

        clearPodiumTargets();
        podiumFirstLoc = winnerLoc;
        podiumSecondLoc = secondLoc;
        podiumThirdLoc = thirdLoc;
        podiumCrowdLoc = crowdLoc;

        Set<UUID> podiumIds = new HashSet<>();
        for (UUID m : champion.members()) {
            podiumIds.add(m);
            podiumFirst.add(m);
        }
        if (squads.runnerUpTeam() != null && secondLoc != null) {
            for (UUID m : squads.runnerUpTeam().members()) {
                podiumIds.add(m);
                podiumSecond.add(m);
            }
        }
        if (squads.thirdPlaceTeam() != null && thirdLoc != null) {
            for (UUID m : squads.thirdPlaceTeam().members()) {
                podiumIds.add(m);
                podiumThird.add(m);
            }
        }
        prepareCelebrationBorders(crowdLoc);
        for (UUID m : champion.members()) {
            Player p = Bukkit.getPlayer(m);
            if (p != null && p.isOnline()) {
                placePodiumPlayer(p, winnerLoc, true);
                celebrateList.add(p);
            }
        }
        if (squads.runnerUpTeam() != null && secondLoc != null) {
            for (UUID m : squads.runnerUpTeam().members()) {
                Player p = Bukkit.getPlayer(m);
                if (p != null && p.isOnline()) {
                    placePodiumPlayer(p, secondLoc, true);
                    celebrateList.add(p);
                }
            }
        }
        if (squads.thirdPlaceTeam() != null && thirdLoc != null) {
            for (UUID m : squads.thirdPlaceTeam().members()) {
                Player p = Bukkit.getPlayer(m);
                if (p != null && p.isOnline()) {
                    placePodiumPlayer(p, thirdLoc, true);
                    celebrateList.add(p);
                }
            }
        }
        if (crowdLoc != null) {
            for (UUID id : eventViewers()) {
                if (podiumIds.contains(id)) continue;
                Player crowd = Bukkit.getPlayer(id);
                if (crowd != null && crowd.isOnline()) {
                    placePodiumPlayer(crowd, crowdLoc, false);
                }
            }
        }
        refreshHologramsSafe();
        scheduleCelebrationAndFinish(celebrateList, squads.formatLabel() + " Tournament finished");
    }

    private void finishWinner(UUID winnerId) {
        if (!eventRunning || eventCompleted || winnerId == null) return;
        eventCompleted = true;
        celebrating = true;
        cancelGrace();
        eventWinner = winnerId;
        OfflinePlayer offline = Bukkit.getOfflinePlayer(winnerId);
        String winnerName = offline.getName() == null ? "Player" : offline.getName();

        int rewardPts = plugin.getConfig().getInt("audience-correct-prediction-points", 10);
        for (Map.Entry<UUID, UUID> vote : votes.entrySet()) {
            if (winnerId.equals(vote.getValue())) {
                String voterName = Bukkit.getOfflinePlayer(vote.getKey()).getName();
                data.addAudiencePoints(vote.getKey(), voterName, rewardPts);
                Player onlineVoter = Bukkit.getPlayer(vote.getKey());
                if (onlineVoter != null) {
                    onlineVoter.sendMessage(FormatUtil.mm(PREFIX + "<green>Your winner prediction was correct! +" + rewardPts + " audience points.</green>"));
                }
            }
        }
        // Resolve 2nd Place (last eliminated) and 3rd Place (second-to-last eliminated) for the 3-step Royal Podium!
        UUID secondId = null;
        UUID thirdId = null;
        for (int i = eliminationOrder.size() - 1; i >= 0; i--) {
            UUID cand = eliminationOrder.get(i);
            if (winnerId.equals(cand)) continue;
            if (secondId == null) secondId = cand;
            else if (thirdId == null && !secondId.equals(cand)) {
                thirdId = cand;
                break;
            }
        }
        String secondName = secondId != null ? safePlayerName(secondId) : "---";
        String thirdName = thirdId != null ? safePlayerName(thirdId) : "---";

        data.recordWin(winnerId, winnerName);
        recordMatchSummaryAndNotify(winnerName, winnerId.toString(), secondName, thirdName);
        broadcast("<yellow><bold>" + FormatUtil.escape(winnerName) + "</bold></yellow> <green>won the event! (+20 Elo)</green>");
        hud.broadcastTitle(eventViewers(), "<gold><bold>VICTORY!</bold></gold>", "<yellow>" + FormatUtil.escape(winnerName) + " is the champion!</yellow>", 150, 3200, 500);
        runRewardCommands("winner", winnerId, winnerName);

        List<Player> celebrateList = new ArrayList<>();
        Player onlineWinner = Bukkit.getPlayer(winnerId);
        Location winnerLoc = configuredLocation("winner");
        Location crowdLoc = configuredLocation("winner-crowd");
        World podiumWorld = winnerLoc != null ? winnerLoc.getWorld() : arenaManager.getOrCreateSharedWorld(null);
        Location secondLoc = podiumWorld != null ? new Location(podiumWorld, ArenaManager.WINNER_ORIGIN_X - 7.5, ArenaManager.WINNER_ORIGIN_Y + 4.0, ArenaManager.WINNER_ORIGIN_Z - 5.5, 0.0f, 0.0f) : null;
        Location thirdLoc = podiumWorld != null ? new Location(podiumWorld, ArenaManager.WINNER_ORIGIN_X + 8.5, ArenaManager.WINNER_ORIGIN_Y + 3.0, ArenaManager.WINNER_ORIGIN_Z - 5.5, 0.0f, 0.0f) : null;

        clearPodiumTargets();
        podiumFirst.add(winnerId);
        if (secondId != null) podiumSecond.add(secondId);
        if (thirdId != null) podiumThird.add(thirdId);
        podiumFirstLoc = winnerLoc;
        podiumSecondLoc = secondLoc;
        podiumThirdLoc = thirdLoc;
        podiumCrowdLoc = crowdLoc;
        prepareCelebrationBorders(crowdLoc);

        if (onlineWinner != null) {
            placePodiumPlayer(onlineWinner, winnerLoc, true);
            celebrateList.add(onlineWinner);
        }
        if (secondId != null && secondLoc != null) {
            Player p2 = Bukkit.getPlayer(secondId);
            if (p2 != null && p2.isOnline()) {
                placePodiumPlayer(p2, secondLoc, true);
                celebrateList.add(p2);
            }
        }
        if (thirdId != null && thirdLoc != null) {
            Player p3 = Bukkit.getPlayer(thirdId);
            if (p3 != null && p3.isOnline()) {
                placePodiumPlayer(p3, thirdLoc, true);
                celebrateList.add(p3);
            }
        }
        // Bring all other online participants/spectators to the Winner Hall crowd gallery in GameMode.SPECTATOR!
        if (crowdLoc != null) {
            for (UUID id : eventViewers()) {
                if (winnerId.equals(id) || Objects.equals(secondId, id) || Objects.equals(thirdId, id)) continue;
                Player crowd = Bukkit.getPlayer(id);
                if (crowd != null && crowd.isOnline()) {
                    placePodiumPlayer(crowd, crowdLoc, false);
                }
            }
        }
        refreshHologramsSafe();
        scheduleCelebrationAndFinish(celebrateList, "Event finished");
    }

    private void placePodiumPlayer(Player p, Location target, boolean playWinnerCue) {
        if (p == null || !p.isOnline()) return;
        final boolean honoree = isPodiumHonoree(p.getUniqueId());
        final long gen = eventGeneration;
        if (p.isDead()) {
            p.spigot().respawn();
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (gen != eventGeneration || !celebrating || !p.isOnline()) return;
                if (honoree) {
                    borders.clear(p);
                    exitProSpectatorMode(p);
                    p.setGameMode(GameMode.ADVENTURE);
                    p.getInventory().clear();
                    if (target != null) {
                        p.setFallDistance(0f);
                        p.teleport(target);
                    }
                    if (playWinnerCue) playCue(p, "winner");
                } else {
                    spectators.add(p.getUniqueId());
                    enterProSpectatorMode(p, target, false);
                }
            }, 3L);
            return;
        }
        if (honoree) {
            borders.clear(p);
            exitProSpectatorMode(p);
            p.setGameMode(GameMode.ADVENTURE);
            p.getInventory().clear();
            if (target != null) {
                p.setFallDistance(0f);
                p.teleport(target);
            }
            if (playWinnerCue) playCue(p, "winner");
        } else {
            spectators.add(p.getUniqueId());
            enterProSpectatorMode(p, target, false);
        }
    }

    private Location resolvePodiumLocation(UUID id) {
        if (podiumFirst.contains(id) && podiumFirstLoc != null) return podiumFirstLoc;
        if (podiumSecond.contains(id) && podiumSecondLoc != null) return podiumSecondLoc;
        if (podiumThird.contains(id) && podiumThirdLoc != null) return podiumThirdLoc;
        if (podiumCrowdLoc != null) return podiumCrowdLoc;
        Location configuredCrowd = configuredLocation("winner-crowd");
        if (configuredCrowd != null) return configuredCrowd;
        Arena arena = arenaManager.get(arenaIdForPlayer(id));
        if (arena == null) arena = arenaManager.get(selectedArena);
        return arena != null ? arenaManager.firstSpawn(arena, "audience") : null;
    }

    private String safePlayerName(UUID id) {
        Player p = Bukkit.getPlayer(id);
        if (p != null) return p.getName();
        String n = Bukkit.getOfflinePlayer(id).getName();
        return n != null ? n : "Player";
    }

    private void scheduleCelebrationAndFinish(List<Player> celebratePlayers, String stopReason) {
        // Podium honorees celebrate visibly in GameMode.ADVENTURE; non-honoree spectators stay in GameMode.SPECTATOR with visible border!
        for (UUID id : eventViewers()) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || !p.isOnline()) continue;
            if (isPodiumHonoree(id)) {
                borders.clear(p);
                exitProSpectatorMode(p);
                p.setGameMode(GameMode.ADVENTURE);
            } else {
                spectators.add(id);
                if (!p.isDead()) {
                    enterProSpectatorMode(p, null, false);
                }
            }
        }
        int celebSec = Math.max(0, plugin.getConfig().getInt("celebration-seconds", 6));
        if (celebSec == 0) {
            stopEvent(stopReason);
            return;
        }
        for (Player p : celebratePlayers) {
            if (p.isOnline()) spawnCelebrationFirework(p);
        }
        final long gen = eventGeneration;
        if (celebSec >= 3) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (gen != eventGeneration || !celebrating) return;
                for (Player p : celebratePlayers) {
                    if (p.isOnline()) spawnCelebrationFirework(p);
                }
            }, 35L);
        }
        if (celebSec >= 5) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (gen != eventGeneration || !celebrating) return;
                for (Player p : celebratePlayers) {
                    if (p.isOnline()) spawnCelebrationFirework(p);
                }
            }, 70L);
        }
        celebrationTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (gen == eventGeneration) stopEvent(stopReason);
        }, celebSec * 20L);
    }

    private void recordMatchSummaryAndNotify(String winnerName, String winnerId) {
        recordMatchSummaryAndNotify(winnerName, winnerId, "---", "---");
    }

    private void recordMatchSummaryAndNotify(String winnerName, String winnerId, String secondName, String thirdName) {
        UUID mvpId = matchKills.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse(null);
        String mvpName = "None";
        int mvpKills = 0;
        if (mvpId != null) {
            mvpName = safePlayerName(mvpId);
            mvpKills = matchKills.getOrDefault(mvpId, 0);
        }
        UUID topDmgId = matchDamageDealt.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse(null);
        long durationSec = Math.max(0L, (System.currentTimeMillis() - matchStartedAt) / 1000L);
        data.recordMatch(selectedArena, eventMode.id(), winnerName, winnerId, matchStartedAt, participants, mvpName, mvpKills);
        data.recordPodium(eventMode.displayName(), winnerName, secondName, thirdName, mvpName, mvpKills);

        // Crisp Pro Post-Match Combat Recap Card
        Bukkit.broadcast(FormatUtil.mm("<dark_gray><st>-----------------------------------------</st></dark_gray>"));
        Bukkit.broadcast(FormatUtil.mm("  <gold><bold>★ MATCH RECAP — " + FormatUtil.escape(eventMode.displayName().toUpperCase(Locale.ROOT)) + " ★</bold></gold>"));
        Bukkit.broadcast(FormatUtil.mm("  <gold>🥇 #1 Champion:</gold> <yellow><bold>" + FormatUtil.escape(winnerName) + "</bold></yellow>"));
        if (!"---".equals(secondName)) {
            Bukkit.broadcast(FormatUtil.mm("  <white>🥈 #2 Runner-Up:</white> <gray>" + FormatUtil.escape(secondName) + "</gray>"
                    + (!"---".equals(thirdName) ? "  <dark_gray>|</dark_gray>  <gold>🥉 #3:</gold> <gray>" + FormatUtil.escape(thirdName) + "</gray>" : "")));
        }
        if (mvpKills > 0) {
            Bukkit.broadcast(FormatUtil.mm("  <aqua>⚔ Match MVP:</aqua> <yellow>" + FormatUtil.escape(mvpName) + "</yellow> <gray>(" + mvpKills + " kills)</gray>"
                    + (topDmgId != null ? " <dark_gray>|</dark_gray> <red>Top Damage:</red> <white>" + FormatUtil.escape(safePlayerName(topDmgId))
                    + " (" + String.format(Locale.ROOT, "%.0f", matchDamageDealt.getOrDefault(topDmgId, 0.0)) + ")</white>" : "")));
        }
        Bukkit.broadcast(FormatUtil.mm("  <gray>Duration:</gray> <white>" + FormatUtil.formatDuration(durationSec)
                + "</white>  <dark_gray>|</dark_gray>  <green><click:run_command:'/event top'><hover:show_text:'<green>Open Leaderboards</green>'>[Leaderboards]</hover></click></green>"));
        Bukkit.broadcast(FormatUtil.mm("<dark_gray><st>-----------------------------------------</st></dark_gray>"));

        Arena arena = arenaManager.get(selectedArena);
        discord.notifyMatchFinished(
                eventMode.displayName(),
                arena != null ? arena.displayName() : selectedArena,
                winnerName,
                mvpName,
                mvpKills,
                Math.max(initialFighters, participants.size()),
                FormatUtil.formatDuration(durationSec)
        );
    }

    private void runRewardCommands(String rewardType, UUID playerId, String playerName) {
        for (String raw : plugin.getConfig().getStringList("rewards." + rewardType + ".commands")) {
            String command = raw.replace("{player}", playerName == null ? "Unknown" : playerName)
                    .replace("{uuid}", playerId.toString())
                    .replace("{arena}", selectedArena)
                    .replace("{mode}", eventMode.id());
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command);
        }
    }

    // -------------------------------------------------------------------------
    // Status / HUD / AFK loop
    // -------------------------------------------------------------------------

    private void startStatusLoop() {
        statusTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            // Dynamic Operator Admin Wand sync & Idle Lobby Hotbar / Sidebar sync
            for (Player online : Bukkit.getOnlinePlayers()) {
                syncIdleLobbyPlayer(online);
                syncOperatorAdminTool(online);
            }

            // Live Sky Citadel Parkour stopwatch for non-fighting players
            if (!parkourStartedAt.isEmpty()) {
                long nowMs = System.currentTimeMillis();
                for (Map.Entry<UUID, Long> entry : new ArrayList<>(parkourStartedAt.entrySet())) {
                    UUID id = entry.getKey();
                    Player runner = Bukkit.getPlayer(id);
                    if (runner == null || !runner.isOnline() || alive.contains(id) || isSpectator(id)
                            || (casualDuels != null && casualDuels.isInCasualDuel(id))
                            || (warmupFfa != null && warmupFfa.isInFfa(id))) {
                        parkourStartedAt.remove(id);
                        parkourCheckpoint.remove(id);
                        continue;
                    }
                    int cp = parkourCheckpoint.getOrDefault(id, 0);
                    runner.sendActionBar(FormatUtil.mm("<green><bold>🏃 PARKOUR</bold></green> <dark_gray>|</dark_gray> <yellow>"
                            + DataStore.formatParkourTime(nowMs - entry.getValue()) + "</yellow> <dark_gray>|</dark_gray> <aqua>CP " + cp + "/3</aqua>"));
                }
            }

            if (!eventOpen && !eventRunning) return;
            Arena arena = arenaManager.get(selectedArena);
            Set<UUID> viewers = eventViewers();
            String arenaLabel = arena != null ? arena.displayName() : selectedArena;

            if (eventRunning && !celebrating) {
                long now = System.currentTimeMillis();
                boolean afkEnabled = plugin.getConfig().getBoolean("afk.enabled", true);
                long afkLimit = Math.max(30L, plugin.getConfig().getLong("afk.eliminate-after-seconds", 300L)) * 1000L;

                if (afkEnabled && !paused) {
                    for (UUID fighterId : new HashSet<>(alive)) {
                        Player fighter = Bukkit.getPlayer(fighterId);
                        if (fighter == null) continue;
                        long lastMove = lastMovementAt.getOrDefault(fighterId, now);
                        long lastCombat = lastCombatAt.getOrDefault(fighterId, 0L);
                        long lastActive = Math.max(lastMove, lastCombat);
                        if (now - lastActive >= afkLimit) {
                            alive.remove(fighterId);
                            eliminationOrder.add(fighterId);
                            spectators.add(fighterId);
                            fighter.getInventory().clear();
                            Location audLoc = arena != null ? arenaManager.firstSpawn(arena, "audience") : configuredLocation("spectator");
                            enterProSpectatorMode(fighter, audLoc);
                            fighter.sendMessage(FormatUtil.mm(PREFIX + "<red>You were eliminated for being AFK.</red>"));
                            broadcast("<gray>" + FormatUtil.escape(fighter.getName()) + " was eliminated for being AFK.</gray>");
                            afkWarned.remove(fighterId);
                            processEliminationAfterDisconnect();
                        } else if (now - lastActive >= Math.max(60_000L, afkLimit - 60_000L) && afkWarned.add(fighterId)) {
                            fighter.sendMessage(FormatUtil.mm(PREFIX + "<yellow>AFK warning: move or fight within 60 seconds or you will be eliminated!</yellow>"));
                        }
                    }
                }

                // Host / Streamer Auto-Cam: smoothly tracks the hottest active PvP action every 4s!
                if (!autoCamHosts.isEmpty() && (now - lastAutoCamAtMs) >= 4000L && !alive.isEmpty()) {
                    lastAutoCamAtMs = now;
                    Location focus = lastHotFightLocation;
                    if (focus == null || focus.getWorld() == null) {
                        for (UUID fid : alive) {
                            Player fp = Bukkit.getPlayer(fid);
                            if (fp != null && fp.isOnline()) { focus = fp.getLocation(); break; }
                        }
                    }
                    if (focus != null && focus.getWorld() != null) {
                        Location camLoc = focus.clone().add(0.0, 6.5, -5.5);
                        camLoc.setYaw(0.0f);
                        camLoc.setPitch(42.0f);
                        for (UUID hostId : new ArrayList<>(autoCamHosts)) {
                            if (alive.contains(hostId)) continue;
                            Player host = Bukkit.getPlayer(hostId);
                            if (host != null && host.isOnline()) {
                                if (host.getGameMode() == GameMode.SURVIVAL) {
                                    host.setAllowFlight(true);
                                    host.setFlying(true);
                                }
                                host.teleport(camLoc);
                            }
                        }
                    }
                }

                // Anti-Stall Sudden Death & Damage Tie-Breaker for Tournament Center-Stage & Parallel Matches!
                if (eventMode == EventMode.TOURNAMENT && !paused && !gracePeriodActive
                        && plugin.getConfig().getBoolean("sudden-death.enabled", true)) {
                    long sdTrigger = Math.max(30L, plugin.getConfig().getLong("sudden-death.tournament-match-seconds", 180L));
                    long sdTiebreak = Math.max(15L, plugin.getConfig().getLong("sudden-death.tiebreak-after-seconds", 60L));
                    double sdBorderCfg = Math.max(8.0, plugin.getConfig().getDouble("sudden-death.border-size", 12.0));

                    if (squads.currentMatchup() != null && activeBorder != null) {
                        long matchElapsed = Math.max(0L, (now - tournamentMatchStartedAtMs) / 1000L);
                        if (!tournamentSuddenDeathActive && matchElapsed >= sdTrigger) {
                            tournamentSuddenDeathActive = true;
                            tournamentSdStartedMs = now;
                            double sdBorder = Math.min(sdBorderCfg, activeBorder.size());
                            borders.shrink(activeBorder, sdBorder, 15L);
                            for (UUID fid : alive) {
                                Player fp = Bukkit.getPlayer(fid);
                                if (fp != null) fp.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 20 * 120, 0, false, false, false));
                            }
                            hud.broadcastTitle(viewers, "<red><bold>⚡ SUDDEN DEATH! ⚡</bold></red>",
                                    "<yellow>Border closing to " + (int) sdBorder + "x" + (int) sdBorder + " — Highest damage wins in " + sdTiebreak + "s!</yellow>",
                                    100, 1800, 300);
                            broadcast("<red><bold>⚡ TOURNAMENT SUDDEN DEATH!</bold></red> <yellow>Border closing to " + (int) sdBorder + "x" + (int) sdBorder + " — Damage Tie-Breaker in " + sdTiebreak + "s!</yellow>");
                        } else if (tournamentSuddenDeathActive && ((now - tournamentSdStartedMs) / 1000L) >= sdTiebreak) {
                            TournamentSquadManager.ActiveMatchup cm = squads.currentMatchup();
                            int aliveA = 0, aliveB = 0;
                            for (UUID fid : alive) {
                                Integer side = teams.get(fid);
                                if (side != null && side == 1) aliveA++;
                                else if (side != null && side == 2) aliveB++;
                            }
                            if (aliveA != aliveB) {
                                int winId = aliveA > aliveB ? cm.teamA().id() : cm.teamB().id();
                                String winName = aliveA > aliveB ? cm.teamA().name() : cm.teamB().name();
                                broadcast("<gold><bold>⚡ SUDDEN DEATH TIE-BREAKER!</bold></gold> <yellow>"
                                        + FormatUtil.escape(winName) + " wins with more surviving fighters (" + aliveA + " vs " + aliveB + ")!</yellow>");
                                completeTournamentMatch(winId);
                            } else {
                                double dmgA = 0.0, dmgB = 0.0;
                                for (UUID m : cm.teamA().members()) dmgA += tournamentMatchDamage.getOrDefault(m, 0.0);
                                for (UUID m : cm.teamB().members()) dmgB += tournamentMatchDamage.getOrDefault(m, 0.0);
                                int winId = dmgA >= dmgB ? cm.teamA().id() : cm.teamB().id();
                                broadcast("<gold><bold>⚡ SUDDEN DEATH TIE-BREAKER!</bold></gold> <yellow>Highest Damage wins ("
                                        + String.format(Locale.ROOT, "%.0f", dmgA) + " vs " + String.format(Locale.ROOT, "%.0f", dmgB) + " DMG)!</yellow>");
                                completeTournamentMatch(winId);
                            }
                        }
                    } else if (!activeParallelMatches.isEmpty()) {
                        for (ParallelMatch pm : new ArrayList<>(activeParallelMatches)) {
                            if (pm.finished || pm.border == null || pm.startedAtMs <= 0L) continue;
                            long pmElapsed = Math.max(0L, (now - pm.startedAtMs) / 1000L);
                            if (!pm.suddenDeathActive && pmElapsed >= sdTrigger) {
                                pm.suddenDeathActive = true;
                                pm.suddenDeathStartedMs = now;
                                double sdBorder = Math.min(sdBorderCfg, pm.border.size());
                                borders.shrink(pm.border, sdBorder, 15L);
                                Set<UUID> fightersInMatch = new LinkedHashSet<>(pm.aliveA);
                                fightersInMatch.addAll(pm.aliveB);
                                for (UUID fid : fightersInMatch) {
                                    Player fp = Bukkit.getPlayer(fid);
                                    if (fp != null) fp.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 20 * 120, 0, false, false, false));
                                }
                                hud.broadcastTitle(fightersInMatch, "<red><bold>⚡ SUDDEN DEATH! ⚡</bold></red>",
                                        "<yellow>Border closing to " + (int) sdBorder + "x" + (int) sdBorder + " — Highest damage wins in " + sdTiebreak + "s!</yellow>",
                                        100, 1800, 300);
                            } else if (pm.suddenDeathActive && ((now - pm.suddenDeathStartedMs) / 1000L) >= sdTiebreak) {
                                int aliveA = pm.aliveA.size();
                                int aliveB = pm.aliveB.size();
                                if (aliveA != aliveB) {
                                    boolean aWins = aliveA > aliveB;
                                    if (aWins) pm.aliveB.clear();
                                    else pm.aliveA.clear();
                                    broadcast("<gold><bold>⚡ PARALLEL SUDDEN DEATH TIE-BREAKER!</bold></gold> <yellow>"
                                            + FormatUtil.escape(aWins ? pm.teamA.name() : pm.teamB.name())
                                            + " wins with more surviving fighters (" + aliveA + " vs " + aliveB + ")!</yellow>");
                                    checkParallelMatchEnd(pm);
                                } else {
                                    double dmgA = 0.0, dmgB = 0.0;
                                    for (UUID m : pm.teamA.members()) dmgA += pm.matchDamage.getOrDefault(m, 0.0);
                                    for (UUID m : pm.teamB.members()) dmgB += pm.matchDamage.getOrDefault(m, 0.0);
                                    if (dmgA >= dmgB) pm.aliveB.clear();
                                    else pm.aliveA.clear();
                                    broadcast("<gold><bold>⚡ PARALLEL SUDDEN DEATH TIE-BREAKER!</bold></gold> <yellow>"
                                            + FormatUtil.escape(dmgA >= dmgB ? pm.teamA.name() : pm.teamB.name())
                                            + " wins by damage (" + String.format(Locale.ROOT, "%.0f", dmgA) + " vs " + String.format(Locale.ROOT, "%.0f", dmgB) + " DMG)!</yellow>");
                                    checkParallelMatchEnd(pm);
                                }
                            }
                        }
                    }
                }

                // Enforce REAL WorldBorder damage every second (Paper per-player virtual borders are visual-only!)
                if (arena != null && !gracePeriodActive && !paused) {
                    double baseBorderDmg = Math.max(0.5, plugin.getConfig().getDouble("world-border.damage-per-second", 2.0));
                    for (UUID fighterId : new ArrayList<>(alive)) {
                        Player fighter = Bukkit.getPlayer(fighterId);
                        if (fighter == null || !fighter.isOnline() || fighter.isDead()) continue;
                        if (!fighter.getWorld().getName().equalsIgnoreCase(arenaManager.sharedWorldName())) continue;
                        Location loc = fighter.getLocation();
                        CombatBorders.Boundary border = borders.of(fighterId);
                        if (border == null) continue;
                        double distOutside = border.distanceOutside(loc.getX(), loc.getZ());
                        if (distOutside > 0.0) {
                            double dmg = baseBorderDmg + Math.min(4.0, distOutside * 0.25);
                            fighter.damage(dmg);
                            fighter.sendActionBar(FormatUtil.mm("<red><bold>⚠ OUTSIDE BORDER! (-"
                                    + String.format(Locale.ROOT, "%.1f", dmg / 2.0) + " ❤/s) Move to center!</bold></red>"));
                        }
                    }
                }

                float aliveRatio = initialFighters > 0 ? (float) alive.size() / initialFighters : 1.0f;
                BossBar.Color barColor = aliveRatio > 0.5f ? BossBar.Color.GREEN : (aliveRatio > 0.25f ? BossBar.Color.YELLOW : BossBar.Color.RED);
                if (eventMode == EventMode.TOURNAMENT && squads.isFfaStyle()) {
                    int bInt = (int) Math.round(currentBorderSize());
                    String borderSeg = bInt > 0 ? " <dark_gray>|</dark_gray> <red>Border " + bInt + "x" + bInt + "</red>" : "";
                    hud.updateBossBar(
                            "<gold><bold>🔥 " + squads.formatLabel().toUpperCase(Locale.ROOT) + " TOURNAMENT</bold></gold> <dark_gray>|</dark_gray> <green>"
                                    + squads.aliveTeamCount() + " Squads</green> <dark_gray>•</dark_gray> <yellow>" + alive.size() + " Alive</yellow>" + borderSeg,
                            aliveRatio, barColor, viewers
                    );
                } else if (eventMode == EventMode.TOURNAMENT && squads.currentMatchup() != null) {
                    TournamentSquadManager.ActiveMatchup m = squads.currentMatchup();
                    int aliveA = 0, aliveB = 0;
                    for (UUID fid : alive) {
                        Integer side = teams.get(fid);
                        if (side != null && side == 1) aliveA++;
                        else if (side != null && side == 2) aliveB++;
                    }
                    String seriesTxt = m.bo3Series() ? " <dark_gray>|</dark_gray> <gold>Bo3 " + m.winsA() + "-" + m.winsB() + "</gold>" : "";
                    TournamentSquadManager.MatchPair next = squads.peekNextMatchup();
                    String nextSeg = next != null
                            ? " <dark_gray>|</dark_gray> <yellow>Next: " + FormatUtil.escape(trimShort(next.teamA().name(), 9))
                            + " vs " + FormatUtil.escape(trimShort(next.teamB().name(), 9)) + "</yellow>" : "";
                    hud.updateBossBar(
                            "<gold><bold>" + squads.formatLabel().toUpperCase(Locale.ROOT) + " " + (m.grandFinal() ? "FINAL" : "R" + m.round())
                                    + "</bold></gold> <dark_gray>|</dark_gray> <red>" + FormatUtil.escape(m.teamA().name()) + " (" + aliveA + ")</red>"
                                    + " <gray>vs</gray> <blue>" + FormatUtil.escape(m.teamB().name()) + " (" + aliveB + ")</blue>" + seriesTxt + nextSeg,
                            1.0f, m.grandFinal() ? BossBar.Color.PURPLE : BossBar.Color.YELLOW, viewers
                    );
                } else if (!activeParallelMatches.isEmpty()) {
                    hud.updateBossBar("<gold>Tournament Round " + squads.currentRound() + "</gold> • "
                            + activeParallelMatches.size() + " matches", 1.0f, BossBar.Color.YELLOW, viewers);
                } else {
                    int bInt = (int) Math.round(currentBorderSize());
                    String borderSeg = bInt > 0 ? " <dark_gray>|</dark_gray> <red>Border " + bInt + "x" + bInt + "</red>" : "";
                    hud.updateBossBar(
                            "<gold><bold>" + FormatUtil.escape(eventMode.displayName()) + "</bold></gold> <dark_gray>|</dark_gray> <green>"
                                    + alive.size() + " Alive</green> <dark_gray>|</dark_gray> <aqua>" + phase.toUpperCase(Locale.ROOT)
                                    + "</aqua>" + borderSeg,
                            aliveRatio, barColor, viewers
                    );
                }

                Component actionBar = FormatUtil.mm("<gold><bold>" + FormatUtil.escape(eventMode.displayName())
                        + "</bold></gold> <dark_gray>|</dark_gray> <yellow>" + alive.size() + " alive</yellow>"
                        + " <dark_gray>|</dark_gray> <green>" + phase.toUpperCase(Locale.ROOT) + "</green>");
                for (UUID id : viewers) {
                    Player viewer = Bukkit.getPlayer(id);
                    if (viewer != null) {
                        // Don't overwrite border-damage alert for fighters outside border
                        CombatBorders.Boundary border = borders.of(id);
                        if (border != null && alive.contains(id)) {
                            Location l = viewer.getLocation();
                            if (border.distanceOutside(l.getX(), l.getZ()) > 0) continue;
                        }
                        viewer.sendActionBar(actionBar);
                    }
                }
            }

            // Refresh flicker-free per-player event sidebar, below-name HP, & branded tablist
            long elapsedSec = eventRunning ? Math.max(0L, (System.currentTimeMillis() - matchStartedAt) / 1000L) : 0L;
            int liveBorderInt = eventRunning ? (int) Math.round(currentBorderSize()) : 0;
            Map<UUID, Integer> teamSnapshot = (eventMode == EventMode.TEAM_WARS || eventMode == EventMode.TOURNAMENT) ? teams : Map.of();
            boolean multiSquadHud = eventMode == EventMode.TOURNAMENT && squads.isFfaStyle() && squads.isTeamMode();
            String displayMode = eventMode == EventMode.TOURNAMENT
                    ? squads.shortFormatLabel() + " Tourney"
                    : eventMode.displayName();
            for (UUID id : viewers) {
                Player viewer = Bukkit.getPlayer(id);
                if (viewer == null || !viewer.isOnline()) continue;
                CombatBorders.Boundary border = borders.of(id);
                List<String> extraLines = buildSidebarExtras(id);
                hud.updateSidebar(
                        viewer,
                        displayMode,
                        border != null ? border.arena.displayName() : arenaLabel,
                        phase,
                        alive.size(),
                        participants.size(),
                        matchKills.getOrDefault(id, 0),
                        data.stats(id),
                        teams.get(id),
                        countdownRemaining,
                        eventOpen,
                        elapsedSec,
                        border != null ? (int) Math.round(border.size()) : liveBorderInt,
                        teamSnapshot,
                        extraLines,
                        multiSquadHud
                );
            }
        }, 20L, 20L);
    }

    private List<String> buildSidebarExtras(UUID playerId) {
        List<String> lines = new ArrayList<>();
        if (eventMode == EventMode.TEAM_WARS && eventRunning) {
            int redAlive = 0, blueAlive = 0;
            for (UUID fid : alive) {
                Integer t = teams.get(fid);
                if (t != null && t == 1) redAlive++;
                else if (t != null && t == 2) blueAlive++;
            }
            lines.add("<gray>▏</gray> <red>Red: <bold>" + redAlive + "</bold></red> <dark_gray>vs</dark_gray> <blue>Blue: <bold>" + blueAlive + "</bold></blue>");
        }
        if (eventMode != EventMode.TOURNAMENT) return lines;
        TournamentSquadManager.TournamentTeam sq = squads.teamOf(playerId);
        if (eventOpen) {
            if (sq != null && squads.isTeamMode()) {
                lines.add("<gray>▏ Squad:</gray> <gold>" + FormatUtil.escape(trimShort(sq.name(), 12))
                        + "</gold> <gray>(" + sq.size() + "/" + squads.teamSize() + ")</gray>");
            }
            lines.add("<gray>▏ Squads:</gray> <green>" + squads.allTeams().size() + "</green> <gray>(" + squads.readyTeamCount() + " full)</gray>");
            if (kitVoteOpen) {
                lines.add("<gray>▏ Kit Vote:</gray> <yellow>" + FormatUtil.formatDuration(kitVoteRemaining) + "</yellow>");
            }
        } else if (eventRunning) {
            if (squads.isFfaStyle()) {
                lines.add("<gray>▏ Squads:</gray> <green><bold>" + squads.aliveTeamCount() + "</bold></green><dark_gray>/</dark_gray><gray>" + squads.allTeams().size() + "</gray>");
                if (sq != null && squads.isTeamMode()) {
                    int myAlive = 0;
                    for (UUID m : sq.members()) if (alive.contains(m)) myAlive++;
                    lines.add("<gray>▏ Yours:</gray> " + (sq.isEliminated() ? "<red><st>" + FormatUtil.escape(trimShort(sq.name(), 11)) + "</st></red>"
                            : "<green>" + FormatUtil.escape(trimShort(sq.name(), 10)) + " (" + myAlive + "/" + sq.size() + ")</green>"));
                }
            } else {
                TournamentSquadManager.ActiveMatchup cur = squads.currentMatchup();
                if (cur != null) {
                    lines.add("<gray>▏</gray> <gold><bold>" + (cur.grandFinal() ? "GRAND FINAL" : "Round " + cur.round()) + "</bold></gold>"
                            + (cur.bo3Series() ? " <yellow>(" + cur.winsA() + "-" + cur.winsB() + ")</yellow>" : ""));
                    lines.add("<gray>▏ Now:</gray> <red>" + FormatUtil.escape(trimShort(cur.teamA().name(), 8))
                            + "</red> <gray>v</gray> <blue>" + FormatUtil.escape(trimShort(cur.teamB().name(), 8)) + "</blue>");
                }
                TournamentSquadManager.MatchPair next = squads.peekNextMatchup();
                if (next != null) {
                    if (squads.isPlayerUpNext(playerId)) {
                        lines.add("<gold><bold>⚡ YOU'RE UP NEXT!</bold></gold>");
                    } else {
                        lines.add("<gray>▏ Next:</gray> <yellow>" + FormatUtil.escape(trimShort(next.teamA().name(), 8))
                                + "</yellow> <gray>v</gray> <yellow>" + FormatUtil.escape(trimShort(next.teamB().name(), 8)) + "</yellow>");
                    }
                }
                if (sq != null && squads.isTeamMode()) {
                    lines.add("<gray>▏ Squad:</gray> " + (sq.isEliminated() ? "<red><st>" : "<green>")
                            + FormatUtil.escape(trimShort(sq.name(), 12)) + (sq.isEliminated() ? "</st></red>" : "</green>"));
                }
            }
        }
        return lines;
    }

    private static String trimShort(String raw, int max) {
        if (raw == null) return "";
        return raw.length() <= max ? raw : raw.substring(0, Math.max(1, max - 1)) + "…";
    }

    // -------------------------------------------------------------------------
    // WorldBorder (True Bounds Center + Dynamic Player-Scaled Shrink + Real Damage!)
    // -------------------------------------------------------------------------

    public double currentBorderSize() {
        return activeBorder == null ? 0 : activeBorder.size();
    }

    private CombatBorders.Boundary createPhaseBorder(Arena arena, String phaseName, int fighterCount, double startSize) {
        double maxArenaDiameter = Math.max(1.0, arena.playableRadius() * 2.0);
        double defaultSize = phaseName.equals("wave1") ? 84.0 : phaseName.equals("wave2") ? 52.0 : 26.0;
        double configuredTarget = plugin.getConfig().getDouble("world-border." + phaseName + ".size", defaultSize);
        double targetSize = Math.min(maxArenaDiameter, configuredTarget);
        if (plugin.getConfig().getBoolean("world-border.dynamic-shrink", true)) {
            targetSize = Math.min(targetSize, EventMode.calculateDynamicBorderSize(Math.max(2, fighterCount), maxArenaDiameter));
        }
        long shrinkSeconds = Math.max(0L, plugin.getConfig().getLong("world-border." + phaseName + ".shrink-seconds", 60L));
        CombatBorders.Boundary border = borders.create(arena, arenaManager.sharedWorldName(), Math.min(startSize, maxArenaDiameter));
        borders.shrink(border, targetSize, shrinkSeconds);
        return border;
    }

    private void applyPhaseBorder(String phaseName) {
        applyPhaseBorder(phaseName, false);
    }

    private void applyPhaseBorder(String phaseName, boolean resetStartSize) {
        Arena arena = arenaManager.get(selectedArena);
        if (arena == null) return;
        double fullDiameter = arena.playableRadius() * 2.0;
        double startSize = (resetStartSize || activeBorder == null) ? fullDiameter : activeBorder.size();
        if (activeBorder != null) {
            borders.stop(activeBorder);
        }
        activeBorder = createPhaseBorder(arena, phaseName, alive.size(), startSize);
        if (paused) {
            borders.setPaused(activeBorder, true);
        }
        for (UUID id : eventViewers()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) borders.show(player, activeBorder);
        }
    }

    private void shrinkBorderForAliveCount(int aliveCount) {
        if (activeBorder == null || aliveCount < 2 || !plugin.getConfig().getBoolean("world-border.dynamic-shrink", true)) return;
        double desired = EventMode.calculateDynamicBorderSize(aliveCount, activeBorder.arena.playableRadius() * 2.0);
        if (desired >= activeBorder.targetSize - 1.5) return;
        long shrinkSec = Math.max(5L, plugin.getConfig().getLong("world-border.dynamic-shrink-seconds", 25L));
        borders.shrink(activeBorder, desired, shrinkSec);
        broadcast("<red>⚠ Border shrinking to <gold><bold>" + (int) Math.round(desired) + "x" + (int) Math.round(desired)
                + "</bold></gold> for <yellow>" + aliveCount + "</yellow> remaining fighters!</red>");
    }

    private void applyCurrentBorderToPlayer(Player fighter) {
        ParallelMatch match = parallelByPlayer.get(fighter.getUniqueId());
        CombatBorders.Boundary border = match == null ? activeBorder : match.border;
        if (border != null) borders.show(fighter, border);
    }

    // -------------------------------------------------------------------------
    // Snapshots, Return Locations, Rules Book, Sounds
    // -------------------------------------------------------------------------

    private boolean isDedicatedServerMode() {
        return plugin.getConfig().getBoolean("dedicated-server-mode", true);
    }

    private Location resolveReturnLocation() {
        return isDedicatedServerMode() ? lobbyLocation() : null;
    }

    private boolean isDestructibleCurrentMatch() {
        if (isDestructibleMode(eventMode)) return true;
        if (selectedKit != null && (selectedKit.equals("build-uhc") || selectedKit.equals("crystal")
                || selectedKit.equals("uhc") || selectedKit.equals("smp"))) {
            return true;
        }
        Arena arena = arenaManager.get(selectedArena);
        String group = arena != null ? arena.modeGroup() : (selectedArena == null ? "" : selectedArena.toLowerCase(Locale.ROOT));
        if (group.startsWith("duel-")) group = group.substring("duel-".length());
        return group.equals("build-uhc") || group.equals("crystal") || group.equals("crystal-ffa")
                || group.equals("uhc") || group.equals("smp");
    }

    private static boolean isDestructibleMode(EventMode mode) {
        return mode == EventMode.BUILD_UHC || mode == EventMode.CRYSTAL || mode == EventMode.CRYSTAL_FFA
                || mode == EventMode.UHC || mode == EventMode.SMP;
    }

    private void snapshotIfNeeded(Player player) {
        removeLobbyHotbarAndBooks(player);
        PlayerSnapshot snapshot = snapshots.computeIfAbsent(player.getUniqueId(), id -> new PlayerSnapshot(player));
        data.persistSnapshot(player.getUniqueId(), snapshot);
    }

    private void restoreAllPlayers() {
        for (Map.Entry<UUID, PlayerSnapshot> entry : new HashMap<>(snapshots).entrySet()) {
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player != null && !player.isDead()) {
                borders.clear(player);
                if (participants.contains(entry.getKey())) clearModifiersOnPlayer(player);
                exitProSpectatorMode(player);
                hud.clearForPlayer(player);
                Location ret = resolveReturnLocation();
                entry.getValue().restore(player, ret);
                snapshots.remove(entry.getKey());
                data.removePersistedSnapshot(entry.getKey());
                if (essentials != null) essentials.restoreAfterCombat(player, ret, arenaManager.sharedWorldName());
            }
        }
    }

    public Location configuredLocation(String key) {
        if (arenaManager.usesFlatWorld()) {
            World world = arenaManager.getOrCreateSharedWorld(null);
            return world == null ? null : arenaManager.sharedHubLocation(world, key);
        }
        String path = "locations." + key;
        if (!plugin.getConfig().contains(path) && key.equals("lobby") && plugin.getConfig().contains("lobby")) {
            path = "lobby";
        }
        String worldName = plugin.getConfig().getString(path + ".world", arenaManager.sharedWorldName());
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            if (worldName.equalsIgnoreCase(arenaManager.sharedWorldName())) {
                world = arenaManager.getOrCreateSharedWorld(null);
            } else {
                world = new WorldCreator(worldName).createWorld();
            }
        }
        if (world == null) return null;
        return new Location(
                world,
                plugin.getConfig().getDouble(path + ".x"),
                plugin.getConfig().getDouble(path + ".y"),
                plugin.getConfig().getDouble(path + ".z"),
                (float) plugin.getConfig().getDouble(path + ".yaw"),
                (float) plugin.getConfig().getDouble(path + ".pitch")
        );
    }

    public Location lobbyLocation() {
        Location loc = configuredLocation("lobby");
        if (loc != null || arenaManager.usesFlatWorld()) return loc;
        return Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0).getSpawnLocation();
    }

    public Location tournamentLobbyLocation() {
        Location loc = configuredLocation("tournament-lobby");
        if (loc != null) return loc;
        return lobbyLocation();
    }

    public boolean isUsingPerArenaWaiting() {
        if (eventMode == EventMode.TOURNAMENT) return false;
        if (!plugin.getConfig().getBoolean("lobby-protection.per-arena-waiting", true)) return false;
        Arena arena = arenaManager.get(selectedArena);
        return arena != null && arenaManager.firstSpawn(arena, "waiting") != null;
    }

    /**
     * Resolves the active event's waiting lobby:
     * - Tournaments ALWAYS gather in the dedicated Grand Esports Tournament Hall (`locations.tournament-lobby`)
     * - Standard events prefer the selected arena's themed waiting skybox, falling back to global Lobby.
     */
    public Location activeWaitingLocation() {
        if (eventMode == EventMode.TOURNAMENT) {
            return tournamentLobbyLocation();
        }
        if (plugin.getConfig().getBoolean("lobby-protection.per-arena-waiting", true)) {
            Arena arena = arenaManager.get(selectedArena);
            if (arena != null) {
                Location arenaWait = arenaManager.firstSpawn(arena, "waiting");
                if (arenaWait != null) return arenaWait;
            }
        }
        return lobbyLocation();
    }

    private void warnBoundary(Player player, String miniMsg) {
        long now = System.currentTimeMillis();
        Long prev = lastBoundaryWarnAt.get(player.getUniqueId());
        if (prev == null || (now - prev) >= 2000L) {
            lastBoundaryWarnAt.put(player.getUniqueId(), now);
            player.sendMessage(FormatUtil.mm(PREFIX + miniMsg));
        }
    }

    public void setNamedLocation(Player player, String key) {
        String path = "locations." + key;
        Location loc = player.getLocation();
        if (!arenaManager.allowsLocationIn(player.getWorld().getName())) {
            player.sendMessage(FormatUtil.mm(PREFIX + "<red>Use /ce tp lobby and stand inside "
                    + FormatUtil.escape(arenaManager.sharedWorldName()) + " to set an event location.</red>"));
            return;
        }
        plugin.getConfig().set(path + ".world", loc.getWorld().getName());
        plugin.getConfig().set(path + ".x", loc.getX());
        plugin.getConfig().set(path + ".y", loc.getY());
        plugin.getConfig().set(path + ".z", loc.getZ());
        plugin.getConfig().set(path + ".yaw", loc.getYaw());
        plugin.getConfig().set(path + ".pitch", loc.getPitch());
        plugin.saveConfig();
        player.sendMessage(FormatUtil.mm(PREFIX + "<green>Saved <yellow>" + key + "</yellow> location.</green>"));
    }

    private void teleportToConfigured(Player player, String key) {
        Location target = configuredLocation(key);
        if (target != null) player.teleport(target);
    }

    private void playCue(Player player, String cue) {
        String raw = plugin.getConfig().getString("sounds." + cue, "");
        Sound sound = FormatUtil.resolveSound(raw);
        if (sound != null) {
            player.playSound(player.getLocation(), sound, 0.7f, 1.0f);
        }
    }

    private void spawnCelebrationFirework(Player player) {
        World world = player.getWorld();
        Firework fw = world.spawn(player.getLocation(), Firework.class);
        var fm = fw.getFireworkMeta();
        fm.addEffect(FireworkEffect.builder()
                .with(FireworkEffect.Type.BALL_LARGE)
                .withColor(Color.ORANGE, Color.AQUA, Color.PURPLE)
                .withFade(Color.WHITE)
                .trail(true)
                .build());
        fm.setPower(1);
        fw.setFireworkMeta(fm);
    }

    private void resetVitals(Player player) {
        AttributeInstance attr = player.getAttribute(Attribute.MAX_HEALTH);
        double maxHp = attr != null ? attr.getValue() : 20.0;
        player.setHealth(maxHp);
        player.setFoodLevel(20);
        player.setSaturation(5.0f);
        player.setFireTicks(0);
    }

    private void giveRulesBook(Player player) {
        if (!plugin.getConfig().getBoolean("rules-book.enabled", true)) return;
        ItemStack book = new ItemStack(Material.WRITTEN_BOOK);
        if (!(book.getItemMeta() instanceof BookMeta meta)) return;
        meta.title(FormatUtil.mm("<gold>Clasher Events Rules</gold>"));
        meta.author(Component.text("Clasher Network"));
        meta.getPersistentDataContainer().set(rulesBookKey, PersistentDataType.BYTE, (byte) 1);

        List<String> rawPages = plugin.getConfig().getStringList("rules-book.pages");
        if (rawPages.isEmpty()) {
            rawPages = List.of(
                    "<gold><bold>CLASHER EVENTS</bold></gold>\n\n<black>Welcome! Read the rules before fighting.</black>",
                    "<gold><bold>RULES</bold></gold>\n\n<black>1. No teaming in solo modes.\n2. No exploits.\n3. Follow staff instructions.</black>"
            );
        }
        List<Component> pages = new ArrayList<>(rawPages.size());
        for (String page : rawPages) pages.add(FormatUtil.parseFlexible(page));
        meta.pages(pages);
        book.setItemMeta(meta);
        // Display-only virtual book! Never placed into player inventory so kits & hotbar slots are 100% untouched!
        player.openBook(book);
        playCue(player, "rules-book");
    }

    private void giveLobbyHotbar(Player player) {
        if (!plugin.getConfig().getBoolean("lobby-protection.give-lobby-hotbar", true)) return;
        if (player.getGameMode() == GameMode.CREATIVE) return;
        removeLobbyHotbarAndBooks(player);
        if (eventMode == EventMode.TOURNAMENT) {
            if (squads.isTeamMode()) {
                player.getInventory().setItem(0, lobbyHotbarItem(Material.TOTEM_OF_UNDYING,
                        "<gold><bold>Manage My Squad</bold></gold> <gray>(Right-Click)</gray>", "squad-manager"));
            } else {
                player.getInventory().setItem(0, lobbyHotbarItem(Material.IRON_SWORD,
                        "<green><bold>Edit Kit Layout</bold></green> <gray>(Right-Click)</gray>", "kit-editor"));
            }
            player.getInventory().setItem(1, lobbyHotbarItem(Material.FILLED_MAP,
                    "<aqua><bold>Live Teams & Bracket</bold></aqua> <gray>(Right-Click)</gray>", "bracket-viewer"));
            player.getInventory().setItem(2, lobbyHotbarItem(Material.IRON_SWORD,
                    "<green><bold>Edit Kit Layout</bold></green> <gray>(Right-Click)</gray>", "kit-editor"));
            player.getInventory().setItem(6, lobbyHotbarItem(Material.BELL,
                    "<yellow><bold>Vote GUI</bold></yellow> <gray>(Right-Click)</gray>", "smart-vote"));
            player.getInventory().setItem(7, lobbyHotbarItem(Material.NETHER_STAR,
                    "<gold><bold>Leaderboards</bold></gold> <gray>(Right-Click)</gray>", "leaderboard"));
            player.getInventory().setItem(8, lobbyHotbarItem(Material.RED_DYE,
                    "<red><bold>Leave Tournament</bold></red> <gray>(Right-Click)</gray>", "leave"));
            syncOperatorAdminTool(player);
            return;
        }
        player.getInventory().setItem(0, lobbyHotbarItem(Material.IRON_SWORD, "<green><bold>Edit Kit Layout</bold></green> <gray>(Right-Click)</gray>", "kit-editor"));
        player.getInventory().setItem(2, lobbyHotbarItem(Material.BELL, "<aqua><bold>Vote Next Mode</bold></aqua> <gray>(Right-Click)</gray>", "smart-vote"));
        player.getInventory().setItem(6, lobbyHotbarItem(Material.NETHER_STAR, "<gold><bold>Leaderboards</bold></gold> <gray>(Right-Click)</gray>", "leaderboard"));
        player.getInventory().setItem(8, lobbyHotbarItem(Material.RED_DYE, "<red><bold>Leave Event</bold></red> <gray>(Right-Click)</gray>", "leave"));
        syncOperatorAdminTool(player);
    }

    private void syncIdleLobbyPlayer(Player player) {
        if (player == null || !player.isOnline()) return;
        UUID id = player.getUniqueId();
        if (isInEventSession(id)
                || (casualDuels != null && casualDuels.isInCasualDuel(id))
                || (warmupFfa != null && warmupFfa.isInFfa(id))) {
            lobbyHudPlayers.remove(id);
            return;
        }

        double radius = plugin.getConfig().getDouble("lobby-protection.radius", 74.0);
        boolean inMainLobby = isWithinHubRadius(player, "lobby", radius);
        boolean inTourneyLobby = !inMainLobby && isWithinHubRadius(player, "tournament-lobby", radius);

        if (!inMainLobby && !inTourneyLobby) {
            boolean wasInLobbyHud = lobbyHudPlayers.remove(id);
            if (wasInLobbyHud && (essentials == null || essentials.shouldPreserveTabOutsideEvents())) {
                hud.clearForPlayer(player);
            }
            return;
        }

        if (isDedicatedServerMode()
                && plugin.getConfig().getBoolean("lobby-protection.give-lobby-hotbar", true)
                && !player.isDead()
                && player.getGameMode() != GameMode.CREATIVE) {
            giveIdleLobbyHotbar(player);
        }

        String statusMini;
        if (eventOpen) {
            statusMini = "<green>Event Open (" + FormatUtil.formatDuration(countdownRemaining) + ")</green>";
        } else if (eventRunning) {
            statusMini = "<red>Live: " + FormatUtil.escape(eventMode.displayName()) + "</red>";
        } else if (modeVoteOpen) {
            statusMini = "<aqua>Mode Vote (" + modeVoteRemaining + "s)</aqua>";
        } else if (casualDuels != null && casualDuels.queuedKitOf(id) != null) {
            statusMini = "<yellow>1v1 Queued</yellow>";
        } else {
            statusMini = "<gray>Idle</gray>";
        }
        int onlineCount = Bukkit.getOnlinePlayers().size();
        int queuedCount = casualDuels != null ? (casualDuels.totalQueuedCount() + casualDuels.activeDuelPlayerCount()) : 0;
        int ffaCount = warmupFfa != null ? warmupFfa.playerCount() : 0;
        long parkourBestMs = data.parkourBestMs(id);

        lobbyHudPlayers.add(id);
        hud.updateLobbySidebar(player, inTourneyLobby, statusMini, onlineCount, queuedCount, ffaCount, parkourBestMs, data.stats(id));
    }

    private void giveIdleLobbyHotbar(Player player) {
        if (player.getGameMode() == GameMode.CREATIVE) return;
        String slot8Action;
        Material slot8Mat;
        String slot8Name;
        if (modeVoteOpen) {
            slot8Action = "smart-vote";
            slot8Mat = Material.BELL;
            slot8Name = "<aqua><bold>Vote Next Mode</bold></aqua> <gray>(Right-Click)</gray>";
        } else if (isWatchable()) {
            slot8Action = "spectate-live";
            slot8Mat = Material.ENDER_EYE;
            slot8Name = "<aqua><bold>Spectate Live Event</bold></aqua> <gray>(Right-Click)</gray>";
        } else if (eventOpen) {
            slot8Action = "join-event";
            slot8Mat = Material.EMERALD;
            slot8Name = "<green><bold>Join Event</bold></green> <gray>(Right-Click)</gray>";
        } else {
            slot8Action = "parkour";
            slot8Mat = Material.FEATHER;
            slot8Name = "<green><bold>Sky Parkour</bold></green> <gray>(Right-Click)</gray>";
        }

        var inv = player.getInventory();
        boolean alreadySynced = "player-hub".equals(lobbyItemAction(inv.getItem(0)))
                && lobbyItemAction(inv.getItem(1)) == null
                && "party-manager".equals(lobbyItemAction(inv.getItem(2)))
                && lobbyItemAction(inv.getItem(3)) == null
                && "leaderboard".equals(lobbyItemAction(inv.getItem(4)))
                && lobbyItemAction(inv.getItem(6)) == null
                && slot8Action.equals(lobbyItemAction(inv.getItem(8)));
        if (alreadySynced) return;

        removeLobbyHotbarAndBooks(player);
        inv.setItem(0, lobbyHotbarItem(Material.NETHER_STAR, "<gold><bold>Player Hub</bold></gold> <gray>(Right-Click)</gray>", "player-hub"));
        inv.setItem(2, lobbyHotbarItem(Material.CAKE, "<light_purple><bold>Party Manager</bold></light_purple> <gray>(Right-Click)</gray>", "party-manager"));
        inv.setItem(4, lobbyHotbarItem(Material.GOLDEN_HELMET, "<gold><bold>Leaderboards</bold></gold> <gray>(Right-Click)</gray>", "leaderboard"));
        inv.setItem(8, lobbyHotbarItem(slot8Mat, slot8Name, slot8Action));
        syncOperatorAdminTool(player);
    }

    private boolean isWithinHubRadius(Player player, String key, double radius) {
        Location anchor = configuredLocation(key);
        if (anchor == null || anchor.getWorld() == null || !player.getWorld().equals(anchor.getWorld())) return false;
        return player.getLocation().distanceSquared(anchor) <= radius * radius;
    }

    private boolean isOperatorOrAdmin(Player player) {
        return player != null && (player.isOp() || player.hasPermission("clasherevents.admin"));
    }

    private boolean isInsideAnyLobbyArea(Player player) {
        if (player == null || !player.isOnline() || player.isDead()) return false;
        UUID id = player.getUniqueId();
        if ((eventRunning && (alive.contains(id) || spectators.contains(id)))
                || (casualDuels != null && casualDuels.isInCasualDuel(id))
                || (warmupFfa != null && warmupFfa.isInFfa(id))) {
            return false;
        }
        if (eventOpen && participants.contains(id)) return true;
        double rad = plugin.getConfig().getDouble("lobby-protection.radius", 74.0) + 10.0;
        double radSq = rad * rad;
        Location loc = player.getLocation();
        for (String key : List.of("lobby", "tournament-lobby", "winner", "winner-crowd")) {
            Location anchor = configuredLocation(key);
            if (anchor != null && anchor.getWorld() != null && player.getWorld().equals(anchor.getWorld())
                    && loc.distanceSquared(anchor) <= radSq) {
                return true;
            }
        }
        return false;
    }

    private ItemStack buildAdminPanelTool() {
        ItemStack wand = new ItemStack(Material.BLAZE_ROD);
        var meta = wand.getItemMeta();
        if (meta != null) {
            meta.displayName(FormatUtil.noItalic(FormatUtil.mm("<gold><bold>⚡ Admin Control Panel</bold></gold> <gray>(Right-Click)</gray>")));
            meta.lore(List.of(
                    FormatUtil.noItalic(FormatUtil.mm("<gray>Right-Click to open the</gray> <yellow>Clasher Events GUI</yellow>")),
                    FormatUtil.noItalic(FormatUtil.mm("<dark_gray>Auto-synced with Operator (OP) status</dark_gray>"))
            ));
            meta.setEnchantmentGlintOverride(true);
            meta.getPersistentDataContainer().set(lobbyItemKey, PersistentDataType.STRING, "admin-panel");
            wand.setItemMeta(meta);
        }
        return wand;
    }

    private void removeAdminPanelTool(Player player) {
        var inv = player.getInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            if ("admin-panel".equals(lobbyItemAction(inv.getItem(i)))) {
                inv.setItem(i, null);
            }
        }
        if ("admin-panel".equals(lobbyItemAction(inv.getItemInOffHand()))) {
            inv.setItemInOffHand(null);
        }
    }

    private boolean hasAdminPanelTool(Player player) {
        var inv = player.getInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            if ("admin-panel".equals(lobbyItemAction(inv.getItem(i)))) return true;
        }
        return "admin-panel".equals(lobbyItemAction(inv.getItemInOffHand()));
    }

    private void syncOperatorAdminTool(Player player) {
        if (player == null || !player.isOnline()) return;
        if (!isOperatorOrAdmin(player)) {
            if (hasAdminPanelTool(player)) removeAdminPanelTool(player);
            return;
        }
        UUID id = player.getUniqueId();
        boolean busyInMatch = (eventRunning && (alive.contains(id) || spectators.contains(id)))
                || (casualDuels != null && casualDuels.isInCasualDuel(id))
                || (warmupFfa != null && warmupFfa.isInFfa(id));
        if (busyInMatch) {
            if (hasAdminPanelTool(player)) removeAdminPanelTool(player);
            return;
        }
        if (isInsideAnyLobbyArea(player) && !hasAdminPanelTool(player)) {
            var inv = player.getInventory();
            int[] preferred = {5, 4, 3, 7, 8, 1, 2, 6, 0};
            for (int slot : preferred) {
                ItemStack existing = inv.getItem(slot);
                if (existing == null || existing.getType().isAir()) {
                    inv.setItem(slot, buildAdminPanelTool());
                    return;
                }
            }
        }
    }

    private ItemStack lobbyHotbarItem(Material mat, String displayMini, String action) {
        ItemStack stack = new ItemStack(mat);
        var meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(FormatUtil.noItalic(FormatUtil.mm(displayMini)));
            meta.getPersistentDataContainer().set(lobbyItemKey, PersistentDataType.STRING, action);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private String lobbyItemAction(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        return item.getItemMeta().getPersistentDataContainer().get(lobbyItemKey, PersistentDataType.STRING);
    }

    private boolean isRulesBook(ItemStack item) {
        if (item == null || item.getType() != Material.WRITTEN_BOOK || !item.hasItemMeta()) return false;
        return item.getItemMeta().getPersistentDataContainer().has(rulesBookKey, PersistentDataType.BYTE);
    }

    private void removeRulesBooks(Player player) {
        removeLobbyHotbarAndBooks(player);
    }

    private void removeLobbyHotbarAndBooks(Player player) {
        for (int slot = 0; slot < player.getInventory().getSize(); slot++) {
            ItemStack item = player.getInventory().getItem(slot);
            if (isRulesBook(item) || lobbyItemAction(item) != null) {
                player.getInventory().setItem(slot, null);
            }
        }
    }

    private boolean isProtectedHubArea(Player player) {
        if (inWaitingLobby(player)) return true;
        UUID id = player.getUniqueId();
        if ((eventRunning && alive.contains(id)) || (casualDuels != null && casualDuels.isInCasualDuel(id))
                || (warmupFfa != null && warmupFfa.isInFfa(id))) {
            return false;
        }
        return isWithinHubRadius(player, "winner", 55.0) || isWithinHubRadius(player, "winner-crowd", 55.0);
    }

    private boolean inWaitingLobby(Player player) {
        UUID id = player.getUniqueId();
        // Active fighters, casual duelists, & warmup FFA players are NEVER in the waiting lobby!
        if ((eventRunning && alive.contains(id)) || (casualDuels != null && casualDuels.isInCasualDuel(id))
                || (warmupFfa != null && warmupFfa.isInFfa(id))) {
            return false;
        }
        if (eventOpen && participants.contains(id) && !alive.contains(id)) {
            return true;
        }
        Location lobby = configuredLocation("lobby");
        if (lobby != null && lobby.getWorld() != null && player.getWorld().equals(lobby.getWorld())) {
            double radius = plugin.getConfig().getDouble("lobby-protection.radius", 74.0);
            if (player.getLocation().distanceSquared(lobby) <= radius * radius) {
                return true;
            }
        }
        Location tourneyLobby = configuredLocation("tournament-lobby");
        if (tourneyLobby != null && tourneyLobby.getWorld() != null && player.getWorld().equals(tourneyLobby.getWorld())) {
            double radius = plugin.getConfig().getDouble("lobby-protection.radius", 74.0);
            if (player.getLocation().distanceSquared(tourneyLobby) <= radius * radius) {
                return true;
            }
        }
        // Also protect the active arena's waiting skybox / custom waiting room
        Arena arena = arenaManager.get(selectedArena);
        if (arena != null) {
            Location arenaWait = arenaManager.firstSpawn(arena, "waiting");
            if (arenaWait != null && arenaWait.getWorld() != null && player.getWorld().equals(arenaWait.getWorld())) {
                if (player.getLocation().distanceSquared(arenaWait) <= 16.0 * 16.0) {
                    return true;
                }
            }
        }
        return false;
    }

    private void broadcast(String bodyMini) {
        Bukkit.broadcast(FormatUtil.mm(PREFIX + bodyMini));
    }

    // -------------------------------------------------------------------------
    // Security Listeners: Command Whitelist & Container Shield
    // -------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCommandPreprocess(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        if (!isInEventSession(player.getUniqueId())) return;
        if (player.hasPermission("clasherevents.admin")) return;
        if (!plugin.getConfig().getBoolean("security.block-disallowed-commands", true)) return;

        List<String> allowed = plugin.getConfig().getStringList("security.allowed-commands-during-event");
        if (!CommandGuard.isCommandAllowed(event.getMessage(), allowed)) {
            event.setCancelled(true);
            player.sendMessage(FormatUtil.mm(PREFIX + "<red>That command is disabled during an event! Use <yellow>/event leave</yellow> first.</red>"));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onContainerOpen(InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        if (!isInEventSession(player.getUniqueId()) || player.hasPermission("clasherevents.admin")) return;
        if (event.getInventory().getHolder() instanceof EventMenuHolder) return;
        if (!plugin.getConfig().getBoolean("security.block-containers-during-event", true)) return;
        if (isBlockedContainer(event.getInventory().getType())) {
            event.setCancelled(true);
            player.sendMessage(FormatUtil.mm(PREFIX + "<red>Containers and Ender Chests are locked during events.</red>"));
        }
    }

    private boolean isBlockedContainer(InventoryType type) {
        if (type == null) return false;
        if (blockedContainers == null) {
            blockedContainers = EnumSet.of(
                    InventoryType.ENDER_CHEST,
                    InventoryType.SHULKER_BOX,
                    InventoryType.CHEST,
                    InventoryType.BARREL,
                    InventoryType.HOPPER,
                    InventoryType.DISPENSER,
                    InventoryType.DROPPER
            );
        }
        return blockedContainers.contains(type);
    }

    // -------------------------------------------------------------------------
    // Built-In Arena Protection + Automatic Block Rollback Listeners
    // -------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onArenaBlockBreakGuard(BlockBreakEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        if (spectators.contains(id)) {
            event.setCancelled(true);
            return;
        }
        boolean activeFighter = eventRunning && alive.contains(id);
        boolean activeCasual = casualDuels != null && casualDuels.isInCasualDuel(id);
        boolean activeFfa = warmupFfa != null && warmupFfa.isInFfa(id);
        if (!activeFighter && !activeCasual && !activeFfa && player.hasPermission("clasherevents.admin")) return;
        if (isProtectedHubArea(player)) {
            event.setCancelled(true);
            return;
        }
        Block b = event.getBlock();
        if (activeFighter) {
            if (!isDestructibleCurrentMatch()) {
                event.setCancelled(true);
                return;
            }
            Arena arena = arenaManager.get(arenaIdForPlayer(id));
            if (arena != null && plugin.getConfig().getBoolean("anti-escape.enabled", true)
                    && !arena.isInsideBuildBounds(b.getX(), b.getY(), b.getZ())) {
                event.setCancelled(true);
                warnBoundary(player, "<red>You cannot break blocks outside the arena perimeter!</red>");
                return;
            }
            if (eventMode == EventMode.CRYSTAL || eventMode == EventMode.CRYSTAL_FFA
                    || "crystal".equals(selectedKit)) {
                event.setDropItems(false);
                event.setExpToDrop(0);
            }
            return;
        }
        if (!activeCasual && !activeFfa && b.getWorld().getName().equalsIgnoreCase(arenaManager.sharedWorldName())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onArenaBlockPlaceGuard(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        if (spectators.contains(id)) {
            event.setCancelled(true);
            return;
        }
        boolean activeFighter = eventRunning && alive.contains(id);
        boolean activeCasual = casualDuels != null && casualDuels.isInCasualDuel(id);
        boolean activeFfa = warmupFfa != null && warmupFfa.isInFfa(id);
        if (!activeFighter && !activeCasual && !activeFfa && player.hasPermission("clasherevents.admin")) return;
        if (isProtectedHubArea(player)) {
            event.setCancelled(true);
            return;
        }
        Block b = event.getBlock();
        if (activeFighter) {
            if (!isDestructibleCurrentMatch()) {
                event.setCancelled(true);
                return;
            }
            Arena arena = arenaManager.get(arenaIdForPlayer(id));
            if (arena != null && plugin.getConfig().getBoolean("anti-escape.enabled", true)
                    && !arena.isInsideBuildBounds(b.getX(), b.getY(), b.getZ())) {
                event.setCancelled(true);
                warnBoundary(player, "<red>You cannot build outside the arena boundary or height limit!</red>");
            }
            return;
        }
        if (!activeCasual && !activeFfa && b.getWorld().getName().equalsIgnoreCase(arenaManager.sharedWorldName())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onArenaBucketEmptyGuard(PlayerBucketEmptyEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        if (spectators.contains(id)) {
            event.setCancelled(true);
            return;
        }
        boolean activeFighter = eventRunning && alive.contains(id);
        boolean activeCasual = casualDuels != null && casualDuels.isInCasualDuel(id);
        boolean activeFfa = warmupFfa != null && warmupFfa.isInFfa(id);
        if (!activeFighter && !activeCasual && !activeFfa && player.hasPermission("clasherevents.admin")) return;
        if (isProtectedHubArea(player)) {
            event.setCancelled(true);
            return;
        }
        Block b = event.getBlock();
        if (activeFighter) {
            if (!isDestructibleCurrentMatch()) {
                event.setCancelled(true);
                return;
            }
            Arena arena = arenaManager.get(arenaIdForPlayer(id));
            if (arena != null && plugin.getConfig().getBoolean("anti-escape.enabled", true)
                    && !arena.isInsideBuildBounds(b.getX(), b.getY(), b.getZ())) {
                event.setCancelled(true);
                warnBoundary(player, "<red>You cannot place liquids outside the arena boundary!</red>");
            }
            return;
        }
        if (!activeCasual && !activeFfa && b.getWorld().getName().equalsIgnoreCase(arenaManager.sharedWorldName())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onArenaBucketFillGuard(PlayerBucketFillEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        if (spectators.contains(id)) {
            event.setCancelled(true);
            return;
        }
        boolean activeFighter = eventRunning && alive.contains(id);
        boolean activeCasual = casualDuels != null && casualDuels.isInCasualDuel(id);
        boolean activeFfa = warmupFfa != null && warmupFfa.isInFfa(id);
        if (!activeFighter && !activeCasual && !activeFfa && player.hasPermission("clasherevents.admin")) return;
        if (isProtectedHubArea(player)) {
            event.setCancelled(true);
            return;
        }
        Block b = event.getBlock();
        if (activeFighter) {
            if (!isDestructibleCurrentMatch()) {
                event.setCancelled(true);
                return;
            }
            Arena arena = arenaManager.get(arenaIdForPlayer(id));
            if (arena != null && plugin.getConfig().getBoolean("anti-escape.enabled", true)
                    && !arena.isInsideBuildBounds(b.getX(), b.getY(), b.getZ())) {
                event.setCancelled(true);
            }
            return;
        }
        if (!activeCasual && !activeFfa && b.getWorld().getName().equalsIgnoreCase(arenaManager.sharedWorldName())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onAntiEscapeTeleport(PlayerTeleportEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        Location to = event.getTo();
        if (to == null) return;

        // EssentialsX /tpa, /warp, /home, /back teleport shield: block non-admins from teleporting into the events world
        // during active events/duels or escaping an active match via Essentials teleport commands!
        if ((event.getCause() == PlayerTeleportEvent.TeleportCause.COMMAND
                || event.getCause() == PlayerTeleportEvent.TeleportCause.PLUGIN)
                && !player.hasPermission("clasherevents.admin")) {
            String eventsWorld = arenaManager.sharedWorldName();
            if (eventRunning && alive.contains(id) && !celebrating && event.getCause() == PlayerTeleportEvent.TeleportCause.COMMAND) {
                event.setCancelled(true);
                warnBoundary(player, "<red>Teleport commands are disabled during combat! Use <yellow>/event leave</yellow>.</red>");
                return;
            }
            if (essentials != null && essentials.shouldBlockCommandTpIntoEventsWorld()
                    && event.getCause() == PlayerTeleportEvent.TeleportCause.COMMAND
                    && to.getWorld() != null && to.getWorld().getName().equalsIgnoreCase(eventsWorld)
                    && !isInEventSession(id)
                    && (casualDuels == null || !casualDuels.isInCasualDuel(id))
                    && (warmupFfa == null || !warmupFfa.isInFfa(id))) {
                Arena targetArena = findActiveEventArenaContaining(to);
                if (targetArena != null || (eventRunning && !celebrating)) {
                    event.setCancelled(true);
                    warnBoundary(player, "<red>You cannot teleport into an active Clasher Events arena! Use <yellow>/event spectate</yellow>.</red>");
                    return;
                }
            }
        }

        if (!plugin.getConfig().getBoolean("anti-escape.enabled", true)) return;
        if (!GUARDED_TP_CAUSES.contains(event.getCause())) return;
        if (!isInEventSession(id)) return;

        // 1. Waiting players cannot pearl/chorus/portal out of the waiting skybox or lobby!
        if (eventOpen && !alive.contains(id)) {
            event.setCancelled(true);
            warnBoundary(player, "<red>You cannot teleport out of the waiting lobby!</red>");
            return;
        }

        Arena arena = arenaManager.get(arenaIdForPlayer(id));
        if (arena == null) return;
        String arenaWorld = arenaManager.sharedWorldName();

        // 2. Active fighters cannot pearl during No-Pearls modifier, grace freeze, OR outside arena bounds!
        if (eventRunning && alive.contains(id)) {
            if (event.getCause() == PlayerTeleportEvent.TeleportCause.ENDER_PEARL && hasModifier(EventModifier.NO_PEARLS)) {
                event.setCancelled(true);
                warnBoundary(player, "<red>Ender Pearls are disabled by the No-Pearls Event Modifier!</red>");
                return;
            }
            if (gracePeriodActive) {
                event.setCancelled(true);
                warnBoundary(player, "<yellow>Wait for the grace countdown before pearling!</yellow>");
                return;
            }
            boolean sameWorld = to.getWorld() != null && to.getWorld().getName().equalsIgnoreCase(arenaWorld);
            if (!sameWorld || !arena.isInsideCombatBounds(to.getX(), to.getY(), to.getZ())) {
                event.setCancelled(true);
                warnBoundary(player, "<red>You cannot teleport outside the arena!</red>");
            }
            return;
        }

        // 3. Eliminated spectators cannot spectator-TP out of the active arena region (or Winner Podium while celebrating)!
        if (eventRunning && isSpectator(id)) {
            if (celebrating && !isPodiumHonoree(id) && podiumCrowdLoc != null) {
                if (!insideWinnerPodiumArea(to)) {
                    event.setCancelled(true);
                    warnBoundary(player, "<yellow>Stay inside the Winner Podium hall while spectating!</yellow>");
                }
            } else if (!insideSpectatorArea(to, arena)) {
                event.setCancelled(true);
                warnBoundary(player, "<yellow>Stay inside the active arena while spectating!</yellow>");
            } else if (event.getCause() == PlayerTeleportEvent.TeleportCause.SPECTATE && !activeParallelMatches.isEmpty()) {
                syncParallelSpectatorBorder(player, to);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTrackPlace(BlockPlaceEvent event) {
        Block b = event.getBlock();
        var pos = new ArenaBlockTracker.BlockPos(b.getX(), b.getY(), b.getZ());
        var dataBefore = event.getBlockReplacedState().getBlockData();
        if (blockTracker.isTracking()) blockTracker.recordBeforeChange(pos, dataBefore);
        ParallelMatch pm = parallelByPlayer.get(event.getPlayer().getUniqueId());
        if (pm != null && pm.tracker.isTracking()) pm.tracker.recordBeforeChange(pos, dataBefore);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTrackBreak(BlockBreakEvent event) {
        if (blockTracker.isTracking()) blockTracker.recordBeforeChange(event.getBlock());
        ParallelMatch pm = parallelByPlayer.get(event.getPlayer().getUniqueId());
        if (pm != null && pm.tracker.isTracking()) pm.tracker.recordBeforeChange(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTrackLiquidFlow(BlockFromToEvent event) {
        if (blockTracker.isTracking()) blockTracker.recordBeforeChange(event.getToBlock());
        for (ParallelMatch pm : activeParallelMatches) if (pm.tracker.isTracking()) pm.tracker.recordBeforeChange(event.getToBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTrackIgnite(BlockIgniteEvent event) {
        if (blockTracker.isTracking()) blockTracker.recordBeforeChange(event.getBlock());
        for (ParallelMatch pm : activeParallelMatches) if (pm.tracker.isTracking()) pm.tracker.recordBeforeChange(event.getBlock());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEventEntityExplodeGuard(EntityExplodeEvent event) {
        if (!eventRunning || event.getLocation().getWorld() == null) return;
        if (!event.getLocation().getWorld().getName().equalsIgnoreCase(arenaManager.sharedWorldName())) return;
        Arena target = findActiveEventArenaContaining(event.getLocation());
        if (target == null) return;
        if (!isDestructibleCurrentMatch()) {
            event.blockList().clear();
            return;
        }
        event.blockList().removeIf(b -> !target.isInsideBuildBounds(b.getX(), b.getY(), b.getZ()));
        event.setYield(0.0f);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEventBlockExplodeGuard(BlockExplodeEvent event) {
        if (!eventRunning) return;
        Block src = event.getBlock();
        if (!src.getWorld().getName().equalsIgnoreCase(arenaManager.sharedWorldName())) return;
        Arena target = findActiveEventArenaContaining(src.getLocation());
        if (target == null) return;
        if (!isDestructibleCurrentMatch()) {
            event.blockList().clear();
            return;
        }
        event.blockList().removeIf(b -> !target.isInsideBuildBounds(b.getX(), b.getY(), b.getZ()));
        event.setYield(0.0f);
    }

    private Arena findActiveEventArenaContaining(Location loc) {
        int bx = loc.getBlockX(), by = loc.getBlockY(), bz = loc.getBlockZ();
        Arena main = arenaManager.get(selectedArena);
        if (main != null && main.contains(bx, by, bz)) return main;
        for (ParallelMatch pm : activeParallelMatches) {
            Arena pa = arenaManager.get(pm.arenaId);
            if (pa != null && pa.contains(bx, by, bz)) return pa;
        }
        return null;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTrackEntityExplode(EntityExplodeEvent event) {
        if (blockTracker.isTracking()) for (Block b : event.blockList()) blockTracker.recordBeforeChange(b);
        for (ParallelMatch pm : activeParallelMatches) {
            if (pm.tracker.isTracking()) for (Block b : event.blockList()) pm.tracker.recordBeforeChange(b);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTrackBlockExplode(BlockExplodeEvent event) {
        if (blockTracker.isTracking()) for (Block b : event.blockList()) blockTracker.recordBeforeChange(b);
        for (ParallelMatch pm : activeParallelMatches) {
            if (pm.tracker.isTracking()) for (Block b : event.blockList()) pm.tracker.recordBeforeChange(b);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTrackBucketEmpty(PlayerBucketEmptyEvent event) {
        if (blockTracker.isTracking()) blockTracker.recordBeforeChange(event.getBlock());
        ParallelMatch pm = parallelByPlayer.get(event.getPlayer().getUniqueId());
        if (pm != null && pm.tracker.isTracking()) pm.tracker.recordBeforeChange(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTrackBucketFill(PlayerBucketFillEvent event) {
        if (blockTracker.isTracking()) blockTracker.recordBeforeChange(event.getBlock());
        ParallelMatch pm = parallelByPlayer.get(event.getPlayer().getUniqueId());
        if (pm != null && pm.tracker.isTracking()) pm.tracker.recordBeforeChange(event.getBlock());
    }

    // -------------------------------------------------------------------------
    // Combat, Spectator Chat, Lobby Protection, Death/Respawn, Join/Quit
    // -------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGH)
    public void onSpectatorChat(AsyncChatEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        String text = PlainTextComponentSerializer.plainText().serialize(event.message());
        boolean teamChatAllowed = (eventRunning && eventMode == EventMode.TEAM_WARS && alive.contains(id))
                || ((eventOpen || eventRunning) && eventMode == EventMode.TOURNAMENT && participants.contains(id) && squads.isTeamMode());
        if (teamChatAllowed && text.startsWith("@") && text.length() > 1) {
            event.setCancelled(true);
            String clean = text.substring(1).trim();
            Bukkit.getScheduler().runTask(plugin, () -> sendTeamChat(event.getPlayer(), clean));
            return;
        }
        if (!spectators.contains(id)) return;
        event.setCancelled(true);
        String name = event.getPlayer().getName();
        Component formatted = FormatUtil.mm("<dark_gray>[SPECTATOR]</dark_gray> <gray>"
                + FormatUtil.escape(name) + "</gray><dark_gray>:</dark_gray> <white>" + FormatUtil.escape(text) + "</white>");
        Bukkit.getScheduler().runTask(plugin, () -> {
            for (UUID specId : spectators) {
                Player target = Bukkit.getPlayer(specId);
                if (target != null) target.sendMessage(formatted);
            }
        });
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTeamFriendlyFire(EntityDamageByEntityEvent event) {
        if (!eventRunning) return;
        Player attacker = combatAttribution.resolveAttacker(event.getDamager());
        if (attacker != null && spectators.contains(attacker.getUniqueId())) {
            event.setCancelled(true);
            return;
        }
        if (!(event.getEntity() instanceof Player victim)) return;
        if (spectators.contains(victim.getUniqueId())) {
            event.setCancelled(true);
            return;
        }
        if (!alive.contains(victim.getUniqueId())) return;
        if (celebrating || gracePeriodActive || paused) {
            event.setCancelled(true);
            return;
        }
        if (attacker == null || !alive.contains(attacker.getUniqueId())) return;

        // Allow self-damage (e.g., own crystal/TNT/pearl) without overwriting opponent kill credit or inflating stats!
        if (attacker.getUniqueId().equals(victim.getUniqueId())) {
            long now = System.currentTimeMillis();
            lastMovementAt.put(victim.getUniqueId(), now);
            afkWarned.remove(victim.getUniqueId());
            return;
        }

        Integer teamA = teams.get(attacker.getUniqueId());
        Integer teamV = teams.get(victim.getUniqueId());
        if (teamA != null && teamA.equals(teamV)) {
            event.setCancelled(true);
            return;
        }

        // Event Modifiers: One-Hit Bow & Vampire Lifesteal!
        if (hasModifier(EventModifier.ONE_HIT_BOW)
                && event.getDamager() instanceof org.bukkit.entity.AbstractArrow
                && !(event.getDamager() instanceof org.bukkit.entity.Trident)) {
            event.setDamage(100.0);
        }
        if (hasModifier(EventModifier.VAMPIRE) && event.getDamager() instanceof Player) {
            AttributeInstance aMax = attacker.getAttribute(Attribute.MAX_HEALTH);
            double cap = aMax != null ? aMax.getValue() : 20.0;
            attacker.setHealth(Math.min(cap, attacker.getHealth() + Math.max(0.5, event.getFinalDamage() * 0.25)));
        }

        lastDamager.put(victim.getUniqueId(), attacker.getUniqueId());
        matchDamageDealt.merge(attacker.getUniqueId(), event.getFinalDamage(), Double::sum);
        tournamentMatchDamage.merge(attacker.getUniqueId(), event.getFinalDamage(), Double::sum);
        ParallelMatch pm = parallelByPlayer.get(attacker.getUniqueId());
        if (pm != null && !pm.finished) {
            pm.matchDamage.merge(attacker.getUniqueId(), event.getFinalDamage(), Double::sum);
        }
        lastHotFightLocation = victim.getLocation().clone();
        long now = System.currentTimeMillis();
        lastCombatAt.put(victim.getUniqueId(), now);
        lastMovementAt.put(attacker.getUniqueId(), now);
        lastMovementAt.put(victim.getUniqueId(), now);
        afkWarned.remove(victim.getUniqueId());
        afkWarned.remove(attacker.getUniqueId());

        if (!event.isCancelled()) {
            AttributeInstance maxAttr = victim.getAttribute(Attribute.MAX_HEALTH);
            double maxHp = maxAttr != null ? maxAttr.getValue() : 20.0;
            double remaining = Math.max(0.0, victim.getHealth() - event.getFinalDamage());
            hud.sendHitHealth(attacker, victim, remaining, maxHp);
        }
    }

    @EventHandler
    public void onFighterMove(PlayerMoveEvent event) {
        if (!event.hasChangedPosition()) return;
        Location to = event.getTo();
        if (to == null) return;
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        boolean antiEscape = plugin.getConfig().getBoolean("anti-escape.enabled", true);

        // 1. Waiting player hard leash (keeps waiting players safely inside their arena skybox or Sky Citadel Lobby!)
        if (eventOpen && participants.contains(id) && !alive.contains(id) && antiEscape) {
            Location waitLoc = activeWaitingLocation();
            if (waitLoc != null && waitLoc.getWorld() != null) {
                boolean perArena = isUsingPerArenaWaiting();
                double maxHoriz = perArena ? 24.0 : 68.0;
                double minY = perArena ? waitLoc.getY() - 5.0 : waitLoc.getY() - 12.0;
                double maxY = perArena ? waitLoc.getY() + 16.0 : waitLoc.getY() + 52.0;
                boolean wrongWorld = !player.getWorld().equals(waitLoc.getWorld());
                double dx = to.getX() - waitLoc.getX();
                double dz = to.getZ() - waitLoc.getZ();
                if (wrongWorld || (dx * dx + dz * dz) > maxHoriz * maxHoriz || to.getY() < minY || to.getY() > maxY) {
                    player.setFallDistance(0f);
                    player.teleport(waitLoc);
                    warnBoundary(player, "<gray>Returned you to the Event Waiting Lobby!</gray>");
                    return;
                }
            }
        }

        // 2. Catch void falls around the floating Spawn Lobby / Parkour + handle Jump-Pads & Sequential Sky-Parkour!
        if (!alive.contains(id) && !isSpectator(id)) {
            boolean inSharedWorld = player.getWorld().getName().equalsIgnoreCase(arenaManager.sharedWorldName());
            if (inSharedWorld) {
                checkLobbyJumpPadTrigger(player, to);
            }
            Location lobby = configuredLocation("lobby");
            if (lobby != null && lobby.getWorld() != null && player.getWorld().equals(lobby.getWorld())) {
                double dx = to.getX() - lobby.getX();
                double dz = to.getZ() - lobby.getZ();
                if (plugin.getConfig().getBoolean("lobby-protection.catch-void-fall", true)
                        && (dx * dx + dz * dz) <= 74.0 * 74.0 && to.getY() < lobby.getY() - 12.0) {
                    player.setFallDistance(0f);
                    if (parkourStartedAt.containsKey(id)) {
                        int cp = parkourCheckpoint.getOrDefault(id, 0);
                        Location cpLoc = parkourCheckpointLocation(player.getWorld(), cp, lobby);
                        player.teleport(cpLoc);
                        if (cp > 0) {
                            player.sendMessage(FormatUtil.mm(PREFIX + "<yellow>↩ Returned to Checkpoint " + cp + "/3 (timer still running)!</yellow>"));
                        } else {
                            player.sendMessage(FormatUtil.mm(PREFIX + "<yellow>↩ Returned to Lobby Spawn (parkour timer still running)!</yellow>"));
                        }
                    } else {
                        player.teleport(lobby);
                        player.sendMessage(FormatUtil.mm(PREFIX + "<gray>Caught your fall — back at the Event Spawn Lobby!</gray>"));
                    }
                    return;
                }
                if (plugin.getConfig().getBoolean("lobby-protection.parkour-timer", true) && inSharedWorld) {
                    checkLobbyParkourTrigger(player, to);
                }
            }
            // Catch void falls around the floating Grand Tournament Hall too!
            Location tLobby = configuredLocation("tournament-lobby");
            if (tLobby != null && tLobby.getWorld() != null && player.getWorld().equals(tLobby.getWorld())
                    && plugin.getConfig().getBoolean("lobby-protection.catch-void-fall", true)) {
                double tdx = to.getX() - tLobby.getX();
                double tdz = to.getZ() - tLobby.getZ();
                if ((tdx * tdx + tdz * tdz) <= 74.0 * 74.0 && to.getY() < tLobby.getY() - 12.0) {
                    player.setFallDistance(0f);
                    player.teleport(tLobby);
                    player.sendMessage(FormatUtil.mm(PREFIX + "<gray>Caught your fall — back inside the Grand Tournament Hall!</gray>"));
                    return;
                }
            }
            // Catch void falls around the floating Royal Champions Winner Podium too!
            Location wCrowd = configuredLocation("winner-crowd");
            if (wCrowd != null && wCrowd.getWorld() != null && player.getWorld().equals(wCrowd.getWorld())
                    && plugin.getConfig().getBoolean("lobby-protection.catch-void-fall", true)) {
                double wdx = to.getX() - ArenaManager.WINNER_ORIGIN_X;
                double wdz = to.getZ() - ArenaManager.WINNER_ORIGIN_Z;
                if ((wdx * wdx + wdz * wdz) <= 60.0 * 60.0 && to.getY() < ArenaManager.WINNER_ORIGIN_Y - 12.0) {
                    player.setFallDistance(0f);
                    player.teleport(wCrowd);
                    player.sendMessage(FormatUtil.mm(PREFIX + "<gray>Caught your fall — back at the Champions Winner Hall!</gray>"));
                    return;
                }
            }
        }

        // 3. Spectator leash — prevents eliminated spectators from flying away to other arenas or into the void!
        if (isWatchable() && isSpectator(id) && antiEscape) {
            Arena arena = arenaManager.get(arenaIdForPlayer(id));
            if (arena == null) arena = arenaManager.get(selectedArena);
            if (arena != null) {
                if (!insideSpectatorArea(to, arena)) {
                    Location aud = arenaManager.firstSpawn(arena, "audience");
                    if (aud == null) aud = arenaManager.firstSpawn(arena, "wave1");
                    if (aud != null) {
                        player.setFallDistance(0f);
                        player.teleport(aud);
                        warnBoundary(player, "<yellow>Stay near the active arena while spectating!</yellow>");
                        return;
                    }
                }
            }
            // Keep Adventure-flight Pro Spectators clear of active fighters' 3-block combat bubble so blocks/arrows never collide!
            if (player.getGameMode() != GameMode.SPECTATOR) {
                for (UUID fid : alive) {
                    Player fighter = Bukkit.getPlayer(fid);
                    if (fighter != null && fighter.isOnline() && fighter.getWorld().equals(player.getWorld())
                            && to.distanceSquared(fighter.getLocation()) < 9.0) {
                        event.setTo(to.clone().add(0.0, 2.5, 0.0));
                        return;
                    }
                }
            }
        } else if (celebrating && isSpectator(id) && !isPodiumHonoree(id) && antiEscape) {
            if (podiumCrowdLoc != null) {
                if (!insideWinnerPodiumArea(to)) {
                    player.setFallDistance(0f);
                    player.teleport(podiumCrowdLoc);
                    warnBoundary(player, "<yellow>Stay inside the Winner Podium hall while spectating!</yellow>");
                    return;
                }
            } else {
                Arena arena = arenaManager.get(arenaIdForPlayer(id));
                if (arena == null) arena = arenaManager.get(selectedArena);
                if (arena != null && !insideSpectatorArea(to, arena)) {
                    Location aud = arenaManager.firstSpawn(arena, "audience");
                    if (aud == null) aud = arenaManager.firstSpawn(arena, "wave1");
                    if (aud != null) {
                        player.setFallDistance(0f);
                        player.teleport(aud);
                        warnBoundary(player, "<yellow>Stay near the active arena while spectating!</yellow>");
                        return;
                    }
                }
            }
        }

        if (!eventRunning || !alive.contains(id)) return;

        // 4. Active fighter HARD arena containment — zero escape over walls, above height limit, or into void!
        if (antiEscape && !celebrating) {
            Arena arena = arenaManager.get(arenaIdForPlayer(id));
            if (arena != null) {
                boolean sameWorld = player.getWorld().getName().equalsIgnoreCase(arenaManager.sharedWorldName());
                if (!sameWorld || to.getY() < arena.pasteY() - 1.0) {
                    List<Location> pts = arenaManager.spawns(arena, phase.equals("final") ? "final" : "wave1");
                    if (!pts.isEmpty()) {
                        player.setFallDistance(0f);
                        player.teleport(pts.get(random.nextInt(pts.size())));
                        warnBoundary(player, "<red>Arena boundary enforced — returned inside the arena!</red>");
                        return;
                    }
                } else if (!arena.isInsideCombatBounds(to.getX(), to.getY(), to.getZ())) {
                    double dx = to.getX() - arena.centerX();
                    double dz = to.getZ() - arena.centerZ();
                    double dist = Math.hypot(dx, dz);
                    double maxR = Math.max(8.0, arena.playableRadius() - 0.75);
                    double clampedX = to.getX();
                    double clampedZ = to.getZ();
                    if (dist > maxR && dist > 0.001) {
                        clampedX = arena.centerX() + (dx / dist) * maxR;
                        clampedZ = arena.centerZ() + (dz / dist) * maxR;
                    }
                    double clampedY = Math.max(arena.pasteY() + 1.0, Math.min(to.getY(), arena.combatMaxY() - 0.5));
                    Location pullBack = new Location(to.getWorld(), clampedX, clampedY, clampedZ, to.getYaw(), to.getPitch());
                    event.setTo(pullBack);
                    warnBoundary(player, "<red>You have reached the arena boundary!</red>");
                    return;
                }
            }
        }

        if (event.getFrom().getBlockX() == to.getBlockX()
                && event.getFrom().getBlockY() == to.getBlockY()
                && event.getFrom().getBlockZ() == to.getBlockZ()) {
            return;
        }
        lastMovementAt.put(id, System.currentTimeMillis());
    }

    public static final Vector MAIN_JUMPPAD_PARKOUR_VEL = new Vector(0.95, 0.65, -0.75);
    public static final Vector MAIN_JUMPPAD_OVERLOOK_VEL = new Vector(0.0, 1.05, 1.05);
    public static final Vector MAIN_JUMPPAD_WEST_VEL = new Vector(-0.85, 0.55, 0.0);
    public static final Vector MAIN_JUMPPAD_EAST_VEL = new Vector(0.85, 0.55, 0.0);
    public static final Vector TOURNEY_JUMPPAD_WEST_VEL = new Vector(-1.65, 1.28, 0.0);
    public static final Vector TOURNEY_JUMPPAD_EAST_VEL = new Vector(1.65, 1.28, 0.0);

    public static Vector jumpPadVelocity(boolean tournamentLobby, int relX, int relZ) {
        if (tournamentLobby) {
            if (relX == -32 && relZ == 0) return TOURNEY_JUMPPAD_WEST_VEL.clone();
            if (relX == 32 && relZ == 0) return TOURNEY_JUMPPAD_EAST_VEL.clone();
            return null;
        }
        if (relX == 14 && relZ == -12) return MAIN_JUMPPAD_PARKOUR_VEL.clone();
        if (relX == 0 && relZ == 24) return MAIN_JUMPPAD_OVERLOOK_VEL.clone();
        if (relX == -15 && relZ == 0) return MAIN_JUMPPAD_WEST_VEL.clone();
        if (relX == 15 && relZ == 0) return MAIN_JUMPPAD_EAST_VEL.clone();
        return null;
    }

    private void checkLobbyJumpPadTrigger(Player player, Location to) {
        if (player.isDead() || to.getWorld() == null) return;
        UUID id = player.getUniqueId();
        long now = System.currentTimeMillis();
        Long last = jumpPadCooldown.get(id);
        if (last != null && (now - last) < 1500L) return;

        int bx = to.getBlockX();
        int by = to.getBlockY();
        int bz = to.getBlockZ();
        World w = to.getWorld();
        Vector launch = null;
        int padY = 0;

        int lx = ArenaManager.LOBBY_ORIGIN_X, ly = ArenaManager.LOBBY_ORIGIN_Y, lz = ArenaManager.LOBBY_ORIGIN_Z;
        int tx = ArenaManager.TOURNAMENT_LOBBY_ORIGIN_X, ty = ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Y, tz = ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Z;

        if (by >= ly + 2 && by <= ly + 3) {
            launch = jumpPadVelocity(false, bx - lx, bz - lz);
            if (launch != null) padY = ly + 2;
        }
        if (launch == null && by >= ty + 2 && by <= ty + 3) {
            launch = jumpPadVelocity(true, bx - tx, bz - tz);
            if (launch != null) padY = ty + 2;
        }
        if (launch == null) return;
        if (w.getBlockAt(bx, padY, bz).getType() != Material.LIGHT_WEIGHTED_PRESSURE_PLATE
                || w.getBlockAt(bx, padY - 1, bz).getType() != Material.EMERALD_BLOCK) {
            return;
        }

        jumpPadCooldown.put(id, now);
        jumpPadFallImmuneUntil.put(id, now + 4000L);
        player.setFallDistance(0f);
        player.setVelocity(launch);
        w.playSound(player.getLocation(), Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 0.85f, 1.15f);
        w.spawnParticle(Particle.CLOUD, player.getLocation().add(0.0, 0.2, 0.0), 18, 0.35, 0.15, 0.35, 0.04);
    }

    private Location parkourCheckpointLocation(World world, int cp, Location fallbackLobby) {
        int lx = ArenaManager.LOBBY_ORIGIN_X, ly = ArenaManager.LOBBY_ORIGIN_Y, lz = ArenaManager.LOBBY_ORIGIN_Z;
        return switch (cp) {
            case 1 -> new Location(world, lx + 48.5, ly + 10.0, lz + 12.5, 90.0f, 0.0f);
            case 2 -> new Location(world, lx - 1.5, ly + 14.0, lz + 48.5, 135.0f, 0.0f);
            case 3 -> new Location(world, lx - 41.5, ly + 18.0, lz - 19.5, -135.0f, 0.0f);
            default -> fallbackLobby;
        };
    }

    public void handleParkourCommand(Player player, boolean restart) {
        UUID id = player.getUniqueId();
        if (player.isDead()) {
            player.sendMessage(FormatUtil.mm(PREFIX + "<red>You cannot enter Sky Parkour while dead! Respawn first.</red>"));
            return;
        }
        if (alive.contains(id) || isSpectator(id)
                || (eventOpen && participants.contains(id) && (eventMode == EventMode.TOURNAMENT || isUsingPerArenaWaiting()))
                || (casualDuels != null && casualDuels.isInCasualDuel(id))
                || (warmupFfa != null && warmupFfa.isInFfa(id))) {
            player.sendMessage(FormatUtil.mm(PREFIX + "<red>Leave your current match or duel before starting Sky Parkour!</red>"));
            return;
        }
        arenaManager.ensureLobbyReady(() -> {
            if (!player.isOnline() || player.isDead() || alive.contains(id) || isSpectator(id)) return;
            World w = arenaManager.getOrCreateSharedWorld(player);
            if (w == null) return;
            Location startLoc = new Location(w,
                    ArenaManager.LOBBY_ORIGIN_X + 22.5,
                    ArenaManager.LOBBY_ORIGIN_Y + 3.0,
                    ArenaManager.LOBBY_ORIGIN_Z - 18.5,
                    -135.0f, 0.0f);
            player.setFallDistance(0f);
            player.teleport(startLoc);
            if (restart || !parkourStartedAt.containsKey(id)) {
                parkourStartedAt.put(id, System.currentTimeMillis());
                parkourCheckpoint.put(id, 0);
            }
            playCue(player, "join");
            player.sendMessage(FormatUtil.mm(PREFIX + "<green><bold>🏃 SKY PARKOUR" + (restart ? " RESTARTED" : "") + "!</bold></green> <gray>Hit Checkpoints 1 → 2 → 3 and reach the Golden Crown Tower!</gray>"));
        });
    }

    private void checkLobbyParkourTrigger(Player player, Location to) {
        UUID id = player.getUniqueId();
        int relX = to.getBlockX() - ArenaManager.LOBBY_ORIGIN_X;
        int relY = to.getBlockY() - ArenaManager.LOBBY_ORIGIN_Y;
        int relZ = to.getBlockZ() - ArenaManager.LOBBY_ORIGIN_Z;

        // Start Gold Pad: dx in 20..24, dz in -20..-17, dy=2 (stand dy=3)
        if (relX >= 20 && relX <= 24 && relZ >= -20 && relZ <= -17 && relY >= 2 && relY <= 4) {
            if (!parkourStartedAt.containsKey(id)) {
                parkourStartedAt.put(id, System.currentTimeMillis());
                parkourCheckpoint.put(id, 0);
                playCue(player, "join");
                player.sendMessage(FormatUtil.mm(PREFIX + "<green><bold>🏃 SKY PARKOUR STARTED!</bold></green> <gray>Hit Checkpoints 1 → 2 → 3 and reach the Golden Crown Tower!</gray>"));
            }
            return;
        }

        Long started = parkourStartedAt.get(id);
        if (started == null) return;
        int cp = parkourCheckpoint.getOrDefault(id, 0);

        // Checkpoint 1: dx in 46..50, dz in 10..14, dy=9 (diamond_block pad, stand dy=10)
        if (relX >= 46 && relX <= 50 && relZ >= 10 && relZ <= 14 && relY >= 9 && relY <= 11) {
            if (cp == 0) {
                parkourCheckpoint.put(id, 1);
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.8f, 1.2f);
                player.sendMessage(FormatUtil.mm(PREFIX + "<aqua><bold>✔ CHECKPOINT 1/3 REACHED!</bold></aqua> <gray>Next: Emerald Pad South!</gray>"));
            }
            return;
        }

        // Checkpoint 2: dx in -4..0, dz in 46..50, dy=13 (emerald_block pad, stand dy=14)
        if (relX >= -4 && relX <= 0 && relZ >= 46 && relZ <= 50 && relY >= 13 && relY <= 15) {
            if (cp == 1) {
                parkourCheckpoint.put(id, 2);
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.8f, 1.4f);
                player.sendMessage(FormatUtil.mm(PREFIX + "<green><bold>✔ CHECKPOINT 2/3 REACHED!</bold></green> <gray>Next: Amethyst Pad West!</gray>"));
            } else if (cp < 1) {
                warnBoundary(player, "<yellow>Reach Checkpoint 1 (Diamond Pad) first!</yellow>");
            }
            return;
        }

        // Checkpoint 3: dx in -44..-40, dz in -22..-18, dy=17 (amethyst_block pad, stand dy=18)
        if (relX >= -44 && relX <= -40 && relZ >= -22 && relZ <= -18 && relY >= 17 && relY <= 19) {
            if (cp == 2) {
                parkourCheckpoint.put(id, 3);
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.8f, 1.6f);
                player.sendMessage(FormatUtil.mm(PREFIX + "<light_purple><bold>✔ CHECKPOINT 3/3 REACHED!</bold></light_purple> <gray>Head for the Golden Crown Tower!</gray>"));
            } else if (cp < 2) {
                warnBoundary(player, "<yellow>Hit Checkpoints 1 → 2 in order first!</yellow>");
            }
            return;
        }

        // Finish Crown Tower: dx in 22..26, dz in -40..-36, dy=19 (stand dy=20)
        if (relX >= 22 && relX <= 26 && relZ >= -40 && relZ <= -36 && relY >= 19 && relY <= 22) {
            if (cp < 3) {
                warnBoundary(player, "<yellow>Hit Checkpoints 1 → 2 → 3 in order before finishing!</yellow>");
                return;
            }
            parkourStartedAt.remove(id);
            parkourCheckpoint.remove(id);
            long elapsed = System.currentTimeMillis() - started;
            DataStore.ParkourResult res = data.recordParkourTime(id, player.getName(), elapsed);
            playCue(player, "winner");
            spawnCelebrationFirework(player);
            player.sendMessage(FormatUtil.mm(PREFIX + "<gold><bold>🏆 PARKOUR COMPLETE!</bold></gold> <yellow>Time:</yellow> <green><bold>"
                    + DataStore.formatParkourTime(elapsed) + "</bold></green>"
                    + (res.personalBest() ? " <aqua>(NEW PERSONAL BEST!)</aqua>" : " <gray>(Best: " + DataStore.formatParkourTime(res.bestMs()) + ")</gray>")));
            if (res.serverRecord()) {
                broadcast("<gold><bold>🏆 NEW LOBBY PARKOUR RECORD!</bold></gold> <yellow>" + FormatUtil.escape(player.getName())
                        + "</yellow> <gray>finished in</gray> <green><bold>" + DataStore.formatParkourTime(elapsed) + "</bold></green><gray>!</gray>");
                refreshHologramsSafe();
            }
        }
    }

    @EventHandler
    public void onLobbyDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        UUID id = player.getUniqueId();
        if (event.getCause() == EntityDamageEvent.DamageCause.FALL
                && jumpPadFallImmuneUntil.getOrDefault(id, 0L) > System.currentTimeMillis()) {
            event.setCancelled(true);
            return;
        }
        if (eventRunning && alive.contains(id) && hasModifier(EventModifier.LOW_GRAVITY)
                && event.getCause() == EntityDamageEvent.DamageCause.FALL) {
            event.setCancelled(true);
            return;
        }
        if (isProtectedHubArea(player)
                || spectators.contains(id)
                || (eventOpen && participants.contains(id) && !eventRunning)
                || (celebrating && participants.contains(id))) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onLobbyFood(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player player
                && (isProtectedHubArea(player) || spectators.contains(player.getUniqueId())
                || (eventOpen && participants.contains(player.getUniqueId()) && !eventRunning))) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onLobbyDrop(PlayerDropItemEvent event) {
        if (lobbyItemAction(event.getItemDrop().getItemStack()) != null) {
            event.setCancelled(true);
            return;
        }
        if (spectators.contains(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
            return;
        }
        if (!event.getPlayer().hasPermission("clasherevents.admin") && isProtectedHubArea(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onLobbyInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        String lobbyAction = lobbyItemAction(event.getItem());
        if ("admin-panel".equals(lobbyAction)
                && (event.getAction().isRightClick() || (player.getGameMode() != GameMode.CREATIVE && event.getAction().isLeftClick()))) {
            if (lobbyNpcs != null && lobbyNpcs.recentlyClickedNpc(player.getUniqueId())) return;
            event.setCancelled(true);
            if (!isOperatorOrAdmin(player)) {
                removeAdminPanelTool(player);
                return;
            }
            if (gui != null) gui.openAdminGui(player);
            return;
        }
        if (lobbyAction != null && event.getAction().isRightClick()) {
            event.setCancelled(true);
            switch (lobbyAction) {
                case "player-hub" -> { if (gui != null) gui.openPlayerHub(player); }
                case "duel-queue" -> { if (gui != null) gui.openDuelQueueGui(player); }
                case "warmup-ffa" -> { if (gui != null) gui.openFfaSelectorGui(player); }
                case "party-manager" -> { if (gui != null) gui.openPartyGui(player); }
                case "kit-editor", "kit-preview" -> {
                    if (gui == null) break;
                    if ((eventOpen || eventRunning) && selectedKit != null && !selectedKit.isEmpty()) {
                        gui.openKitLayoutEditor(player, selectedKit);
                    } else {
                        gui.openKitEditorSelectorGui(player);
                    }
                }
                case "squad-manager" -> { if (gui != null) gui.openSquadManagerGui(player); }
                case "bracket-viewer" -> { if (gui != null) gui.openBracketViewerGui(player); }
                case "smart-vote", "mode-vote" -> { if (gui != null) gui.openSmartVoteGui(player); }
                case "spectate-live" -> spectateEvent(player);
                case "join-event" -> joinEvent(player);
                case "parkour" -> handleParkourCommand(player, false);
                case "spec-tp" -> { if (gui != null) gui.openSpectateGui(player); }
                case "spec-vote" -> { if (gui != null) gui.openVoteGui(player); }
                case "leaderboard" -> { if (gui != null) gui.openLeaderboardGui(player, "elo"); }
                case "leave" -> leaveEvent(player);
                default -> {}
            }
            return;
        }
        if (spectators.contains(player.getUniqueId())) {
            event.setCancelled(true);
            return;
        }
        if (event.getAction() == org.bukkit.event.block.Action.PHYSICAL
                && event.getClickedBlock() != null
                && event.getClickedBlock().getType() == Material.LIGHT_WEIGHTED_PRESSURE_PLATE) {
            return;
        }
        if (player.hasPermission("clasherevents.admin")) return;
        if (isRulesBook(event.getItem())) return;
        if (isProtectedHubArea(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onLobbyPickup(PlayerAttemptPickupItemEvent event) {
        if (spectators.contains(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
            return;
        }
        if (!event.getPlayer().hasPermission("clasherevents.admin") && isProtectedHubArea(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onLobbyInventory(InventoryClickEvent event) {
        if (event.getInventory().getHolder() instanceof EventMenuHolder) return;
        if (event.getWhoClicked() instanceof Player player) {
            if (spectators.contains(player.getUniqueId())) {
                event.setCancelled(true);
                return;
            }
            if (!player.hasPermission("clasherevents.admin") && isProtectedHubArea(player)) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler
    public void onLobbyInventoryDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof EventMenuHolder) return;
        if (event.getWhoClicked() instanceof Player player) {
            if (spectators.contains(player.getUniqueId())) {
                event.setCancelled(true);
                return;
            }
            if (!player.hasPermission("clasherevents.admin") && isProtectedHubArea(player)) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler
    public void onPausedDamage(EntityDamageEvent event) {
        if ((paused || gracePeriodActive) && event.getEntity() instanceof Player player && participants.contains(player.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onUhcNaturalRegen(EntityRegainHealthEvent event) {
        if (eventRunning && (eventMode == EventMode.UHC || "uhc".equals(selectedKit))
                && event.getEntity() instanceof Player player
                && alive.contains(player.getUniqueId())
                && event.getRegainReason() == EntityRegainHealthEvent.RegainReason.SATIATED) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        UUID id = victim.getUniqueId();
        if (!alive.remove(id)) {
            if (spectators.contains(id)) {
                event.getDrops().clear();
                event.setDroppedExp(0);
                event.setKeepInventory(true);
                event.setKeepLevel(true);
            }
            return;
        }
        eliminationOrder.add(id);
        spectators.add(id);

        if (plugin.getConfig().getBoolean("effects.kill-lightning", true)) {
            victim.getWorld().strikeLightningEffect(victim.getLocation());
        }

        int victimStreak = matchKills.getOrDefault(id, 0);
        UUID killerId = lastDamager.remove(id);
        if (killerId == null && victim.getKiller() != null && !victim.getKiller().getUniqueId().equals(id)) {
            killerId = victim.getKiller().getUniqueId();
        }
        lastCombatAt.remove(id);
        if (killerId != null) {
            Player killer = Bukkit.getPlayer(killerId);
            if (killer != null && !killer.getUniqueId().equals(id)) {
                EloCalculator.EloDelta eloDelta = data.recordKill(killer.getUniqueId(), killer.getName(), id, victim.getName());
                int newMatchKills = matchKills.merge(killer.getUniqueId(), 1, Integer::sum);
                Bukkit.broadcast(FormatUtil.mm("<dark_gray>[<red>KILL</red>]</dark_gray> <yellow>"
                        + FormatUtil.escape(killer.getName()) + "</yellow> <gray>eliminated</gray> <yellow>"
                        + FormatUtil.escape(victim.getName()) + "</yellow> <dark_gray>(</dark_gray><green>+"
                        + eloDelta.gained() + " Elo</green><dark_gray>)</dark_gray>"));

                // Anti-cleanup Kill Heal (+4 hearts + 4s Absorption I) in melee/UHC modes
                if (plugin.getConfig().getBoolean("effects.kill-heal", true)
                        && alive.contains(killer.getUniqueId())
                        && eventMode != EventMode.NETHPOT && eventMode != EventMode.DIAMOND_POT
                        && eventMode != EventMode.CRYSTAL && eventMode != EventMode.CRYSTAL_FFA) {
                    AttributeInstance maxAttr = killer.getAttribute(Attribute.MAX_HEALTH);
                    double maxHp = maxAttr != null ? maxAttr.getValue() : 20.0;
                    killer.setHealth(Math.min(maxHp, killer.getHealth() + 8.0));
                    killer.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 80, 0, false, true, true));
                    killer.sendMessage(FormatUtil.mm(PREFIX + "<green>+4 ❤ Kill Heal & 4s Absorption!</green>"));
                }

                // Kill Streak Bounty Shutdown (+10 Bonus Elo!)
                if (victimStreak >= 3 && plugin.getConfig().getBoolean("effects.kill-bounty", true)) {
                    data.awardBonusElo(killer.getUniqueId(), killer.getName(), EloCalculator.BOUNTY_BONUS);
                    Bukkit.broadcast(FormatUtil.mm("<gold><bold>💰 BOUNTY CLAIMED!</bold></gold> <yellow>"
                            + FormatUtil.escape(killer.getName()) + "</yellow> <gray>ended</gray> <red>"
                            + FormatUtil.escape(victim.getName()) + "'s</red> <gray>" + victimStreak
                            + "-kill streak for</gray> <green><bold>+" + EloCalculator.BOUNTY_BONUS + " Bonus Elo</bold></green><gray>!</gray>"));
                }

                if (!firstBloodClaimed && plugin.getConfig().getBoolean("effects.first-blood", true)) {
                    firstBloodClaimed = true;
                    Bukkit.broadcast(FormatUtil.mm("<dark_red><bold>🩸 FIRST BLOOD!</bold></dark_red> <yellow>"
                            + FormatUtil.escape(killer.getName()) + "</yellow> <gray>drew first blood!</gray>"));
                }
                if (plugin.getConfig().getBoolean("effects.kill-streaks", true)) {
                    String streakTag = newMatchKills == 3 ? "<gold><bold>🔥 RAMPAGE! [BOUNTY]</bold></gold>"
                            : newMatchKills == 5 ? "<red><bold>🔥 UNSTOPPABLE! [BOUNTY]</bold></red>"
                            : newMatchKills >= 7 && newMatchKills % 2 == 1 ? "<light_purple><bold>⚡ GODLIKE! [BOUNTY]</bold></light_purple>"
                            : null;
                    if (streakTag != null) {
                        Bukkit.broadcast(FormatUtil.mm(streakTag + " <yellow>" + FormatUtil.escape(killer.getName())
                                + "</yellow> <gray>is on a</gray> <red><bold>" + newMatchKills + "-kill streak</bold></red><gray>!</gray>"));
                    }
                }
            } else {
                data.recordDeath(id, victim.getName());
            }
        } else {
            data.recordDeath(id, victim.getName());
        }

        event.getDrops().clear();
        event.setDroppedExp(0);
        event.setKeepInventory(true);
        event.setKeepLevel(true);
        broadcast("<gray>" + FormatUtil.escape(victim.getName()) + " has been eliminated!</gray> <yellow>" + alive.size() + " fighters remain.</yellow>");

        // Instant clickable Spectator Quick-Action bar!
        sendSpectatorChatControls(victim);

        if (plugin.getConfig().getBoolean("effects.auto-respawn", true)) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (victim.isOnline() && victim.isDead()) {
                    victim.spigot().respawn();
                }
            }, 2L);
        }

        if (eventMode == EventMode.TOURNAMENT) {
            checkTournamentMatchEnd();
            return;
        }
        if (eventMode == EventMode.TEAM_WARS) {
            checkTeamWinner();
            return;
        }
        if (alive.size() == 1) {
            UUID winnerId = alive.iterator().next();
            final long gen = eventGeneration;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (gen == eventGeneration) finishWinner(winnerId);
            });
        } else if (alive.isEmpty()) {
            stopEvent("Event ended with no winner");
        } else {
            advancePhaseIfNeeded();
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onRespawn(PlayerRespawnEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        if (!isInEventSession(id)) {
            PlayerSnapshot pending = snapshots.remove(id);
            if (pending == null
                    && (casualDuels == null || !casualDuels.isInCasualDuel(id))
                    && (warmupFfa == null || !warmupFfa.isInFfa(id))) {
                pending = data.loadPersistedSnapshot(id);
            }
            if (pending != null) {
                final PlayerSnapshot toRestore = pending;
                Bukkit.getScheduler().runTask(plugin, () -> {
                    Location ret = resolveReturnLocation();
                    toRestore.restore(event.getPlayer(), ret);
                    data.removePersistedSnapshot(id);
                    if (essentials != null) essentials.restoreAfterCombat(event.getPlayer(), ret, arenaManager.sharedWorldName());
                });
            }
            return;
        }
        final long gen = eventGeneration;
        if (celebrating) {
            Location podiumSpot = resolvePodiumLocation(id);
            if (podiumSpot != null) event.setRespawnLocation(podiumSpot);
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (gen != eventGeneration || !celebrating) return;
                Player p = event.getPlayer();
                if (!p.isOnline()) return;
                if (isPodiumHonoree(id)) {
                    borders.clear(p);
                    exitProSpectatorMode(p);
                    p.setGameMode(GameMode.ADVENTURE);
                    p.getInventory().clear();
                    if (podiumSpot != null) {
                        p.setFallDistance(0f);
                        p.teleport(podiumSpot);
                    }
                } else {
                    spectators.add(id);
                    enterProSpectatorMode(p, podiumSpot, false);
                }
            });
            return;
        }
        Arena arena = arenaManager.get(arenaIdForPlayer(id));
        if (arena == null) arena = arenaManager.get(selectedArena);
        // Prioritize the active arena's own elevated audience gallery so spectators watch the fight live!
        Location spectator = arena != null ? arenaManager.firstSpawn(arena, "audience") : null;
        if (spectator == null) spectator = configuredLocation("spectator");
        if (spectator != null) event.setRespawnLocation(spectator);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (gen != eventGeneration || celebrating) return;
            Player p = event.getPlayer();
            if (isSpectator(id)) {
                spectators.add(id);
                enterProSpectatorMode(p, null, false);
                applyCurrentBorderToPlayer(p);
            }
        });
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        if (isWatchable() && isInEventSession(id)
                && (disconnectedFighters.contains(id) || spectators.contains(id))) {
            BukkitTask timer = disconnectTasks.remove(id);
            if (timer != null) timer.cancel();
            disconnectedFighters.remove(id);
            if (alive.contains(id)) {
                spectators.remove(id);
                lastMovementAt.put(id, System.currentTimeMillis());
            }
            final long gen = eventGeneration;
            Bukkit.getScheduler().runTask(plugin, () -> {
                Player player = event.getPlayer();
                if (gen != eventGeneration || !isWatchable() || !isInEventSession(id) || !player.isOnline()) return;
                if (!alive.contains(id)) {
                    String targetArenaId = arenaIdForPlayer(id);
                    Arena targetArena = arenaManager.get(targetArenaId);
                    if (targetArena == null) targetArena = arenaManager.get(selectedArena);
                    spectators.add(id);
                    enterProSpectatorMode(player, targetArena == null ? null : arenaManager.firstSpawn(targetArena, "audience"));
                    return;
                }
                Arena arena = arenaManager.get(arenaIdForPlayer(id));
                String spawnPhase = (eventMode == EventMode.TOURNAMENT && squads.isBracketStyle()) ? "final" : phase;
                List<Location> points = arena == null ? List.of() : arenaManager.spawns(arena, spawnPhase);
                if (!points.isEmpty()) player.teleport(points.get(random.nextInt(points.size())));
                player.setGameMode(GameMode.SURVIVAL);
                exitProSpectatorMode(player);
                if (essentials != null) essentials.prepareForCombat(player);
                applyModifiersToFighter(player, false);
                hideAllSpectatorsFrom(player);
                player.sendMessage(FormatUtil.mm(PREFIX + "<green>Reconnected! Your event state has been restored (no fresh kit issued).</green>"));
                applyCurrentBorderToPlayer(player);
            });
            return;
        }
        PlayerSnapshot pending = data.loadPersistedSnapshot(id);
        if (pending != null) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                Player player = event.getPlayer();
                if (player.isOnline()) {
                    Location ret = resolveReturnLocation();
                    pending.restore(player, ret);
                    data.removePersistedSnapshot(id);
                    snapshots.remove(id);
                    participants.remove(id);
                    alive.remove(id);
                    spectators.remove(id);
                    if (essentials != null) essentials.restoreAfterCombat(player, ret, arenaManager.sharedWorldName());
                    player.sendMessage(FormatUtil.mm(PREFIX + "<green>Your inventory and player state were recovered from the previous event session.</green>"));
                    syncIdleLobbyPlayer(player);
                    sendEntryInvite(player);
                }
            });
            return;
        }
        if (plugin.getConfig().getBoolean("dedicated-server-mode", true)
                && plugin.getConfig().getBoolean("lobby-protection.teleport-on-server-join", true)
                && (essentials == null || !essentials.shouldRespectEssentialsSpawnOnJoin())
                && !event.getPlayer().hasPermission("clasherevents.admin")) {
            Player player = event.getPlayer();
            arenaManager.ensureLobbyReady(() -> {
                if (player.isOnline() && !isInEventSession(player.getUniqueId())) {
                    Location lobby = lobbyLocation();
                    if (lobby != null) {
                        player.setFallDistance(0f);
                        player.teleport(lobby);
                        syncIdleLobbyPlayer(player);
                    }
                }
            });
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            Player player = event.getPlayer();
            if (!player.isOnline()) return;
            syncIdleLobbyPlayer(player);
            syncOperatorAdminTool(player);
            sendEntryInvite(player);
        }, 2L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        if (essentials != null) essentials.clearTracking(id);
        parkourStartedAt.remove(id);
        parkourCheckpoint.remove(id);
        jumpPadCooldown.remove(id);
        jumpPadFallImmuneUntil.remove(id);
        lobbyHudPlayers.remove(id);
        autoCamHosts.remove(id);
        lastBoundaryWarnAt.remove(id);
        afkWarned.remove(id);
        lastMovementAt.remove(id);
        lastCombatAt.remove(id);
        borders.clear(event.getPlayer());
        hud.clearForPlayer(event.getPlayer());
        if (eventRunning && !celebrating && alive.contains(id)) {
            long graceSec = Math.max(10L, plugin.getConfig().getLong("disconnect-grace-seconds", 60L));
            disconnectedFighters.add(id);
            broadcast("<yellow>" + FormatUtil.escape(event.getPlayer().getName()) + " disconnected! " + graceSec + "s to reconnect.</yellow>");
            BukkitTask old = disconnectTasks.remove(id);
            if (old != null) old.cancel();
            final long gen = eventGeneration;
            disconnectTasks.put(id, Bukkit.getScheduler().runTaskLater(plugin, () -> {
                disconnectTasks.remove(id);
                disconnectedFighters.remove(id);
                if (gen != eventGeneration || !alive.contains(id)) return;
                participants.remove(id);
                spectators.remove(id);
                if (alive.remove(id)) {
                    eliminationOrder.add(id);
                    broadcast("<red>" + FormatUtil.escape(event.getPlayer().getName()) + " failed to reconnect and was eliminated.</red>");
                    processEliminationAfterDisconnect();
                }
            }, graceSec * 20L));
        } else if (eventOpen && participants.remove(id)) {
            kitDelivered.remove(id);
            if (eventMode == EventMode.TOURNAMENT) {
                squads.unregisterPlayer(id);
                refreshHologramsSafe();
            }
            broadcast("<gray>" + FormatUtil.escape(event.getPlayer().getName()) + " left the registration.</gray>");
        }
    }

    private void processEliminationAfterDisconnect() {
        if (celebrating) return;
        if (eventMode == EventMode.TOURNAMENT) {
            checkTournamentMatchEnd();
        } else if (eventMode == EventMode.TEAM_WARS) {
            checkTeamWinner();
        } else if (alive.size() == 1) {
            UUID winnerId = alive.iterator().next();
            final long gen = eventGeneration;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (gen == eventGeneration) finishWinner(winnerId);
            });
        } else if (alive.isEmpty()) {
            stopEvent("Event ended with no winner");
        } else {
            advancePhaseIfNeeded();
        }
    }
}
