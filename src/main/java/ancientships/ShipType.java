package ancientships;

import java.io.File;
import java.util.*;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;

/** One folder in plugins/AncientShips/ships/ */
final class ShipType {
    final String id, name;
    final float scaleX, scaleY, scaleZ, yawOffset;
    final double speed, accel, turn, draft, halfWidth, bow, stern;
    final int storage;
    final List<double[]> seats = new ArrayList<>();
    final String[] shape;
    final Map<Character, Material> ingredients = new LinkedHashMap<>();
    final File folder;

    ShipType(File folder) {
        this.folder = folder;
        this.id = folder.getName();
        YamlConfiguration c = YamlConfiguration.loadConfiguration(new File(folder, "ship.yml"));
        name = c.getString("name", id);
        List<Double> scale = c.getDoubleList("scale");
        if (scale.size() != 3) throw new IllegalArgumentException("scale needs [width, height, length]");
        scaleX = scale.get(0).floatValue();
        scaleY = scale.get(1).floatValue();
        scaleZ = scale.get(2).floatValue();
        yawOffset = (float) c.getDouble("model-yaw-offset", 180);
        speed = Math.min(30, c.getDouble("speed", 15));
        accel = c.getDouble("acceleration", 5);
        turn = c.getDouble("turn-rate", 45);
        draft = c.getDouble("draft", 0.5);
        halfWidth = c.getDouble("half-width", 2);
        bow = c.getDouble("bow", 5);
        stern = c.getDouble("stern", 5);
        int configuredStorage = c.getInt("storage", 0);
        // Older built-in Roman Corbita configs explicitly set zero before cargo was implemented.
        if (id.equals("roman_corbita") && configuredStorage == 0) configuredStorage = 54;
        storage = Math.max(0, Math.min(54, configuredStorage / 9 * 9));
        for (Object o : c.getList("seats", List.of())) {
            List<?> l = (List<?>) o;
            seats.add(new double[] {num(l.get(0)), num(l.get(1)), num(l.get(2))});
        }
        if (seats.isEmpty()) throw new IllegalArgumentException("needs at least one seat");
        shape = c.getStringList("recipe.shape").toArray(new String[0]);
        var section = c.getConfigurationSection("recipe.ingredients");
        if (section != null) {
            for (String key : section.getKeys(false)) {
                Material m = Material.matchMaterial(section.getString(key, ""));
                if (m == null) throw new IllegalArgumentException("unknown material for " + key);
                ingredients.put(key.charAt(0), m);
            }
        }
    }

    private static double num(Object o) { return ((Number) o).doubleValue(); }
}
