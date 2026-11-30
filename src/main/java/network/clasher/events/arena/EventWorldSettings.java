package network.clasher.events.arena;

import org.bukkit.WorldCreator;
import org.bukkit.WorldType;
import org.bukkit.configuration.ConfigurationSection;

import java.util.Locale;

record EventWorldSettings(String name, Generation generation) {
    enum Generation { FLAT, VOID, NORMAL }

    static EventWorldSettings read(ConfigurationSection config) {
        String name = config.getString("shared-world", "clasher_events").trim();
        if (name.isEmpty()) throw new IllegalArgumentException("shared-world must name an event world");

        Generation mode = Generation.FLAT;
        if (config.contains("world-generation", true)) {
            String value = config.getString("world-generation", "").trim().toUpperCase(Locale.ROOT);
            try {
                mode = Generation.valueOf(value);
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("world-generation must be flat, void or normal, got '" + value + "'", ex);
            }
        } else if (config.contains("use-void-world", true)) {
            mode = config.getBoolean("use-void-world") ? Generation.VOID : Generation.NORMAL;
        }
        return new EventWorldSettings(name, mode);
    }

    boolean allowsLocationIn(String worldName) {
        return generation != Generation.FLAT || name.equalsIgnoreCase(worldName);
    }

    WorldCreator worldCreator() {
        WorldCreator creator = new WorldCreator(name);
        return switch (generation) {
            case FLAT -> creator.type(WorldType.FLAT).generateStructures(false);
            case VOID -> creator.generator(new VoidChunkGenerator());
            case NORMAL -> creator;
        };
    }
}
