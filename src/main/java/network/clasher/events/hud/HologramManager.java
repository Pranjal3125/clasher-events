package network.clasher.events.hud;

import network.clasher.events.arena.ArenaManager;
import network.clasher.events.stats.EloCalculator;
import network.clasher.events.storage.DataStore;
import network.clasher.events.util.FormatUtil;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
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
 * Next-Gen Native Paper 26.2 3D Hologram & Floating Trophy System (v3.1.0) — ZERO external plugin required!
 * Combines upright Billboard.VERTICAL scaled TextDisplays (translucent dark-glass panels with gradient typography
 * and full Brightness 15/15) with floating 3D enchanted ItemDisplay trophies/weapons above every major board.
 *
 * Anti-Lag / Anti-Duplication Guarantees:
 *  - Every TextDisplay and ItemDisplay uses setPersistent(false) so chunk unloads / restarts can NEVER stack duplicates.
 *  - Startup/full purge loads target hub chunk entity slices before removing legacy persistent entities.
 *  - Live refreshes update existing TextDisplays in-place (skipping unchanged text, teleporting cleanly if repositioned).
 *  - EntitiesLoadEvent immediately destroys any stale untracked holograms left over from older versions.
 */
public final class HologramManager implements Listener {
    private static final Color BG_GLASS = Color.fromARGB(115, 8, 12, 22);
    private static final Color BG_MARQUEE = Color.fromARGB(132, 10, 14, 28);
    private static final Display.Brightness FULL_BRIGHT = new Display.Brightness(15, 15);

    private final JavaPlugin plugin;
    private final ArenaManager arenas;
    private final DataStore data;
    private final NamespacedKey holoKey;
    private final NamespacedKey iconKey;
    private final Map<String, UUID> activeHolograms = new HashMap<>();
    private final Map<String, UUID> activeIcons = new HashMap<>();
    private final Map<String, String> lastHologramText = new HashMap<>();
    private String lastModeSummary;
    private String lastTourneyBanner;
    private String lastTourneySquads;
    private String lastTourneyBracket;
    private boolean legacyPurgedOnce;
    private boolean pendingReloadRefresh;

    public HologramManager(JavaPlugin plugin, ArenaManager arenas, DataStore data) {
        this.plugin = plugin;
        this.arenas = arenas;
        this.data = data;
        this.holoKey = new NamespacedKey(plugin, "hologram_id");
        this.iconKey = new NamespacedKey(plugin, "hologram_icon_id");
    }

    public boolean isEnabled() {
        return plugin.getConfig().getBoolean("holograms.enabled", true);
    }

    public void refreshAll(String activeModeSummary) {
        refreshAll(activeModeSummary, null, null, null);
    }

