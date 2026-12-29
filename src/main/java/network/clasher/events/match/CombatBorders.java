package network.clasher.events.match;

import network.clasher.events.model.Arena;
import network.clasher.events.util.FormatUtil;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.WorldBorder;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Authoritative per-fight combat borders for shared-world arenas.
 *
 * Paper/Spigot virtual WorldBorders ({@link Bukkit#createWorldBorder()}) have no world game clock
 * and do not broadcast mutations on {@link WorldBorder#setSize(double)} to assigned players.
 * This class maintains the exact server-side size in ticks and explicitly pushes fresh
 * {@link WorldBorder} snapshots via {@link Player#setWorldBorder(WorldBorder)} on assign,
 * shrink start, periodic sync, shrink finish, pause/resume, world change, respawn, and drift recovery.
 */
public final class CombatBorders implements Listener {
    private static final int SHRINK_RESYNC_INTERVAL_TICKS = 10;
    private static final int HEARTBEAT_INTERVAL_TICKS = 20;
    private static final double MAX_FALLBACK_SIZE = 59_999_968.0;

    static final class Boundary {
        final Arena arena;
        final String worldName;
        final WorldBorder wall;
        final Set<UUID> viewers = new LinkedHashSet<>();
        double currentSize;
        double startSize;
        double targetSize;
        long startTick;
        long duration;
        boolean shrinking;
        boolean paused;
        long pausedRemainingTicks;

        Boundary(Arena arena, String worldName, WorldBorder wall, double size) {
            this.arena = arena;
            this.worldName = worldName;
            this.wall = wall;
            double maxSize = Math.max(1.0, wall.getMaxSize());
            this.currentSize = Math.clamp(size, 1.0, maxSize);
            this.startSize = this.currentSize;
            this.targetSize = this.currentSize;
            configureWall(wall, arena, currentSize, currentSize, 0L);
        }

        double size() {
            return currentSize;
        }

        long remainingTicks(long nowTick) {
            if (!shrinking) return 0L;
            if (paused) return Math.max(0L, pausedRemainingTicks);
            return Math.max(0L, duration - Math.max(0L, nowTick - startTick));
        }

        double distanceOutside(double x, double z) {
            return Math.max(Math.abs(x - arena.centerX()), Math.abs(z - arena.centerZ())) - size() / 2.0;
        }

        boolean allowsPearl(Location to, boolean landing) {
            return to.getWorld() != null && worldName.equalsIgnoreCase(to.getWorld().getName())
                    && insidePearlBounds(to.getX(), to.getY(), to.getZ(), landing);
        }

        boolean insidePearlBounds(double x, double y, double z, boolean landing) {
            return distanceOutside(x, z) <= 0 && (landing
                    ? arena.isInsideCombatBounds(x, y, z) : arena.isInsideCombatFootprint(x, z));
        }
    }

    private final JavaPlugin plugin;
    private final Supplier<WorldBorder> wallFactory;
    private final Function<UUID, Player> playerLookup;
    private final Map<UUID, Boundary> fighters = new HashMap<>();
    private final Map<UUID, WorldBorder> lastSentWall = new HashMap<>();
    private final Map<UUID, Long> lastPushedTick = new HashMap<>();
    private final Set<Boundary> activeShrinks = new HashSet<>();
    private final Map<EnderPearl, UUID> pearls = new HashMap<>();
    private long tick;

    public CombatBorders() {
        this(null, Bukkit::createWorldBorder, Bukkit::getPlayer);
    }

    public CombatBorders(JavaPlugin plugin) {
        this(plugin, Bukkit::createWorldBorder, Bukkit::getPlayer);
    }

    CombatBorders(JavaPlugin plugin, Supplier<WorldBorder> wallFactory, Function<UUID, Player> playerLookup) {
        this.plugin = plugin;
        this.wallFactory = wallFactory;
        this.playerLookup = playerLookup;
    }

    Boundary create(Arena arena, String worldName, double size) {
        return new Boundary(arena, worldName, wallFactory.get(), size);
    }

    Boundary of(UUID id) {
        return fighters.get(id);
    }

    void show(Player player, Boundary border) {
        if (player == null || border == null) return;
        UUID id = player.getUniqueId();
        Boundary previous = fighters.get(id);
        if (previous != null && previous != border) {
            previous.viewers.remove(id);
            if (!previous.arena.id().equalsIgnoreCase(border.arena.id())) {
                removePearls(id);
            }
        }
        fighters.put(id, border);
        border.viewers.add(id);
        pushToPlayer(player, border);
        scheduleDeferredSync(id, border);
    }

    void clear(Player player) {
        if (player == null) return;
        UUID id = player.getUniqueId();
        Boundary old = fighters.remove(id);
        lastSentWall.remove(id);
        lastPushedTick.remove(id);
        if (old != null) {
            old.viewers.remove(id);
            if (player.isOnline()) {
                player.setWorldBorder(null);
            }
        }
        removePearls(id);
    }

    void clear(UUID id) {
        if (id == null) return;
        Player online = playerLookup.apply(id);
        if (online != null) {
            clear(online);
            return;
        }
        Boundary old = fighters.remove(id);
        lastSentWall.remove(id);
        lastPushedTick.remove(id);
        if (old != null) {
            old.viewers.remove(id);
        }
        removePearls(id);
    }

    void stop(Boundary border) {
        if (border == null) return;
        boolean wasShrinking = border.shrinking;
        if (wasShrinking && !border.paused) {
            advanceBorderSize(border);
        }
        border.shrinking = false;
        border.paused = false;
        border.pausedRemainingTicks = 0L;
        activeShrinks.remove(border);
        if (wasShrinking) {
            syncWallHandle(border, 0L);
            pushToAllViewers(border);
        }
    }

    void shrink(Boundary border, double targetSize, long seconds) {
        if (border == null) return;
        double safeStart = Math.max(1.0, border.currentSize);
        border.startSize = safeStart;
        border.targetSize = Math.clamp(targetSize, 1.0, safeStart);
        border.startTick = tick;
        border.duration = Math.clamp(seconds, 0, Integer.MAX_VALUE / 20) * 20L;
        border.paused = false;
        border.pausedRemainingTicks = 0L;

        if (border.duration == 0 || Math.abs(border.targetSize - safeStart) <= 1e-4) {
            border.currentSize = border.targetSize;
            border.shrinking = false;
            activeShrinks.remove(border);
            syncWallHandle(border, 0L);
        } else {
            border.shrinking = true;
            activeShrinks.add(border);
            syncWallHandle(border, border.duration);
        }
        pushToAllViewers(border);
    }

    void setPaused(Boundary border, boolean paused) {
        if (border == null || border.paused == paused) return;
        if (paused) {
            if (border.shrinking) {
                advanceBorderSize(border);
                border.pausedRemainingTicks = Math.max(0L, border.duration - Math.max(0L, tick - border.startTick));
            }
            border.paused = true;
            syncWallHandle(border, 0L);
            pushToAllViewers(border);
        } else {
            border.paused = false;
            if (border.shrinking) {
                border.startSize = border.currentSize;
                border.startTick = tick;
                border.duration = Math.max(0L, border.pausedRemainingTicks);
                border.pausedRemainingTicks = 0L;
                if (border.duration == 0L || Math.abs(border.targetSize - border.currentSize) <= 1e-4) {
                    border.currentSize = border.targetSize;
                    border.shrinking = false;
                    activeShrinks.remove(border);
                    syncWallHandle(border, 0L);
                } else {
                    activeShrinks.add(border);
                    syncWallHandle(border, border.duration);
                }
                pushToAllViewers(border);
            }
        }
    }

    public void tick() {
        tick++;

        if (!activeShrinks.isEmpty()) {
            boolean periodicResync = (tick % SHRINK_RESYNC_INTERVAL_TICKS == 0);
            for (Boundary border : new ArrayList<>(activeShrinks)) {
                if (border.paused) continue;
                boolean finished = advanceBorderSize(border);
                if (finished) {
                    activeShrinks.remove(border);
                    syncWallHandle(border, 0L);
                    pushToAllViewers(border);
                } else {
                    long remaining = border.remainingTicks(tick);
                    syncWallHandle(border, remaining);
                    if (periodicResync) {
                        pushToAllViewers(border);
                    }
                }
            }
        }

        // Self-healing heartbeat: if a player's client border was cleared or overwritten (e.g. teleport/respawn/plugin), restore it!
        if (tick % HEARTBEAT_INTERVAL_TICKS == 0 && !fighters.isEmpty()) {
            for (Map.Entry<UUID, Boundary> entry : new ArrayList<>(fighters.entrySet())) {
                UUID id = entry.getKey();
                if (lastPushedTick.getOrDefault(id, -1L) == tick) continue;
                Boundary border = entry.getValue();
                Player player = playerLookup.apply(id);
                if (player == null || !player.isOnline() || player.isDead()) continue;
                if (!isInBorderWorld(player, border)) continue;
                WorldBorder expected = lastSentWall.get(id);
                if (expected == null || player.getWorldBorder() != expected) {
                    pushToPlayer(player, border);
                }
            }
        }

        pearls.entrySet().removeIf(entry -> {
            EnderPearl pearl = entry.getKey();
            if (!pearl.isValid()) return true;
            Boundary border = fighters.get(entry.getValue());
            if (border != null && border.allowsPearl(pearl.getLocation(), false)) return false;
            pearl.remove();
            return true;
        });
    }

    private boolean advanceBorderSize(Boundary border) {
        if (!border.shrinking) return true;
        long elapsed = Math.max(0L, tick - border.startTick);
        if (elapsed >= border.duration) {
            border.currentSize = border.targetSize;
            border.shrinking = false;
            return true;
        }
        border.currentSize = border.startSize
                + (border.targetSize - border.startSize) * ((double) elapsed / (double) border.duration);
        return false;
    }

    private void syncWallHandle(Boundary border, long remainingTicks) {
        // Keep Boundary.wall updated with the exact current size (no lerp) so border.wall.getSize() always matches server state.
        configureWall(border.wall, border.arena, border.currentSize, border.currentSize, 0L);
    }

    private void pushToAllViewers(Boundary border) {
        if (border.viewers.isEmpty()) return;
        for (UUID id : new ArrayList<>(border.viewers)) {
            Player player = playerLookup.apply(id);
            if (player != null && player.isOnline() && !player.isDead()) {
                pushToPlayer(player, border);
            }
        }
    }

    private void pushToPlayer(Player player, Boundary border) {
        if (player == null || !player.isOnline()) return;
        // Never apply an arena border while the player is still in a different world; wait until they arrive.
        if (!isInBorderWorld(player, border)) return;

        long remaining = border.remainingTicks(tick);
        boolean animate = border.shrinking && !border.paused && remaining > 0L
                && Math.abs(border.targetSize - border.currentSize) > 1e-4;

        WorldBorder snapshot = wallFactory.get();
        configureWall(snapshot, border.arena, border.currentSize,
                animate ? border.targetSize : border.currentSize,
                animate ? remaining : 0L);
        player.setWorldBorder(snapshot);
        lastSentWall.put(player.getUniqueId(), snapshot);
        lastPushedTick.put(player.getUniqueId(), tick);
    }

    private static void configureWall(WorldBorder wall, Arena arena, double currentSize, double targetSize, long remainingTicks) {
        double maxSize = wall.getMaxSize() > 0 ? wall.getMaxSize() : MAX_FALLBACK_SIZE;
        double clampedCurrent = Math.clamp(currentSize, 1.0, maxSize);
        double clampedTarget = Math.clamp(targetSize, 1.0, maxSize);
        wall.setCenter(arena.centerX(), arena.centerZ());
        wall.setWarningDistance(6);
        try {
            wall.setWarningTimeTicks(0);
        } catch (Throwable ignored) {
            // Optional on mocked/minimal WorldBorder implementations.
        }
        try {
            wall.setDamageBuffer(0.0);
            wall.setDamageAmount(0.0);
        } catch (Throwable ignored) {
            // Real damage is enforced server-side per second so virtual border defaults never double-hit.
        }
        wall.setSize(clampedCurrent);
        if (remainingTicks > 0L && Math.abs(clampedTarget - clampedCurrent) > 1e-4) {
            try {
                wall.changeSize(clampedTarget, remainingTicks);
            } catch (Throwable ignored) {
                wall.setSize(clampedCurrent);
            }
        }
    }

    private static boolean isInBorderWorld(Player player, Boundary border) {
        return player.getWorld() == null || border.worldName.equalsIgnoreCase(player.getWorld().getName());
    }

    private void scheduleDeferredSync(UUID id, Boundary expected) {
        if (plugin == null || !plugin.isEnabled()) return;
        for (long delay : new long[]{2L, 10L}) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (fighters.get(id) != expected) return;
                Player p = playerLookup.apply(id);
                if (p != null && p.isOnline() && !p.isDead()) {
                    pushToPlayer(p, expected);
                }
            }, delay);
        }
    }

    private void removePearls(UUID id) {
        pearls.entrySet().removeIf(entry -> {
            if (!id.equals(entry.getValue())) return false;
            entry.getKey().remove();
            return true;
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        Boundary border = fighters.get(player.getUniqueId());
        if (border == null) return;
        if (isInBorderWorld(player, border)) {
            pushToPlayer(player, border);
            scheduleDeferredSync(player.getUniqueId(), border);
        } else {
            lastSentWall.remove(player.getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        Boundary border = fighters.get(player.getUniqueId());
        if (border != null) {
            lastSentWall.remove(player.getUniqueId());
            scheduleDeferredSync(player.getUniqueId(), border);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        clear(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLaunch(ProjectileLaunchEvent event) {
        if (event.getEntity() instanceof EnderPearl pearl && pearl.getShooter() instanceof Player player
                && fighters.containsKey(player.getUniqueId())) {
            pearls.put(pearl, player.getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPearlLand(PlayerTeleportEvent event) {
        if (event.getCause() != PlayerTeleportEvent.TeleportCause.ENDER_PEARL) return;
        Boundary border = of(event.getPlayer().getUniqueId());
        if (border != null && (event.getTo() == null || !border.allowsPearl(event.getTo(), true))) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(FormatUtil.mm("<red>Your pearl landed outside the combat border.</red>"));
        }
    }
}
