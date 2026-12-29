package network.clasher.events.hud;

import network.clasher.events.arena.ArenaManager;
import network.clasher.events.gui.EventGui;
import network.clasher.events.match.CasualDuelManager;
import network.clasher.events.match.EventManager;
import network.clasher.events.match.WarmupFfaManager;
import network.clasher.events.util.FormatUtil;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Native Paper 26.2 Clickable Lobby & Tournament Hall NPC Statues (v3.1.0) — ZERO external NPC plugins required!
 * Spawns 6 non-persistent, zero-tick-overhead (setCanTick=false) Hero NPCs in the Celestial Zenith Main Lobby
 * and 4 Concierge NPCs in the Colosseum Tournament Hall (10 total) with independent per-hub chunk isolation:
 *
 * Main Lobby (-400, 100, 0):
 *  1. join_event    (-402.5, 103.0, -7.5)
 *  2. duel_queue    (-396.5, 103.0, -7.5)
 *  3. warmup_ffa    (-407.5, 103.0, -4.5)
 *  4. leaderboards  (-391.5, 103.0, -4.5)
 *  5. party_manager (-410.5, 103.0, -0.5)
 *  6. kit_editor    (-388.5, 103.0, -0.5)
 *
 * Tournament Hall (-800, 100, 0):
 *  7. tourney_squad   (-803.5, 103.0, -7.5)
 *  8. tourney_bracket (-795.5, 103.0, -7.5)
 *  9. tourney_kit     (-808.5, 103.0, -4.5)
 * 10. tourney_leave   (-790.5, 103.0, -4.5)
 */
public final class LobbyNpcManager implements Listener {
    private static final Color LABEL_BG = Color.fromARGB(120, 8, 12, 22);
    private static final Display.Brightness FULL_BRIGHT = new Display.Brightness(15, 15);
    private static final List<String> MAIN_NPC_IDS = List.of(
            "join_event", "duel_queue", "warmup_ffa", "leaderboards", "party_manager", "kit_editor"
    );
    private static final List<String> TOURNEY_NPC_IDS = List.of(
            "tourney_squad", "tourney_bracket", "tourney_kit", "tourney_leave"
    );
    private static final Set<String> MAIN_NPC_SET = new HashSet<>(MAIN_NPC_IDS);
    private static final Set<String> TOURNEY_NPC_SET = new HashSet<>(TOURNEY_NPC_IDS);

    private final JavaPlugin plugin;
    private final ArenaManager arenas;
    private final EventManager events;
    private final CasualDuelManager duels;
    private final WarmupFfaManager warmupFfa;
    private final EventGui gui;
    private final NamespacedKey npcKey;
    private final NamespacedKey npcLabelKey;
    private final Map<UUID, Long> clickCooldown = new HashMap<>();
    private final Map<String, UUID> activeStands = new HashMap<>();
    private final Map<String, UUID> activeLabels = new HashMap<>();
    private final Map<String, String> lastLabelText = new HashMap<>();
    private BukkitTask refreshTask;
    private boolean pendingMainSpawnCheck;
    private boolean pendingTourneySpawnCheck;

    public LobbyNpcManager(
            JavaPlugin plugin,
            ArenaManager arenas,
            EventManager events,
            CasualDuelManager duels,
            WarmupFfaManager warmupFfa,
            EventGui gui
    ) {
        this.plugin = plugin;
        this.arenas = arenas;
        this.events = events;
        this.duels = duels;
        this.warmupFfa = warmupFfa;
        this.gui = gui;
        this.npcKey = new NamespacedKey(plugin, "lobby_npc_id");
        this.npcLabelKey = new NamespacedKey(plugin, "lobby_npc_label");
    }

    public boolean isEnabled() {
        return plugin.getConfig().getBoolean("lobby-npcs.enabled", true);
    }

    public void start() {
        stop();
        // Refresh live labels every 5 seconds — ONLY for hubs whose chunks are already loaded!
        refreshTask = Bukkit.getScheduler().runTaskTimer(plugin, this::refreshLiveLabelsOnly, 100L, 100L);
    }

    public void stop() {
        if (refreshTask != null) {
            refreshTask.cancel();
            refreshTask = null;
        }
    }

