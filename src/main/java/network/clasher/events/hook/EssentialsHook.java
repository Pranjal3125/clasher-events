package network.clasher.events.hook;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Zero-dependency reflection hook for EssentialsX / EssentialsSpawn.
 *
 * Ensures complete PvP fairness and harmony when EssentialsX is installed:
 * - Disables Essentials /god, /vanish, /fly, and custom /speed before combat begins
 * - Restores previous staff/VIP state cleanly after leaving or finishing an event
 * - Clears/replaces Essentials /back locations pointing inside the events world so players cannot /back into live arenas
 * - Exposes EssentialsSpawn & Tablist preservation preferences cleanly to EventManager and EventHudManager
 */
public final class EssentialsHook {
    private record SavedState(boolean wasGod, boolean wasVanished, float walkSpeed, float flySpeed) {}

    private final JavaPlugin plugin;
    private final Map<UUID, SavedState> savedStates = new HashMap<>();

    private Plugin essentialsPlugin;
    private Method getUserMethod;
    private Method isGodMethod;
    private Method setGodMethod;
    private Method isVanishedMethod;
    private Method setVanishedMethod;
    private Method getLastLocationMethod;
    private Method setLastLocationMethod;
    private boolean initialized;

    public EssentialsHook(JavaPlugin plugin) {
        this.plugin = plugin;
        detect();
    }

    public void detect() {
        initialized = true;
        essentialsPlugin = null;
        getUserMethod = null;
        isGodMethod = null;
        setGodMethod = null;
        isVanishedMethod = null;
        setVanishedMethod = null;
        getLastLocationMethod = null;
        setLastLocationMethod = null;

        Plugin found = Bukkit.getPluginManager().getPlugin("Essentials");
        if (found == null || !found.isEnabled()) return;
        try {
            Method getUser = found.getClass().getMethod("getUser", UUID.class);
            Class<?> userClass = getUser.getReturnType();
            this.essentialsPlugin = found;
            this.getUserMethod = getUser;
            this.isGodMethod = findMethod(userClass, "isGodModeEnabled");
            this.setGodMethod = findMethod(userClass, "setGodModeEnabled", boolean.class);
            this.isVanishedMethod = findMethod(userClass, "isVanished");
            this.setVanishedMethod = findMethod(userClass, "setVanished", boolean.class);
            this.getLastLocationMethod = findMethod(userClass, "getLastLocation");
            this.setLastLocationMethod = findMethod(userClass, "setLastLocation", Location.class);
            plugin.getLogger().info("Hooked into EssentialsX v" + found.getPluginMeta().getVersion()
                    + " (God/Vanish/Speed combat shield & /back arena protection active).");
        } catch (Throwable ex) {
            plugin.getLogger().warning("EssentialsX detected but reflective hook failed safely: " + ex.getMessage());
            this.essentialsPlugin = null;
        }
    }

    private static Method findMethod(Class<?> type, String name, Class<?>... params) {
        try {
            return type.getMethod(name, params);
        } catch (NoSuchMethodException ignored) {
            return null;
        }
    }

    public boolean isDetected() {
        if (!initialized) detect();
        return essentialsPlugin != null && essentialsPlugin.isEnabled() && getUserMethod != null;
    }

    public boolean isEssentialsSpawnDetected() {
        Plugin spawn = Bukkit.getPluginManager().getPlugin("EssentialsSpawn");
        return spawn != null && spawn.isEnabled();
    }

    public boolean isCompatEnabled() {
        return plugin.getConfig().getBoolean("essentials-compat.enabled", true);
    }

    public boolean shouldRespectEssentialsSpawnOnJoin() {
        if (!isCompatEnabled()) return false;
        if (plugin.getConfig().getBoolean("essentials-compat.respect-essentials-spawn-on-join", false)) {
            return true;
        }
        return !plugin.getConfig().getBoolean("dedicated-server-mode", true) && isEssentialsSpawnDetected();
    }

    public boolean shouldBlockCommandTpIntoEventsWorld() {
        return isCompatEnabled() && plugin.getConfig().getBoolean("essentials-compat.block-command-tp-into-events-world", true);
    }

    public boolean shouldPreserveTabOutsideEvents() {
        return isCompatEnabled() && plugin.getConfig().getBoolean("essentials-compat.preserve-tab-outside-events", true);
    }

