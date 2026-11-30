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
import org.bukkit.event.player.PlayerTeleportEvent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Each fight has its own shared client border, even when arenas occupy the same world. */
public final class CombatBorders implements Listener {
    static final class Boundary {
        final Arena arena;
        final String worldName;
        final WorldBorder wall;
        double startSize;
        double targetSize;
        long startTick;
        long duration;

        Boundary(Arena arena, String worldName, WorldBorder wall, double size) {
            this.arena = arena;
            this.worldName = worldName;
            this.wall = wall;
            wall.setCenter(arena.centerX(), arena.centerZ());
            wall.setWarningDistance(6);
            targetSize = Math.clamp(size, 1.0, wall.getMaxSize());
            wall.setSize(targetSize);
        }

        double size() {
            return wall.getSize();
        }

        double distanceOutside(double x, double z) {
            return Math.max(Math.abs(x - arena.centerX()), Math.abs(z - arena.centerZ())) - size() / 2.0;
        }

        boolean allowsPearl(Location to, boolean landing) {
            return to.getWorld() != null && worldName.equals(to.getWorld().getName())
                    && insidePearlBounds(to.getX(), to.getY(), to.getZ(), landing);
        }

        boolean insidePearlBounds(double x, double y, double z, boolean landing) {
            return distanceOutside(x, z) <= 0 && (landing
                    ? arena.isInsideCombatBounds(x, y, z) : arena.isInsideCombatFootprint(x, z));
        }
    }

    private final Map<UUID, Boundary> fighters = new HashMap<>();
    private final Set<Boundary> shrinking = new HashSet<>();
    private final Map<EnderPearl, UUID> pearls = new HashMap<>();
    private long tick;

    Boundary create(Arena arena, String worldName, double size) {
        return new Boundary(arena, worldName, Bukkit.createWorldBorder(), size);
    }

    Boundary of(UUID id) {
        return fighters.get(id);
    }

    void show(Player player, Boundary border) {
        if (fighters.get(player.getUniqueId()) != border) clear(player);
        fighters.put(player.getUniqueId(), border);
        player.setWorldBorder(border.wall);
    }

    void clear(Player player) {
        UUID id = player.getUniqueId();
        Boundary old = fighters.remove(id);
        if (old == null) return;
        if (player.getWorldBorder() == old.wall) player.setWorldBorder(null);
        pearls.entrySet().removeIf(entry -> {
            if (!id.equals(entry.getValue())) return false;
            entry.getKey().remove();
            return true;
        });
    }

    void shrink(Boundary border, double targetSize, long seconds) {
        border.startSize = border.size();
        border.targetSize = Math.clamp(targetSize, 1.0, border.startSize);
        border.startTick = tick;
        border.duration = Math.clamp(seconds, 0, Integer.MAX_VALUE / 20) * 20L;
        if (border.duration == 0 || border.targetSize == border.startSize) {
            shrinking.remove(border);
            border.wall.setSize(border.targetSize);
        } else {
            shrinking.add(border);
        }
    }

    public void tick() {
        tick++;
        // Virtual borders have no world game clock. Send the actual size and enforce that same size.
        if (tick % 2 == 0) {
            shrinking.removeIf(border -> {
                long elapsed = tick - border.startTick;
                if (elapsed >= border.duration) {
                    border.wall.setSize(border.targetSize);
                    return true;
                }
                border.wall.setSize(border.startSize + (border.targetSize - border.startSize) * elapsed / border.duration);
                return false;
            });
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
