package dev.villagermod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.Heightmap;

/** Places the prototype's hand-picked sites. Only ever builds on untouched natural ground. */
final class SiteBuilder {
    /** Hut centres along the road: x offset, and which side of the road (-1 north, 1 south). */
    private static final int[][] HUTS = {{0, -1}, {-9, -1}, {9, -1}, {-9, 1}, {9, 1}};
    private static final int HUT_DISTANCE = 3;

    private SiteBuilder() {}

    /** The first free position above the ground. */
    static BlockPos surface(ServerLevel level, int x, int z) {
        level.getChunk(x >> 4, z >> 4);
        return new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z);
    }

    private static boolean isNaturalGround(ServerLevel level, BlockPos surface) {
        BlockState ground = level.getBlockState(surface.below());
        BlockState above = level.getBlockState(surface);
        boolean natural = ground.is(BlockTags.DIRT) || ground.is(BlockTags.SAND) || ground.is(BlockTags.BASE_STONE_OVERWORLD)
                || ground.is(BlockTags.SNOW) || ground.is(Blocks.GRAVEL);
        return natural && above.canBeReplaced() && above.getFluidState().isEmpty();
    }

    static boolean isClear(ServerLevel level, BlockPos center, int x0, int z0, int x1, int z1, int maxSlope) {
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                BlockPos pos = surface(level, center.getX() + x, center.getZ() + z);
                if (!isNaturalGround(level, pos)) {
                    return false;
                }
                min = Math.min(min, pos.getY());
                max = Math.max(max, pos.getY());
            }
        }
        return max - min <= maxSlope;
    }

    static boolean canFound(ServerLevel level, BlockPos center) {
        return isClear(level, center, -12, -8, 12, 8, 4);
    }

    static BlockPos hutDoorstep(ServerLevel level, BlockPos center, Founder founder) {
        int[] hut = HUTS[founder.ordinal()];
        return surface(level, center.getX() + hut[0], center.getZ() + hut[1] * (HUT_DISTANCE - 1));
    }

    static void buildVillage(ServerLevel level, BlockPos center) {
        for (int x = -12; x <= 12; x++) {
            for (int z = -1; z <= 1; z++) {
                pave(level, center.getX() + x, center.getZ() + z);
            }
        }
        for (Founder founder : Founder.values()) {
            int[] hut = HUTS[founder.ordinal()];
            pave(level, center.getX() + hut[0], center.getZ() + hut[1] * (HUT_DISTANCE - 1));
            buildHut(level, center.offset(hut[0], 0, hut[1] * HUT_DISTANCE), hut[1], founder.workstation());
        }
        level.setBlockAndUpdate(center, Blocks.BELL.defaultBlockState());
        level.setBlockAndUpdate(barrelPos(level, center), Blocks.BARREL.defaultBlockState());
        for (int x : new int[] {-5, 5}) {
            for (int z : new int[] {-2, 2}) {
                BlockPos post = surface(level, center.getX() + x, center.getZ() + z);
                level.setBlockAndUpdate(post, Blocks.OAK_FENCE.defaultBlockState());
                level.setBlockAndUpdate(post.above(), Blocks.TORCH.defaultBlockState());
            }
        }
    }

    static BlockPos barrelPos(ServerLevel level, BlockPos center) {
        return surface(level, center.getX() + 3, center.getZ() - HUT_DISTANCE);
    }

    static BlockPos padPos(ServerLevel level, BlockPos center) {
        return surface(level, center.getX(), center.getZ() + 5);
    }

    private static void pave(ServerLevel level, int x, int z) {
        BlockPos ground = surface(level, x, z).below();
        if (level.getBlockState(ground).is(BlockTags.DIRT)) {
            level.setBlockAndUpdate(ground.above(), Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(ground, Blocks.DIRT_PATH.defaultBlockState());
        }
    }

    /** A 5x5 hut whose door (at frontCenter) faces the road. side is the direction leading away from the road. */
    private static void buildHut(ServerLevel level, BlockPos frontCenter, int side, Block workstation) {
        int floorY = Integer.MIN_VALUE;
        for (int x = -2; x <= 2; x++) {
            for (int z = 0; z <= 4; z++) {
                floorY = Math.max(floorY, surface(level, frontCenter.getX() + x, frontCenter.getZ() + side * z).getY());
            }
        }
        BlockPos origin = frontCenter.atY(floorY);
        for (int x = -2; x <= 2; x++) {
            for (int z = 0; z <= 4; z++) {
                BlockPos column = origin.offset(x, 0, side * z);
                level.setBlockAndUpdate(column.below(), Blocks.OAK_PLANKS.defaultBlockState());
                for (BlockPos p = column.below(2); level.getBlockState(p).canBeReplaced(); p = p.below()) {
                    level.setBlockAndUpdate(p, Blocks.COBBLESTONE.defaultBlockState());
                }
                boolean corner = Math.abs(x) == 2 && (z == 0 || z == 4);
                boolean wall = Math.abs(x) == 2 || z == 0 || z == 4;
                for (int y = 0; y < 3; y++) {
                    BlockState state = corner ? Blocks.OAK_LOG.defaultBlockState()
                            : wall && y == 1 && z == 2 ? Blocks.GLASS.defaultBlockState()
                            : wall ? Blocks.OAK_PLANKS.defaultBlockState()
                            : Blocks.AIR.defaultBlockState();
                    level.setBlockAndUpdate(column.above(y), state);
                }
                level.setBlockAndUpdate(column.above(3), Blocks.SPRUCE_PLANKS.defaultBlockState());
            }
        }
        Direction inward = side < 0 ? Direction.NORTH : Direction.SOUTH;
        int quiet = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        BlockState door = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, inward);
        level.setBlock(origin, door, quiet);
        level.setBlock(origin.above(), door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), quiet);
        BlockState bed = Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, inward);
        level.setBlock(origin.offset(-1, 0, side * 2), bed, quiet);
        level.setBlock(origin.offset(-1, 0, side * 3), bed.setValue(BedBlock.PART, BedPart.HEAD), quiet);
        level.setBlockAndUpdate(origin.offset(1, 0, side * 3), workstation.defaultBlockState());
        level.setBlockAndUpdate(origin.offset(1, 0, side), Blocks.TORCH.defaultBlockState());
        // Step up to the door when the hut sits higher than the path.
        BlockPos step = surface(level, frontCenter.getX(), frontCenter.getZ() - side);
        if (step.getY() < floorY) {
            level.setBlockAndUpdate(step.atY(floorY - 1), Blocks.OAK_PLANKS.defaultBlockState());
        }
    }

    static boolean canCamp(ServerLevel level, BlockPos center) {
        return isClear(level, center, -6, -6, 6, 6, 4);
    }

    /** Adds tents up to the given count. Tents already standing are left alone. */
    static void buildCamp(ServerLevel level, BlockPos camp, int tents) {
        placeIfFree(level, camp, Blocks.CAMPFIRE.defaultBlockState());
        int[][] spots = {{-4, 0}, {4, 0}, {0, -4}, {0, 4}};
        for (int i = 0; i < Math.min(tents, spots.length); i++) {
            BlockPos tent = surface(level, camp.getX() + spots[i][0], camp.getZ() + spots[i][1]);
            if (level.getBlockState(tent.below()).is(BlockTags.WOOL)) {
                continue;
            }
            for (int z = -1; z <= 1; z++) {
                placeIfFree(level, tent.offset(-1, 0, z), Blocks.GRAY_WOOL.defaultBlockState());
                placeIfFree(level, tent.offset(1, 0, z), Blocks.GRAY_WOOL.defaultBlockState());
                placeIfFree(level, tent.offset(0, 1, z), Blocks.BLACK_WOOL.defaultBlockState());
            }
        }
    }

    private static void placeIfFree(ServerLevel level, BlockPos pos, BlockState state) {
        if (level.getBlockState(pos).canBeReplaced()) {
            level.setBlockAndUpdate(pos, state);
        }
    }

    /** Digs a grave at the edge of the village. Returns the sign position, or null if there was no room. */
    static BlockPos buildGrave(ServerLevel level, BlockPos center, String... lines) {
        for (int i = 0; i < 24; i++) {
            BlockPos pos = surface(level, center.getX() + 16 + 2 * (i % 4), center.getZ() - 6 + 3 * (i / 4));
            BlockPos mound = pos.south();
            if (!isNaturalGround(level, pos) || !level.getBlockState(mound).canBeReplaced()
                    || !isNaturalGround(level, surface(level, mound.getX(), mound.getZ()))) {
                continue;
            }
            level.setBlockAndUpdate(pos.below(), Blocks.COBBLESTONE.defaultBlockState());
            level.setBlockAndUpdate(pos, Blocks.SPRUCE_SIGN.defaultBlockState());
            BlockPos moundTop = surface(level, mound.getX(), mound.getZ());
            level.setBlockAndUpdate(moundTop.below(), Blocks.PODZOL.defaultBlockState());
            level.setBlockAndUpdate(moundTop, Blocks.POPPY.defaultBlockState());
            if (level.getBlockEntity(pos) instanceof SignBlockEntity sign) {
                sign.updateText(text -> {
                    for (int line = 0; line < Math.min(4, lines.length); line++) {
                        text = text.setMessage(line, Component.literal(lines[line]));
                    }
                    return text;
                }, true);
                sign.setWaxed(true);
            }
            return pos;
        }
        return null;
    }
}
