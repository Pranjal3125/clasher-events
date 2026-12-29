package network.clasher.events.match;

import network.clasher.events.model.Arena;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

final class CombatBordersTest {
    private static final class FakeWallState {
        double centerX;
        double centerZ;
        double size;
        double lerpTarget;
        long lerpTicks;
        double damageAmount = -1;
        double damageBuffer = -1;
        int warningDistance = -1;
        int warningTimeTicks = -1;
    }

    private record FakeWall(WorldBorder proxy, FakeWallState state) {}

    private FakeWall newFakeWall() {
        FakeWallState state = new FakeWallState();
        WorldBorder wall = (WorldBorder) Proxy.newProxyInstance(WorldBorder.class.getClassLoader(),
                new Class<?>[]{WorldBorder.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "setCenter" -> {
                        state.centerX = (double) args[0];
                        state.centerZ = (double) args[1];
                        yield null;
                    }
                    case "setSize" -> {
                        state.size = (double) args[0];
                        state.lerpTarget = state.size;
                        state.lerpTicks = 0L;
                        yield null;
                    }
                    case "changeSize" -> {
                        state.lerpTarget = (double) args[0];
                        state.lerpTicks = (long) args[1];
                        yield null;
                    }
                    case "getSize" -> state.size;
                    case "getMaxSize" -> 60_000_000.0;
                    case "setWarningDistance" -> {
                        state.warningDistance = (int) args[0];
                        yield null;
                    }
                    case "setWarningTimeTicks" -> {
                        state.warningTimeTicks = (int) args[0];
                        yield null;
                    }
                    case "setDamageAmount" -> {
                        state.damageAmount = (double) args[0];
                        yield null;
                    }
                    case "setDamageBuffer" -> {
                        state.damageBuffer = (double) args[0];
                        yield null;
                    }
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "toString" -> "FakeWall(" + state.size + "->" + state.lerpTarget + "/" + state.lerpTicks + ")";
                    default -> throw new AssertionError("Unexpected WorldBorder call: " + method.getName());
                });
        return new FakeWall(wall, state);
    }

    private World mockWorld(String name) {
        return (World) Proxy.newProxyInstance(World.class.getClassLoader(),
                new Class<?>[]{World.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> name;
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "toString" -> "FakeWorld(" + name + ")";
                    default -> throw new AssertionError("Unexpected World call: " + method.getName());
                });
    }

    private static final class FakePlayerHarness {
        final UUID id = UUID.randomUUID();
        World world;
        boolean online = true;
        boolean dead = false;
        WorldBorder currentBorder;
        final List<WorldBorder> sentBorders = new ArrayList<>();
        final Player proxy;

