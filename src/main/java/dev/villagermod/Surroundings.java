package dev.villagermod;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** What villagers can tell about how safe their village is, just by looking around. */
final class Surroundings {
    /** How far from the bell, east-west and north-south, a player's lights and walls count. */
    static final int REACH = 30;
    static final int SECTORS = 32;
    private static final int OUTSIDE = REACH + 4;
    private static final int MAX_DROP = 10;

    private Surroundings() {}

    static boolean isNear(BlockPos center, BlockPos pos) {
        int up = pos.getY() - center.getY();
        return Math.abs(pos.getX() - center.getX()) <= REACH && Math.abs(pos.getZ() - center.getZ()) <= REACH
                && up >= -8 && up <= 16;
    }

    static boolean isLight(ServerLevel level, BlockPos pos) {
        return level.getBlockState(pos).getLightEmission(level, pos) >= 10;
    }

    /** Fences and the like, or any full block, standing in the open outside the ground the huts were built on. */
    static boolean isBarrier(ServerLevel level, BlockPos center, BlockPos pos) {
        if (Math.abs(pos.getX() - center.getX()) <= 12 && Math.abs(pos.getZ() - center.getZ()) <= 8) {
            return false;
        }
        BlockState state = level.getBlockState(pos);
        return state.is(BlockTags.WALLS) || state.is(BlockTags.FENCES) || state.is(BlockTags.FENCE_GATES)
                || state.is(BlockTags.DOORS) || state.isCollisionShapeFullBlock(level, pos);
    }

    /** How many of the directions around the bell have a barrier in them. A house fills a few, a wall fills many. */
    static int sectorsCovered(ServerLevel level, BlockPos center, Collection<BlockPos> barriers) {
        Set<Integer> covered = new HashSet<>();
        for (BlockPos pos : barriers) {
            // Lower courses of a wall are covered by the top one; anything else without sky is indoors or underground.
            if (level.canSeeSky(pos.above())) {
                double angle = Math.atan2(pos.getZ() - center.getZ(), pos.getX() - center.getX());
                covered.add(Math.floorMod((int) Math.floor(angle / (2 * Math.PI) * SECTORS), SECTORS));
            }
        }
        return covered.size();
    }

    /** Whether no ground in and around the village is dark enough for monsters to appear at night. Roofs don't count. */
    static boolean isFullyLit(ServerLevel level, BlockPos center) {
        for (int x = -20; x <= 20; x++) {
            for (int z = -16; z <= 16; z++) {
                BlockPos pos = SiteBuilder.surface(level, center.getX() + x, center.getZ() + z);
                if (level.getBrightness(LightLayer.BLOCK, pos) == 0
                        && !level.getBlockState(pos.below()).is(Blocks.SPRUCE_PLANKS)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Whether something on foot, coming from any side, is kept from reaching the road. Gates and doors count as shut. */
    static boolean isWalledOff(ServerLevel level, BlockPos center) {
        ArrayDeque<BlockPos> open = new ArrayDeque<>();
        Set<BlockPos> seen = new HashSet<>();
        for (int i = -OUTSIDE; i <= OUTSIDE; i++) {
            for (int[] at : new int[][] {{i, -OUTSIDE}, {i, OUTSIDE}, {-OUTSIDE, i}, {OUTSIDE, i}}) {
                BlockPos pos = SiteBuilder.surface(level, center.getX() + at[0], center.getZ() + at[1]);
                if (seen.add(pos)) {
                    open.add(pos);
                }
            }
        }
        while (!open.isEmpty()) {
            BlockPos pos = open.remove();
            if (Math.abs(pos.getX() - center.getX()) <= 12 && Math.abs(pos.getZ() - center.getZ()) <= 1) {
                return false;
            }
            for (Direction side : Direction.Plane.HORIZONTAL) {
                BlockPos next = step(level, pos, pos.relative(side));
                if (next != null && Math.abs(next.getX() - center.getX()) <= OUTSIDE
                        && Math.abs(next.getZ() - center.getZ()) <= OUTSIDE && seen.add(next)) {
                    open.add(next);
                }
            }
        }
        return true;
    }

    /** Where a walker ends up going from one spot to the one beside it: level, one up, or falling. Null if blocked. */
    private static BlockPos step(ServerLevel level, BlockPos from, BlockPos to) {
        if (isFree(level, to) && isFree(level, to.above())) {
            BlockPos pos = to;
            for (int drop = 0; drop <= MAX_DROP; drop++, pos = pos.below()) {
                if (!isFree(level, pos.below()) || !level.getFluidState(pos.below()).isEmpty()
                        || !level.getFluidState(pos).isEmpty()) {
                    return pos;
                }
            }
            return null;
        }
        BlockState obstacle = level.getBlockState(to);
        boolean climbable = !obstacle.is(BlockTags.FENCE_GATES)
                && obstacle.getCollisionShape(level, to).max(Direction.Axis.Y) <= 1.0;
        return climbable && isFree(level, from.above(2)) && isFree(level, to.above()) && isFree(level, to.above(2))
                ? to.above() : null;
    }

    private static boolean isFree(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return !state.is(BlockTags.FENCE_GATES) && state.getCollisionShape(level, pos).isEmpty();
    }
}