    /**
     * Loads Main Lobby and Tournament Hall NPC chunks, purges any stacked legacy persistent entities,
     * and spawns all 6 Main Lobby Hero NPCs + 4 Tournament Hall Concierge NPCs cleanly.
     */
    public void respawnAll() {
        World world = Bukkit.getWorld(arenas.sharedWorldName());
        if (world == null) return;

        loadChunks(world, mainNpcChunkCoords());
        loadChunks(world, tourneyNpcChunkCoords());
        int purged = purgeAllInWorld(world);
        if (purged > 20) {
            plugin.getLogger().info("Cleaned up " + purged + " legacy/duplicate Lobby NPC entities.");
        }
        if (!isEnabled()) return;

        spawnMainLobbyNpcs(world);
        spawnTourneyLobbyNpcs(world);
    }

    private void respawnMainLobby(World world) {
        if (!isEnabled()) return;
        purgeHubInChunks(world, mainNpcChunkCoords(), MAIN_NPC_SET);
        spawnMainLobbyNpcs(world);
    }

    private void respawnTourneyLobby(World world) {
        if (!isEnabled()) return;
        purgeHubInChunks(world, tourneyNpcChunkCoords(), TOURNEY_NPC_SET);
        spawnTourneyLobbyNpcs(world);
    }

    private void spawnMainLobbyNpcs(World world) {
        int lx = ArenaManager.LOBBY_ORIGIN_X;
        int ly = ArenaManager.LOBBY_ORIGIN_Y;
        int lz = ArenaManager.LOBBY_ORIGIN_Z;
        if (world.getBlockAt(lx, ly + 1, lz).getType().isAir()) return;

        // 6-Pedestal Hero NPC Concierge Crescent (pedestal dy=2, stand dy=3.0)
        spawnHeroNpc(world, new Location(world, lx - 2.5, ly + 3.0, lz - 7.5, -20.5f, 0f),
                "join_event",
                Material.GOLDEN_HELMET, Material.GOLDEN_CHESTPLATE, Material.NETHERITE_LEGGINGS, Material.GOLDEN_BOOTS,
                Material.NETHERITE_SWORD, Material.TOTEM_OF_UNDYING,
                buildJoinEventLabel());

        spawnHeroNpc(world, new Location(world, lx + 3.5, ly + 3.0, lz - 7.5, 20.5f, 0f),
                "duel_queue",
                Material.DIAMOND_HELMET, Material.DIAMOND_CHESTPLATE, Material.DIAMOND_LEGGINGS, Material.DIAMOND_BOOTS,
                Material.DIAMOND_SWORD, Material.SHIELD,
                buildDuelQueueLabel());

        spawnHeroNpc(world, new Location(world, lx - 7.5, ly + 3.0, lz - 4.5, -58.0f, 0f),
                "warmup_ffa",
                Material.IRON_HELMET, Material.DIAMOND_CHESTPLATE, Material.IRON_LEGGINGS, Material.IRON_BOOTS,
                Material.DIAMOND_AXE, Material.GOLDEN_APPLE,
                buildWarmupFfaLabel());

        spawnHeroNpc(world, new Location(world, lx + 8.5, ly + 3.0, lz - 4.5, 58.0f, 0f),
                "leaderboards",
                Material.GOLDEN_HELMET, Material.GOLDEN_CHESTPLATE, Material.GOLDEN_LEGGINGS, Material.GOLDEN_BOOTS,
                Material.NETHER_STAR, Material.WRITABLE_BOOK,
                buildLeaderboardsLabel());

        spawnHeroNpc(world, new Location(world, lx - 10.5, ly + 3.0, lz - 0.5, -85.0f, 0f),
                "party_manager",
                Material.LEATHER_HELMET, Material.IRON_CHESTPLATE, Material.IRON_LEGGINGS, Material.IRON_BOOTS,
                Material.CAKE, Material.AMETHYST_SHARD,
                buildPartyManagerLabel());

        spawnHeroNpc(world, new Location(world, lx + 11.5, ly + 3.0, lz - 0.5, 85.0f, 0f),
                "kit_editor",
                Material.IRON_HELMET, Material.CHAINMAIL_CHESTPLATE, Material.IRON_LEGGINGS, Material.IRON_BOOTS,
                Material.ANVIL, Material.ENCHANTED_BOOK,
                buildKitEditorLabel());
    }

