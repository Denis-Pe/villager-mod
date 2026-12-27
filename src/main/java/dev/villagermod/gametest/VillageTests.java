package dev.villagermod.gametest;

import dev.villagermod.Founder;
import dev.villagermod.Settlement;
import dev.villagermod.VillagerMod;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Each test has its own batch because a world holds one village at a time. Left out of the released jar. */
@GameTestHolder(VillagerMod.MOD_ID)
@PrefixGameTestTemplate(false)
public class VillageTests {
    private static final int CHUNKS = 7;
    private static int villagesFounded;

    /** Founds a fresh village well away from the test structure, with the land around it kept loaded. */
    private static void village(GameTestHelper helper, Consumer<Settlement> test) {
        ServerLevel level = helper.getLevel();
        Settlement.runWithoutPlayers = true;
        level.getDataStorage().set("villagermod_settlement", new Settlement());
        BlockPos where = helper.absolutePos(BlockPos.ZERO).offset(150, 0, 150 + 400 * villagesFounded++);
        for (int x = -CHUNKS; x <= CHUNKS; x++) {
            for (int z = -CHUNKS; z <= CHUNKS; z++) {
                level.setChunkForced((where.getX() >> 4) + x, (where.getZ() >> 4) + z, true);
            }
        }
        Settlement settlement = Settlement.get(level);
        String error = settlement.found(level, where);
        helper.assertTrue(error == null, "Could not found village: " + error);
        QUEUE.clear();
        // The game's own test scheduler breaks if a scheduled task schedules more, so everything goes through this one.
        helper.onEachTick(() -> {
            for (Step step : List.copyOf(QUEUE)) {
                if (step.ready.getAsBoolean()) {
                    QUEUE.remove(step);
                    step.action.run();
                }
            }
        });
        after(helper, 60, () -> test.accept(settlement));
    }

    private record Step(BooleanSupplier ready, Runnable action) {}

    private static final List<Step> QUEUE = new ArrayList<>();

    private static void after(GameTestHelper helper, int ticks, Runnable action) {
        long due = helper.getTick() + ticks;
        QUEUE.add(new Step(() -> helper.getTick() >= due, action));
    }

    private static Villager person(GameTestHelper helper, Settlement s, Founder founder) {
        Entity entity = helper.getLevel().getEntity(s.resident(founder).id());
        helper.assertTrue(entity instanceof Villager, founder + " is missing");
        return (Villager) entity;
    }

    private static void makeCamp(GameTestHelper helper, Settlement s) {
        for (int i = 0; i < 5 && s.camp() == null; i++) {
            s.skipPeriod(helper.getLevel());
        }
        helper.assertTrue(s.camp() != null, "No pillager camp appeared");
    }

    @GameTest(template = "empty", batch = "founding", timeoutTicks = 400)
    public static void foundingPlacesPeople(GameTestHelper helper) {
        village(helper, s -> {
            ServerLevel level = helper.getLevel();
            for (Founder founder : Founder.values()) {
                Villager villager = person(helper, s, founder);
                helper.assertTrue(villager.getName().getString().equals(founder.displayName), "Wrong name");
                helper.assertTrue(villager.getVillagerData().getProfession() == founder.profession(), founder + " lost their job");
            }
            helper.assertTrue(level.getBlockState(s.center()).is(Blocks.BELL), "No bell");
            helper.assertTrue(level.getBlockState(s.barrel()).is(Blocks.BARREL), "No barrel");
            helper.assertTrue(s.found(level, s.center()) != null, "Founded a second village on top of the first");
            helper.succeed();
        });
    }

