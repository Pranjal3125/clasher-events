package network.clasher.events.arena;

import network.clasher.events.ClasherEventsPlugin;
import network.clasher.events.model.Arena;
import network.clasher.events.storage.YamlAtomicStorage;
import network.clasher.events.util.FormatUtil;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Manages shared event world creation, spawn editing, zero-dependency Sponge v2
 * tick-batched schematic pasting & auto-pasting, entity cleanup, and optional WorldGuard protection.
 */
public final class ArenaManager {
    private static final List<String> VALID_PHASES = List.of("wave1", "wave2", "final", "audience", "waiting");
    private static final List<String> REQUIRED_PHASES = List.of("wave1", "wave2", "final", "audience");
    public static final int LOBBY_ORIGIN_X = -400;
    public static final int LOBBY_ORIGIN_Y = 100;
    public static final int LOBBY_ORIGIN_Z = 0;
    public static final int WINNER_ORIGIN_X = -600;
    public static final int WINNER_ORIGIN_Y = 100;
    public static final int WINNER_ORIGIN_Z = 0;
    public static final int TOURNAMENT_LOBBY_ORIGIN_X = -800;
    public static final int TOURNAMENT_LOBBY_ORIGIN_Y = 100;
    public static final int TOURNAMENT_LOBBY_ORIGIN_Z = 0;

    private final JavaPlugin plugin;
    private final EventWorldSettings worldSettings;
    private World configuredWorld;
    private final Map<String, Arena> arenas = new LinkedHashMap<>();
    private final Map<String, String> lastPickedByGroup = new java.util.HashMap<>();
    private final Set<String> buildAllowedArenas = new java.util.HashSet<>();
    private final Map<String, List<Runnable>> inFlightPastes = new java.util.HashMap<>();
    private final File pastedMarkerFile;
    private YamlConfiguration pastedMarkers;

    public ArenaManager(JavaPlugin plugin) {
        this.plugin = plugin;
        this.worldSettings = EventWorldSettings.read(plugin.getConfig());
        this.pastedMarkerFile = new File(plugin.getDataFolder(), "pasted-arenas.yml");
    }

    public void load() {
        arenas.clear();
        File file = new File(plugin.getDataFolder(), "arenas.yml");
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection root = yml.getConfigurationSection("arenas");
        if (root != null) {
            for (String id : root.getKeys(false)) {
                ConfigurationSection section = root.getConfigurationSection(id);
                if (section == null) continue;
                arenas.put(id.toLowerCase(Locale.ROOT), new Arena(
                        id,
                        section.getString("display-name", id),
                        section.getString("schematic", id + ".schem"),
                        section.getInt("paste.x"),
                        section.getInt("paste.y"),
                        section.getInt("paste.z"),
                        section
                ));
            }
        }
        pastedMarkers = YamlConfiguration.loadConfiguration(pastedMarkerFile);
    }

    public Arena get(String id) {
        return id == null ? null : arenas.get(id.toLowerCase(Locale.ROOT));
    }

    public boolean exists(String id) {
        return get(id) != null;
    }

    public Set<String> arenaIds() {
        return Collections.unmodifiableSet(arenas.keySet());
    }

    /**
     * Returns all main/FFA event arenas (excluding dedicated 1v1 `duel-*` arenas).
     */
    public List<String> mainArenaIds() {
        List<String> out = new ArrayList<>();
        for (String id : arenas.keySet()) {
            if (!id.startsWith("duel-")) out.add(id);
        }
        return out;
    }

    /**
     * Returns all dedicated 1v1 duel arenas (`duel-*`).
     */
    public List<String> duelArenaIds() {
        List<String> out = new ArrayList<>();
        for (String id : arenas.keySet()) {
            if (id.startsWith("duel-")) out.add(id);
        }
        return out;
    }

    /**
     * Returns all main/FFA arenas belonging to a logical mode group (e.g. "nethpot" -> [nethpot, nethpot-inferno, nethpot-sanctum]).
     */
    public List<String> mainArenasForGroup(String modeOrGroup) {
        List<String> out = new ArrayList<>();
        if (modeOrGroup == null || modeOrGroup.isBlank()) return out;
        String clean = modeOrGroup.trim().toLowerCase(Locale.ROOT);
        if (clean.startsWith("duel-")) clean = clean.substring("duel-".length());
        for (Arena arena : arenas.values()) {
            if (!arena.isDuelArena() && arena.modeGroup().equals(clean)) {
                out.add(arena.id().toLowerCase(Locale.ROOT));
            }
        }
        if (out.isEmpty() && exists(clean) && !clean.startsWith("duel-")) {
            out.add(clean);
        }
        return out;
    }

    /**
     * Returns all dedicated 1v1 duel arenas matching a kit (e.g. "sword" -> [duel-sword, duel-sword-2, duel-sword-3]).
     */
    public List<String> duelArenasForKit(String kitId) {
        List<String> out = new ArrayList<>();
        if (kitId == null || kitId.isBlank()) return out;
        String clean = kitId.trim().toLowerCase(Locale.ROOT);
        String duelGroup = clean.startsWith("duel-") ? clean : "duel-" + clean;
        String baseKit = clean.startsWith("duel-") ? clean.substring("duel-".length()) : clean;
        for (Arena arena : arenas.values()) {
            if (arena.isDuelArena() && (arena.modeGroup().equals(duelGroup) || arena.kitId().equals(baseKit))) {
                out.add(arena.id().toLowerCase(Locale.ROOT));
            }
        }
        if (out.isEmpty() && exists(duelGroup)) {
            out.add(duelGroup);
        }
        return out;
    }

    /**
     * Picks a fresh rotating/random main arena from the mode's 3-arena pool (avoids repeating the last arena back-to-back!).
     */
    public String pickRandomMainArena(String modeOrGroup, java.util.Random rng) {
        List<String> pool = mainArenasForGroup(modeOrGroup);
        if (pool.isEmpty()) {
            return exists(modeOrGroup) ? modeOrGroup.toLowerCase(Locale.ROOT) : "nethpot";
        }
        if (pool.size() == 1) return pool.get(0);
        String key = modeOrGroup.trim().toLowerCase(Locale.ROOT);
        String prev = lastPickedByGroup.get(key);
        List<String> candidates = new ArrayList<>();
        for (String id : pool) {
            if (!id.equals(prev)) candidates.add(id);
        }
        List<String> src = candidates.isEmpty() ? pool : candidates;
        String chosen = src.get((rng != null ? rng : new java.util.Random()).nextInt(src.size()));
        lastPickedByGroup.put(key, chosen);
        return chosen;
    }