    /**
     * Strips unfair EssentialsX combat advantages (/god, /vanish, /fly, custom /speed) when entering
     * an official event, casual duel, or Warmup FFA pit, saving prior state for clean restoration.
     */
    public void prepareForCombat(Player player) {
        if (player == null || !player.isOnline() || !isCompatEnabled()) return;
        UUID id = player.getUniqueId();

        boolean wasGod = false;
        boolean wasVanished = false;
        Object user = resolveUser(id);
        if (user != null) {
            wasGod = invokeBool(isGodMethod, user);
            wasVanished = invokeBool(isVanishedMethod, user);
        }

        savedStates.putIfAbsent(id, new SavedState(wasGod, wasVanished, player.getWalkSpeed(), player.getFlySpeed()));

        if (plugin.getConfig().getBoolean("essentials-compat.disable-god-in-combat", true)) {
            if (user != null && wasGod && setGodMethod != null) {
                invokeSafe(setGodMethod, user, false);
            }
            if (player.isInvulnerable()) {
                player.setInvulnerable(false);
            }
        }
        if (plugin.getConfig().getBoolean("essentials-compat.disable-vanish-in-combat", true)) {
            if (user != null && wasVanished && setVanishedMethod != null) {
                invokeSafe(setVanishedMethod, user, false);
            }
        }
        if (plugin.getConfig().getBoolean("essentials-compat.reset-speed-in-combat", true)) {
            if (Math.abs(player.getWalkSpeed() - 0.2f) > 0.001f) {
                player.setWalkSpeed(0.2f);
            }
            if (Math.abs(player.getFlySpeed() - 0.1f) > 0.001f) {
                player.setFlySpeed(0.1f);
            }
        }
        player.setFlying(false);
        player.setAllowFlight(false);
    }

    /**
     * Restores pre-combat EssentialsX state (if configured) and wipes any Essentials /back target inside the events world.
     */
    public void restoreAfterCombat(Player player, Location safeReturnLoc, String eventsWorldName) {
        if (player == null) return;
        UUID id = player.getUniqueId();
        SavedState prev = savedStates.remove(id);
        if (!isCompatEnabled() || !player.isOnline()) return;

        if (prev != null && plugin.getConfig().getBoolean("essentials-compat.restore-after-event", true)) {
            Object user = resolveUser(id);
            if (user != null) {
                if (prev.wasGod() && setGodMethod != null) {
                    invokeSafe(setGodMethod, user, true);
                }
                if (prev.wasVanished() && setVanishedMethod != null) {
                    invokeSafe(setVanishedMethod, user, true);
                }
            }
            try {
                player.setWalkSpeed(Math.clamp(prev.walkSpeed(), -1.0f, 1.0f));
                player.setFlySpeed(Math.clamp(prev.flySpeed(), -1.0f, 1.0f));
            } catch (IllegalArgumentException ignored) {}
        }

        sanitizeBackLocation(player, safeReturnLoc, eventsWorldName);
    }

    /**
     * Prevents EssentialsX /back from teleporting players back into a live event arena or the events world.
     */
    public void sanitizeBackLocation(Player player, Location safeFallback, String eventsWorldName) {
        if (player == null || !isCompatEnabled()) return;
        if (!plugin.getConfig().getBoolean("essentials-compat.prevent-back-into-events-world", true)) return;
        if (eventsWorldName == null || eventsWorldName.isBlank()) return;
        Object user = resolveUser(player.getUniqueId());
        if (user == null || getLastLocationMethod == null || setLastLocationMethod == null) return;
        try {
            Object rawLoc = getLastLocationMethod.invoke(user);
            if (rawLoc instanceof Location last && last.getWorld() != null
                    && last.getWorld().getName().equalsIgnoreCase(eventsWorldName)) {
                Location replacement = (safeFallback != null && safeFallback.getWorld() != null
                        && !safeFallback.getWorld().getName().equalsIgnoreCase(eventsWorldName))
                        ? safeFallback
                        : null;
                setLastLocationMethod.invoke(user, replacement);
            }
        } catch (Throwable ignored) {}
    }

    public void clearTracking(UUID playerId) {
        if (playerId != null) savedStates.remove(playerId);
    }

    private Object resolveUser(UUID playerId) {
        if (!isDetected() || playerId == null) return null;
        try {
            return getUserMethod.invoke(essentialsPlugin, playerId);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean invokeBool(Method method, Object target) {
        if (method == null || target == null) return false;
        try {
            Object result = method.invoke(target);
            return Boolean.TRUE.equals(result);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void invokeSafe(Method method, Object target, Object... args) {
        if (method == null || target == null) return;
        try {
            method.invoke(target, args);
        } catch (Throwable ignored) {}
    }
}