    private void spawnTourneyLobbyNpcs(World world) {
        int tx = ArenaManager.TOURNAMENT_LOBBY_ORIGIN_X;
        int ty = ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Y;
        int tz = ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Z;
        if (world.getBlockAt(tx, ty + 1, tz).getType().isAir()) return;

        // 4 Clickable Tournament Hall Concierge NPCs (pedestal dy=2, stand dy=3.0)
        spawnHeroNpc(world, new Location(world, tx - 3.5, ty + 3.0, tz - 7.5, -22.0f, 0f),
                "tourney_squad",
                Material.GOLDEN_HELMET, Material.DIAMOND_CHESTPLATE, Material.GOLDEN_LEGGINGS, Material.GOLDEN_BOOTS,
                Material.TOTEM_OF_UNDYING, Material.SHIELD,
                buildTourneySquadLabel());

        spawnHeroNpc(world, new Location(world, tx + 4.5, ty + 3.0, tz - 7.5, 22.0f, 0f),
                "tourney_bracket",
                Material.NETHERITE_HELMET, Material.NETHERITE_CHESTPLATE, Material.NETHERITE_LEGGINGS, Material.NETHERITE_BOOTS,
                Material.FILLED_MAP, Material.NETHER_STAR,
                buildTourneyBracketLabel());

        spawnHeroNpc(world, new Location(world, tx - 8.5, ty + 3.0, tz - 4.5, -58.0f, 0f),
                "tourney_kit",
                Material.DIAMOND_HELMET, Material.IRON_CHESTPLATE, Material.DIAMOND_LEGGINGS, Material.IRON_BOOTS,
                Material.ANVIL, Material.BELL,
                buildTourneyKitLabel());

        spawnHeroNpc(world, new Location(world, tx + 9.5, ty + 3.0, tz - 4.5, 58.0f, 0f),
                "tourney_leave",
                Material.IRON_HELMET, Material.LEATHER_CHESTPLATE, Material.IRON_LEGGINGS, Material.LEATHER_BOOTS,
                Material.DARK_OAK_DOOR, Material.ENDER_PEARL,
                buildTourneyLeaveLabel());
    }

    private void refreshLiveLabelsOnly() {
        if (!isEnabled()) return;
        World world = Bukkit.getWorld(arenas.sharedWorldName());
        if (world == null) return;

        // Per-hub isolation: Main Lobby updates independently even if Tournament Hall is unloaded!
        int lx = ArenaManager.LOBBY_ORIGIN_X;
        int ly = ArenaManager.LOBBY_ORIGIN_Y;
        int lz = ArenaManager.LOBBY_ORIGIN_Z;
        if (areChunksLoaded(world, mainNpcChunkCoords()) && !world.getBlockAt(lx, ly + 1, lz).getType().isAir()) {
            if (!trackedEntitiesAlive(world, MAIN_NPC_IDS)) {
                respawnMainLobby(world);
            } else {
                pruneUntrackedDuplicatesInChunks(world, mainNpcChunkCoords(), MAIN_NPC_SET);
                updateLabelsFor(MAIN_NPC_IDS);
            }
        }

        // Per-hub isolation: Tournament Hall updates independently even if Main Lobby is unloaded!
        int tx = ArenaManager.TOURNAMENT_LOBBY_ORIGIN_X;
        int ty = ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Y;
        int tz = ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Z;
        if (areChunksLoaded(world, tourneyNpcChunkCoords()) && !world.getBlockAt(tx, ty + 1, tz).getType().isAir()) {
            if (!trackedEntitiesAlive(world, TOURNEY_NPC_IDS)) {
                respawnTourneyLobby(world);
            } else {
                pruneUntrackedDuplicatesInChunks(world, tourneyNpcChunkCoords(), TOURNEY_NPC_SET);
                updateLabelsFor(TOURNEY_NPC_IDS);
            }
        }
    }

    private void updateLabelsFor(List<String> npcIds) {
        for (String id : npcIds) {
            UUID labelId = activeLabels.get(id);
            if (labelId == null) continue;
            Entity entity = Bukkit.getEntity(labelId);
            if (!(entity instanceof TextDisplay td) || !td.isValid()) continue;
            String nextText = buildLabelFor(id);
            if (!nextText.equals(lastLabelText.get(id))) {
                td.text(FormatUtil.mm(nextText));
                lastLabelText.put(id, nextText);
            }
        }
    }