    /**
     * Picks a free dedicated 1v1 duel arena matching the requested kit (rotating across all 3 variants!),
     * or falls back to any other free duel arena if all 3 same-kit arenas are simultaneously busy.
     */
    public String pickFreeDuelArena(String kitId, java.util.function.Predicate<String> isBusy, java.util.Random rng) {
        java.util.Random r = rng != null ? rng : new java.util.Random();
        List<String> matching = new ArrayList<>();
        for (String id : duelArenasForKit(kitId)) {
            if (isBusy == null || !isBusy.test(id)) matching.add(id);
        }
        if (!matching.isEmpty()) {
            String key = "duel:" + (kitId == null ? "" : kitId.trim().toLowerCase(Locale.ROOT));
            String prev = lastPickedByGroup.get(key);
            List<String> fresh = new ArrayList<>();
            for (String id : matching) if (!id.equals(prev)) fresh.add(id);
            List<String> src = fresh.isEmpty() ? matching : fresh;
            String chosen = src.get(r.nextInt(src.size()));
            lastPickedByGroup.put(key, chosen);
            return chosen;
        }
        List<String> overflow = new ArrayList<>();
        for (String id : duelArenaIds()) {
            if (isBusy == null || !isBusy.test(id)) overflow.add(id);
        }
        return overflow.isEmpty() ? null : overflow.get(r.nextInt(overflow.size()));
    }

    /**
     * Resolves a dedicated 1v1 duel arena ID for a kit (rotates across its multi-arena pool if multiple exist).
     */
    public String duelArenaId(String kitId) {
        if (kitId == null || kitId.isBlank()) return "duel-nethpot";
        String clean = kitId.trim().toLowerCase(Locale.ROOT);
        if (clean.startsWith("duel-") && exists(clean)) return clean;
        List<String> pool = duelArenasForKit(clean);
        if (!pool.isEmpty()) {
            return pickFreeDuelArena(clean, null, new java.util.Random());
        }
        String candidate = "duel-" + clean;
        return exists(candidate) ? candidate : clean;
    }

    public String sharedWorldName() {
        return worldSettings.name();
    }

    public boolean allowsLocationIn(String worldName) {
        return worldSettings.allowsLocationIn(worldName);
    }

    public boolean usesFlatWorld() {
        return worldSettings.generation() == EventWorldSettings.Generation.FLAT;
    }

    public String worldStatus() {
        World world = Bukkit.getWorld(sharedWorldName());
        String actual;
        if (world == null) actual = "unloaded";
        else if (world.getGenerator() instanceof VoidChunkGenerator) actual = "void";
        else if (world.getGenerator() != null) actual = "custom (" + world.getGenerator().getClass().getName() + ")";
        else actual = world.getWorldType().name().toLowerCase(Locale.ROOT);
        return sharedWorldName() + " (configured " + worldSettings.generation().name().toLowerCase(Locale.ROOT)
                + ", actual " + actual + ")";
    }

    public World getOrCreateSharedWorld(CommandSender sender) {
        String name = sharedWorldName();
        World world = Bukkit.getWorld(name);
        if (world == null) {
            world = worldSettings.worldCreator().createWorld();
        }
        if (world != null && world != configuredWorld) {
            configureArenaWorldRules(world);
            configuredWorld = world;
        }
        if (world == null && sender != null) {
            sender.sendMessage(FormatUtil.mm("<red>Could not load or create shared world '" + FormatUtil.escape(name) + "'.</red>"));
        }
        return world;
    }

    private void configureArenaWorldRules(World world) {
        try {
            world.setDifficulty(Difficulty.NORMAL);
            world.setAutoSave(true);
            world.setGameRule(GameRules.SPAWN_MOBS, false);
            world.setGameRule(GameRules.ADVANCE_WEATHER, false);
            world.setGameRule(GameRules.ADVANCE_TIME, false);
            world.setGameRule(GameRules.SHOW_ADVANCEMENT_MESSAGES, false);
            world.setGameRule(GameRules.RANDOM_TICK_SPEED, 0);
            world.setGameRule(GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER, 0);
            world.setTime(6000L);
            world.setStorm(false);
        } catch (Throwable ignored) {
            // Safe fallback across minor API differences.
        }
    }

    public List<Location> spawns(Arena arena, String phase) {
        List<Location> out = new ArrayList<>();
        if (arena == null) return out;
        World defaultWorld = getOrCreateSharedWorld(null);
        if (defaultWorld == null) return out;
        for (Map<?, ?> row : arena.section().getMapList("spawns." + phase)) {
            Object x = row.get("x"), y = row.get("y"), z = row.get("z");
            if (x instanceof Number nx && y instanceof Number ny && z instanceof Number nz) {
                World targetWorld = defaultWorld;
                Object wObj = row.get("world");
                if (wObj instanceof String wName && !wName.isBlank() && !wName.equalsIgnoreCase(defaultWorld.getName())) {
                    if (!allowsLocationIn(wName)) continue;
                    targetWorld = Bukkit.getWorld(wName);
                    if (targetWorld == null) continue;
                }
                float yaw = row.get("yaw") instanceof Number nyaw ? nyaw.floatValue() : 0.0f;
                float pitch = row.get("pitch") instanceof Number npitch ? npitch.floatValue() : 0.0f;
                out.add(new Location(targetWorld, nx.doubleValue(), ny.doubleValue(), nz.doubleValue(), yaw, pitch));
            }
        }
        return out;
    }

    public Location firstSpawn(Arena arena, String phase) {
        List<Location> points = spawns(arena, phase);
        return points.isEmpty() ? null : points.get(0);
    }

