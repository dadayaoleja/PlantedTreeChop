package plantedtree;

import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.concurrent.TimeUnit;

public final class PlantedTreeChop extends JavaPlugin implements Listener {
    private ChopSettings settings;

    private record Position(UUID world, int x, int y, int z) {
        static Position of(Block block) {
            return new Position(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
        }

        static Position read(String text) {
            String[] parts = text.split(",");
            return new Position(UUID.fromString(parts[0]), Integer.parseInt(parts[1]),
                    Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
        }

        String encode() {
            return world + "," + x + "," + y + "," + z;
        }
    }

    private static final class Tree {
        final Map<Position, Material> logs = new LinkedHashMap<>();
        boolean natural;
        int hits;
        long lastHit;

        void resetProgress() {
            hits = 0;
            lastHit = 0;
        }
    }

    private final Map<Position, Material> saplings = new HashMap<>();
    private final Set<Position> placedLogs = new HashSet<>();
    private final Map<Position, Tree> treesByLog = new HashMap<>();
    private final Object saveLock = new Object();
    private static final org.bukkit.NamespacedKey TREE_DISABLED =
            new org.bukkit.NamespacedKey("elysettings", "tree-chop-disabled");
    private final Set<BlockBreakEvent> harvestChecks = Collections.newSetFromMap(new IdentityHashMap<>());
    private boolean dirty;

    @Override
    public void onEnable() {
        try {
            saveDefaultConfig();
            settings = ChopSettings.load(getConfig());
            loadData();
        } catch (Exception exception) {
            getLogger().severe("Could not load plugin configuration or tree data: " + exception.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getServer().getPluginManager().registerEvents(this, this);
        Bukkit.getAsyncScheduler().runAtFixedRate(this, task -> saveData(), settings.saveEverySeconds(), settings.saveEverySeconds(), TimeUnit.SECONDS);
    }

    @Override
    public void onDisable() {
        saveData();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public synchronized void plant(BlockPlaceEvent event) {
        Block block = event.getBlockPlaced();
        Position position = Position.of(block);
        remove(position);
        if (Tag.LOGS.isTagged(block.getType())) {
            placedLogs.add(position);
            dirty = true;
        }
        if (Tag.SAPLINGS.isTagged(block.getType()) || block.getType() == Material.MANGROVE_PROPAGULE) {
            saplings.put(position, block.getType());
            dirty = true;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public synchronized void grow(StructureGrowEvent event) {
        Position origin = Position.of(event.getLocation().getBlock());
        Tree tree = new Tree();
        boolean planted = false;
        for (BlockState state : event.getBlocks()) {
            Block block = state.getBlock();
            Position position = Position.of(block);
            Material plant = saplings.get(position);
            if (plant != null && position.y == origin.y && Math.abs(position.x - origin.x) <= 1
                    && Math.abs(position.z - origin.z) <= 1
                    && Bukkit.isOwnedByCurrentRegion(block.getLocation()) && block.getType() == plant) {
                planted = true;
            }
            if (Tag.LOGS.isTagged(state.getType())) {
                tree.logs.put(position, state.getType());
            }
        }
        if (!planted || tree.logs.isEmpty()) return;

        remove(origin);
        for (BlockState state : event.getBlocks()) remove(Position.of(state.getBlock()));
        for (Position log : tree.logs.keySet()) treesByLog.put(log, tree);
        dirty = true;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public synchronized void breakBlock(BlockBreakEvent event) {
        if (harvestChecks.contains(event)) return;
        Player player = event.getPlayer();
        if (player.getPersistentDataContainer().has(TREE_DISABLED, org.bukkit.persistence.PersistentDataType.BYTE)) return;
        Block block = event.getBlock();
        Position position = Position.of(block);
        ItemStack axe = player.getInventory().getItemInMainHand();
        if ((settings.requireSneak() && !player.isSneaking()) || player.getGameMode() != GameMode.SURVIVAL
                || !Tag.LOGS.isTagged(block.getType()) || !settings.allowsTool(axe.getType()) || !settings.allowsWorld(block.getWorld().getName())
                || (settings.requirePermission() && !player.hasPermission("plantedtreechop.use"))) return;

        Tree tree = treesByLog.get(position);
        if (tree == null && settings.naturalTrees()) tree = recognizeTree(block);
        if (tree == null || (tree.natural && !settings.naturalTrees())
                || tree.logs.size() > settings.maxLogs() || tree.logs.get(position) != block.getType()) return;
        long now = System.nanoTime();
        if (tree.hits != 0 && now - tree.lastHit > settings.timeoutNanos()) tree.resetProgress();

        if (tree.hits == 0 || tree.hits + 1 >= settings.hitsRequired(tree.logs.size())) {
            if (!checkTree(block.getWorld(), tree)) {
                event.setCancelled(true);
                show(player, settings.unavailable());
                return;
            }
        }
        event.setCancelled(true);
        int total = settings.hitsRequired(tree.logs.size());
        int next = tree.hits + 1;
        if (next == total) {
            if (!harvestTree(player, axe.clone(), tree)) {
                tree.resetProgress();
                show(player, settings.interrupted());
                return;
            }
        } else {
            tree.hits = next;
            tree.lastHit = now;
        }
        if (settings.damagePerHit() > 0) player.damageItemStack(EquipmentSlot.HAND, settings.damagePerHit());
        show(player, settings.progress().replace("{hits}", Integer.toString(next))
                .replace("{total}", Integer.toString(total)).replace("{remaining}", Integer.toString(total - next)));
    }

    private void show(Player player, String message) {
        if (settings.actionBar() && !message.isEmpty()) player.sendActionBar(Component.text(message));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public synchronized void recordOrdinaryBreak(BlockBreakEvent event) {
        if (!harvestChecks.contains(event)) remove(Position.of(event.getBlock()));
    }

    private boolean harvestTree(Player player, ItemStack tool, Tree tree) {
        World world = player.getWorld();
        Map<Block, Material> logs = new LinkedHashMap<>();
        for (var entry : tree.logs.entrySet()) {
            Position pos = entry.getKey();
            Block log = world.getBlockAt(pos.x, pos.y, pos.z);
            if (!canRead(log) || log.getType() != entry.getValue()) return false;
            logs.put(log, entry.getValue());
        }
        Map<Block, Boolean> drops = new LinkedHashMap<>();
        for (Block log : logs.keySet()) {
            BlockBreakEvent check = new BlockBreakEvent(log, player);
            harvestChecks.add(check);
            try {
                Bukkit.getPluginManager().callEvent(check);
            } finally {
                harvestChecks.remove(check);
            }
            if (check.isCancelled()) return false;
            drops.put(log, check.isDropItems());
        }
        for (var entry : logs.entrySet()) {
            if (treesByLog.get(Position.of(entry.getKey())) != tree
                    || entry.getKey().getType() != entry.getValue()) return false;
        }
        List<FallingTrunk.Log> visual = settings.fallEnabled() && logs.size() <= settings.fallMaxLogs()
                ? new ArrayList<>(logs.size()) : null;
        for (var entry : drops.entrySet()) {
            Block log = entry.getKey();
            if (entry.getValue()) {
                var data = visual == null ? null : log.getBlockData();
                if (log.breakNaturally(tool, true) && visual != null) {
                    visual.add(new FallingTrunk.Log(log, data));
                }
            } else {
                log.setType(Material.AIR);
            }
            if (!Tag.LOGS.isTagged(log.getType())) remove(Position.of(log));
        }
        if (!tree.logs.isEmpty()) return false;
        if (visual != null && !visual.isEmpty()) {
            Block pivot = logs.keySet().stream().min(Comparator.comparingInt(Block::getY)).orElseThrow();
            FallingTrunk.play(this, pivot, visual, settings.fallTicks());
        }
        return true;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public synchronized void explode(BlockExplodeEvent event) {
        for (Block block : event.blockList()) remove(Position.of(block));
        remove(Position.of(event.getBlock()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public synchronized void explode(EntityExplodeEvent event) {
        for (Block block : event.blockList()) remove(Position.of(block));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public synchronized void piston(BlockPistonExtendEvent event) {
        moved(event.getBlocks(), event.getDirection());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public synchronized void piston(BlockPistonRetractEvent event) {
        moved(event.getBlocks(), event.getDirection());
    }

    private void moved(List<Block> blocks, BlockFace direction) {
        Set<Position> movedLogs = new HashSet<>();
        Map<Position, Material> movedSaplings = new HashMap<>();
        for (Block block : blocks) {
            Position from = Position.of(block);
            Position to = Position.of(block.getRelative(direction));
            if (placedLogs.contains(from) || treesByLog.containsKey(from)) movedLogs.add(to);
            Material sapling = saplings.get(from);
            if (sapling != null) movedSaplings.put(to, sapling);
        }
        for (Block block : blocks) {
            remove(Position.of(block));
            remove(Position.of(block.getRelative(direction)));
        }
        if (placedLogs.addAll(movedLogs) || !movedSaplings.isEmpty()) dirty = true;
        saplings.putAll(movedSaplings);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public synchronized void burn(BlockBurnEvent event) {
        remove(Position.of(event.getBlock()));
    }

    private boolean checkTree(World world, Tree tree) {
        List<Position> missing = new ArrayList<>();
        boolean available = true;
        for (var entry : tree.logs.entrySet()) {
            Position position = entry.getKey();
            Block block = world.getBlockAt(position.x, position.y, position.z);
            if (!canRead(block)) available = false;
            else if (block.getType() != entry.getValue()) missing.add(position);
        }
        for (Position position : missing) remove(position);
        return available && !tree.logs.isEmpty();
    }

    private Tree recognizeTree(Block start) {
        Material wood = start.getType();
        if (!Tag.LOGS.isTagged(wood) || wood.name().startsWith("STRIPPED_")
                || placedLogs.contains(Position.of(start))) return null;

        Tree tree = new Tree();
        Set<Position> visited = new HashSet<>();
        Deque<Block> pending = new ArrayDeque<>();
        List<Position> roots = new ArrayList<>();
        int crown = Integer.MIN_VALUE;
        int top = start.getY();
        pending.add(start);
        visited.add(Position.of(start));
        while (!pending.isEmpty()) {
            Block block = pending.removeFirst();
            Position position = Position.of(block);
            if (!canRead(block) || block.getType() != wood
                    || placedLogs.contains(position)) continue;
            if (treesByLog.containsKey(position) || tree.logs.size() >= settings.maxLogs()
                    || Math.abs(position.x - start.getX()) > 10 || Math.abs(position.z - start.getZ()) > 10
                    || Math.abs(position.y - start.getY()) > 40) return null;
            tree.logs.put(position, wood);
            top = Math.max(top, position.y);

            Block below = block.getRelative(BlockFace.DOWN);
            if (canRead(below) && (Tag.DIRT.isTagged(below.getType())
                    || below.getType() == Material.MANGROVE_ROOTS
                    || below.getType() == Material.MUDDY_MANGROVE_ROOTS)) roots.add(position);

            for (int dy = -1; dy <= 1; dy++) {
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) continue;
                        Block neighbor = block.getRelative(dx, dy, dz);
                        if (!canRead(neighbor)) {
                            if (neighbor.getY() >= start.getWorld().getMinHeight()
                                    && neighbor.getY() < start.getWorld().getMaxHeight()) return null;
                            continue;
                        }
                        Material neighborType = neighbor.getType();
                        if (Tag.LEAVES.isTagged(neighborType)
                                && neighbor.getBlockData() instanceof Leaves leaves && !leaves.isPersistent()) {
                            crown = Math.max(crown, neighbor.getY());
                        }
                        if (neighborType == wood && visited.add(Position.of(neighbor))) pending.addLast(neighbor);
                    }
                }
            }
        }

        if (roots.isEmpty() || tree.logs.size() < 2 || crown < top - 2) return null;
        Position root = roots.getFirst();
        for (Position other : roots) {
            if (Math.abs(other.x - root.x) > 1 || Math.abs(other.z - root.z) > 1
                    || Math.abs(other.y - root.y) > 1) return null;
        }
        tree.natural = true;
        for (Position log : tree.logs.keySet()) treesByLog.put(log, tree);
        return tree;
    }

    private boolean canRead(Block block) {
        World world = block.getWorld();
        return block.getY() >= world.getMinHeight() && block.getY() < world.getMaxHeight()
                && Bukkit.isOwnedByCurrentRegion(block.getLocation())
                && world.isChunkLoaded(block.getX() >> 4, block.getZ() >> 4);
    }

    private void remove(Position position) {
        if (saplings.remove(position) != null) dirty = true;
        if (placedLogs.remove(position)) dirty = true;
        Tree tree = treesByLog.remove(position);
        if (tree != null) {
            tree.logs.remove(position);
            tree.resetProgress();
            if (!tree.natural) dirty = true;
        }
    }

    private void loadData() throws Exception {
        var path = getDataFolder().toPath().resolve("trees.yml");
        if (!Files.exists(path)) return;
        YamlConfiguration data = new YamlConfiguration();
        data.load(path.toFile());
        for (String line : data.getStringList("placed-logs")) placedLogs.add(Position.read(line));
        for (String line : data.getStringList("saplings")) {
            String[] parts = line.split("=");
            saplings.put(Position.read(parts[0]), Material.valueOf(parts[1]));
        }
        for (String line : data.getStringList("trees")) {
            Tree tree = new Tree();
            for (String log : line.split(";")) {
                String[] parts = log.split("=");
                Position position = Position.read(parts[0]);
                tree.logs.put(position, Material.valueOf(parts[1]));
                treesByLog.put(position, tree);
            }
        }
    }

    private void saveData() {
        synchronized (saveLock) {
            YamlConfiguration data = dataSnapshot();
            if (data == null) return;
            try {
                var folder = Files.createDirectories(getDataFolder().toPath());
                var temporary = folder.resolve("trees.yml.tmp");
                var target = folder.resolve("trees.yml");
                data.save(temporary.toFile());
                try {
                    Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException ignored) {
                    Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException exception) {
                synchronized (this) {
                    dirty = true;
                }
                getLogger().warning("Could not save trees.yml: " + exception.getMessage());
            }
        }
    }

    private synchronized YamlConfiguration dataSnapshot() {
        if (!dirty || settings == null) return null;
        YamlConfiguration data = new YamlConfiguration();
        data.set("placed-logs", placedLogs.stream().map(Position::encode).toList());
        data.set("saplings", saplings.entrySet().stream()
                .map(entry -> entry.getKey().encode() + "=" + entry.getValue().name()).toList());
        data.set("trees", new HashSet<>(treesByLog.values()).stream().filter(tree -> !tree.natural).map(tree ->
                String.join(";", tree.logs.entrySet().stream()
                        .map(entry -> entry.getKey().encode() + "=" + entry.getValue().name()).toList())).toList());
        dirty = false;
        return data;
    }
}