    @GameTest(template = "empty", batch = "iron", timeoutTicks = 600)
    public static void ironBecomesGolem(GameTestHelper helper) {
        village(helper, s -> {
            ServerLevel level = helper.getLevel();
            helper.assertTrue(s.deliver(level, new ItemStack(Items.IRON_INGOT, 5)) == 0, "Took iron without a promise");
            s.answerPromise(level, true);
            ItemStack iron = new ItemStack(Items.IRON_INGOT, 64);
            helper.assertTrue(s.ironForGolem(level) == 18, "First golem costs " + s.ironForGolem(level));
            helper.assertTrue(s.deliver(level, iron) == Settlement.FIRST_ASK, "Wrong amount taken");
            helper.assertTrue(iron.getCount() == 64 - Settlement.FIRST_ASK, "Stack not reduced correctly");
            helper.assertTrue(level.getBlockState(s.pad().above()).is(Blocks.IRON_BLOCK), "No half-built golem on show");
            helper.assertTrue(s.golemCount() == 0, "Golem finished too early");
            s.skipPeriod(level);
            helper.assertTrue(s.missedInRow() == 0, "Kept promise counted as missed");
            s.deliver(level, iron);
            s.skipPeriod(level);
            // The third delivery comes through the barrel, as a hopper or a Create contraption would bring it.
            ((Container) level.getBlockEntity(s.barrel())).setItem(3, iron);
            after(helper, 60, () -> {
                helper.assertTrue(iron.getCount() == 64 - 3 * Settlement.FIRST_ASK, "Barrel not used, left " + iron.getCount());
                helper.assertTrue(s.golemCount() == 1, "Expected one golem, got " + s.golemCount());
                helper.assertTrue(!level.getBlockState(s.pad()).is(Blocks.IRON_BLOCK), "Golem frame left behind");
                helper.assertTrue(s.ironForGolem(level) == 36, "Second golem costs " + s.ironForGolem(level));
                s.skipPeriod(level);
                int grown = s.ask();
                helper.assertTrue(grown > Settlement.FIRST_ASK && grown <= Settlement.FIRST_ASK + 3, "Ask went to " + grown);
                ((Container) level.getBlockEntity(s.barrel())).clearContent();
                for (int i = 0; i < 12; i++) {
                    s.deliver(level, new ItemStack(Items.IRON_INGOT, 64));
                    s.skipPeriod(level);
                }
                helper.assertTrue(s.ask() == Settlement.MAX_ASK, "Ask should level off, is " + s.ask());
                helper.succeed();
            });
        });
    }

