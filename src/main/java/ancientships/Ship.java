package ancientships;

import java.util.*;
import java.util.function.BooleanSupplier;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.entity.*;
import org.bukkit.inventory.Inventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** A launched ship. Its entities are temporary; its position and cargo are saved. */
final class Ship {
    final UUID id, owner, world;
    final ShipType type;
    double x, surface, z, speed;
    float yaw;
    Inventory cargo;

    private ItemDisplay model;
    final List<ItemDisplay> seats = new ArrayList<>();
    private final Map<DeckPosition, String> deckOriginals = new LinkedHashMap<>();
    private boolean deckAttempted, deckChanged;
    /** Invisible click boxes: one per seat, plus a row along each side for boarding from the water. */
    private final List<Interaction> buttons = new ArrayList<>();
    private final List<double[]> buttonPoints = new ArrayList<>();
    private record DeckPosition(int x, int y, int z) {}

    Ship(UUID id, UUID owner, UUID world, ShipType type, double x, double surface, double z, float yaw) {
        this.id = id; this.owner = owner; this.world = world; this.type = type;
        this.x = x; this.surface = surface; this.z = z; this.yaw = yaw;
        if (type.storage > 0) cargo = Bukkit.createInventory(null, type.storage, net.kyori.adventure.text.Component.text(type.name));
    }

    boolean spawned() {
        return model != null && model.isValid()
            && seats.stream().allMatch(Entity::isValid) && buttons.stream().allMatch(Entity::isValid);
    }

    /** True when every chunk under the ship is loaded. */
    boolean loaded(World w) {
        int reach = (int) Math.ceil(Math.max(type.bow, type.stern) + 1);
        for (int cx = (int) Math.floor(x - reach) >> 4; cx <= (int) Math.floor(x + reach) >> 4; cx++)
            for (int cz = (int) Math.floor(z - reach) >> 4; cz <= (int) Math.floor(z + reach) >> 4; cz++)
                if (!w.isChunkLoaded(cx, cz)) return false;
        return true;
    }

    /** Location of a point given as side, height, forward from the ship's centre. */
    private Location at(World w, double[] p, float facing) {
        double r = Math.toRadians(yaw), sin = Math.sin(r), cos = Math.cos(r);
        return new Location(w, x - cos * p[0] - sin * p[2], surface - type.draft + p[1],
                            z - sin * p[0] + cos * p[2], facing, 0);
    }

    void spawn(AncientShips plugin) {
        despawn();
        World w = Bukkit.getWorld(world);
        model = w.spawn(at(w, new double[] {0, 0, 0}, yaw + type.yawOffset), ItemDisplay.class, d -> {
            d.setPersistent(false);
            d.setItemStack(plugin.item(type));
            d.getPersistentDataContainer().set(plugin.shipKey, PersistentDataType.STRING, id + ":-2");
            d.setTransformation(new Transformation(new Vector3f(0, type.scaleY * 0.5f, 0), new Quaternionf(),
                    new Vector3f(type.scaleX, type.scaleY, type.scaleZ), new Quaternionf()));
            d.setTeleportDuration(2);
            d.setViewRange(4);
        });
        for (int i = 0; i < type.seats.size(); i++) {
            double[] p = type.seats.get(i);
            seats.add(w.spawn(at(w, p, yaw), ItemDisplay.class, d -> {
                d.setPersistent(false);
                d.setTeleportDuration(2);
            }));
            addButton(plugin, w, p, 0.9f, 0.9f, i);
        }
        double length = type.bow + type.stern;
        for (double f = -type.stern + length * 0.15; f <= type.bow - length * 0.15; f += 3) {
            for (int side : new int[] {-1, 1}) {
                double[] p = {side * type.halfWidth, 0, f};
                addButton(plugin, w, p, 1.5f, (float) type.draft + 2f, -1);
            }
        }
    }

    private void addButton(AncientShips plugin, World w, double[] point, float width, float height, int seat) {
        String tag = id + ":" + seat;
        buttonPoints.add(point);
        buttons.add(w.spawn(at(w, point, yaw), Interaction.class, b -> {
            b.setPersistent(false);
            b.setInteractionWidth(width);
            b.setInteractionHeight(height);
            b.getPersistentDataContainer().set(plugin.shipKey, PersistentDataType.STRING, tag);
        }));
    }

