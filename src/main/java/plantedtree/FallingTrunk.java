package plantedtree;

import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.List;

final class FallingTrunk {
    record Log(Block block, BlockData data) {}

    private FallingTrunk() {}

    static void play(JavaPlugin plugin, Block pivot, List<Log> logs, int ticks) {
        for (Log log : logs) {
            Block block = log.block();
            float dy = block.getY() - pivot.getY();
            float dx = block.getX() - pivot.getX();
            var transform = new Transformation(new Vector3f(dy - dx, 1 - dx - dy, 0),
                    new Quaternionf().rotateZ((float) (-Math.PI / 2)), new Vector3f(1, 1, 1), new Quaternionf());
            BlockDisplay display = block.getWorld().spawn(block.getLocation(), BlockDisplay.class, entity -> {
                entity.setBlock(log.data());
                entity.setPersistent(false);
                entity.setInterpolationDuration(ticks);
                entity.setViewRange(0.75f);
            });
            display.getScheduler().runDelayed(plugin, task -> {
                display.setInterpolationDelay(0);
                display.setTransformation(transform);
            }, null, 2);
            display.getScheduler().runDelayed(plugin, task -> display.remove(), null, ticks + 5L);
        }
    }
}
