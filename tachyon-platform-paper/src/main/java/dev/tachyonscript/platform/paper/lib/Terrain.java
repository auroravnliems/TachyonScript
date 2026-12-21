package dev.tachyonscript.platform.paper.lib;

import dev.tachyonscript.api.natives.ScriptError;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.TreeType;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Biome;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.Ageable;
import org.bukkit.entity.Entity;
import org.bukkit.util.BiomeSearchResult;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.StructureSearchResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/** Lines, boxes and rays through a world, crops, trees and searches for structures and biomes. */
public final class Terrain {

    /** How far /locate searches: 100 chunks for structures, 6400 blocks for biomes. */
    private static final int STRUCTURE_LIMIT = 100;
    private static final int BIOME_LIMIT = 6400;
    private static final int LINE_LIMIT = 10_000;

    private Terrain() {
    }

    public static WorldBorder border(Location center, double size) {
        WorldBorder border = Bukkit.createWorldBorder();
        border.setCenter(center);
        border.setSize(Math.max(1, size));
        return border;
    }

    private static int radius(int radius, int limit) {
        if (radius < 1 || radius > limit) {
            throw new ScriptError("The search radius goes from 1 to " + limit + ", not " + radius + ".");
        }
        return radius;
    }

    public static Location structure(World world, Location origin, String structure, int radius) {
        StructureSearchResult found = world.locateNearestStructure(origin,
                ItemData.required(RegistryKey.STRUCTURE, structure, "structure"), radius(radius, STRUCTURE_LIMIT), false);
        return found == null ? null : found.getLocation();
    }

    public static Location biome(World world, Location origin, Biome biome, int radius) {
        BiomeSearchResult found = world.locateNearestBiome(origin, radius(radius, BIOME_LIMIT), biome);
        return found == null ? null : found.getLocation();
    }

    public static Block block(Chunk chunk, int x, int y, int z) {
        World world = chunk.getWorld();
        if (x < 0 || x > 15 || z < 0 || z > 15 || y < world.getMinHeight() || y >= world.getMaxHeight()) {
            throw new ScriptError("The chunk has no block at " + x + ", " + y + ", " + z + ".");
        }
        return chunk.getBlock(x, y, z);
    }

    public static List<Object> blockEntities(Chunk chunk) {
        List<Object> blocks = new ArrayList<>();
        for (BlockState state : chunk.getTileEntities(false)) {
            blocks.add(state.getBlock());
        }
        return blocks;
    }

    public static List<Object> box(Location from, Location to) {
        World world = Worlds.world(from);
        if (!world.equals(Worlds.world(to))) {
            throw new ScriptError("The two corners are in different worlds.");
        }
        Blocks.Box box = Blocks.box(world, from, to, "blocksTo returns");
        List<Object> blocks = new ArrayList<>((int) box.volume());
        box.forEach((x, y, z) -> blocks.add(world.getBlockAt(x, y, z)));
        return blocks;
    }

    public static List<Object> line(Location from, Location to, double step) {
        double length = Math.sqrt(Worlds.distanceSquared(from, to));
        if (!(step > 0) || !(length / step <= LINE_LIMIT)) {
            throw new ScriptError("lineTo needs a step above 0 and gives at most " + LINE_LIMIT + " places.");
        }
        int places = (int) (length / step);
        List<Object> line = new ArrayList<>(places + 1);
        Vector stride = length == 0 ? new Vector() : to.toVector().subtract(from.toVector()).multiply(step / length);
        for (int i = 0; i <= places; i++) {
            line.add(from.clone().add(stride.clone().multiply(i)));
        }
        return line;
    }

    private static Vector ray(Vector direction, double distance) {
        if (direction.isZero() || !(distance > 0)) {
            throw new ScriptError("A ray needs a direction other than zero and a distance above 0.");
        }
        return direction;
    }

    public static Block hitBlock(Location from, Vector direction, double distance) {
        RayTraceResult hit = Worlds.world(from).rayTraceBlocks(from, ray(direction, distance), distance);
        return hit == null ? null : hit.getHitBlock();
    }

    public static Entity hitEntity(Location from, Vector direction, double distance, double size) {
        RayTraceResult hit = Worlds.world(from).rayTraceEntities(from, ray(direction, distance), distance, Math.max(0, size));
        return hit == null ? null : hit.getHitEntity();
    }

    public static boolean growTree(Location location, String kind) {
        return Worlds.world(location).generateTree(location, ThreadLocalRandom.current(),
                Mobs.constant(TreeType.class, kind, "tree"));
    }

    public static Integer age(Block block) {
        return block.getBlockData() instanceof Ageable crop ? crop.getAge() : null;
    }

    public static Integer maxAge(Block block) {
        return block.getBlockData() instanceof Ageable crop ? crop.getMaximumAge() : null;
    }

    public static void setAge(Block block, Integer age) {
        if (age == null || !(block.getBlockData() instanceof Ageable crop)) {
            throw new ScriptError(Texts.keyText(block.getType().getKey()) + " cannot take the age " + age + ".");
        }
        crop.setAge(Math.clamp(age, 0, crop.getMaximumAge()));
        block.setBlockData(crop);
    }

    // ------------------------------------------------------------------ vectors

    public static Vector rotate(Vector vector, Vector axis, double angle) {
        if (axis.isZero()) {
            throw new ScriptError("The axis of a rotation cannot be the zero vector.");
        }
        return vector.clone().rotateAroundAxis(axis, angle);
    }

    public static Vector project(Vector vector, Vector onto) {
        return onto.isZero() ? new Vector() : onto.clone().multiply(vector.dot(onto) / onto.lengthSquared());
    }

    public static Location direction(Vector vector) {
        Location looking = new Location(null, 0, 0, 0);
        return vector.isZero() ? looking : looking.setDirection(vector);
    }
}
