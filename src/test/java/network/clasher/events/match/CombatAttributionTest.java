package network.clasher.events.match;

import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

final class CombatAttributionTest {
    private Player mockPlayer(UUID id) {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(),
                new Class<?>[]{Player.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> id;
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> throw new AssertionError(method.getName());
                });
    }

    private EnderCrystal mockCrystal(UUID id) {
        return (EnderCrystal) Proxy.newProxyInstance(EnderCrystal.class.getClassLoader(),
                new Class<?>[]{EnderCrystal.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> id;
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> throw new AssertionError(method.getName());
                });
    }

    private Projectile mockProjectile(Player shooter) {
        return (Projectile) Proxy.newProxyInstance(Projectile.class.getClassLoader(),
                new Class<?>[]{Projectile.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getShooter" -> shooter;
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> throw new AssertionError(method.getName());
                });
    }

    private TNTPrimed mockTnt(Entity source) {
        return (TNTPrimed) Proxy.newProxyInstance(TNTPrimed.class.getClassLoader(),
                new Class<?>[]{TNTPrimed.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getSource" -> source;
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> throw new AssertionError(method.getName());
                });
    }

    private AreaEffectCloud mockCloud(Player source) {
        return (AreaEffectCloud) Proxy.newProxyInstance(AreaEffectCloud.class.getClassLoader(),
                new Class<?>[]{AreaEffectCloud.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getSource" -> source;
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> throw new AssertionError(method.getName());
                });
    }

    private DamageSource mockDamageSource() {
        return (DamageSource) Proxy.newProxyInstance(DamageSource.class.getClassLoader(),
                new Class<?>[]{DamageSource.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getDamageType" -> DamageType.PLAYER_ATTACK;
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> null;
                });
    }

    @Test
    void resolvesMeleeProjectileTntCloudAndCrystalDetonations() {
        UUID attackerId = UUID.randomUUID();
        Player attacker = mockPlayer(attackerId);
        CombatAttribution attribution = new CombatAttribution(Map.of(attackerId, attacker)::get);

        assertSame(attacker, attribution.resolveAttacker(attacker));
        assertSame(attacker, attribution.resolveAttacker(mockProjectile(attacker)));
        assertSame(attacker, attribution.resolveAttacker(mockTnt(attacker)));
        assertSame(attacker, attribution.resolveAttacker(mockCloud(attacker)));
        assertNull(attribution.resolveAttacker(null));

        // Unhit crystal returns null until a player or player-shot projectile hits it.
        EnderCrystal crystal1 = mockCrystal(UUID.randomUUID());
        assertNull(attribution.resolveAttacker(crystal1));

        EntityDamageByEntityEvent meleeCrystalHit = new EntityDamageByEntityEvent(
                attacker, crystal1, EntityDamageEvent.DamageCause.ENTITY_ATTACK, mockDamageSource(), 1.0);
        attribution.onCrystalHit(meleeCrystalHit);
        assertSame(attacker, attribution.resolveAttacker(crystal1));

        EnderCrystal crystal2 = mockCrystal(UUID.randomUUID());
        EntityDamageByEntityEvent arrowCrystalHit = new EntityDamageByEntityEvent(
                mockProjectile(attacker), crystal2, EntityDamageEvent.DamageCause.PROJECTILE, mockDamageSource(), 1.0);
        attribution.onCrystalHit(arrowCrystalHit);
        assertSame(attacker, attribution.resolveAttacker(crystal2));
    }
}