    /**
     * Deduplicates and refreshes all plugin-owned 3D floating holograms + floating 3D ItemDisplay trophies
     * across Main Event Lobby, Royal Champions Winner Podium, and Grand Esports Tournament Hall.
     */
    public void refreshAll(String activeModeSummary, String tourneyBannerMini, String tourneySquadsMini, String tourneyBracketMini) {
        this.lastModeSummary = activeModeSummary;
        this.lastTourneyBanner = tourneyBannerMini;
        this.lastTourneySquads = tourneySquadsMini;
        this.lastTourneyBracket = tourneyBracketMini;

        World world = Bukkit.getWorld(arenas.sharedWorldName());
        if (world == null) return;

        if (!legacyPurgedOnce) {
            legacyPurgedOnce = true;
            int purged = purgeAllInHubChunks(world);
            if (purged > 22) {
                plugin.getLogger().info("Cleaned up " + purged + " legacy/duplicate Hologram entities.");
            }
        }
        if (!isEnabled()) {
            purgeAllInHubChunks(world);
            return;
        }

        String ip = plugin.getConfig().getString("branding.server-ip", "play.clashernetwork.fun");

        // ---------------------------------------------------------------------
        // 1. Celestial Zenith Citadel Main Lobby (-400, 100, 0)
        // ---------------------------------------------------------------------
        int lx = ArenaManager.LOBBY_ORIGIN_X;
        int ly = ArenaManager.LOBBY_ORIGIN_Y;
        int lz = ArenaManager.LOBBY_ORIGIN_Z;

        if (world.isChunkLoaded(lx >> 4, lz >> 4) && !world.getBlockAt(lx, ly + 1, lz).getType().isAir()) {
            String welcome = "<gradient:#FFD700:#FF8C00><bold>✦ CLASHER EVENTS ✦</bold></gradient>\n"
                    + "<gray>Competitive PvP • Tournaments • 1v1 Duels</gray>\n"
                    + "<dark_gray>⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯</dark_gray>\n"
                    + "<yellow><bold>STATUS</bold></yellow> <dark_gray>»</dark_gray> "
                    + (activeModeSummary != null ? activeModeSummary : "<gray>Waiting for next event</gray>") + "\n"
                    + "<green>Click the <gold><bold>Hero Statues</bold></gold> below or type <yellow><bold>/event</bold></yellow>!</green>\n"
                    + "<gradient:#38BDF8:#A855F7><bold>" + FormatUtil.escape(ip) + "</bold></gradient>";
            upsertText(world, new Location(world, lx + 0.5, ly + 8.8, lz - 14.5), "lobby_welcome", welcome, 280, 1.36f, BG_MARQUEE);
            upsertIcon(world, new Location(world, lx + 0.5, ly + 12.1, lz - 14.5), "lobby_welcome", Material.NETHER_STAR, 1.45f, true);

            upsertText(world, new Location(world, lx - 20.5, ly + 5.2, lz - 0.5), "lobby_top_elo",
                    buildLeaderboardText("<gradient:#FFD700:#FFA500><bold>🏆 TOP 5 ELO</bold></gradient>", data.topElo(5), true, "Elo"),
                    250, 1.12f, BG_GLASS);
            upsertIcon(world, new Location(world, lx - 20.5, ly + 8.4, lz - 0.5), "lobby_top_elo", Material.TOTEM_OF_UNDYING, 1.25f, true);

            upsertText(world, new Location(world, lx + 21.5, ly + 5.2, lz - 0.5), "lobby_top_wins",
                    buildLeaderboardText("<gradient:#38BDF8:#22D3EE><bold>⚔ TOP 5 WINS</bold></gradient>", data.topWins(5), false, "Wins"),
                    250, 1.12f, BG_GLASS);
            upsertIcon(world, new Location(world, lx + 21.5, ly + 8.4, lz - 0.5), "lobby_top_wins", Material.DIAMOND_SWORD, 1.25f, true);

            String pkStart = "<gradient:#4ADE80:#22D3EE><bold>🏃 SKY PARKOUR START</bold></gradient>\n"
                    + "<dark_gray>⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯</dark_gray>\n"
                    + "<gray>Step on the gold pad to start!</gray>\n"
                    + "<yellow>Server Record:</yellow> <gold><bold>" + FormatUtil.escape(data.parkourServerRecordFormatted()) + "</bold></gold>";
            upsertText(world, new Location(world, lx + 22.5, ly + 5.0, lz - 17.5), "lobby_parkour_start", pkStart, 220, 1.08f, BG_GLASS);
            upsertIcon(world, new Location(world, lx + 22.5, ly + 7.3, lz - 17.5), "lobby_parkour_start", Material.FEATHER, 1.10f, true);

            String pkEnd = "<gradient:#FFD700:#FDE047><bold>👑 SKY PARKOUR FINISH</bold></gradient>\n"
                    + "<gray>Reach this golden crown to lock your time!</gray>";
            upsertText(world, new Location(world, lx + 24.5, ly + 22.2, lz - 37.5), "lobby_parkour_finish", pkEnd, 220, 1.14f, BG_GLASS);
            upsertIcon(world, new Location(world, lx + 24.5, ly + 24.4, lz - 37.5), "lobby_parkour_finish", Material.GOLDEN_APPLE, 1.20f, true);
        }

        // ---------------------------------------------------------------------
        // 2. Royal Olympic Champions Winner Podium (-600, 100, 0)
        // ---------------------------------------------------------------------
        int wx = ArenaManager.WINNER_ORIGIN_X;
        int wy = ArenaManager.WINNER_ORIGIN_Y;
        int wz = ArenaManager.WINNER_ORIGIN_Z;
        if (world.isChunkLoaded(wx >> 4, wz >> 4) && !world.getBlockAt(wx, wy + 4, wz - 6).getType().isAir()) {
            DataStore.PodiumRecord podium = data.lastPodium();
            String firstTxt = "<gradient:#FFD700:#FFA500><bold>👑 #1 CHAMPION 👑</bold></gradient>\n"
                    + "<dark_gray>⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯</dark_gray>\n"
                    + "<yellow><bold>" + FormatUtil.escape(podium.first()) + "</bold></yellow>\n"
                    + "<gray>Mode:</gray> <white>" + FormatUtil.escape(podium.mode()) + "</white>\n"
                    + (podium.mvpKills() > 0
                    ? "<gray>Match MVP:</gray> <aqua>" + FormatUtil.escape(podium.mvp()) + " (" + podium.mvpKills() + " kills)</aqua>"
                    : "<gray>Clasher Network Champions</gray>");
            upsertText(world, new Location(world, wx + 0.5, wy + 8.2, wz - 5.5), "podium_first", firstTxt, 250, 1.28f, BG_MARQUEE);
            upsertIcon(world, new Location(world, wx + 0.5, wy + 11.3, wz - 5.5), "podium_first", Material.GOLDEN_HELMET, 1.35f, true);

            String secondTxt = "<gradient:#E2E8F0:#94A3B8><bold>🥈 #2 RUNNER-UP</bold></gradient>\n"
                    + "<white><bold>" + FormatUtil.escape(podium.second()) + "</bold></white>";
            upsertText(world, new Location(world, wx - 7.5, wy + 6.7, wz - 5.5), "podium_second", secondTxt, 200, 1.12f, BG_GLASS);
            upsertIcon(world, new Location(world, wx - 7.5, wy + 8.8, wz - 5.5), "podium_second", Material.IRON_HELMET, 1.15f, true);

            String thirdTxt = "<gradient:#F59E0B:#B45309><bold>🥉 #3 THIRD PLACE</bold></gradient>\n"
                    + "<gold><bold>" + FormatUtil.escape(podium.third()) + "</bold></gold>";
            upsertText(world, new Location(world, wx + 8.5, wy + 5.7, wz - 5.5), "podium_third", thirdTxt, 200, 1.12f, BG_GLASS);
            upsertIcon(world, new Location(world, wx + 8.5, wy + 7.8, wz - 5.5), "podium_third", Material.COPPER_INGOT, 1.15f, true);
        }

        // ---------------------------------------------------------------------
        // 3. Grand Esports Tournament Hall (-800, 100, 0)
        // ---------------------------------------------------------------------
        int tx = ArenaManager.TOURNAMENT_LOBBY_ORIGIN_X;
        int ty = ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Y;
        int tz = ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Z;
        if (world.isChunkLoaded(tx >> 4, tz >> 4) && !world.getBlockAt(tx, ty + 1, tz).getType().isAir()) {
            String banner = tourneyBannerMini != null ? tourneyBannerMini
                    : "<gradient:#FFD700:#FF8C00><bold>⚔ GRAND TOURNAMENT HALL ⚔</bold></gradient>\n"
                    + "<gray>1v1–4v4 Bracket • Solo / Duo / Trio / Squad FFA</gray>\n"
                    + "<dark_gray>⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯</dark_gray>\n"
                    + "<yellow>Status:</yellow> <gray>Awaiting next championship</gray>\n"
                    + "<gradient:#38BDF8:#A855F7><bold>" + FormatUtil.escape(ip) + "</bold></gradient>";
            upsertText(world, new Location(world, tx + 0.5, ty + 8.5, tz - 13.5), "tourney_banner", banner, 280, 1.32f, BG_MARQUEE);
            upsertIcon(world, new Location(world, tx + 0.5, ty + 11.8, tz - 13.5), "tourney_banner", Material.NETHER_STAR, 1.40f, true);

            String squads = tourneySquadsMini != null ? tourneySquadsMini
                    : "<gradient:#38BDF8:#22D3EE><bold>👥 REGISTERED SQUADS</bold></gradient>\n"
                    + "<dark_gray>⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯</dark_gray>\n"
                    + "<gray>No tournament squads registered yet!</gray>\n"
                    + "<yellow>Join with <green><bold>/event join</bold></green></yellow>";
            upsertText(world, new Location(world, tx - 14.5, ty + 5.5, tz - 10.5), "tourney_squads", squads, 260, 1.12f, BG_GLASS);
            upsertIcon(world, new Location(world, tx - 14.5, ty + 8.6, tz - 10.5), "tourney_squads", Material.GOLDEN_HELMET, 1.20f, true);

            String bracket = tourneyBracketMini != null ? tourneyBracketMini
                    : "<gradient:#FFD700:#F59E0B><bold>🏆 BRACKET & UP-NEXT GUIDE</bold></gradient>\n"
                    + "<dark_gray>⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯</dark_gray>\n"
                    + "<yellow>/event squad invite <player></yellow> <gray>— Invite mate</gray>\n"
                    + "<yellow>/event squad name <name></yellow> <gray>— Rename squad</gray>\n"
                    + "<yellow>/event bracket</yellow> <gray>— Live Fight & Up Next</gray>\n"
                    + "<green>Right-click your hotbar items!</green>";
            upsertText(world, new Location(world, tx + 15.5, ty + 5.5, tz - 10.5), "tourney_bracket", bracket, 260, 1.12f, BG_GLASS);
            upsertIcon(world, new Location(world, tx + 15.5, ty + 8.6, tz - 10.5), "tourney_bracket", Material.NETHERITE_SWORD, 1.20f, true);
        }
    }

