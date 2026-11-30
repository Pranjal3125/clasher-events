package network.clasher.events.match;

import network.clasher.events.model.Arena;
import org.bukkit.WorldBorder;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.*;

final class CombatBordersTest {
    // Store exactly the size sent to the Bukkit wall so assertions also cover the visible updates.
    private CombatBorders.Boundary boundary(int x, int z, double initialSize) {
        double[] displayed = {0};
        WorldBorder wall = (WorldBorder) Proxy.newProxyInstance(WorldBorder.class.getClassLoader(),
                new Class<?>[]{WorldBorder.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "setSize" -> { displayed[0] = (double) args[0]; yield null; }
                    case "getSize" -> displayed[0];
                    case "getMaxSize" -> 60_000_000.0;
                    case "setWarningDistance", "setCenter" -> null;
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
}