        FakePlayerHarness(World initialWorld) {
            this.world = initialWorld;
            this.proxy = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(),
                    new Class<?>[]{Player.class}, (p, method, args) -> switch (method.getName()) {
                        case "getUniqueId" -> id;
                        case "isOnline" -> online;
                        case "isDead" -> dead;
                        case "getWorld" -> world;
                        case "getWorldBorder" -> currentBorder;
                        case "setWorldBorder" -> {
                            WorldBorder next = (WorldBorder) args[0];
                            currentBorder = next;
                            sentBorders.add(next);
                            yield null;
                        }
                        case "equals" -> p == args[0];
                        case "hashCode" -> System.identityHashCode(p);
                        case "toString" -> "FakePlayer(" + id + ")";
                        default -> throw new AssertionError("Unexpected Player call: " + method.getName());
                    });
        }
    }

    // Store exactly the size sent to the Bukkit wall so assertions also cover the visible updates.
    private CombatBorders.Boundary boundary(int x, int z, double initialSize) {
        double[] displayed = {0};
        WorldBorder wall = (WorldBorder) Proxy.newProxyInstance(WorldBorder.class.getClassLoader(),
                new Class<?>[]{WorldBorder.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "setSize" -> { displayed[0] = (double) args[0]; yield null; }
                    case "getSize" -> displayed[0];
                    case "getMaxSize" -> 60_000_000.0;
                    case "setWarningDistance", "setWarningTimeTicks", "setDamageBuffer", "setDamageAmount", "setCenter" -> null;
                    case "changeSize" -> null;
                    default -> throw new AssertionError(method.getName());
                });
        Arena arena = new Arena("pit", "Pit", "pit.schem", x, 80, z, null);
        return new CombatBorders.Boundary(arena, "events", wall, initialSize);
    }

    @Test
    void shrinkingWallAndPearlsUseTheSameSizeAtEachArena() {
        CombatBorders borders = new CombatBorders();
        var first = boundary(100, -200, 60);
        var second = boundary(-500, 700, 40);
        borders.shrink(first, 20, 2);
        for (int i = 0; i < 20; i++) borders.tick();
        assertEquals(40, first.wall.getSize());
        assertTrue(first.insidePearlBounds(120.5, 82, -199.5, true));
        assertFalse(first.insidePearlBounds(120.51, 82, -199.5, false));
        assertFalse(first.insidePearlBounds(100.5, 82, -219.51, true));
        assertTrue(second.insidePearlBounds(-499.5, 82, 700.5, true));
        assertFalse(first.insidePearlBounds(-499.5, 82, 700.5, true));

        // Sudden death interrupts an earlier shrink, starting from the wall players already see.
        borders.shrink(first, 8, 1);
        for (int i = 0; i < 20; i++) borders.tick();
        assertEquals(8, first.wall.getSize());
        assertEquals(40, second.wall.getSize());
        assertEquals(1, first.distanceOutside(105.5, -199.5));
        assertTrue(first.insidePearlBounds(104.5, 82, -195.5, true));
    }

    @Test
    void fixedAndInstantBordersPreserveTheArenaFloorCeilingAndFootprint() {
        CombatBorders borders = new CombatBorders();
        var pit = boundary(0, 0, 80);
        assertFalse(pit.insidePearlBounds(35.5, 82, 35.5, false));
        assertTrue(pit.insidePearlBounds(0.5, 130, 0.5, false));
        assertFalse(pit.insidePearlBounds(0.5, 130, 0.5, true));
        assertFalse(pit.insidePearlBounds(0.5, 79, 0.5, true));
        borders.shrink(pit, 12, 0);
        assertFalse(pit.insidePearlBounds(-5.51, 82, 0.5, true));
        assertTrue(pit.insidePearlBounds(-5.49, 82, 0.5, true));
    }

    @Test
    void shrinkPushesFreshAnimatedSnapshotsToPlayersAndFinishesStatic() {
        Map<WorldBorder, FakeWallState> states = new HashMap<>();
        Supplier<WorldBorder> factory = () -> {
            FakeWall fw = newFakeWall();
            states.put(fw.proxy(), fw.state());
            return fw.proxy();
        };
        World eventsWorld = mockWorld("clasher_events");
        FakePlayerHarness player = new FakePlayerHarness(eventsWorld);
        CombatBorders borders = new CombatBorders(null, factory, id -> id.equals(player.id) ? player.proxy : null);

        Arena nethpot = new Arena("nethpot", "NethPot", "nethpot.schem", 0, 80, 0, null);
        CombatBorders.Boundary border = borders.create(nethpot, "clasher_events", 104.0);
        borders.show(player.proxy, border);

        assertEquals(1, player.sentBorders.size());
        FakeWallState initial = states.get(player.sentBorders.get(0));
        assertEquals(104.0, initial.size, 1e-6);
        assertEquals(0L, initial.lerpTicks);
        assertEquals(0.0, initial.damageAmount, 1e-6);
        assertEquals(0.0, initial.damageBuffer, 1e-6);

        // Starting a 2-second (40 tick) shrink immediately sends a new animated snapshot.
        borders.shrink(border, 26.0, 2L);
        assertEquals(2, player.sentBorders.size());
        assertNotSame(player.sentBorders.get(0), player.sentBorders.get(1));
        FakeWallState shrinkStart = states.get(player.sentBorders.get(1));
        assertEquals(104.0, shrinkStart.size, 1e-6);
        assertEquals(26.0, shrinkStart.lerpTarget, 1e-6);
        assertEquals(40L, shrinkStart.lerpTicks);

        // Tick 10 triggers a periodic resync with updated exact size and remaining ticks.
        for (int i = 0; i < 10; i++) borders.tick();
        assertEquals(3, player.sentBorders.size());
        FakeWallState resync10 = states.get(player.sentBorders.get(2));
        assertEquals(84.5, resync10.size, 1e-6);
        assertEquals(26.0, resync10.lerpTarget, 1e-6);
        assertEquals(30L, resync10.lerpTicks);

        // Tick 20 is both a periodic sync and heartbeat tick, so it must only push once.
        for (int i = 0; i < 10; i++) borders.tick();
        assertEquals(4, player.sentBorders.size());
        FakeWallState resync20 = states.get(player.sentBorders.get(3));
        assertEquals(65.0, resync20.size, 1e-6);
        assertEquals(26.0, resync20.lerpTarget, 1e-6);
        assertEquals(20L, resync20.lerpTicks);

        // Finishing at tick 40 pushes a final static snapshot at target size (lerpTicks == 0).
        for (int i = 0; i < 20; i++) borders.tick();
        assertEquals(6, player.sentBorders.size()); // tick 30 periodic + tick 40 finish
        FakeWallState finished = states.get(player.sentBorders.get(5));
        assertEquals(26.0, finished.size, 1e-6);
        assertEquals(26.0, finished.lerpTarget, 1e-6);
        assertEquals(0L, finished.lerpTicks);
        assertEquals(26.0, border.size(), 1e-6);
        assertEquals(26.0, border.wall.getSize(), 1e-6);
    }

    @Test
    void eachPlayerReceivesUniqueWorldBorderInstanceAndDynamicInterruptResyncsAll() {
        Map<WorldBorder, FakeWallState> states = new HashMap<>();
        Supplier<WorldBorder> factory = () -> {
            FakeWall fw = newFakeWall();
            states.put(fw.proxy(), fw.state());
            return fw.proxy();
        };
        World eventsWorld = mockWorld("clasher_events");
        FakePlayerHarness p1 = new FakePlayerHarness(eventsWorld);
        FakePlayerHarness p2 = new FakePlayerHarness(eventsWorld);
        Map<UUID, Player> online = Map.of(p1.id, p1.proxy, p2.id, p2.proxy);
        CombatBorders borders = new CombatBorders(null, factory, online::get);

        Arena arena = new Arena("nethpot", "NethPot", "nethpot.schem", 0, 80, 0, null);
        CombatBorders.Boundary border = borders.create(arena, "clasher_events", 100.0);
        borders.show(p1.proxy, border);
        borders.show(p2.proxy, border);
        assertNotSame(p1.currentBorder, p2.currentBorder);

        borders.shrink(border, 50.0, 5L); // 100 ticks
        for (int i = 0; i < 20; i++) borders.tick(); // now at size 90.0

        // Sudden death / dynamic shrink interrupts mid-shrink and immediately pushes to all viewers.
        int p1Before = p1.sentBorders.size();
        int p2Before = p2.sentBorders.size();
        borders.shrink(border, 12.0, 1L); // 20 ticks
        assertEquals(p1Before + 1, p1.sentBorders.size());
        assertEquals(p2Before + 1, p2.sentBorders.size());
        assertNotSame(p1.currentBorder, p2.currentBorder);

        FakeWallState s1 = states.get(p1.currentBorder);
        FakeWallState s2 = states.get(p2.currentBorder);
        assertEquals(90.0, s1.size, 1e-6);
        assertEquals(12.0, s1.lerpTarget, 1e-6);
        assertEquals(20L, s1.lerpTicks);
        assertEquals(90.0, s2.size, 1e-6);
        assertEquals(12.0, s2.lerpTarget, 1e-6);
        assertEquals(20L, s2.lerpTicks);
    }

    @Test
    void pauseAndResumeFreezeAndRestoreShrinkProgress() {
        Map<WorldBorder, FakeWallState> states = new HashMap<>();
        Supplier<WorldBorder> factory = () -> {
            FakeWall fw = newFakeWall();
            states.put(fw.proxy(), fw.state());
            return fw.proxy();
        };
        World eventsWorld = mockWorld("clasher_events");
        FakePlayerHarness player = new FakePlayerHarness(eventsWorld);
        CombatBorders borders = new CombatBorders(null, factory, id -> id.equals(player.id) ? player.proxy : null);

        Arena arena = new Arena("sword", "Sword", "sword.schem", 0, 80, 0, null);
        CombatBorders.Boundary border = borders.create(arena, "clasher_events", 100.0);
        borders.show(player.proxy, border);
        borders.shrink(border, 20.0, 4L); // 80 ticks (1 block per tick)

        for (int i = 0; i < 20; i++) borders.tick();
        assertEquals(80.0, border.size(), 1e-6);

        // Pausing stops movement and pushes a static snapshot.
        borders.setPaused(border, true);
        FakeWallState pausedState = states.get(player.currentBorder);
        assertEquals(80.0, pausedState.size, 1e-6);
        assertEquals(0L, pausedState.lerpTicks);

        for (int i = 0; i < 40; i++) borders.tick();
        assertEquals(80.0, border.size(), 1e-6);

        // Resuming continues smoothly with the exact remaining 60 ticks.
        borders.setPaused(border, false);
        FakeWallState resumedState = states.get(player.currentBorder);
        assertEquals(80.0, resumedState.size, 1e-6);
        assertEquals(20.0, resumedState.lerpTarget, 1e-6);
        assertEquals(60L, resumedState.lerpTicks);

        for (int i = 0; i < 60; i++) borders.tick();
        assertEquals(20.0, border.size(), 1e-6);
        assertEquals(0L, states.get(player.currentBorder).lerpTicks);
    }

    @Test
    void worldChangeSyncsAndHeartbeatRestoresOverwrittenBorders() {
        Map<WorldBorder, FakeWallState> states = new HashMap<>();
        Supplier<WorldBorder> factory = () -> {
            FakeWall fw = newFakeWall();
            states.put(fw.proxy(), fw.state());
            return fw.proxy();
        };
        World lobbyWorld = mockWorld("world");
        World eventsWorld = mockWorld("clasher_events");
        FakePlayerHarness player = new FakePlayerHarness(lobbyWorld);
        CombatBorders borders = new CombatBorders(null, factory, id -> id.equals(player.id) ? player.proxy : null);

        Arena arena = new Arena("nethpot", "NethPot", "nethpot.schem", 0, 80, 0, null);
        CombatBorders.Boundary border = borders.create(arena, "clasher_events", 64.0);

        // Showing while still in another world registers the viewer without applying a mismatched-world border.
        borders.show(player.proxy, border);
        assertTrue(player.sentBorders.isEmpty());

        // Entering the arena world immediately pushes the border.
        player.world = eventsWorld;
        borders.onWorldChange(new PlayerChangedWorldEvent(player.proxy, lobbyWorld));
        assertEquals(1, player.sentBorders.size());
        assertEquals(64.0, states.get(player.currentBorder).size, 1e-6);

        // If another plugin or respawn clears the player's border, the 20-tick heartbeat restores it.
        player.currentBorder = null;
        for (int i = 0; i < 20; i++) borders.tick();
        assertNotNull(player.currentBorder);
        assertEquals(2, player.sentBorders.size());
        assertEquals(64.0, states.get(player.currentBorder).size, 1e-6);

        // Disconnecting clears tracking cleanly.
        borders.onQuit(new PlayerQuitEvent(player.proxy, (net.kyori.adventure.text.Component) null, PlayerQuitEvent.QuitReason.DISCONNECTED));
        assertNull(borders.of(player.id));
    }

    @Test
    void sameArenaPhaseSwitchDoesNotFlashNullAndAllowsPearlIsCaseInsensitive() {
        Supplier<WorldBorder> factory = () -> newFakeWall().proxy();
        World eventsWorld = mockWorld("Clasher_Events");
        FakePlayerHarness player = new FakePlayerHarness(eventsWorld);
        CombatBorders borders = new CombatBorders(null, factory, id -> id.equals(player.id) ? player.proxy : null);

        Arena arena = new Arena("nethpot", "NethPot", "nethpot.schem", 0, 80, 0, null);
        CombatBorders.Boundary wave1 = borders.create(arena, "clasher_events", 84.0);
        CombatBorders.Boundary finalPhase = borders.create(arena, "clasher_events", 52.0);

        borders.show(player.proxy, wave1);
        borders.show(player.proxy, finalPhase);
        assertEquals(2, player.sentBorders.size());
        assertFalse(player.sentBorders.contains(null));
        assertTrue(finalPhase.allowsPearl(new Location(eventsWorld, 0.5, 82.0, 0.5), true));

        borders.clear(player.proxy);
        assertNull(borders.of(player.id));
        assertNull(player.currentBorder);
        assertEquals(3, player.sentBorders.size());
        assertNull(player.sentBorders.get(2));
    }

    @Test
    void stopFreezesActiveShrinkAtCurrentSizeAndPushesStaticSnapshotToAllViewers() {
        Map<WorldBorder, FakeWallState> states = new HashMap<>();
        Supplier<WorldBorder> factory = () -> {
            FakeWall fw = newFakeWall();
            states.put(fw.proxy(), fw.state());
            return fw.proxy();
        };
        World eventsWorld = mockWorld("clasher_events");
        FakePlayerHarness fighter = new FakePlayerHarness(eventsWorld);
        FakePlayerHarness spectator = new FakePlayerHarness(eventsWorld);
        Map<UUID, Player> online = Map.of(fighter.id, fighter.proxy, spectator.id, spectator.proxy);
        CombatBorders borders = new CombatBorders(null, factory, online::get);

        Arena arena = new Arena("nethpot", "NethPot", "nethpot.schem", 0, 80, 0, null);
        CombatBorders.Boundary border = borders.create(arena, "clasher_events", 100.0);
        borders.show(fighter.proxy, border);
        borders.show(spectator.proxy, border);

        borders.shrink(border, 20.0, 4L); // 80 ticks (1 block/tick)
        for (int i = 0; i < 20; i++) borders.tick(); // size is now 80.0
        assertTrue(border.shrinking);

        int fighterSentBeforeStop = fighter.sentBorders.size();
        int spectatorSentBeforeStop = spectator.sentBorders.size();

        borders.stop(border);

        assertFalse(border.shrinking);
        assertFalse(border.paused);
        assertEquals(80.0, border.size(), 1e-6);
        assertEquals(80.0, border.wall.getSize(), 1e-6);
        assertEquals(fighterSentBeforeStop + 1, fighter.sentBorders.size());
        assertEquals(spectatorSentBeforeStop + 1, spectator.sentBorders.size());

        FakeWallState fighterWall = states.get(fighter.currentBorder);
        FakeWallState spectatorWall = states.get(spectator.currentBorder);
        assertEquals(80.0, fighterWall.size, 1e-6);
        assertEquals(80.0, fighterWall.lerpTarget, 1e-6);
        assertEquals(0L, fighterWall.lerpTicks);
        assertEquals(80.0, spectatorWall.size, 1e-6);
        assertEquals(80.0, spectatorWall.lerpTarget, 1e-6);
        assertEquals(0L, spectatorWall.lerpTicks);

        // Subsequent ticks must leave the stopped boundary frozen at 80.0
        for (int i = 0; i < 40; i++) borders.tick();
        assertEquals(80.0, border.size(), 1e-6);
        assertFalse(border.shrinking);
    }

    @Test
    void stoppingStaticOrPausedBorderLeavesShrinkingAndPausedCleared() {
        Map<WorldBorder, FakeWallState> states = new HashMap<>();
        Supplier<WorldBorder> factory = () -> {
            FakeWall fw = newFakeWall();
            states.put(fw.proxy(), fw.state());
            return fw.proxy();
        };
        World eventsWorld = mockWorld("clasher_events");
        FakePlayerHarness viewer = new FakePlayerHarness(eventsWorld);
        CombatBorders borders = new CombatBorders(null, factory, id -> id.equals(viewer.id) ? viewer.proxy : null);

        Arena arena = new Arena("sword", "Sword", "sword.schem", 0, 80, 0, null);
        CombatBorders.Boundary staticBorder = borders.create(arena, "clasher_events", 64.0);
        borders.show(viewer.proxy, staticBorder);
        int sentAfterShow = viewer.sentBorders.size();

        borders.stop(staticBorder);
        assertFalse(staticBorder.shrinking);
        assertFalse(staticBorder.paused);
        assertEquals(64.0, staticBorder.size(), 1e-6);
        assertEquals(sentAfterShow, viewer.sentBorders.size());

        // Stopping a paused shrinking border clears both shrinking and paused and pushes static snapshot
        borders.shrink(staticBorder, 24.0, 2L); // 40 ticks (1 block/tick)
        for (int i = 0; i < 10; i++) borders.tick(); // size = 54.0
        borders.setPaused(staticBorder, true);
        assertTrue(staticBorder.paused);
        assertTrue(staticBorder.shrinking);

        int sentBeforeStop = viewer.sentBorders.size();
        borders.stop(staticBorder);
        assertFalse(staticBorder.shrinking);
        assertFalse(staticBorder.paused);
        assertEquals(54.0, staticBorder.size(), 1e-6);
        assertEquals(sentBeforeStop + 1, viewer.sentBorders.size());
        FakeWallState finalState = states.get(viewer.currentBorder);
        assertEquals(54.0, finalState.size, 1e-6);
        assertEquals(0L, finalState.lerpTicks);
    }

    @Test
    void showingStoppedBoundaryToNewSpectatorRendersFrozenBorderSize() {
        Map<WorldBorder, FakeWallState> states = new HashMap<>();
        Supplier<WorldBorder> factory = () -> {
            FakeWall fw = newFakeWall();
            states.put(fw.proxy(), fw.state());
            return fw.proxy();
        };
        World eventsWorld = mockWorld("clasher_events");
        FakePlayerHarness lateSpectator = new FakePlayerHarness(eventsWorld);
        CombatBorders borders = new CombatBorders(null, factory, id -> id.equals(lateSpectator.id) ? lateSpectator.proxy : null);

        Arena arena = new Arena("crystal", "Crystal", "crystal.schem", 0, 80, 0, null);
        CombatBorders.Boundary border = borders.create(arena, "clasher_events", 100.0);
        borders.shrink(border, 20.0, 4L);
        for (int i = 0; i < 20; i++) borders.tick(); // frozen at 80.0
        borders.stop(border);

        borders.show(lateSpectator.proxy, border);
        assertSame(border, borders.of(lateSpectator.id));
        assertEquals(1, lateSpectator.sentBorders.size());
        FakeWallState rendered = states.get(lateSpectator.currentBorder);
        assertEquals(80.0, rendered.size, 1e-6);
        assertEquals(80.0, rendered.lerpTarget, 1e-6);
        assertEquals(0L, rendered.lerpTicks);
    }
}