    public void markNeedsPurge() {
        legacyPurgedOnce = false;
    }

    public void forceFullReset(String activeModeSummary, String tourneyBannerMini, String tourneySquadsMini, String tourneyBracketMini) {
        legacyPurgedOnce = false;
        refreshAll(activeModeSummary, tourneyBannerMini, tourneySquadsMini, tourneyBracketMini);
    }

    public void removeAll() {
        World world = Bukkit.getWorld(arenas.sharedWorldName());
        if (world != null) {
            purgeAllInHubChunks(world);
        }
    }

    private int purgeAllInHubChunks(World world) {
        int removed = 0;
        for (int[] c : allHubHologramChunks()) {
            for (Entity entity : world.getChunkAt(c[0], c[1]).getEntities()) {
                if ((entity instanceof TextDisplay && entity.getPersistentDataContainer().has(holoKey, PersistentDataType.STRING))
                        || (entity instanceof ItemDisplay && entity.getPersistentDataContainer().has(iconKey, PersistentDataType.STRING))) {
                    entity.remove();
                    removed++;
                }
            }
        }
        for (Entity entity : new ArrayList<>(world.getEntitiesByClass(TextDisplay.class))) {
            if (entity.isValid() && entity.getPersistentDataContainer().has(holoKey, PersistentDataType.STRING)) {
                entity.remove();
                removed++;
            }
        }
        for (Entity entity : new ArrayList<>(world.getEntitiesByClass(ItemDisplay.class))) {
            if (entity.isValid() && entity.getPersistentDataContainer().has(iconKey, PersistentDataType.STRING)) {
                entity.remove();
                removed++;
            }
        }
        activeHolograms.clear();
        activeIcons.clear();
        lastHologramText.clear();
        return removed;
    }