    /** The way a player really does it: commands and right-clicks. */
    @GameTest(template = "empty", batch = "player", timeoutTicks = 400)
    public static void playerCanTalkPromiseAndGive(GameTestHelper helper) {
        village(helper, s -> {
            ServerLevel level = helper.getLevel();
            ServerPlayer player = helper.makeMockServerPlayerInLevel();
            Villager mara = person(helper, s, Founder.MARA);
            player.moveTo(mara.position());
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            helper.assertTrue(player.interactOn(mara, InteractionHand.MAIN_HAND).consumesAction(), "Mara ignored the player");
            helper.assertTrue(!mara.isTrading(), "Talking opened the trade screen");

            level.getServer().getCommands().performPrefixedCommand(player.createCommandSourceStack(), "village promise");
            helper.assertTrue(s.promise() == Settlement.Promise.MADE, "The promise command did nothing");

            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_INGOT, 20));
            player.interactOn(mara, InteractionHand.MAIN_HAND);
            helper.assertTrue(s.delivered() == Settlement.FIRST_ASK, "Mara did not take the iron");
            helper.assertTrue(player.getMainHandItem().getCount() == 14, "Wrong change: " + player.getMainHandItem());
            // A second click offers extra, enough here to finish the first golem on the first day.
            player.interactOn(mara, InteractionHand.MAIN_HAND);
            helper.assertTrue(s.golemCount() == 1, "Extra iron did not finish the golem");
            helper.assertTrue(player.getMainHandItem().getCount() == 2, "Mara took too much: " + player.getMainHandItem());

            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
            player.interactOn(mara, InteractionHand.MAIN_HAND);
            helper.assertTrue(mara.getOffhandItem().is(Items.TOTEM_OF_UNDYING), "Mara did not take the totem");
            helper.assertTrue(player.getMainHandItem().isEmpty(), "The totem was duplicated");

            for (String command : new String[] {"status", "fast", "normal", "skip"}) {
                level.getServer().getCommands().performPrefixedCommand(player.createCommandSourceStack(), "village " + command);
            }
            level.getServer().getPlayerList().remove(player);
            helper.succeed();
        });
    }

    private static void place(ServerPlayer player, BlockPos pos, Block block) {
        BlockSnapshot before = BlockSnapshot.create(player.level().dimension(), player.level(), pos);
        player.level().setBlockAndUpdate(pos, block.defaultBlockState());
        EventHooks.onBlockPlace(player, before, Direction.UP);
    }

    @GameTest(template = "empty", batch = "torches", timeoutTicks = 900)
    public static void torchesAreNoticed(GameTestHelper helper) {
        village(helper, s -> {
            ServerLevel level = helper.getLevel();
            ServerPlayer player = helper.makeMockServerPlayerInLevel();
            int trust = s.resident(Founder.OSWIN).trust();
            // The first one goes down the way a player does it.
            BlockPos ground = s.center().offset(-18, -1, -14);
            player.moveTo(Vec3.atBottomCenterOf(ground.offset(1, 1, 0)));
            ItemStack torches = new ItemStack(Items.TORCH, 1);
            player.setItemInHand(InteractionHand.MAIN_HAND, torches);
            player.gameMode.useItemOn(player, level, torches, InteractionHand.MAIN_HAND,
                    new BlockHitResult(Vec3.atCenterOf(ground).add(0, 0.5, 0), Direction.UP, ground, false));
            helper.assertTrue(level.getBlockState(ground.above()).is(Blocks.TORCH), "Torch not placed");
            for (int x = -9; x <= 0; x += 9) {
                place(player, s.center().offset(x, 0, -14), Blocks.TORCH);
            }
            after(helper, 120, () -> {
                helper.assertTrue(s.lightThanks() == 0, "Three torches were enough");
                place(player, s.center().offset(9, 0, -14), Blocks.TORCH);
                after(helper, 120, () -> {
                    helper.assertTrue(s.lightThanks() == 1 && !s.isLit(), "Four torches: thanks " + s.lightThanks());
                    helper.assertTrue(s.resident(Founder.OSWIN).trust() == trust + 3, "No trust for torches");
                    for (int x = -18; x <= 18; x += 9) {
                        place(player, s.center().offset(x, 0, -14), Blocks.TORCH);
                        place(player, s.center().offset(x, 0, 14), Blocks.TORCH);
                    }
                    place(player, s.center().offset(-18, 0, 3), Blocks.TORCH);
                    place(player, s.center().offset(18, 0, 3), Blocks.TORCH);
                    after(helper, 120, () -> {
                        helper.assertTrue(s.isLit() && s.lightThanks() == 2, "Village still dark");
                        helper.assertTrue(s.resident(Founder.OSWIN).trust() == trust + 11, "No trust for a lit village");
                        level.getServer().getPlayerList().remove(player);
                        helper.succeed();
                    });
                });
            });
        });
    }

    private static List<BlockPos> ring(Settlement s) {
        List<BlockPos> ring = new ArrayList<>();
        for (int x = -16; x <= 16; x++) {
            for (int z = -12; z <= 12; z++) {
                if (Math.abs(x) == 16 || Math.abs(z) == 12) {
                    ring.add(s.center().offset(x, 0, z));
                }
            }
        }
        return ring;
    }

    @GameTest(template = "empty", batch = "wall", timeoutTicks = 1200)
    public static void wallsAreNoticed(GameTestHelper helper) {
        village(helper, s -> {
            ServerLevel level = helper.getLevel();
            ServerPlayer player = helper.makeMockServerPlayerInLevel();
            // A small house outside the village is not a wall.
            for (BlockPos pos : BlockPos.betweenClosed(s.center().offset(20, 0, -2), s.center().offset(24, 3, 2))) {
                place(player, pos.immutable(), Blocks.OAK_PLANKS);
            }
            after(helper, 120, () -> {
                helper.assertTrue(s.wallThanks() == 0, "A house was taken for a wall");
                ring(s).forEach(pos -> place(player, pos, Blocks.COBBLESTONE));
                after(helper, 120, () -> {
                    helper.assertTrue(s.wallThanks() == 1 && !s.isWalled(), "One block high should be a start, not a wall");
                    ring(s).forEach(pos -> place(player, pos.above(), Blocks.COBBLESTONE));
                    after(helper, 120, () -> {
                        helper.assertTrue(s.isWalled() && s.wallThanks() == 2, "Closed wall not noticed");
                        BlockPos gap = s.center().offset(16, 0, 0);
                        player.setGameMode(GameType.CREATIVE);
                        player.gameMode.destroyBlock(gap.above());
                        player.gameMode.destroyBlock(gap);
                        after(helper, 120, () -> {
                            helper.assertTrue(!s.isWalled(), "Gap not noticed");
                            place(player, gap, Blocks.OAK_FENCE_GATE);
                            after(helper, 120, () -> {
                                helper.assertTrue(s.isWalled(), "A gate should close the wall");
                                level.getServer().getPlayerList().remove(player);
                                helper.succeed();
                            });
                        });
                    });
                });
            });
        });
    }

    @GameTest(template = "empty", batch = "freegolem", timeoutTicks = 400)
    public static void noFreeGolems(GameTestHelper helper) {
        village(helper, s -> {
            EntityType.IRON_GOLEM.spawn(helper.getLevel(), s.center().above(3), MobSpawnType.MOB_SUMMONED);
            after(helper, 5, () -> {
                int golems = helper.getLevel().getEntitiesOfClass(net.minecraft.world.entity.animal.IronGolem.class,
                        new net.minecraft.world.phys.AABB(s.center()).inflate(40)).size();
                helper.assertTrue(golems == 0, "Villagers conjured a free golem");
                helper.succeed();
            });
        });
    }

    @GameTest(template = "empty", batch = "totem", timeoutTicks = 400)
    public static void totemSavesOnce(GameTestHelper helper) {
        village(helper, s -> {
            Villager mara = person(helper, s, Founder.MARA);
            mara.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
            mara.hurt(helper.getLevel().damageSources().generic(), 1000);
            helper.assertTrue(mara.isAlive() && s.living().contains(Founder.MARA), "The totem did not save her");
            helper.assertTrue(mara.getOffhandItem().isEmpty(), "Totem not used up");
            mara.invulnerableTime = 0;
            mara.hurt(helper.getLevel().damageSources().generic(), 1000);
            helper.assertTrue(!s.living().contains(Founder.MARA), "Second death did not count");
            helper.assertTrue(s.promise() == Settlement.Promise.NONE, "A promise outlived the person it was made to");
            helper.succeed();
        });
    }

    @GameTest(template = "empty", batch = "saving", timeoutTicks = 400)
    public static void survivesSaving(GameTestHelper helper) {
        village(helper, s -> {
            ServerLevel level = helper.getLevel();
            s.answerPromise(level, true);
            s.deliver(level, new ItemStack(Items.IRON_INGOT, 7));
            makeCamp(helper, s);
            level.setBlockAndUpdate(s.center().offset(15, 0, 0), Blocks.GLOWSTONE.defaultBlockState());
            s.onPlaced(level, s.center().offset(15, 0, 0));
            CompoundTag first = s.save(new CompoundTag(), level.registryAccess());
            CompoundTag second = Settlement.load(first.copy(), level.registryAccess()).save(new CompoundTag(), level.registryAccess());
            // Sets have no fixed order, so compare their sizes and everything else exactly.
            for (String ids : new String[] {"guards", "golems", "raiders"}) {
                helper.assertTrue(first.getList(ids, 11).size() == second.getList(ids, 11).size(), ids + " lost in saving");
                first.remove(ids);
                second.remove(ids);
            }
            helper.assertTrue(first.equals(second), "Saved data changed after loading:\n" + first + "\n" + second);
            helper.succeed();
        });
    }

    @GameTest(template = "empty", batch = "camp", timeoutTicks = 400)
    public static void destroyingCampBringsPeace(GameTestHelper helper) {
        village(helper, s -> {
            ServerLevel level = helper.getLevel();
            makeCamp(helper, s);
            int before = s.guards().size();
            s.skipPeriod(level);
            s.skipPeriod(level);
            s.skipPeriod(level);
            helper.assertTrue(s.guards().size() > before, "Camp did not grow");
            after(helper, 5, () -> {
                for (UUID id : s.guards()) {
                    ((LivingEntity) level.getEntity(id)).hurt(level.damageSources().generic(), 1000);
                }
                helper.assertTrue(s.camp() == null, "Camp still standing");
                s.skipPeriod(level);
                helper.assertTrue(s.camp() == null, "Pillagers came back at once");
                helper.succeed();
            });
        });
    }

    /** Fights are random, so each raid scenario is fought several times. */
    @GameTestGenerator
    public static List<TestFunction> raids() {
        List<TestFunction> tests = new ArrayList<>();
        // Two game servers each take one half of the raids, so they can run side by side.
        String time = System.getProperty("villagermod.raidTime", "day");
        int clock = time.equals("night") ? 14000 : 1000;
        for (int i = 1; i <= 6; i++) {
            tests.add(raid(time + "_kept" + i, clock, VillageTests::keptPromiseHoldsTheLine));
        }
        for (int i = 1; i <= 3 && !Boolean.getBoolean("villagermod.trace"); i++) {
            tests.add(raid(time + "_broken" + i, clock, VillageTests::brokenPromiseCostsLives));
            tests.add(raid(time + "_longrun" + i, clock, VillageTests::keepingFaithStaysWorthIt));
        }
        return tests;
    }

    private static TestFunction raid(String name, int timeOfDay, Consumer<GameTestHelper> test) {
        return new TestFunction(name, name, "villagermod:empty", Rotation.NONE, 24000, 0L, true, false, 1, 1, false, helper -> {
            helper.setDayTime(timeOfDay);
            test.accept(helper);
        });
    }

    private static void afterRaid(GameTestHelper helper, Settlement s, Runnable check) {
        QUEUE.add(new Step(() -> !s.isRaidActive(), () -> {
            check.run();
            helper.succeed();
        }));
    }

    /** The core of the prototype: no iron, no golems, and someone dies for it. */
    private static void brokenPromiseCostsLives(GameTestHelper helper) {
        village(helper, s -> {
            ServerLevel level = helper.getLevel();
            s.answerPromise(level, true);
            for (int i = 0; i < 12 && !s.isRaidActive(); i++) {
                s.skipPeriod(level);
            }
            helper.assertTrue(s.isRaidActive() && !s.raiders().isEmpty(), "No raid came");
            helper.assertTrue(s.missedInRow() > 0 && s.golemCount() == 0, "Setup is wrong");
            int trustBefore = s.resident(Founder.EDDA).trust();
            afterRaid(helper, s, () -> {
                VillagerMod.LOGGER.info("[test] BROKEN at {}: {} of 5 alive", level.getDayTime() % 24000, s.living().size());
                helper.assertTrue(s.living().size() < 5, "Nobody died without golems");
                for (Founder survivor : s.living()) {
                    helper.assertTrue(s.resident(survivor).trust() < trustBefore, survivor + " does not blame the player");
                }
                boolean blamed = false;
                for (BlockPos pos : BlockPos.betweenClosed(s.center().offset(12, -4, -10), s.center().offset(28, 6, 16))) {
                    if (level.getBlockEntity(pos) instanceof SignBlockEntity sign) {
                        blamed |= sign.getFrontText().getMessage(3, false).getString().equals("No iron came");
                    }
                }
                helper.assertTrue(blamed, "No grave remembers the broken promise");
            });
        });
    }

    private static void keptPromiseHoldsTheLine(GameTestHelper helper) {
        village(helper, s -> {
            ServerLevel level = helper.getLevel();
            s.answerPromise(level, true);
            for (int i = 0; i < 12 && !s.isRaidActive(); i++) {
                s.deliver(level, new ItemStack(Items.IRON_INGOT, 64));
                s.skipPeriod(level);
            }
            helper.assertTrue(s.isRaidActive(), "No raid came");
            int raiders = s.raiders().size();
            int golems = s.golemCount();
            helper.assertTrue(golems >= 1, "No golem in time for the first raid");
            if (Boolean.getBoolean("villagermod.trace")) {
                trace(helper, s);
            }
            afterRaid(helper, s, () -> {
                VillagerMod.LOGGER.info("[test] KEPT at {}: {} golem(s) against {} raiders, golem health left {}, {} of 5 alive",
                        level.getDayTime() % 24000, golems, raiders, golemHealth(level, s), s.living().size());
                helper.assertTrue(s.living().size() >= 4, "Golems failed: only " + s.living().size() + " alive");
            });
        });
    }

    /** Raids grow, but a village that keeps getting its iron should not be doomed by its own success. */
    private static void keepingFaithStaysWorthIt(GameTestHelper helper) {
        village(helper, s -> {
            s.answerPromise(helper.getLevel(), true);
            nextRaid(helper, s);
        });
    }

    /** Debugging aid: where everyone in a raid is, relative to the bell, every two seconds. */
    private static void trace(GameTestHelper helper, Settlement s) {
        if (!s.isRaidActive()) {
            return;
        }
        ServerLevel level = helper.getLevel();
        StringBuilder text = new StringBuilder();
        for (var golem : level.getEntitiesOfClass(net.minecraft.world.entity.animal.IronGolem.class,
                new net.minecraft.world.phys.AABB(s.center()).inflate(90))) {
            text.append("GOLEM ").append(describe(s, golem));
        }
        for (UUID id : s.raiders()) {
            if (level.getEntity(id) instanceof net.minecraft.world.entity.Mob raider) {
                text.append(" | R ").append(describe(s, raider));
            }
        }
        VillagerMod.LOGGER.info("[trace] {}", text);
        after(helper, 40, () -> trace(helper, s));
    }

    private static String describe(Settlement s, net.minecraft.world.entity.Mob mob) {
        BlockPos at = mob.blockPosition().subtract(s.center());
        LivingEntity target = mob.getTarget();
        return at.getX() + "," + at.getY() + "," + at.getZ() + " hp" + (int) mob.getHealth()
                + (target == null ? " no target" : " -> " + target.getName().getString() + " at " + (int) mob.distanceTo(target)
                        + (mob.getSensing().hasLineOfSight(target) ? " seen" : " hidden"))
                + (mob.getNavigation().isDone() ? " still" : " moving");
    }

    private static int golemHealth(ServerLevel level, Settlement s) {
        double total = 0;
        for (var golem : level.getEntitiesOfClass(net.minecraft.world.entity.animal.IronGolem.class,
                new net.minecraft.world.phys.AABB(s.center()).inflate(90))) {
            total += golem.getHealth();
        }
        return (int) total;
    }

    private static void nextRaid(GameTestHelper helper, Settlement s) {
        ServerLevel level = helper.getLevel();
        for (int i = 0; i < 12 && !s.isRaidActive(); i++) {
            s.deliver(level, new ItemStack(Items.IRON_INGOT, 64));
            s.skipPeriod(level);
        }
        helper.assertTrue(s.isRaidActive(), "No raid came");
        int raiders = s.raiders().size();
        int golems = s.golemCount();
        QUEUE.add(new Step(() -> !s.isRaidActive(), () -> {
            VillagerMod.LOGGER.info("[test] LONG at {}, raid {}: {} golem(s) against {} raiders, {} golems and {} of 5 people left",
                    level.getDayTime() % 24000, s.raidNumber(), golems, raiders, s.golemCount(), s.living().size());
            helper.assertTrue(!s.living().isEmpty(), "Everyone died despite the kept promise");
            if (s.raidNumber() < 3) {
                nextRaid(helper, s);
                return;
            }
            helper.assertTrue(s.living().size() >= 3, "Keeping the promise still lost the village");
            helper.succeed();
        }));
    }
}