    private String buildLabelFor(String id) {
        return switch (id) {
            case "join_event" -> buildJoinEventLabel();
            case "duel_queue" -> buildDuelQueueLabel();
            case "warmup_ffa" -> buildWarmupFfaLabel();
            case "leaderboards" -> buildLeaderboardsLabel();
            case "party_manager" -> buildPartyManagerLabel();
            case "kit_editor" -> buildKitEditorLabel();
            case "tourney_squad" -> buildTourneySquadLabel();
            case "tourney_bracket" -> buildTourneyBracketLabel();
            case "tourney_kit" -> buildTourneyKitLabel();
            case "tourney_leave" -> buildTourneyLeaveLabel();
            default -> "";
        };
    }

    private enum EntryAction { JOIN, SPECTATE, VOTE, IDLE }

    private EntryAction entryAction() {
        if (events.isEventOpen()) return EntryAction.JOIN;
        if (events.isWatchable()) return EntryAction.SPECTATE;
        if (events.isModeVoteOpen()) return EntryAction.VOTE;
        return EntryAction.IDLE;
    }

    private String buildJoinEventLabel() {
        String modeLabel = events.eventMode() == network.clasher.events.model.EventMode.TOURNAMENT
                ? events.squads().formatLabel() + " Tourney"
                : events.eventMode().displayName();
        return switch (entryAction()) {
            case JOIN -> "<gradient:#FFD700:#FF8C00><bold>⚔ JOIN EVENT ⚔</bold></gradient>\n<white>" + FormatUtil.escape(modeLabel)
                    + " <dark_gray>•</dark_gray> <yellow>" + FormatUtil.formatDuration(events.countdownRemaining()) + "</yellow></white>\n<green><bold>▶ CLICK TO JOIN</bold></green>";
            case SPECTATE -> "<gradient:#FFD700:#F59E0B><bold>👁 SPECTATE LIVE 👁</bold></gradient>\n<white>" + FormatUtil.escape(modeLabel)
                    + " <dark_gray>•</dark_gray> <red>LIVE</red></white>\n<aqua><bold>▶ CLICK TO WATCH</bold></aqua>";
            case VOTE -> "<gradient:#38BDF8:#A855F7><bold>🗳 VOTE NEXT EVENT</bold></gradient>\n<aqua><bold>▶ CLICK TO VOTE</bold></aqua>";
            case IDLE -> "<gradient:#FFD700:#FF8C00><bold>✦ CLASHER EVENTS ✦</bold></gradient>\n<gray>Events • Duels • Tournaments</gray>\n<green><bold>▶ CLICK FOR MENU</bold></green>";
        };
    }

    private String buildDuelQueueLabel() {
        int q = duels != null ? duels.totalQueuedCount() : 0;
        int fighting = duels != null ? duels.activeDuelPlayerCount() : 0;
        return "<gradient:#38BDF8:#22D3EE><bold>🎯 1v1 DUEL QUEUE</bold></gradient>\n"
                + "<yellow>" + q + " Queued</yellow> <dark_gray>•</dark_gray> <green>" + fighting + " Fighting</green>\n"
                + "<green><bold>▶ CLICK TO QUEUE</bold></green>";
    }

    private String buildWarmupFfaLabel() {
        int total = warmupFfa != null ? warmupFfa.playerCount() : 0;
        return "<gradient:#F87171:#FB923C><bold>🔥 WARMUP FFA PITS</bold></gradient>\n"
                + "<gray>Sword & Deep Crystal Terrain</gray>\n"
                + "<yellow>" + total + " Fighting Now</yellow>\n"
                + "<green><bold>▶ CLICK TO ENTER</bold></green>";
    }

    private String buildLeaderboardsLabel() {
        return "<gradient:#FFD700:#FDE047><bold>🏆 LEADERBOARDS</bold></gradient>\n"
                + "<yellow>Click:</yellow> <white>Top Elo, Wins & Kills</white>\n"
                + "<aqua>Shift-Click:</aqua> <white>Kit Layout Editor</white>";
    }

    private String buildPartyManagerLabel() {
        return "<gradient:#E879F9:#A855F7><bold>👥 PARTY MANAGER</bold></gradient>\n"
                + "<gray>2v2 / 3v3 / 4v4 & Split Duels</gray>\n"
                + "<green><bold>▶ CLICK TO MANAGE</bold></green>";
    }