    private void upsertText(World world, Location loc, String id, String miniText, int lineWidth, float scale, Color bg) {
        int cx = loc.getBlockX() >> 4;
        int cz = loc.getBlockZ() >> 4;
        if (!world.isChunkLoaded(cx, cz)) {
            return;
        }

        UUID existingId = activeHolograms.get(id);
        if (existingId != null) {
            Entity existing = Bukkit.getEntity(existingId);
            if (existing instanceof TextDisplay td && td.isValid() && td.getWorld().equals(world)) {
                if (td.getLocation().distanceSquared(loc) > 0.01) {
                    td.teleport(loc);
                }
                if (!miniText.equals(lastHologramText.get(id))) {
                    td.text(FormatUtil.mm(miniText));
                    lastHologramText.put(id, miniText);
                }
                return;
            }
        }

        for (Entity e : world.getChunkAt(cx, cz).getEntities()) {
            if (e instanceof TextDisplay) {
                String existingKey = e.getPersistentDataContainer().get(holoKey, PersistentDataType.STRING);
                if (id.equals(existingKey)) {
                    e.remove();
                }
            }
        }

        Transformation transform = new Transformation(
                new Vector3f(0f, 0f, 0f),
                new AxisAngle4f(0f, 0f, 1f, 0f),
                new Vector3f(scale, scale, scale),
                new AxisAngle4f(0f, 0f, 1f, 0f)
        );
        TextDisplay spawned = world.spawn(loc, TextDisplay.class, td -> {
            td.getPersistentDataContainer().set(holoKey, PersistentDataType.STRING, id);
            td.text(FormatUtil.mm(miniText));
            td.setBillboard(Display.Billboard.VERTICAL);
            td.setBackgroundColor(bg);
            td.setBrightness(FULL_BRIGHT);
            td.setTransformation(transform);
            td.setViewRange(1.6f);
            td.setShadowed(true);
            td.setSeeThrough(false);
            td.setLineWidth(lineWidth);
            td.setAlignment(TextDisplay.TextAlignment.CENTER);
            td.setPersistent(false);
        });
        activeHolograms.put(id, spawned.getUniqueId());
        lastHologramText.put(id, miniText);
    }

