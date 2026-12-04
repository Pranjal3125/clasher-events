package network.clasher.events;

import network.clasher.events.arena.ArenaBlockTracker;
import network.clasher.events.arena.ArenaManager;
import network.clasher.events.command.EventCommands;
import network.clasher.events.gui.EventGui;
import network.clasher.events.hook.ClasherEventsExpansion;
import network.clasher.events.hook.EssentialsHook;
import network.clasher.events.hud.EventHudManager;
import network.clasher.events.hud.HologramManager;
import network.clasher.events.hud.LobbyNpcManager;
import network.clasher.events.kit.KitManager;
import network.clasher.events.match.CasualDuelManager;
import network.clasher.events.match.CombatAttribution;
import network.clasher.events.match.CombatBorders;
import network.clasher.events.match.EventManager;
import network.clasher.events.match.WarmupFfaManager;
import network.clasher.events.notify.DiscordWebhookNotifier;
import network.clasher.events.schedule.EventScheduler;
import network.clasher.events.storage.DataStore;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.List;

/**
 * Clasher Events v2.0 entry point. Wires bundled assets, async atomic persistence,
 * void world & zero-dependency Sponge schematic paster, tick-batched rollback,
 * live HUD, auto-scheduler, Discord webhooks, optional PlaceholderAPI, GUIs, and commands.
 */
public final class ClasherEventsPlugin extends JavaPlugin {
    private static final List<String> BUNDLED_ASSETS = List.of(
            "arenas.yml",
            "schematics/lobby.schem",
            "schematics/winner-podium.schem",
            "schematics/tournament-lobby.schem",
            "schematics/nethpot.schem",
            "schematics/axe-shield.schem",
            "schematics/build-uhc.schem",
            "schematics/sword.schem",
            "schematics/uhc.schem",
            "schematics/crystal.schem",
            "schematics/crystal-ffa.schem",
            "schematics/smp.schem",
            "schematics/diamond-pot.schem",
            "schematics/duel-nethpot.schem",
            "schematics/duel-axe-shield.schem",
            "schematics/duel-build-uhc.schem",
            "schematics/duel-sword.schem",
            "schematics/duel-uhc.schem",
            "schematics/duel-crystal.schem",
            "schematics/duel-smp.schem",
            "schematics/duel-diamond-pot.schem",
            "kits/nethpot.yml",
            "kits/axe-shield.yml",
            "kits/build-uhc.yml",
            "kits/sword.yml",
            "kits/uhc.yml",
            "kits/crystal.yml",
            "kits/smp.yml",
            "kits/diamond-pot.yml"
    );

    private DataStore dataStore;
    private ArenaManager arenaManager;
    private KitManager kitManager;
    private EventManager eventManager;
    private CasualDuelManager casualDuels;
    private WarmupFfaManager warmupFfa;
    private EventScheduler scheduler;
    private HologramManager holograms;
    private LobbyNpcManager lobbyNpcs;
    private EssentialsHook essentialsHook;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        for (String resource : BUNDLED_ASSETS) {
            if (!new File(getDataFolder(), resource).exists()) {
                saveResource(resource, false);
            }
        }

        this.dataStore = new DataStore(getDataFolder(), getLogger());
        this.arenaManager = new ArenaManager(this);
        this.kitManager = new KitManager(getDataFolder());
        arenaManager.load();
        kitManager.load();
        arenaManager.ensureAllWorldGuardRegions();

        ArenaBlockTracker blockTracker = new ArenaBlockTracker();
        this.essentialsHook = new EssentialsHook(this);
        EventHudManager hud = new EventHudManager(this);
        hud.setEssentialsHook(essentialsHook);
        this.holograms = new HologramManager(this, arenaManager, dataStore);
        DiscordWebhookNotifier discord = new DiscordWebhookNotifier(this);

        CombatBorders borders = new CombatBorders(this);
        CombatAttribution attribution = new CombatAttribution();
        Bukkit.getPluginManager().registerEvents(borders, this);
        Bukkit.getPluginManager().registerEvents(attribution, this);
        Bukkit.getScheduler().runTaskTimer(this, borders::tick, 1L, 1L);
        this.eventManager = new EventManager(this, arenaManager, kitManager, dataStore, blockTracker, hud, discord, borders);
        eventManager.setCombatAttribution(attribution);
        eventManager.setEssentialsHook(essentialsHook);
        eventManager.setHolograms(holograms);
        this.casualDuels = new CasualDuelManager(this, arenaManager, kitManager, dataStore, eventManager, hud, borders);
        casualDuels.setCombatAttribution(attribution);
        casualDuels.setEssentialsHook(essentialsHook);
        eventManager.setCasualDuels(casualDuels);
        this.warmupFfa = new WarmupFfaManager(this, arenaManager, kitManager, dataStore, eventManager, hud, borders);
        warmupFfa.setCombatAttribution(attribution);
        warmupFfa.setEssentialsHook(essentialsHook);
        eventManager.setWarmupFfa(warmupFfa);
        casualDuels.setWarmupFfa(warmupFfa);
        warmupFfa.setCasualDuels(casualDuels);
        EventGui eventGui = new EventGui(this, arenaManager, eventManager, kitManager);
        eventManager.setGui(eventGui);
        this.lobbyNpcs = new LobbyNpcManager(this, arenaManager, eventManager, casualDuels, warmupFfa, eventGui);
        eventManager.setLobbyNpcs(lobbyNpcs);
        EventCommands commands = new EventCommands(this, arenaManager, kitManager, eventManager, eventGui);