    private String buildKitEditorLabel() {
        return "<gradient:#2DD4BF:#38BDF8><bold>🛠 KIT LAYOUT EDITOR</bold></gradient>\n"
                + "<gray>Customize Hotbar & Offhand</gray>\n"
                + "<green><bold>▶ CLICK TO EDIT KITS</bold></green>";
    }

    private String buildTourneySquadLabel() {
        int count = events.squads() != null ? events.squads().allTeams().size() : 0;
        return "<gradient:#FFD700:#F59E0B><bold>👥 SQUAD MANAGER</bold></gradient>\n"
                + "<yellow>" + count + " Registered Squads</yellow>\n"
                + "<green><bold>▶ CLICK TO MANAGE</bold></green>";
    }

    private String buildTourneyBracketLabel() {
        return "<gradient:#38BDF8:#22D3EE><bold>🏆 BRACKET & UP NEXT</bold></gradient>\n"
                + "<gray>Live Matchups & Standings</gray>\n"
                + "<green><bold>▶ CLICK TO VIEW</bold></green>";
    }

    private String buildTourneyKitLabel() {
        if (events.isKitVoteOpen()) {
            return "<gradient:#A855F7:#38BDF8><bold>🗳 VOTE TOURNEY KIT</bold></gradient>\n"
                    + "<yellow>" + events.kitVoteRemaining() + "s Remaining</yellow>\n"
                    + "<green><bold>▶ CLICK TO VOTE</bold></green>";
        }
        return "<gradient:#2DD4BF:#22D3EE><bold>🛠 KIT LAYOUT EDITOR</bold></gradient>\n"
                + "<gray>Active Kit:</gray> <white>" + FormatUtil.escape(events.selectedKit()) + "</white>\n"
                + "<green><bold>▶ CLICK TO EDIT</bold></green>";
    }

    private String buildTourneyLeaveLabel() {
        return "<gradient:#F87171:#EF4444><bold>🚪 LEAVE TOURNAMENT</bold></gradient>\n"
                + "<gray>Return to Main Spawn Lobby</gray>\n"
                + "<red><bold>▶ CLICK TO EXIT</bold></red>";
    }

    private void spawnHeroNpc(
            World world,
            Location loc,
            String id,
            Material helmet,
            Material chest,
            Material legs,
            Material boots,
            Material mainHand,
            Material offHand,
            String labelMini
    ) {
        loc.getChunk().load();
        ArmorStand spawnedStand = world.spawn(loc, ArmorStand.class, stand -> {
            stand.getPersistentDataContainer().set(npcKey, PersistentDataType.STRING, id);
            stand.setGravity(false);
            stand.setCanTick(false);
            stand.setCanMove(false);
            stand.setCollidable(false);
            stand.setGlowing("join_event".equals(id) || "tourney_bracket".equals(id));
            stand.setBasePlate(false);
            stand.setArms(true);
            stand.setInvulnerable(true);
            stand.setSilent(true);
            stand.setPersistent(false);
            stand.setCanPickupItems(false);
            stand.setRightArmPose(new EulerAngle(Math.toRadians(-35), Math.toRadians(-10), 0));
            stand.setLeftArmPose(new EulerAngle(Math.toRadians(-20), Math.toRadians(15), 0));
            stand.getEquipment().setHelmet(glint(helmet));
            stand.getEquipment().setChestplate(glint(chest));
            stand.getEquipment().setLeggings(glint(legs));
            stand.getEquipment().setBoots(glint(boots));
            stand.getEquipment().setItem(EquipmentSlot.HAND, glint(mainHand));
            stand.getEquipment().setItem(EquipmentSlot.OFF_HAND, new ItemStack(offHand));
        });
        activeStands.put(id, spawnedStand.getUniqueId());

        Location labelLoc = loc.clone().add(0.0, 2.50, 0.0);
        float labelScale = ("join_event".equals(id) || "tourney_bracket".equals(id)) ? 1.14f : 1.06f;
        Transformation transform = new Transformation(
                new Vector3f(0f, 0f, 0f),
                new AxisAngle4f(0f, 0f, 1f, 0f),
                new Vector3f(labelScale, labelScale, labelScale),
                new AxisAngle4f(0f, 0f, 1f, 0f)
        );
        TextDisplay spawnedLabel = world.spawn(labelLoc, TextDisplay.class, td -> {
            td.getPersistentDataContainer().set(npcLabelKey, PersistentDataType.STRING, id);
            td.text(FormatUtil.mm(labelMini));
            td.setBillboard(Display.Billboard.VERTICAL);
            td.setBackgroundColor(LABEL_BG);
            td.setBrightness(FULL_BRIGHT);
            td.setTransformation(transform);
            td.setViewRange(1.4f);
            td.setShadowed(true);
            td.setSeeThrough(false);
            td.setLineWidth(220);
            td.setAlignment(TextDisplay.TextAlignment.CENTER);
            td.setPersistent(false);
        });
        activeLabels.put(id, spawnedLabel.getUniqueId());
        lastLabelText.put(id, labelMini);
    }