    void despawn() {
        restoreDeck();
        if (model != null) model.remove();
        seats.forEach(Entity::remove);
        buttons.forEach(Entity::remove);
        seats.clear();
        buttons.clear();
        buttonPoints.clear();
        model = null;
    }

    Player rider(int seat) {
        if (seat >= seats.size()) return null;
        for (Entity e : seats.get(seat).getPassengers()) if (e instanceof Player p) return p;
        return null;
    }

    boolean occupied() {
        for (int i = 0; i < seats.size(); i++) if (rider(i) != null) return true;
        return false;
    }

    /** Called every tick. Only the rider of seat 0 can steer. */
    void tick(Collection<Ship> fleet, BooleanSupplier saveDeck) {
        Player helm = rider(0);
        double target = 0, turning = 0;
        if (helm != null) {
            Input in = helm.getCurrentInput();
            if (in.isForward()) target = type.speed;
            else if (in.isBackward()) target = -type.speed * 0.25;
            if (in.isLeft()) turning -= type.turn / 20;
            if (in.isRight()) turning += type.turn / 20;
        }
        World w = Bukkit.getWorld(world);
        boolean wantsToMove = target != 0 || turning != 0;
        if (deckInstalled() && wantsToMove && hasWalkersOnDeck(w)) {
            speed = 0;
            if (helm != null) helm.sendActionBar(net.kyori.adventure.text.Component.text(
                    "Step off the deck before moving the ship."));
            return;
        }
        if (wantsToMove) restoreDeck();
        if (speed == 0 && target == 0 && turning == 0) {
            installDeck(w, saveDeck);
            return;
        }

        double step = type.accel / 20 * (helm == null ? 2 : 1);
        speed = speed < target ? Math.min(target, speed + step) : Math.max(target, speed - step);

        boolean moved = false;
        if (turning != 0 && fits(w, x, z, (float) (yaw + turning), fleet)) {
            yaw += (float) turning;
            moved = true;
        }
        // move in small steps so a fast ship can't skip over a thin shoreline
        double distance = speed / 20;
        int parts = (int) Math.ceil(Math.abs(distance) / 0.4);
        for (int i = 0; i < parts; i++) {
            double r = Math.toRadians(yaw);
            double nx = x - Math.sin(r) * distance / parts, nz = z + Math.cos(r) * distance / parts;
            if (!fits(w, nx, nz, yaw, fleet)) { speed = 0; break; }
            x = nx; z = nz; moved = true;
        }
        if (moved) move(w);
        if (speed == 0 && target == 0 && turning == 0) installDeck(w, saveDeck);
    }

    private boolean deckInstalled() {
        return !deckOriginals.isEmpty();
    }

    private int deckBlockY() {
        double lowestSeat = type.seats.stream().mapToDouble(p -> p[1]).min().orElse(0);
        return (int) Math.floor(surface - type.draft + lowestSeat) - 1;
    }

    private void installDeck(World w, BooleanSupplier saveBeforePlacement) {
        if (deckInstalled() || deckAttempted) return;
        deckAttempted = true;
        int y = deckBlockY();
        double r = Math.toRadians(yaw), sin = Math.sin(r), cos = Math.cos(r);
        double length = type.bow + type.stern;
        Set<DeckPosition> candidates = new LinkedHashSet<>();
        for (int fi = (int) Math.floor(-type.stern); fi < Math.ceil(type.bow); fi++) {
            double f = fi + 0.5;
            double fromEnd = Math.min(f + type.stern, type.bow - f);
            double taper = Math.min(1, 0.3 + fromEnd / (length * 0.2));
            double halfWidth = type.halfWidth * taper;
            for (int si = (int) Math.floor(-halfWidth); si < Math.ceil(halfWidth); si++) {
                double s = si + 0.5;
                if (Math.abs(s) > halfWidth) continue;
                int bx = (int) Math.floor(x - cos * s - sin * f);
                int bz = (int) Math.floor(z - sin * s + cos * f);
                candidates.add(new DeckPosition(bx, y, bz));
            }
        }
        if (candidates.isEmpty()) return;

        for (DeckPosition position : candidates) {
            Block block = w.getBlockAt(position.x(), position.y(), position.z());
            if (!block.isPassable() || block.getState() instanceof TileState) return;
        }
        for (DeckPosition position : candidates) {
            Block block = w.getBlockAt(position.x(), position.y(), position.z());
            deckOriginals.put(position, block.getBlockData().clone().getAsString());
        }
        if (deckOriginals.isEmpty()) return;
        if (!saveBeforePlacement.getAsBoolean()) {
            deckOriginals.clear();
            return;
        }
        for (DeckPosition position : candidates)
            w.getBlockAt(position.x(), position.y(), position.z()).setType(Material.BARRIER, false);
        deckChanged = false;
    }