        registerCommand("ce", commands);
        registerCommand("event", commands);
        registerCommand("latejoin", commands);

        Bukkit.getPluginManager().registerEvents(eventManager, this);
        Bukkit.getPluginManager().registerEvents(casualDuels, this);
        Bukkit.getPluginManager().registerEvents(warmupFfa, this);
        Bukkit.getPluginManager().registerEvents(holograms, this);
        Bukkit.getPluginManager().registerEvents(lobbyNpcs, this);
        Bukkit.getPluginManager().registerEvents(eventGui, this);

        this.scheduler = new EventScheduler(this, eventManager);
        scheduler.start();
        lobbyNpcs.start();

        // Spawn/refresh 3D Lobby, Tournament Hall & Winner Podium holograms + 4 Clickable Lobby NPCs cleanly!
        Bukkit.getScheduler().runTaskLater(this, this::refreshHolograms, 20L);

        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            try {
                new ClasherEventsExpansion(this, eventManager, dataStore).register();
                getLogger().info("Hooked into PlaceholderAPI (%clasherevents_*%).");
            } catch (Throwable ex) {
                getLogger().warning("PlaceholderAPI hook failed: " + ex.getMessage());
            }
        }

        getLogger().info("Clasher Events v" + getPluginMeta().getVersion()
                + " enabled (" + arenaManager.arenaIds().size() + " arenas, "
                + kitManager.kitIds().size() + " kits, world: " + arenaManager.sharedWorldName() + ")");
    }

    public EssentialsHook essentialsHook() {
        return essentialsHook;
    }

    public void reloadAll() {
        reloadConfig();
        if (essentialsHook != null) essentialsHook.detect();
        if (arenaManager != null) arenaManager.load();
        if (kitManager != null) kitManager.load();
        if (holograms != null) holograms.markNeedsPurge();
        refreshHolograms();
    }

    public void refreshHolograms() {
        if (eventManager != null) {
            eventManager.refreshHologramsSafe();
        } else if (holograms != null) {
            holograms.refreshAll(null);
        }
        if (lobbyNpcs != null) {
            lobbyNpcs.respawnAll();
        }
    }

    /**
     * Re-extracts unlocked bundled schematics and arenas.yml from the plugin JAR (used by /ce setup refresh).
     */
    public int refreshBundledArenasAndSchematics() {
        int count = 0;
        for (String resource : BUNDLED_ASSETS) {
            if (resource.equals("arenas.yml")) {
                saveResource(resource, true);
                count++;
            } else if (resource.startsWith("schematics/")) {
                String id = resource.substring("schematics/".length()).replace(".schem", "");
                if (arenaManager != null && arenaManager.isStructureLocked(id)) continue;
                saveResource(resource, true);
                count++;
            } else if (!new File(getDataFolder(), resource).exists()) {
                saveResource(resource, false);
                count++;
            }
        }
        if (arenaManager != null) arenaManager.load();
        return count;
    }

    /**
     * Re-extracts ONLY PvP arena schematics + arenas.yml — never touches Lobby, Tournament Hall, or Winner Podium!
     */
    public int refreshBundledArenasOnly() {
        int count = 0;
        for (String resource : BUNDLED_ASSETS) {
            if (resource.equals("arenas.yml")) {
                saveResource(resource, true);
                count++;
            } else if (resource.startsWith("schematics/")) {
                String id = resource.substring("schematics/".length()).replace(".schem", "");
                if (id.equals("lobby") || id.equals("tournament-lobby") || id.equals("winner-podium")) continue;
                if (arenaManager != null && arenaManager.isStructureLocked(id)) continue;
                saveResource(resource, true);
                count++;
            }
        }
        if (arenaManager != null) arenaManager.load();
        return count;
    }

    /**
     * Re-extracts arenas.yml and a single arena's schematic from the JAR (e.g. /ce setup crystal-ffa).
     */
    public void refreshSingleBundledArena(String arenaId) {
        saveResource("arenas.yml", true);
        String schemPath = "schematics/" + arenaId + ".schem";
        if (BUNDLED_ASSETS.contains(schemPath)) {
            saveResource(schemPath, true);
        }
        if (arenaManager != null) arenaManager.load();
    }

    /**
     * Re-extracts all 8 default competitive kits from the plugin JAR (used by /ce kit refresh-defaults).
     */
    public int refreshBundledKits() {
        int count = 0;
        for (String resource : BUNDLED_ASSETS) {
            if (resource.startsWith("kits/")) {
                saveResource(resource, true);
                count++;
            }
        }
        if (kitManager != null) kitManager.load();
        return count;
    }

    @Override
    public void onDisable() {
        if (scheduler != null) {
            scheduler.stop();
        }
        if (casualDuels != null) {
            casualDuels.shutdown();
        }
        if (warmupFfa != null) {
            warmupFfa.shutdown();
        }
        if (lobbyNpcs != null) {
            lobbyNpcs.stop();
            lobbyNpcs.removeAll();
        }
        if (eventManager != null) {
            eventManager.shutdown();
        }
        if (holograms != null) {
            holograms.removeAll();
        }
        if (dataStore != null) {
            dataStore.flushAndShutdown();
        }
    }

    private void registerCommand(String name, EventCommands handler) {
        PluginCommand cmd = getCommand(name);
        if (cmd != null) {
            cmd.setExecutor(handler);
            cmd.setTabCompleter(handler);
        }
    }
}
