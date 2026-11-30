package network.clasher.events.arena;

import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.flags.Flags;
import com.sk89q.worldguard.protection.flags.StateFlag;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.regions.ProtectedCuboidRegion;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import com.sk89q.worldguard.protection.regions.RegionContainer;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.math.BlockVector3;
import network.clasher.events.model.Arena;
import org.bukkit.World;

import java.util.UUID;

/** Loaded only after Bukkit confirms the optional WorldGuard plugin is enabled. */
final class WorldGuardRegions {
    private WorldGuardRegions() {}

    static void setBuildAllowed(World world, Arena arena, boolean allowed) {
        RegionManager manager = manager(world);
        if (manager == null) return;
        ProtectedRegion region = manager.getRegion(arena.worldGuardRegionId());
        if (region == null) create(manager, arena, allowed);
        else applyWorldGuardBuildFlags(region, allowed);
    }

    static void addBuilder(World world, Arena arena, UUID playerId) {
        RegionManager manager = manager(world);
        if (manager == null) return;
        ProtectedRegion region = manager.getRegion(arena.worldGuardRegionId());
        if (region != null) region.getMembers().addPlayer(playerId);
    }

    static void configure(World world, Arena arena, boolean allowBuild) {
        RegionManager manager = manager(world);
        if (manager != null) create(manager, arena, allowBuild);
    }

    private static RegionManager manager(World world) {
        RegionContainer container = WorldGuard.getInstance().getPlatform().getRegionContainer();
        return container.get(BukkitAdapter.adapt(world));
    }

    private static void create(RegionManager manager, Arena arena, boolean allowBuild) {
        if (!arena.hasBounds()) return;
        String regionId = arena.worldGuardRegionId();
        manager.removeRegion(regionId);
        ProtectedCuboidRegion region = new ProtectedCuboidRegion(
                regionId,
                BlockVector3.at(arena.minX(), arena.minY(), arena.minZ()),
                BlockVector3.at(arena.maxX(), arena.maxY(), arena.maxZ())
        );
        region.setPriority(50);
        region.setFlag(Flags.PVP, StateFlag.State.ALLOW);
        region.setFlag(Flags.CHEST_ACCESS, StateFlag.State.DENY);
        applyWorldGuardBuildFlags(region, allowBuild);
        manager.addRegion(region);
    }

    private static void applyWorldGuardBuildFlags(ProtectedRegion region, boolean allowed) {
        StateFlag.State state = allowed ? StateFlag.State.ALLOW : StateFlag.State.DENY;
        // Clear any legacy MEMBERS group restriction: Clasher Events' own listeners strictly gate
        // non-fighters & out-of-bounds edits, so WorldGuard must allow active fighters & crystals cleanly!
        region.setFlag(Flags.BUILD, state);
        region.setFlag(Flags.BUILD.getRegionGroupFlag(), null);
        region.setFlag(Flags.BLOCK_PLACE, state);
        region.setFlag(Flags.BLOCK_BREAK, state);
        region.setFlag(Flags.TNT, state);
        region.setFlag(Flags.OTHER_EXPLOSION, state);
        // Always allow combat interactions (shields, potions, pearls, anchors, crystals, gapples) inside arenas
        region.setFlag(Flags.INTERACT, StateFlag.State.ALLOW);
        region.setFlag(Flags.USE, StateFlag.State.ALLOW);
        region.setFlag(Flags.ITEM_DROP, StateFlag.State.ALLOW);
        region.setFlag(Flags.ITEM_PICKUP, StateFlag.State.ALLOW);
        if (!allowed) {
            region.getMembers().clear();
        }
    }
}