    private boolean hasWalkersOnDeck(World w) {
        int y = deckBlockY();
        double reach = Math.max(type.bow, type.stern) + type.halfWidth + 1;
        for (Entity entity : w.getNearbyEntities(new Location(w, x, y + 1, z), reach, 3, reach)) {
            if (!(entity instanceof Player player) || player.getVehicle() != null) continue;
            Location location = player.getLocation();
            if (location.getY() < y + 0.85 || location.getY() > y + 3.5) continue;
            double dx = location.getX() - x, dz = location.getZ() - z;
            double side = -Math.cos(Math.toRadians(yaw)) * dx - Math.sin(Math.toRadians(yaw)) * dz;
            double forward = -Math.sin(Math.toRadians(yaw)) * dx + Math.cos(Math.toRadians(yaw)) * dz;
            if (forward < -type.stern - 0.5 || forward > type.bow + 0.5 || Math.abs(side) > type.halfWidth)
                continue;
            double fromEnd = Math.min(forward + type.stern, type.bow - forward);
            double taper = Math.min(1, 0.3 + fromEnd / ((type.bow + type.stern) * 0.2));
            if (Math.abs(side) <= type.halfWidth * taper) return true;
        }
        return false;
    }

    boolean hasWalkersOnDeck() {
        World w = Bukkit.getWorld(world);
        return w != null && deckInstalled() && hasWalkersOnDeck(w);
    }

    void restoreDeck() {
        World w = Bukkit.getWorld(world);
        if (w == null) return;
        for (Map.Entry<DeckPosition, String> entry : deckOriginals.entrySet()) {
            DeckPosition position = entry.getKey();
            if (!w.isChunkLoaded(position.x() >> 4, position.z() >> 4))
                w.getChunkAt(position.x() >> 4, position.z() >> 4);
            Block block = w.getBlockAt(position.x(), position.y(), position.z());
            if (block.getType() == Material.BARRIER)
                block.setBlockData(Bukkit.createBlockData(entry.getValue()), false);
        }
        if (!deckOriginals.isEmpty()) deckChanged = true;
        deckOriginals.clear();
        deckAttempted = false;
    }

    boolean consumeDeckChanged() {
        boolean changed = deckChanged;
        deckChanged = false;
        return changed;
    }

    List<Map<String, Object>> savedDeckBlocks() {
        List<Map<String, Object>> saved = new ArrayList<>();
        for (Map.Entry<DeckPosition, String> entry : deckOriginals.entrySet()) {
            Map<String, Object> block = new LinkedHashMap<>();
            block.put("x", entry.getKey().x());
            block.put("y", entry.getKey().y());
            block.put("z", entry.getKey().z());
            block.put("data", entry.getValue());
            saved.add(block);
        }
        return saved;
    }

    static void restoreSavedDeck(World world, List<Map<?, ?>> saved) {
        for (Map<?, ?> entry : saved) {
            int x = ((Number) entry.get("x")).intValue();
            int y = ((Number) entry.get("y")).intValue();
            int z = ((Number) entry.get("z")).intValue();
            if (!world.isChunkLoaded(x >> 4, z >> 4)) world.getChunkAt(x >> 4, z >> 4);
            Block block = world.getBlockAt(x, y, z);
            if (block.getType() == Material.BARRIER)
                block.setBlockData(Bukkit.createBlockData((String) entry.get("data")), false);
        }
    }

    // Paper keeps passengers on teleport by default
    private void move(World w) {
        model.teleport(at(w, new double[] {0, 0, 0}, yaw + type.yawOffset));
        for (int i = 0; i < seats.size(); i++) seats.get(i).teleport(at(w, type.seats.get(i), yaw));
        for (int i = 0; i < buttons.size(); i++) buttons.get(i).teleport(at(w, buttonPoints.get(i), yaw));
    }