    private void upsertIcon(World world, Location loc, String id, Material material, float scale, boolean glint) {
        int cx = loc.getBlockX() >> 4;
        int cz = loc.getBlockZ() >> 4;
        if (!world.isChunkLoaded(cx, cz)) {
            return;
        }

        UUID existingId = activeIcons.get(id);
        if (existingId != null) {
            Entity existing = Bukkit.getEntity(existingId);
            if (existing instanceof ItemDisplay item && item.isValid() && item.getWorld().equals(world)) {
                if (item.getLocation().distanceSquared(loc) > 0.01) {
                    item.teleport(loc);
                }
                return;
            }
        }

        for (Entity e : world.getChunkAt(cx, cz).getEntities()) {
            if (e instanceof ItemDisplay) {
                String existingKey = e.getPersistentDataContainer().get(iconKey, PersistentDataType.STRING);
                if (id.equals(existingKey)) {
                    e.remove();
                }
            }
        }

        ItemStack stack = new ItemStack(material);
        if (glint) {
            ItemMeta meta = stack.getItemMeta();
            if (meta != null) {
                meta.setEnchantmentGlintOverride(true);
                stack.setItemMeta(meta);
            }
        }

        Transformation transform = new Transformation(
                new Vector3f(0f, 0f, 0f),
                new AxisAngle4f(0f, 0f, 1f, 0f),
                new Vector3f(scale, scale, scale),
                new AxisAngle4f(0f, 0f, 1f, 0f)
        );
        ItemDisplay spawned = world.spawn(loc, ItemDisplay.class, disp -> {
            disp.getPersistentDataContainer().set(iconKey, PersistentDataType.STRING, id);
            disp.setItemStack(stack);
            disp.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
            disp.setBillboard(Display.Billboard.VERTICAL);
            disp.setBrightness(FULL_BRIGHT);
            disp.setTransformation(transform);
            disp.setViewRange(1.6f);
            disp.setPersistent(false);
        });
        activeIcons.put(id, spawned.getUniqueId());
    }