    public void setSpawn(Player player, String arenaId, String phaseName, boolean append) {
        String id = arenaId.toLowerCase(Locale.ROOT);
        String phaseKey = phaseName.toLowerCase(Locale.ROOT);
        if (!VALID_PHASES.contains(phaseKey)) {
            player.sendMessage(FormatUtil.mm("<red>Phase must be wave1, wave2, final, audience, or waiting.</red>"));
            return;
        }
        Arena arena = arenas.get(id);
        if (arena == null) {
            player.sendMessage(FormatUtil.mm("<red>Unknown arena: " + FormatUtil.escape(arenaId) + ". Use /ce arena list.</red>"));
            return;
        }
        String sharedWorld = sharedWorldName();
        String currentWorld = player.getWorld().getName();
        if (!allowsLocationIn(currentWorld) || (!phaseKey.equals("waiting") && !currentWorld.equalsIgnoreCase(sharedWorld))) {
            player.sendMessage(FormatUtil.mm("<red>Stand inside the shared arena world '" + FormatUtil.escape(sharedWorld) + "' before setting this spawn.</red>"));
            return;
        }
        File file = new File(plugin.getDataFolder(), "arenas.yml");
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        String path = "arenas." + id + ".spawns." + phaseKey;
        Location loc = player.getLocation();
        Map<String, Object> spawn = new LinkedHashMap<>();
        if (phaseKey.equals("waiting") && !loc.getWorld().getName().equalsIgnoreCase(sharedWorld)) {
            spawn.put("world", loc.getWorld().getName());
        }
        spawn.put("x", loc.getX());
        spawn.put("y", loc.getY());
        spawn.put("z", loc.getZ());
        spawn.put("yaw", loc.getYaw());
        spawn.put("pitch", loc.getPitch());

        List<Map<?, ?>> points = append ? new ArrayList<>(yml.getMapList(path)) : new ArrayList<>();
        points.add(spawn);
        yml.set(path, points);

        if (YamlAtomicStorage.saveAtomically(yml, file, plugin.getLogger(), "Could not save arena spawn for " + id)) {
            load();
            player.sendMessage(FormatUtil.mm("<green>" + (append ? "Added" : "Set") + " <gold>" + FormatUtil.escape(arena.displayName())
                    + "</gold> <yellow>" + phaseKey + "</yellow> spawn at "
                    + String.format(Locale.ROOT, "%.2f, %.2f, %.2f", loc.getX(), loc.getY(), loc.getZ())
                    + " (" + FormatUtil.escape(loc.getWorld().getName()) + ").</green>"));
        } else {
            player.sendMessage(FormatUtil.mm("<red>Could not save arenas.yml. Check console for details.</red>"));
        }
    }

    public void clearWaitingSpawn(CommandSender sender, String arenaId) {
        String id = arenaId.toLowerCase(Locale.ROOT);
        Arena arena = arenas.get(id);
        if (arena == null) {
            sender.sendMessage(FormatUtil.mm("<red>Unknown arena: " + FormatUtil.escape(arenaId) + "</red>"));
            return;
        }
        File file = new File(plugin.getDataFolder(), "arenas.yml");
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        yml.set("arenas." + id + ".spawns.waiting", null);
        if (YamlAtomicStorage.saveAtomically(yml, file, plugin.getLogger(), "Could not clear waiting spawn for " + id)) {
            load();
            sender.sendMessage(FormatUtil.mm("<green>Cleared custom waiting lobby for <gold>" + FormatUtil.escape(arena.displayName())
                    + "</gold> — it will now fall back to the global Spawn Lobby.</green>"));
        }
    }

    /**
     * Checks whether the arena floor exists in the shared world; if missing and auto-paste is enabled,
     * pastes the bundled schematic asynchronously in tick-batched slices before invoking onReady.
     */
    public void ensureArenaReady(String arenaId, CommandSender feedback, Runnable onReady) {
        Arena arena = get(arenaId);
        if (arena == null) {
            if (onReady != null) onReady.run();
            return;
        }
        World world = getOrCreateSharedWorld(feedback);
        if (world == null) {
            if (onReady != null) onReady.run();
            return;
        }

        String pasteKey = "arena:" + arena.id().toLowerCase(Locale.ROOT);
        List<Runnable> existingWaiters = inFlightPastes.get(pasteKey);
        if (existingWaiters != null) {
            if (onReady != null) existingWaiters.add(onReady);
            return;
        }

        boolean autoPaste = plugin.getConfig().getBoolean("arenas.auto-paste-on-first-use", true);
        if (!autoPaste || isStructureLocked(arena.id()) || isArenaFloorPresent(world, arena)) {
            ensureWorldGuardRegion(world, arena);
            if (onReady != null) onReady.run();
            return;
        }

        List<Runnable> waiters = new ArrayList<>();
        if (onReady != null) waiters.add(onReady);
        inFlightPastes.put(pasteKey, waiters);

        plugin.getLogger().info("Auto-pasting arena '" + arena.id() + "' from " + arena.schematic() + "...");
        if (feedback != null) {
            feedback.sendMessage(FormatUtil.mm("<yellow>Auto-pasting arena <gold>" + FormatUtil.escape(arena.displayName()) + "</gold> (zero-lag batched)...</yellow>"));
        }
        boolean started = pasteArenaAsync(feedback, arena.id(), false, () -> drainPasteWaiters(pasteKey));
        if (!started) {
            drainPasteWaiters(pasteKey);
        }
    }

    private void drainPasteWaiters(String pasteKey) {
        List<Runnable> waiters = inFlightPastes.remove(pasteKey);
        if (waiters == null) return;
        for (Runnable r : waiters) {
            try {
                r.run();
            } catch (Throwable ex) {
                plugin.getLogger().warning("Post-paste callback error for " + pasteKey + ": " + ex.getMessage());
            }
        }
    }

    private boolean isArenaFloorPresent(World world, Arena arena) {
        Location first = firstSpawn(arena, "wave1");
        if (first == null) {
            return pastedMarkers != null && pastedMarkers.getBoolean("pasted." + arena.id().toLowerCase(Locale.ROOT), false);
        }
        Material below = world.getBlockAt(first.getBlockX(), first.getBlockY() - 1, first.getBlockZ()).getType();
        return !below.isAir();
    }

    public boolean pasteArena(CommandSender sender, String id, boolean arenaInUse) {
        return pasteArenaAsync(sender, id, arenaInUse, null);
    }

