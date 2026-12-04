package network.clasher.events.match;

import org.bukkit.Bukkit;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * Resolves the attacking Player behind melee hits, projectiles, TNT, lingering clouds,
 * and End Crystal detonations so Crystal PvP / Build UHC / SMP kills, Elo, friendly-fire
 * checks, and Warmup FFA kill refills work accurately.
 */
public final class CombatAttribution implements Listener {
    private static final long CRYSTAL_ATTRIBUTION_TTL_MS = 3_000L;

    private record AttributedCrystal(UUID attackerId, long expiresAtMs) {}

    private final Function<UUID, Player> playerLookup;
    private final Map<UUID, AttributedCrystal> crystalDetonators = new HashMap<>();

    public CombatAttribution() {
        this(Bukkit::getPlayer);
    }

    CombatAttribution(Function<UUID, Player> playerLookup) {
        this.playerLookup = playerLookup;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCrystalHit(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof EnderCrystal crystal)) return;
        Player attacker = resolveDirectOrProjectile(event.getDamager());
        if (attacker == null) return;
        long now = System.currentTimeMillis();
        pruneExpired(now);
        crystalDetonators.put(crystal.getUniqueId(), new AttributedCrystal(attacker.getUniqueId(), now + CRYSTAL_ATTRIBUTION_TTL_MS));
    }

    public Player resolveAttacker(Entity damager) {
        if (damager == null) return null;
        Player direct = resolveDirectOrProjectile(damager);
        if (direct != null) return direct;
        if (damager instanceof TNTPrimed tnt && tnt.getSource() instanceof Player source) {
            return source;
        }
        if (damager instanceof AreaEffectCloud cloud && cloud.getSource() instanceof Player source) {
            return source;
        }
        if (damager instanceof EnderCrystal crystal) {
            long now = System.currentTimeMillis();
            AttributedCrystal record = crystalDetonators.get(crystal.getUniqueId());
            if (record != null) {
                if (now <= record.expiresAtMs()) {
                    return playerLookup.apply(record.attackerId());
                }
                crystalDetonators.remove(crystal.getUniqueId());
            }
        }
        return null;
    }

    private static Player resolveDirectOrProjectile(Entity damager) {
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile proj && proj.getShooter() instanceof Player p) return p;
        return null;
    }

    private void pruneExpired(long now) {
        if (crystalDetonators.size() > 32) {
            crystalDetonators.values().removeIf(r -> now > r.expiresAtMs());
        }
    }
}