    private List<int[]> allHubHologramChunks() {
        List<int[]> out = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        int lx = ArenaManager.LOBBY_ORIGIN_X, lz = ArenaManager.LOBBY_ORIGIN_Z;
        int wx = ArenaManager.WINNER_ORIGIN_X, wz = ArenaManager.WINNER_ORIGIN_Z;
        int tx = ArenaManager.TOURNAMENT_LOBBY_ORIGIN_X, tz = ArenaManager.TOURNAMENT_LOBBY_ORIGIN_Z;

        int[][] points = {
                // Main Lobby (-400, 0) + West/East Pavilions + Parkour Start & Sky Crown Finish
                {lx, lz}, {lx, lz - 15}, {lx - 21, lz - 1}, {lx + 21, lz - 1}, {lx + 22, lz - 18}, {lx + 24, lz - 38},
                {lx - 11, lz - 1}, {lx + 11, lz - 1}, {lx - 17, lz - 1}, {lx + 18, lz - 1}, {lx + 11, lz - 37},
                // Winner Podium (-600, 0)
                {wx, wz}, {wx, wz - 6}, {wx - 8, wz - 6}, {wx + 9, wz - 6},
                // Tournament Hall (-800, 0) + Side Boards + NPC Concierges
                {tx, tz}, {tx, tz - 14}, {tx - 15, tz - 11}, {tx + 15, tz - 11},
                {tx, tz - 13}, {tx - 13, tz - 10}, {tx + 14, tz - 10},
                {tx - 9, tz - 5}, {tx + 9, tz - 5}, {tx - 4, tz - 8}, {tx + 4, tz - 8}
        };
        for (int[] p : points) {
            int cx = p[0] >> 4;
            int cz = p[1] >> 4;
            long key = (((long) cx) << 32) ^ (cz & 0xFFFFFFFFL);
            if (seen.add(key)) {
                out.add(new int[]{cx, cz});
            }
        }
        return out;
    }

    private boolean isHubChunk(int cx, int cz) {
        for (int[] c : allHubHologramChunks()) {
            if (c[0] == cx && c[1] == cz) return true;
        }
        return false;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        World world = event.getWorld();
        if (!world.getName().equalsIgnoreCase(arenas.sharedWorldName())) return;

        Set<UUID> validText = new HashSet<>(activeHolograms.values());
        Set<UUID> validIcons = new HashSet<>(activeIcons.values());
        int purged = 0;
        for (Entity entity : event.getEntities()) {
            if (entity instanceof TextDisplay
                    && entity.getPersistentDataContainer().has(holoKey, PersistentDataType.STRING)
                    && !validText.contains(entity.getUniqueId())) {
                entity.remove();
                purged++;
            } else if (entity instanceof ItemDisplay
                    && entity.getPersistentDataContainer().has(iconKey, PersistentDataType.STRING)
                    && !validIcons.contains(entity.getUniqueId())) {
                entity.remove();
                purged++;
            }
        }
        if (purged > 0) {
            plugin.getLogger().info("Purged " + purged + " stale persistent Hologram entities on chunk load.");
        }

        if (isEnabled() && isHubChunk(event.getChunk().getX(), event.getChunk().getZ()) && !pendingReloadRefresh) {
            pendingReloadRefresh = true;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                pendingReloadRefresh = false;
                if (isEnabled()) {
                    refreshAll(lastModeSummary, lastTourneyBanner, lastTourneySquads, lastTourneyBracket);
                }
            }, 2L);
        }
    }

    private static String buildLeaderboardText(String header, List<DataStore.LeaderboardEntry> entries, boolean showRank, String unit) {
        StringBuilder sb = new StringBuilder(header).append("\n<dark_gray>⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯</dark_gray>");
        if (entries.isEmpty()) {
            sb.append("\n<gray>No matches played yet!</gray>");
            sb.append("\n<yellow>Join an event to claim <gold>#1</gold>!</yellow>");
            return sb.toString();
        }
        String[] medals = {
                "<gold><bold>🥇 #1</bold></gold>",
                "<white><bold>🥈 #2</bold></white>",
                "<gold>🥉 #3</gold>",
                "<gray>  #4</gray>",
                "<gray>  #5</gray>"
        };
        for (int i = 0; i < Math.min(5, entries.size()); i++) {
            DataStore.LeaderboardEntry e = entries.get(i);
            sb.append("\n").append(medals[i]).append(" <white>").append(FormatUtil.escape(e.name())).append("</white> ");
            if (showRank) {
                sb.append(EloCalculator.rankBadgeMini(e.value())).append(" ");
            }
            sb.append("<yellow><bold>").append(e.value()).append("</bold></yellow> <gray>").append(unit).append("</gray>");
        }
        return sb.toString();
    }
}