    public boolean pasteArenaAsync(CommandSender sender, String id, boolean arenaInUse, Runnable onComplete) {
        if (arenaInUse) {
            if (sender != null) sender.sendMessage(FormatUtil.mm("<red>You cannot paste an arena while its event is open or running.</red>"));
            return false;
        }
        Arena arena = get(id);
        if (arena == null) {
            if (sender != null) sender.sendMessage(FormatUtil.mm("<red>Unknown arena: " + FormatUtil.escape(id) + "</red>"));
            return false;
        }
        World world = getOrCreateSharedWorld(sender);
        if (world == null) return false;

        File source = new File(new File(plugin.getDataFolder(), "schematics"), arena.schematic());
        if (!source.isFile()) {
            if (sender != null) sender.sendMessage(FormatUtil.mm("<red>Missing schematic: " + FormatUtil.escape(source.getPath()) + "</red>"));
            return false;
        }

        if (!plugin.isEnabled()) return false;
        int blocksPerTick = Math.max(500, plugin.getConfig().getInt("arenas.paste-blocks-per-tick", 4000));
        // Parse GZIP/NBT asynchronously off main tick thread, then apply tick-batched on main thread
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                SpongeSchematicPaster.ParsedSchematic parsed = SpongeSchematicPaster.parse(source);
                if (!plugin.isEnabled()) return;
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!plugin.isEnabled()) return;
                    SpongeSchematicPaster.pasteBatched(
                            plugin,
                            world,
                            parsed,
                            arena.pasteX(),
                            arena.pasteY(),
                            arena.pasteZ(),
                            blocksPerTick,
                            false,
                            () -> {
                                if (!plugin.isEnabled()) return;
                                clearArenaEntities(world, arena);
                                ensureWorldGuardRegion(world, arena);
                                markPasted(arena.id());
                                if (sender != null) {
                                    sender.sendMessage(FormatUtil.mm("<green>Pasted <gold>" + FormatUtil.escape(arena.displayName())
                                            + "</gold> (" + parsed.nonAirBlockCount() + " blocks, zero-lag batched).</green>"));
                                }
                                if (onComplete != null) onComplete.run();
                            }
                    );
                });
            } catch (Exception ex) {
                plugin.getLogger().severe("Schematic paste failed for " + id + ": " + ex.getMessage());
                if (!plugin.isEnabled()) return;
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!plugin.isEnabled()) return;
                    if (sender != null) {
                        sender.sendMessage(FormatUtil.mm("<red>Paste failed for " + FormatUtil.escape(id) + ": " + FormatUtil.escape(ex.getMessage()) + "</red>"));
                    }
                    if (onComplete != null) onComplete.run();
                });
            }
        });
        return true;
    }

    public Set<String> lockedStructures() {
        Set<String> out = new java.util.LinkedHashSet<>();
        for (String raw : plugin.getConfig().getStringList("setup.locked-structures")) {
            String norm = normalizeStructureId(raw);
            if (!norm.isEmpty()) out.add(norm);
        }
        return out;
    }

    public boolean isStructureLocked(String id) {
        String norm = normalizeStructureId(id);
        return !norm.isEmpty() && lockedStructures().contains(norm);
    }

    public boolean lockStructure(String id) {
        String norm = normalizeStructureId(id);
        if (norm.isEmpty()) return false;
        Set<String> locked = lockedStructures();
        boolean added = locked.add(norm);
        plugin.getConfig().set("setup.locked-structures", new ArrayList<>(locked));
        plugin.saveConfig();
        return added;
    }

    public boolean unlockStructure(String id) {
        String norm = normalizeStructureId(id);
        if (norm.isEmpty()) return false;
        Set<String> locked = lockedStructures();
        boolean removed = locked.remove(norm);
        plugin.getConfig().set("setup.locked-structures", new ArrayList<>(locked));
        plugin.saveConfig();
        return removed;
    }

    public static String normalizeStructureId(String raw) {
        if (raw == null) return "";
        String k = raw.trim().toLowerCase(Locale.ROOT).replace(".schem", "");
        return switch (k) {
            case "spawn", "lobby" -> "lobby";
            case "tournament", "tourney", "tlobby", "tourney-lobby", "tournament-lobby" -> "tournament-lobby";
            case "winner", "podium", "winner-podium" -> "winner-podium";
            default -> k;
        };
    }

    public void pasteAllArenas(CommandSender sender, java.util.function.Predicate<String> inUseCheck) {
        Deque<String> queue = new ArrayDeque<>();
        List<String> skippedLocked = new ArrayList<>();
        for (String id : arenas.keySet()) {
            if (isStructureLocked(id)) {
                skippedLocked.add(id);
            } else if (!inUseCheck.test(id)) {
                queue.addLast(id);
            }
        }
        if (!skippedLocked.isEmpty() && sender != null) {
            sender.sendMessage(FormatUtil.mm("<yellow>🔒 Skipped locked custom arenas:</yellow> <gold>" + String.join(", ", skippedLocked) + "</gold>"));
        }
        if (queue.isEmpty()) {
            if (sender != null) sender.sendMessage(FormatUtil.mm("<yellow>No unlocked idle arenas available to paste.</yellow>"));
            return;
        }
        int total = queue.size();
        if (sender != null) {
            sender.sendMessage(FormatUtil.mm("<yellow>Starting zero-lag batched paste for <gold>" + total
                    + "</gold> PvP arenas (27 Main/FFA + 24 1v1 Duels)...</yellow>"));
        }
        pasteNextInQueue(sender, queue, 0, total);
    }

    private void pasteNextInQueue(CommandSender sender, Deque<String> queue, int done, int total) {
        if (!plugin.isEnabled()) return;
        String next = queue.pollFirst();
        if (next == null) {
            if (sender != null) {
                sender.sendMessage(FormatUtil.mm("<green><bold>✔ All " + total + " arenas pasted and ready for combat!</bold></green>"));
            }
            return;
        }
        int nextDone = done + 1;
        boolean started = pasteArenaAsync(null, next, false, () -> {
            if (sender != null && (nextDone % 10 == 0 || nextDone == total)) {
                sender.sendMessage(FormatUtil.mm("<gray>Arena setup progress:</gray> <gold>" + nextDone + "/" + total
                        + "</gold> <green>pasted</green> <dark_gray>(" + FormatUtil.escape(next) + ")</dark_gray>"));
            }
            pasteNextInQueue(sender, queue, nextDone, total);
        });
        if (!started) {
            if (sender != null) {
                sender.sendMessage(FormatUtil.mm("<yellow>Skipped arena <gold>" + FormatUtil.escape(next) + "</gold> (missing schematic or unavailable).</yellow>"));
            }
            pasteNextInQueue(sender, queue, nextDone, total);
        }
    }

    /**
     * Refreshes and pastes ONLY the 3 Flagship Hubs (Lobby, Winner Podium, Tournament Hall) + Holograms & NPCs!
     */
    public void runHubsOnlySetup(CommandSender sender) {
        if (plugin instanceof ClasherEventsPlugin cep) {
            int refreshed = cep.refreshBundledHubsOnly();
            if (sender != null) {
                sender.sendMessage(FormatUtil.mm("<aqua>Refreshed <white>" + refreshed + "</white> unlocked hub schematics (PvP arenas untouched!).</aqua>"));
            }
        }
        World world = getOrCreateSharedWorld(sender);
        if (world == null) return;
        boolean lockLobby = isStructureLocked("lobby");
        boolean lockWinner = isStructureLocked("winner-podium");
        boolean lockTourney = isStructureLocked("tournament-lobby");
        String wn = world.getName();
        if (!lockLobby) {
            saveLocConfig("locations.lobby", wn, LOBBY_ORIGIN_X + 0.5, LOBBY_ORIGIN_Y + 2.0, LOBBY_ORIGIN_Z + 0.5, 180.0f, 0.0f);
            saveLocConfig("locations.spectator", wn, LOBBY_ORIGIN_X + 0.5, LOBBY_ORIGIN_Y + 2.0, LOBBY_ORIGIN_Z + 0.5, 180.0f, 0.0f);
        }
        if (!lockWinner) {
            saveLocConfig("locations.winner", wn, WINNER_ORIGIN_X + 0.5, WINNER_ORIGIN_Y + 5.0, WINNER_ORIGIN_Z - 5.5, 0.0f, 0.0f);
            saveLocConfig("locations.winner-crowd", wn, WINNER_ORIGIN_X + 0.5, WINNER_ORIGIN_Y + 2.0, WINNER_ORIGIN_Z + 9.5, 180.0f, 0.0f);
        }
        if (!lockTourney) {
            saveLocConfig("locations.tournament-lobby", wn, TOURNAMENT_LOBBY_ORIGIN_X + 0.5, TOURNAMENT_LOBBY_ORIGIN_Y + 2.0, TOURNAMENT_LOBBY_ORIGIN_Z + 0.5, 180.0f, 0.0f);
        }
        plugin.saveConfig();

        Runnable done = () -> {
            if (plugin instanceof ClasherEventsPlugin cep) cep.refreshHolograms();
            if (sender != null) {
                sender.sendMessage(FormatUtil.mm("<green><bold>✔ All unlocked Flagship Hubs, Holograms & Lobby NPCs refreshed!</bold></green>"));
            }
        };
        Runnable stepTourney = lockTourney ? done : () -> pasteStructureAsync(sender, "tournament-lobby.schem",
                "Grand Esports Tournament Hall", TOURNAMENT_LOBBY_ORIGIN_X, TOURNAMENT_LOBBY_ORIGIN_Y, TOURNAMENT_LOBBY_ORIGIN_Z, done);
        Runnable stepWinner = lockWinner ? stepTourney : () -> pasteStructureAsync(sender, "winner-podium.schem",
                "Champions Winner Podium", WINNER_ORIGIN_X, WINNER_ORIGIN_Y, WINNER_ORIGIN_Z, stepTourney);
        if (lockLobby) stepWinner.run();
        else pasteStructureAsync(sender, "lobby.schem", "Grand Event Spawn Lobby", LOBBY_ORIGIN_X, LOBBY_ORIGIN_Y, LOBBY_ORIGIN_Z, stepWinner);
    }

    public boolean resetArena(CommandSender sender, String id, boolean arenaInUse) {
        if (arenaInUse) {
            if (sender != null) sender.sendMessage(FormatUtil.mm("<red>You cannot reset an arena while its event is open or running.</red>"));
            return false;
        }
        return pasteArenaAsync(sender, id, false, null);
    }

    /**
     * Pastes a standalone structure schematic (such as lobby.schem or winner-podium.schem) tick-batched.
     */
    public void pasteStructureAsync(CommandSender sender, String schemFileName, String displayName, int ox, int oy, int oz, Runnable onComplete) {
        World world = getOrCreateSharedWorld(sender);
        if (world == null) return;
        File source = new File(new File(plugin.getDataFolder(), "schematics"), schemFileName);
        if (!source.isFile()) {
            if (sender != null) sender.sendMessage(FormatUtil.mm("<red>Missing schematic: " + FormatUtil.escape(source.getPath()) + "</red>"));
            if (onComplete != null) onComplete.run();
            return;
        }
        if (!plugin.isEnabled()) return;
        int blocksPerTick = Math.max(500, plugin.getConfig().getInt("arenas.paste-blocks-per-tick", 4000));
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                SpongeSchematicPaster.ParsedSchematic parsed = SpongeSchematicPaster.parse(source);
                if (!plugin.isEnabled()) return;
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!plugin.isEnabled()) return;
                    SpongeSchematicPaster.pasteBatched(
                            plugin, world, parsed, ox, oy, oz, blocksPerTick, false, () -> {
                                if (!plugin.isEnabled()) return;
                                markPasted(schemFileName.replace(".schem", ""));
                                if (sender != null) {
                                    sender.sendMessage(FormatUtil.mm("<green>Pasted <gold>" + FormatUtil.escape(displayName)
                                            + "</gold> (" + parsed.nonAirBlockCount() + " blocks).</green>"));
                                }
                                if (onComplete != null) onComplete.run();
                            }
                    );
                });
            } catch (Exception ex) {
                plugin.getLogger().severe("Structure paste failed for " + schemFileName + ": " + ex.getMessage());
                if (!plugin.isEnabled()) return;
                if (onComplete != null) Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!plugin.isEnabled()) return;
                    onComplete.run();
                });
            }
        });
    }

    public void ensureLobbyReady(Runnable onReady) {
        ensureStructureReady("lobby", "lobby.schem", "Grand Event Spawn Lobby",
                LOBBY_ORIGIN_X, LOBBY_ORIGIN_Y, LOBBY_ORIGIN_Z,
                LOBBY_ORIGIN_X, LOBBY_ORIGIN_Y + 1, LOBBY_ORIGIN_Z, onReady);
    }

    public void ensureWinnerPodiumReady(Runnable onReady) {
        ensureStructureReady("winner-podium", "winner-podium.schem", "Champions Winner Podium",
                WINNER_ORIGIN_X, WINNER_ORIGIN_Y, WINNER_ORIGIN_Z,
                WINNER_ORIGIN_X, WINNER_ORIGIN_Y + 4, WINNER_ORIGIN_Z - 6, onReady);
    }

    public void ensureTournamentLobbyReady(Runnable onReady) {
        ensureStructureReady("tournament-lobby", "tournament-lobby.schem", "Grand Esports Tournament Hall",
                TOURNAMENT_LOBBY_ORIGIN_X, TOURNAMENT_LOBBY_ORIGIN_Y, TOURNAMENT_LOBBY_ORIGIN_Z,
                TOURNAMENT_LOBBY_ORIGIN_X, TOURNAMENT_LOBBY_ORIGIN_Y + 1, TOURNAMENT_LOBBY_ORIGIN_Z, onReady);
    }

    private void ensureStructureReady(
            String structId, String schemFile, String displayName,
            int ox, int oy, int oz, int checkX, int checkY, int checkZ, Runnable onReady
    ) {
        World world = getOrCreateSharedWorld(null);
        if (world == null || isStructureLocked(structId)) {
            if (onReady != null) onReady.run();
            return;
        }
        String pasteKey = "struct:" + structId;
        List<Runnable> existingWaiters = inFlightPastes.get(pasteKey);
        if (existingWaiters != null) {
            if (onReady != null) existingWaiters.add(onReady);
            return;
        }
        Material floor = world.getBlockAt(checkX, checkY, checkZ).getType();
        if (!floor.isAir()) {
            if (onReady != null) onReady.run();
            return;
        }
        List<Runnable> waiters = new ArrayList<>();
        if (onReady != null) waiters.add(onReady);
        inFlightPastes.put(pasteKey, waiters);
        pasteStructureAsync(null, schemFile, displayName, ox, oy, oz, () -> {
            if (plugin instanceof ClasherEventsPlugin cep) {
                cep.refreshHolograms();
            }
            drainPasteWaiters(pasteKey);
        });
    }

    /**
     * One-command full turnkey setup (/ce setup [refresh]): creates the shared event world, optionally refreshes
     * bundled architectural schematics + arenas.yml, pastes Grand Event Spawn Lobby,
     * Champions Winner Podium, Grand Esports Tournament Hall, and all 51 arenas (27 Main/FFA + 24 dedicated 1v1 duel arenas),
     * configures locations, and teleports admin to Lobby!
     */
    public void runFullSetup(CommandSender sender, java.util.function.Predicate<String> inUseCheck) {
        runFullSetup(sender, inUseCheck, false);
    }

    public void runFullSetup(CommandSender sender, java.util.function.Predicate<String> inUseCheck, boolean refreshBundled) {
        if (refreshBundled && plugin instanceof ClasherEventsPlugin cep) {
            int refreshed = cep.refreshBundledArenasAndSchematics();
            if (sender != null) {
                sender.sendMessage(FormatUtil.mm("<aqua>Refreshed <white>" + refreshed + "</white> unlocked bundled schematics & arenas.yml from JAR.</aqua>"));
            }
        }
        World world = getOrCreateSharedWorld(sender);
        if (world == null) return;

        boolean lockLobby = isStructureLocked("lobby");
        boolean lockWinner = isStructureLocked("winner-podium");
        boolean lockTourney = isStructureLocked("tournament-lobby");

        // Save turnkey coordinates only for unlocked hubs so custom spawns stay untouched!
        String wn = world.getName();
        if (!lockLobby) {
            saveLocConfig("locations.lobby", wn, LOBBY_ORIGIN_X + 0.5, LOBBY_ORIGIN_Y + 2.0, LOBBY_ORIGIN_Z + 0.5, 180.0f, 0.0f);
            saveLocConfig("locations.spectator", wn, LOBBY_ORIGIN_X + 0.5, LOBBY_ORIGIN_Y + 2.0, LOBBY_ORIGIN_Z + 0.5, 180.0f, 0.0f);
        }
        if (!lockWinner) {
            saveLocConfig("locations.winner", wn, WINNER_ORIGIN_X + 0.5, WINNER_ORIGIN_Y + 5.0, WINNER_ORIGIN_Z - 5.5, 0.0f, 0.0f);
            saveLocConfig("locations.winner-crowd", wn, WINNER_ORIGIN_X + 0.5, WINNER_ORIGIN_Y + 2.0, WINNER_ORIGIN_Z + 9.5, 180.0f, 0.0f);
        }
        if (!lockTourney) {
            saveLocConfig("locations.tournament-lobby", wn, TOURNAMENT_LOBBY_ORIGIN_X + 0.5, TOURNAMENT_LOBBY_ORIGIN_Y + 2.0, TOURNAMENT_LOBBY_ORIGIN_Z + 0.5, 180.0f, 0.0f);
        }
        plugin.saveConfig();

        if (sender != null) {
            sender.sendMessage(FormatUtil.mm("<gold><bold>CLASHER EVENTS SETUP</bold></gold> <gray>— Pasting unlocked hubs & PvP arenas (zero-lag batched)...</gray>"));
            if (lockLobby) sender.sendMessage(FormatUtil.mm("<yellow>🔒 Skipped locked custom build:</yellow> <gold>lobby</gold>"));
            if (lockWinner) sender.sendMessage(FormatUtil.mm("<yellow>🔒 Skipped locked custom build:</yellow> <gold>winner-podium</gold>"));
            if (lockTourney) sender.sendMessage(FormatUtil.mm("<yellow>🔒 Skipped locked custom build:</yellow> <gold>tournament-lobby</gold>"));
            if (!refreshBundled) {
                sender.sendMessage(FormatUtil.mm("<gray>(Tip: Use <yellow>/ce setup lock tournament-lobby</yellow> to protect custom hubs, or <yellow>/ce setup arenas</yellow> to refresh arenas only!)</gray>"));
            }
        }

        Runnable finishArenas = () -> {
            if (plugin instanceof ClasherEventsPlugin cep) {
                cep.refreshHolograms();
            }
            pasteAllArenas(sender, inUseCheck);
            if (!lockLobby && sender instanceof Player admin && admin.isOnline()) {
                admin.teleport(new Location(world, LOBBY_ORIGIN_X + 0.5, LOBBY_ORIGIN_Y + 2.0, LOBBY_ORIGIN_Z + 0.5, 180.0f, 0.0f));
                admin.sendMessage(FormatUtil.mm("<green><bold>Clasher Events Setup Complete!</bold></green> <gray>Inspect with <yellow>/ce tp tournament-lobby</yellow>, <yellow>/ce tp crystal-ffa</yellow>, or <yellow>/ce tp <arena></yellow>!</gray>"));
            }
        };

        Runnable stepTourney = lockTourney
                ? finishArenas
                : () -> pasteStructureAsync(sender, "tournament-lobby.schem", "Grand Esports Tournament Hall",
                        TOURNAMENT_LOBBY_ORIGIN_X, TOURNAMENT_LOBBY_ORIGIN_Y, TOURNAMENT_LOBBY_ORIGIN_Z, finishArenas);

        Runnable stepWinner = lockWinner
                ? stepTourney
                : () -> pasteStructureAsync(sender, "winner-podium.schem", "Champions Winner Podium",
                        WINNER_ORIGIN_X, WINNER_ORIGIN_Y, WINNER_ORIGIN_Z, stepTourney);

        if (lockLobby) {
            stepWinner.run();
        } else {
            pasteStructureAsync(sender, "lobby.schem", "Grand Event Spawn Lobby",
                    LOBBY_ORIGIN_X, LOBBY_ORIGIN_Y, LOBBY_ORIGIN_Z, stepWinner);
        }
    }

    /**
     * Refreshes and pastes ONLY PvP arenas — 100% skips Lobby, Winner Podium, and Tournament Hall!
     */
    public void runArenasOnlySetup(CommandSender sender, java.util.function.Predicate<String> inUseCheck) {
        if (plugin instanceof ClasherEventsPlugin cep) {
            int refreshed = cep.refreshBundledArenasOnly();
            if (sender != null) {
                sender.sendMessage(FormatUtil.mm("<aqua>Refreshed <white>" + refreshed + "</white> arena schematics & arenas.yml (Lobby / Tournament Hall / Winner Podium untouched!).</aqua>"));
            }
        }
        World world = getOrCreateSharedWorld(sender);
        if (world == null) return;
        pasteAllArenas(sender, inUseCheck);
    }

    /**
     * Refreshes and pastes ONLY a single specified arena (e.g. /ce setup crystal-ffa) without touching anything else!
     */
    public void runSingleArenaSetup(CommandSender sender, String arenaId, java.util.function.Predicate<String> inUseCheck) {
        String id = arenaId == null ? "" : arenaId.trim().toLowerCase(Locale.ROOT);
        if (plugin instanceof ClasherEventsPlugin cep) {
            cep.refreshSingleBundledArena(id);
        }
        if (!exists(id)) {
            if (sender != null) sender.sendMessage(FormatUtil.mm("<red>Unknown arena: <white>" + FormatUtil.escape(id) + "</white>. Try <yellow>/ce setup arenas</yellow> or <yellow>/ce arena list</yellow>.</red>"));
            return;
        }
        if (isStructureLocked(id)) {
            if (sender != null) sender.sendMessage(FormatUtil.mm("<yellow>🔒 Arena <gold>" + FormatUtil.escape(id) + "</gold> is locked! Run <white>/ce setup unlock " + FormatUtil.escape(id) + "</white> first if you want to overwrite it.</yellow>"));
            return;
        }
        pasteArenaAsync(sender, id, inUseCheck.test(id), null);
    }

    private void saveLocConfig(String path, String world, double x, double y, double z, float yaw, float pitch) {
        plugin.getConfig().set(path + ".world", world);
        plugin.getConfig().set(path + ".x", x);
        plugin.getConfig().set(path + ".y", y);
        plugin.getConfig().set(path + ".z", z);
        plugin.getConfig().set(path + ".yaw", yaw);
        plugin.getConfig().set(path + ".pitch", pitch);
    }

    public Location sharedHubLocation(World world, String key) {
        return switch (key) {
            case "lobby", "spectator" -> resolveStructureLocation(world, key, LOBBY_ORIGIN_X + 0.5, LOBBY_ORIGIN_Y + 2.0, LOBBY_ORIGIN_Z + 0.5, 180.0f);
            case "winner" -> resolveStructureLocation(world, key, WINNER_ORIGIN_X + 0.5, WINNER_ORIGIN_Y + 5.0, WINNER_ORIGIN_Z - 5.5, 0.0f);
            case "winner-crowd" -> resolveStructureLocation(world, key, WINNER_ORIGIN_X + 0.5, WINNER_ORIGIN_Y + 2.0, WINNER_ORIGIN_Z + 9.5, 180.0f);
            case "tournament-lobby" -> resolveStructureLocation(world, key, TOURNAMENT_LOBBY_ORIGIN_X + 0.5, TOURNAMENT_LOBBY_ORIGIN_Y + 2.0, TOURNAMENT_LOBBY_ORIGIN_Z + 0.5, 180.0f);
            default -> throw new IllegalArgumentException("Unknown event hub: " + key);
        };
    }

    private Location resolveStructureLocation(World sharedWorld, String configKey, double defX, double defY, double defZ, float defYaw) {
        String path = "locations." + configKey;
        String wName = plugin.getConfig().getString(path + ".world", "");
        if (wName != null && wName.equalsIgnoreCase(sharedWorld.getName())) {
            return new Location(
                    sharedWorld,
                    plugin.getConfig().getDouble(path + ".x", defX),
                    plugin.getConfig().getDouble(path + ".y", defY),
                    plugin.getConfig().getDouble(path + ".z", defZ),
                    (float) plugin.getConfig().getDouble(path + ".yaw", defYaw),
                    (float) plugin.getConfig().getDouble(path + ".pitch", 0.0)
            );
        }
        return new Location(sharedWorld, defX, defY, defZ, defYaw, 0.0f);
    }

    /**
     * Teleports an admin directly to the Spawn Lobby, Winner Podium, Crowd Gallery, or any Arena (or its waiting/audience/wave spawn).
     */
    public void teleportAdminToArena(Player admin, String id) {
        teleportAdminToArena(admin, id, null);
    }

    public void teleportAdminToArena(Player admin, String id, String subPhase) {
        String key = id == null ? "" : id.trim().toLowerCase(Locale.ROOT);
        World world = getOrCreateSharedWorld(admin);
        if (world == null) return;

        if (key.equals("lobby") || key.equals("spawn")) {
            ensureLobbyReady(() -> {
                Location loc = sharedHubLocation(world, "lobby");
                admin.teleport(loc);
                admin.sendMessage(FormatUtil.mm("<green>Teleported to <gold>Grand Event Spawn Lobby</gold>!</green>"));
            });
            return;
        }
        if (key.equals("winner") || key.equals("podium")) {
            ensureWinnerPodiumReady(() -> {
                Location loc = sharedHubLocation(world, "winner");
                admin.teleport(loc);
                admin.sendMessage(FormatUtil.mm("<green>Teleported to <gold>Champions Winner Podium</gold>!</green>"));
            });
            return;
        }
        if (key.equals("crowd") || key.equals("winner-crowd")) {
            ensureWinnerPodiumReady(() -> {
                Location loc = sharedHubLocation(world, "winner-crowd");
                admin.teleport(loc);
                admin.sendMessage(FormatUtil.mm("<green>Teleported to <gold>Winner Hall Crowd Area</gold>!</green>"));
            });
            return;
        }
        if (key.equals("tournament-lobby") || key.equals("tourney-lobby") || key.equals("tlobby") || key.equals("tournament")) {
            ensureTournamentLobbyReady(() -> {
                Location loc = sharedHubLocation(world, "tournament-lobby");
                admin.teleport(loc);
                admin.sendMessage(FormatUtil.mm("<green>Teleported to <gold>Grand Esports Tournament Hall</gold>!</green>"));
            });
            return;
        }

        Arena arena = get(id);
        if (arena == null) {
            admin.sendMessage(FormatUtil.mm("<red>Unknown target: " + FormatUtil.escape(id) + ". Try <yellow>lobby</yellow>, <yellow>winner</yellow>, or <yellow>/ce arena list</yellow>.</red>"));
            return;
        }
        String requestedPhase = subPhase == null ? "" : subPhase.trim().toLowerCase(Locale.ROOT);
        Location dest = null;
        String labelSuffix = "";
        if (!requestedPhase.isEmpty() && VALID_PHASES.contains(requestedPhase)) {
            dest = firstSpawn(arena, requestedPhase);
            if (dest != null) labelSuffix = " (" + requestedPhase + ")";
        }
        if (dest == null) dest = firstSpawn(arena, "audience");
        if (dest == null) dest = firstSpawn(arena, "wave1");
        if (dest == null) {
            dest = new Location(world, arena.centerX(), arena.pasteY() + 6.0, arena.centerZ());
        }
        admin.teleport(dest);
        boolean pasted = isArenaFloorPresent(world, arena);
        admin.sendMessage(FormatUtil.mm("<green>Teleported to <gold>" + FormatUtil.escape(arena.displayName() + labelSuffix) + "</gold></green>"
                + (pasted ? "" : " <yellow>(Not pasted yet — run <white>/ce arena paste " + FormatUtil.escape(arena.id()) + "</white> or <white>/ce setup refresh</white>)</yellow>")));
    }

    public void clearArenaEntities(String arenaId) {
        Arena arena = get(arenaId);
        World world = Bukkit.getWorld(sharedWorldName());
        if (arena != null && world != null) {
            clearArenaEntities(world, arena);
        }
    }

    public void validateArena(CommandSender sender, String id) {
        Arena arena = get(id);
        if (arena == null) {
            sender.sendMessage(FormatUtil.mm("<red>Unknown arena: " + FormatUtil.escape(id) + "</red>"));
            return;
        }
        File schematic = new File(new File(plugin.getDataFolder(), "schematics"), arena.schematic());
        List<String> missing = new ArrayList<>();
        if (!schematic.isFile()) missing.add("schematic file");
        for (String phaseName : REQUIRED_PHASES) {
            if (spawns(arena, phaseName).isEmpty()) missing.add(phaseName + " spawn");
        }
        if (missing.isEmpty()) {
            World world = Bukkit.getWorld(sharedWorldName());
            boolean pasted = world != null && isArenaFloorPresent(world, arena);
            boolean hasWaiting = !spawns(arena, "waiting").isEmpty();
            sender.sendMessage(FormatUtil.mm("<green>" + FormatUtil.escape(arena.displayName())
                    + " validation passed.</green> <gray>(Pasted: " + (pasted ? "<green>YES</green>" : "<yellow>NO</yellow>")
                    + ", Waiting Lobby: " + (hasWaiting ? "<green>PER-ARENA</green>" : "<aqua>GLOBAL</aqua>") + ")</gray>"));
        } else {
            sender.sendMessage(FormatUtil.mm("<red>" + FormatUtil.escape(arena.displayName()) + " missing: " + FormatUtil.escape(String.join(", ", missing)) + "</red>"));
        }
    }

    public void ensureAllWorldGuardRegions() {
        if (!hasWorldGuard()) {
            plugin.getLogger().info("WorldGuard not installed; using Clasher Events built-in arena protection.");
            return;
        }
        World world = getOrCreateSharedWorld(null);
        if (world == null) return;
        for (Arena arena : arenas.values()) {
            ensureWorldGuardRegion(world, arena);
        }
    }

    public void setArenaBuildAllowed(String arenaId, boolean allowed) {
        if (arenaId == null) return;
        String key = arenaId.toLowerCase(Locale.ROOT);
        if (allowed) buildAllowedArenas.add(key);
        else buildAllowedArenas.remove(key);

        if (!hasWorldGuard()) return;
        Arena arena = get(arenaId);
        World world = Bukkit.getWorld(sharedWorldName());
        if (arena == null || world == null) return;
        try {
            WorldGuardRegions.setBuildAllowed(world, arena, allowed);
        } catch (Throwable ex) {
            plugin.getLogger().warning("Could not update WorldGuard build flag: " + ex.getMessage());
        }
    }

    public void addArenaBuilder(String arenaId, UUID playerId) {
        if (!hasWorldGuard()) return;
        Arena arena = get(arenaId);
        World world = Bukkit.getWorld(sharedWorldName());
        if (arena == null || world == null) return;
        try {
            WorldGuardRegions.addBuilder(world, arena, playerId);
        } catch (Throwable ex) {
            plugin.getLogger().warning("Could not add arena member to WorldGuard region: " + ex.getMessage());
        }
    }

    private boolean hasWorldGuard() {
        return Bukkit.getPluginManager().isPluginEnabled("WorldGuard");
    }

    private void ensureWorldGuardRegion(World world, Arena arena) {
        if (!hasWorldGuard() || !arena.hasBounds()) return;
        try {
            WorldGuardRegions.configure(world, arena, buildAllowedArenas.contains(arena.id().toLowerCase(Locale.ROOT)));
        } catch (Throwable ex) {
            plugin.getLogger().warning("Could not configure WorldGuard region for " + arena.id() + ": " + ex.getMessage());
        }
    }

    private void markPasted(String arenaId) {
        if (pastedMarkers == null) pastedMarkers = new YamlConfiguration();
        pastedMarkers.set("pasted." + arenaId.toLowerCase(Locale.ROOT), true);
        pastedMarkers.set("updated-at." + arenaId.toLowerCase(Locale.ROOT), System.currentTimeMillis());
        YamlAtomicStorage.saveAtomically(pastedMarkers, pastedMarkerFile, plugin.getLogger(), "Could not save pasted-arenas.yml");
    }

    private void clearArenaEntities(World world, Arena arena) {
        double minX = arena.minX(), minY = arena.minY(), minZ = arena.minZ();
        double maxX = arena.maxX(), maxY = arena.maxY(), maxZ = arena.maxZ();
        Location center = new Location(world, (minX + maxX) / 2.0, (minY + maxY) / 2.0, (minZ + maxZ) / 2.0);
        for (Entity entity : world.getNearbyEntities(
                center,
                Math.max(1.0, (maxX - minX) / 2.0),
                Math.max(1.0, (maxY - minY) / 2.0),
                Math.max(1.0, (maxZ - minZ) / 2.0)
        )) {
            if (!(entity instanceof Player)) entity.remove();
        }
    }
}