    private static ItemStack glint(Material mat) {
        ItemStack stack = new ItemStack(mat);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.setEnchantmentGlintOverride(true);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    public void removeAll() {
        World world = Bukkit.getWorld(arenas.sharedWorldName());
        if (world != null) {
            loadChunks(world, mainNpcChunkCoords());
            loadChunks(world, tourneyNpcChunkCoords());
            purgeAllInWorld(world);
        }
    }

    private int purgeAllInWorld(World world) {
        int removed = 0;
        for (int[] c : mainNpcChunkCoords()) {
            removed += purgeAllNpcEntitiesInChunk(world, c[0], c[1]);
        }
        for (int[] c : tourneyNpcChunkCoords()) {
            removed += purgeAllNpcEntitiesInChunk(world, c[0], c[1]);
        }
        for (Entity e : new ArrayList<>(world.getEntitiesByClass(ArmorStand.class))) {
            if (e.isValid() && e.getPersistentDataContainer().has(npcKey, PersistentDataType.STRING)) {
                e.remove();
                removed++;
            }
        }
        for (Entity e : new ArrayList<>(world.getEntitiesByClass(TextDisplay.class))) {
            if (e.isValid() && e.getPersistentDataContainer().has(npcLabelKey, PersistentDataType.STRING)) {
                e.remove();
                removed++;
            }
        }
        activeStands.clear();
        activeLabels.clear();
        lastLabelText.clear();
        return removed;
    }

    private int purgeAllNpcEntitiesInChunk(World world, int cx, int cz) {
        int removed = 0;
        for (Entity e : world.getChunkAt(cx, cz).getEntities()) {
            if (e instanceof ArmorStand && e.getPersistentDataContainer().has(npcKey, PersistentDataType.STRING)) {
                e.remove();
                removed++;
            } else if (e instanceof TextDisplay && e.getPersistentDataContainer().has(npcLabelKey, PersistentDataType.STRING)) {
                e.remove();
                removed++;
            }
        }
        return removed;
    }

    private void purgeHubInChunks(World world, int[][] chunks, Set<String> hubIds) {
        for (String id : hubIds) {
            UUID sid = activeStands.remove(id);
            if (sid != null) {
                Entity s = Bukkit.getEntity(sid);
                if (s != null) s.remove();
            }
            UUID lid = activeLabels.remove(id);
            if (lid != null) {
                Entity l = Bukkit.getEntity(lid);
                if (l != null) l.remove();
            }
            lastLabelText.remove(id);
        }
        for (int[] c : chunks) {
            if (!world.isChunkLoaded(c[0], c[1])) continue;
            for (Entity e : world.getChunkAt(c[0], c[1]).getEntities()) {
                if (e instanceof ArmorStand) {
                    String id = e.getPersistentDataContainer().get(npcKey, PersistentDataType.STRING);
                    if (id != null && hubIds.contains(id)) e.remove();
                } else if (e instanceof TextDisplay) {
                    String id = e.getPersistentDataContainer().get(npcLabelKey, PersistentDataType.STRING);
                    if (id != null && hubIds.contains(id)) e.remove();
                }
            }
        }
    }

    private void pruneUntrackedDuplicatesInChunks(World world, int[][] chunks, Set<String> hubIds) {
        Set<UUID> validStands = new HashSet<>();
        Set<UUID> validLabels = new HashSet<>();
        for (String id : hubIds) {
            UUID s = activeStands.get(id);
            UUID l = activeLabels.get(id);
            if (s != null) validStands.add(s);
            if (l != null) validLabels.add(l);
        }
        for (int[] c : chunks) {
            if (!world.isChunkLoaded(c[0], c[1])) continue;
            for (Entity e : world.getChunkAt(c[0], c[1]).getEntities()) {
                if (e instanceof ArmorStand) {
                    String id = e.getPersistentDataContainer().get(npcKey, PersistentDataType.STRING);
                    if (id != null && hubIds.contains(id) && !validStands.contains(e.getUniqueId())) {
                        e.remove();
                    }
                } else if (e instanceof TextDisplay) {
                    String id = e.getPersistentDataContainer().get(npcLabelKey, PersistentDataType.STRING);
                    if (id != null && hubIds.contains(id) && !validLabels.contains(e.getUniqueId())) {
                        e.remove();
                    }
                }
            }
        }
    }

    private boolean trackedEntitiesAlive(World world, List<String> npcIds) {
        for (String id : npcIds) {
            UUID sid = activeStands.get(id);
            UUID lid = activeLabels.get(id);
            if (sid == null || lid == null) return false;
            Entity stand = Bukkit.getEntity(sid);
            Entity label = Bukkit.getEntity(lid);
            if (stand == null || !stand.isValid() || !stand.getWorld().equals(world)) return false;
            if (label == null || !label.isValid() || !label.getWorld().equals(world)) return false;
        }
        return true;
    }

    private int[][] mainNpcChunkCoords() {
        return chunkGrid(ArenaManager.LOBBY_ORIGIN_X - 12, ArenaManager.LOBBY_ORIGIN_X + 13,
                ArenaManager.LOBBY_ORIGIN_Z - 10, ArenaManager.LOBBY_ORIGIN_Z + 2);
    }

    private int[][] tourneyNpcChunkCoords() {
        return chunkGrid(ArenaManager.TOURNAMENT_LOBBY_ORIGIN_X - 10, ArenaManager.TOURNAMENT_LOBBY_ORIGIN_X + 11,
                ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Z - 10, ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Z + 2);
    }

    private static int[][] chunkGrid(int minX, int maxX, int minZ, int maxZ) {
        int minCx = minX >> 4;
        int maxCx = maxX >> 4;
        int minCz = minZ >> 4;
        int maxCz = maxZ >> 4;
        List<int[]> coords = new ArrayList<>();
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                coords.add(new int[]{cx, cz});
            }
        }
        return coords.toArray(new int[0][]);
    }

    private static void loadChunks(World world, int[][] chunks) {
        for (int[] c : chunks) {
            world.getChunkAt(c[0], c[1]).load();
        }
    }

    private static boolean areChunksLoaded(World world, int[][] chunks) {
        for (int[] c : chunks) {
            if (!world.isChunkLoaded(c[0], c[1])) return false;
        }
        return true;
    }

    private static boolean isChunkInGrid(int chunkX, int chunkZ, int[][] grid) {
        for (int[] c : grid) {
            if (c[0] == chunkX && c[1] == chunkZ) return true;
        }
        return false;
    }

    // -------------------------------------------------------------------------
    // Chunk Entity Load Cleanup & Per-Hub Restoration
    // -------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        World world = event.getWorld();
        if (!world.getName().equalsIgnoreCase(arenas.sharedWorldName())) return;

        Set<UUID> validStands = new HashSet<>(activeStands.values());
        Set<UUID> validLabels = new HashSet<>(activeLabels.values());
        int purged = 0;
        for (Entity entity : event.getEntities()) {
            if (entity instanceof ArmorStand
                    && entity.getPersistentDataContainer().has(npcKey, PersistentDataType.STRING)
                    && !validStands.contains(entity.getUniqueId())) {
                entity.remove();
                purged++;
            } else if (entity instanceof TextDisplay
                    && entity.getPersistentDataContainer().has(npcLabelKey, PersistentDataType.STRING)
                    && !validLabels.contains(entity.getUniqueId())) {
                entity.remove();
                purged++;
            }
        }
        if (purged > 0) {
            plugin.getLogger().info("Purged " + purged + " stale persistent Lobby NPC entities on chunk load.");
        }

        if (!isEnabled()) return;
        int cx = event.getChunk().getX();
        int cz = event.getChunk().getZ();

        if (isChunkInGrid(cx, cz, mainNpcChunkCoords())
                && !trackedEntitiesAlive(world, MAIN_NPC_IDS) && !pendingMainSpawnCheck) {
            pendingMainSpawnCheck = true;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                pendingMainSpawnCheck = false;
                if (isEnabled() && areChunksLoaded(world, mainNpcChunkCoords()) && !trackedEntitiesAlive(world, MAIN_NPC_IDS)) {
                    respawnMainLobby(world);
                }
            }, 2L);
        }

        if (isChunkInGrid(cx, cz, tourneyNpcChunkCoords())
                && !trackedEntitiesAlive(world, TOURNEY_NPC_IDS) && !pendingTourneySpawnCheck) {
            pendingTourneySpawnCheck = true;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                pendingTourneySpawnCheck = false;
                if (isEnabled() && areChunksLoaded(world, tourneyNpcChunkCoords()) && !trackedEntitiesAlive(world, TOURNEY_NPC_IDS)) {
                    respawnTourneyLobby(world);
                }
            }, 2L);
        }
    }

    // -------------------------------------------------------------------------
    // Click & Protection Listeners (Right-Click AND Left-Click both trigger!)
    // -------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGH)
    public void onNpcManipulate(PlayerArmorStandManipulateEvent event) {
        if (event.getRightClicked().getPersistentDataContainer().has(npcKey, PersistentDataType.STRING)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onNpcInteract(PlayerInteractAtEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        String id = event.getRightClicked().getPersistentDataContainer().get(npcKey, PersistentDataType.STRING);
        if (id == null) return;
        event.setCancelled(true);
        handleNpcClick(event.getPlayer(), id);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onNpcInteractEntity(PlayerInteractEntityEvent event) {
        if (event instanceof PlayerInteractAtEntityEvent) return;
        if (event.getHand() != EquipmentSlot.HAND) return;
        String id = event.getRightClicked().getPersistentDataContainer().get(npcKey, PersistentDataType.STRING);
        if (id == null) return;
        event.setCancelled(true);
        handleNpcClick(event.getPlayer(), id);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onNpcPunch(EntityDamageByEntityEvent event) {
        String id = event.getEntity().getPersistentDataContainer().get(npcKey, PersistentDataType.STRING);
        if (id == null) return;
        event.setCancelled(true);
        if (event.getDamager() instanceof Player p) {
            handleNpcClick(p, id);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onNpcAnyDamage(EntityDamageEvent event) {
        if (event.getEntity().getPersistentDataContainer().has(npcKey, PersistentDataType.STRING)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        clickCooldown.remove(event.getPlayer().getUniqueId());
    }

    public boolean recentlyClickedNpc(UUID playerId) {
        Long last = clickCooldown.get(playerId);
        return last != null && (System.currentTimeMillis() - last) < 250L;
    }

    private void handleNpcClick(Player player, String npcId) {
        long now = System.currentTimeMillis();
        Long last = clickCooldown.get(player.getUniqueId());
        if (last != null && (now - last) < 400L) return;
        clickCooldown.put(player.getUniqueId(), now);
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.7f, 1.3f);

        switch (npcId) {
            case "join_event" -> {
                switch (entryAction()) {
                    case JOIN -> events.joinEvent(player);
                    case SPECTATE -> events.spectateEvent(player);
                    case VOTE -> gui.openModeVoteGui(player);
                    case IDLE -> gui.openPlayerHub(player);
                }
            }
            case "duel_queue" -> gui.openDuelQueueGui(player);
            case "warmup_ffa" -> gui.openFfaSelectorGui(player);
            case "leaderboards" -> {
                if (player.isSneaking()) gui.openKitEditorSelectorGui(player);
                else gui.openLeaderboardGui(player, "elo");
            }
            case "party_manager" -> gui.openPartyGui(player);
            case "kit_editor" -> gui.openKitEditorSelectorGui(player);
            case "tourney_squad" -> gui.openSquadManagerGui(player);
            case "tourney_bracket" -> gui.openBracketViewerGui(player);
            case "tourney_kit" -> {
                if (events.isKitVoteOpen()) gui.openKitVoteGui(player);
                else gui.openKitEditorSelectorGui(player);
            }
            case "tourney_leave" -> {
                if (events.isParticipant(player.getUniqueId()) || events.isInEventSession(player.getUniqueId())) {
                    events.leaveEvent(player);
                } else {
                    Location lobby = events.lobbyLocation();
                    if (lobby != null) {
                        player.setFallDistance(0f);
                        player.teleport(lobby);
                        player.sendMessage(FormatUtil.mm("<gold><bold>CLASHER EVENTS</bold></gold> <dark_gray>»</dark_gray> <green>Returned to the Main Spawn Lobby.</green>"));
                    }
                }
            }
            default -> {}
        }
    }
}