    /** True only if the whole hull would be on open water. */
    boolean fits(World w, double cx, double cz, float facing) {
        double r = Math.toRadians(facing), sin = Math.sin(r), cos = Math.cos(r);
        double length = type.bow + type.stern, width = type.halfWidth * 2;
        int nl = (int) Math.ceil(length / 0.9), nw = Math.max(1, (int) Math.ceil(width / 0.9));
        int waterY = (int) Math.floor(surface - 0.2);
        for (int i = 0; i <= nl; i++) {
            double f = -type.stern + length * i / nl;
            // the ends of a hull are narrower than the middle
            double fromEnd = Math.min(f + type.stern, type.bow - f);
            double taper = Math.min(1, 0.3 + fromEnd / (length * 0.2));
            for (int j = 0; j <= nw; j++) {
                double s = (-type.halfWidth + width * j / nw) * taper;
                int bx = (int) Math.floor(cx - cos * s - sin * f), bz = (int) Math.floor(cz - sin * s + cos * f);
                if (!w.isChunkLoaded(bx >> 4, bz >> 4)) return false;
                if (!isWater(w.getBlockAt(bx, waterY, bz))) return false;
                for (int up = 1; up <= 2; up++) {
                    Block above = w.getBlockAt(bx, waterY + up, bz);
                    if (!above.isPassable() || above.isLiquid()) return false;
                }
            }
        }
        return true;
    }

    boolean fits(World w, double cx, double cz, float facing, Collection<Ship> fleet) {
        if (!fits(w, cx, cz, facing)) return false;
        for (Ship other : fleet)
            if (other != this && world.equals(other.world) && overlaps(other, cx, cz, facing)) return false;
        return true;
    }

    private boolean overlaps(Ship other, double cx, double cz, float facing) {
        double bottom1 = surface - type.draft, top1 = bottom1 + type.scaleY;
        double bottom2 = other.surface - other.type.draft, top2 = bottom2 + other.type.scaleY;
        if (top1 <= bottom2 || top2 <= bottom1) return false;

        double r1 = Math.toRadians(facing), r2 = Math.toRadians(other.yaw);
        double side1X = -Math.cos(r1), side1Z = -Math.sin(r1);
        double forward1X = -Math.sin(r1), forward1Z = Math.cos(r1);
        double side2X = -Math.cos(r2), side2Z = -Math.sin(r2);
        double forward2X = -Math.sin(r2), forward2Z = Math.cos(r2);
        double center1F = (type.bow - type.stern) / 2;
        double center2F = (other.type.bow - other.type.stern) / 2;
        double center1X = cx + forward1X * center1F, center1Z = cz + forward1Z * center1F;
        double center2X = other.x + forward2X * center2F, center2Z = other.z + forward2Z * center2F;
        double dx = center2X - center1X, dz = center2Z - center1Z;
        double length1 = (type.bow + type.stern) / 2, length2 = (other.type.bow + other.type.stern) / 2;
        double[] axes = {side1X, side1Z, forward1X, forward1Z, side2X, side2Z, forward2X, forward2Z};
        for (int i = 0; i < axes.length; i += 2) {
            double ax = axes[i], az = axes[i + 1];
            double distance = Math.abs(dx * ax + dz * az);
            double radius1 = type.halfWidth * Math.abs(side1X * ax + side1Z * az)
                    + length1 * Math.abs(forward1X * ax + forward1Z * az);
            double radius2 = other.type.halfWidth * Math.abs(side2X * ax + side2Z * az)
                    + length2 * Math.abs(forward2X * ax + forward2Z * az);
            if (distance > radius1 + radius2 + 0.2) return false;
        }
        return true;
    }

    private static boolean isWater(Block b) {
        Material m = b.getType();
        return m == Material.WATER || m == Material.KELP || m == Material.KELP_PLANT
            || m == Material.SEAGRASS || m == Material.TALL_SEAGRASS || m == Material.BUBBLE_COLUMN
            || (b.getBlockData() instanceof Waterlogged wl && wl.isWaterlogged() && b.isPassable());
    }
}
