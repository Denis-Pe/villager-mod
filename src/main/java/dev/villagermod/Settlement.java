package dev.villagermod;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Container;
import net.minecraft.world.Difficulty;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.ai.goal.OpenDoorGoal;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.monster.Pillager;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerData;
import net.minecraft.world.entity.npc.VillagerType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BellBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;

/** Everything the prototype knows about its one village, saved with the world. */
public class Settlement extends SavedData {
    /** What Mara asks for each period: a little at first, more as the village and her trust grow. */
    public static final int FIRST_ASK = 6;
    public static final int MAX_ASK = 18;
    private static final int ASK_PER_GOLEM = 3;
    /** Half of the first golem is already standing when the settlers arrive. */
    private static final int STARTING_BLOCKS = 2;
    public static final int INGOTS_PER_BLOCK = 9;
    public static final int MAX_GOLEMS = 8;
    public static final int PERIODS_BETWEEN_RAIDS = 3;
    static final int NORMAL_PERIOD = 24000;
    static final int FAST_PERIOD = 2400;
    static final int STEP = 20;
    private static final int RAID_TIME_LIMIT = 4800;
    private static final int RETREAT_TIME_LIMIT = 1200;
    private static final int PEACE_PERIODS = 4;
    /** How long the village waits after the last block was placed before anyone remarks on it. */
    private static final int LOOK_DELAY = 60;
    private static final int LIGHTS_NOTICED = 4;
    private static final int SECTORS_NOTICED = Surroundings.SECTORS / 4;
    private static final int ACTIVE_RANGE = 160;
    private static final String FILE = "villagermod_settlement";

    /** Lets automated tests run the village without a player standing in it. */
    public static boolean runWithoutPlayers = false;

    public enum Promise { NONE, MADE, DECLINED }

    public static final class Resident {
        @Nullable UUID id;
        boolean alive = true;
        int trust = 10;
        /** How they died, as others tell it. Empty while alive. */
        String fate = "";
        boolean neglected;

        public boolean isAlive() { return alive; }
        public int trust() { return trust; }
        @Nullable public UUID id() { return id; }
    }

    private boolean founded;
    private BlockPos center = BlockPos.ZERO;
    private BlockPos barrel = BlockPos.ZERO;
    private BlockPos pad = BlockPos.ZERO;
    private final Map<Founder, Resident> residents = new EnumMap<>(Founder.class);
    private boolean fast;
    private int clock;
    private int period;

    private Promise promise = Promise.NONE;
    private int ask = FIRST_ASK;
    private int dueIn;
    private int delivered;
    private int missedInRow;
    private int looseIron;
    private final Set<UUID> golems = new HashSet<>();

    @Nullable private BlockPos camp;
    private int campStrength;
    private int peaceUntil;
    private int raidDue;
    private final Set<UUID> guards = new HashSet<>();

    private int raidNumber;
    private boolean raidActive;
    private boolean retreating;
    private int raidTicks;
    private int raidDeaths;
    private final Set<UUID> raiders = new HashSet<>();

    /** Lights and barriers the player placed around the village. */
    private final Set<BlockPos> lights = new HashSet<>();
    private final Set<BlockPos> barriers = new HashSet<>();
    private int lookIn;
    private boolean lit;
    private boolean walled;
    /** The most the village has thanked the player for: 0 nothing, 1 a start, 2 all of it. */
    private int lightThanks;
    private int wallThanks;

    // ------------------------------------------------------------------ access

    public static Settlement get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(new Factory<>(Settlement::new, Settlement::load), FILE);
    }

    public boolean isFounded() { return founded; }
    public BlockPos center() { return center; }
    public BlockPos barrel() { return barrel; }
    public BlockPos pad() { return pad; }
    public Resident resident(Founder founder) { return residents.get(founder); }
    public Promise promise() { return promise; }
    public int ask() { return ask; }
    public int owed() { return Math.max(0, ask - delivered); }
    public int delivered() { return delivered; }
    public boolean isLit() { return lit; }
    public boolean isWalled() { return walled; }
    public int lightThanks() { return lightThanks; }
    public int wallThanks() { return wallThanks; }
    public int missedInRow() { return missedInRow; }
    public int golemCount() { return golems.size(); }
    @Nullable public BlockPos camp() { return camp; }
    public int campStrength() { return campStrength; }
    public Set<UUID> guards() { return Set.copyOf(guards); }
    public boolean isRaidActive() { return raidActive; }
    public int raidNumber() { return raidNumber; }
    public Set<UUID> raiders() { return Set.copyOf(raiders); }
    public int periodLength() { return fast ? FAST_PERIOD : NORMAL_PERIOD; }

    @Nullable
    public Founder founderOf(Entity entity) {
        for (Map.Entry<Founder, Resident> entry : residents.entrySet()) {
            if (entry.getValue().alive && entity.getUUID().equals(entry.getValue().id)) {
                return entry.getKey();
            }
        }
        return null;
    }

    public List<Founder> living() {
        List<Founder> result = new ArrayList<>();
        residents.forEach((founder, resident) -> {
            if (resident.alive) {
                result.add(founder);
            }
        });
        return result;
    }

    private boolean isAlive(Founder founder) {
        Resident resident = residents.get(founder);
        return resident != null && resident.alive;
    }

    // ---------------------------------------------------------------- founding

    /** Returns an error message, or null when the village was founded. */
    @Nullable
    public String found(ServerLevel level, BlockPos where) {
        if (founded && !living().isEmpty()) {
            return "There is already a village here, at " + center.toShortString() + ".";
        }
        BlockPos spot = SiteBuilder.surface(level, where.getX(), where.getZ());
        if (!SiteBuilder.canFound(level, spot)) {
            return "The settlers need open, fairly flat ground: 25 blocks east to west and 17 north to south, "
                    + "with no trees, water or buildings.";
        }
        reset();
        founded = true;
        center = spot;
        barrel = SiteBuilder.barrelPos(level, center);
        pad = SiteBuilder.padPos(level, center);
        SiteBuilder.buildVillage(level, center);
        for (int i = 0; i < STARTING_BLOCKS; i++) {
            level.setBlockAndUpdate(golemFrame()[i], Blocks.IRON_BLOCK.defaultBlockState());
        }
        for (Founder founder : Founder.values()) {
            Resident resident = new Resident();
            residents.put(founder, resident);
            Villager villager = EntityType.VILLAGER.create(level);
            if (villager == null) {
                continue;
            }
            Vec3 at = Vec3.atBottomCenterOf(SiteBuilder.hutDoorstep(level, center, founder));
            villager.moveTo(at.x, at.y, at.z, 0, 0);
            villager.setVillagerData(new VillagerData(VillagerType.byBiome(level.getBiome(center)), founder.profession(), 1));
            villager.setVillagerXp(1); // keeps their job even if their workstation is lost
            villager.setCustomName(Component.literal(founder.displayName));
            villager.setPersistenceRequired();
            resident.id = villager.getUUID();
            level.addFreshEntity(villager);
        }
        setDirty();
        say(level, "Five settlers have put down roots here. Mara, the smith, would like a word.", ChatFormatting.GOLD);
        return null;
    }

    private void reset() {
        residents.clear();
        clock = period = dueIn = delivered = missedInRow = looseIron = 0;
        ask = FIRST_ASK;
        promise = Promise.NONE;
        golems.clear();
        camp = null;
        campStrength = peaceUntil = raidDue = 0;
        guards.clear();
        raidNumber = raidTicks = raidDeaths = 0;
        raidActive = retreating = false;
        raiders.clear();
        lights.clear();
        barriers.clear();
        lookIn = lightThanks = wallThanks = 0;
        lit = walled = false;
    }

    // -------------------------------------------------------------------- time

    public void tick(ServerLevel level) {
        if (founded) {
            closeTheGap(level);
        }
        if (!founded || (living().isEmpty() && !raidActive) || level.getGameTime() % STEP != 0 || !isActive(level)) {
            return;
        }
        collectFromBarrel(level);
        if (promise == Promise.MADE && (dueIn -= STEP) <= 0) {
            settleDelivery(level);
        }
        clock += STEP;
        if (clock >= periodLength() && !living().isEmpty()) {
            clock = 0;
            endPeriod(level);
        }
        if (raidActive) {
            tickRaid(level);
        }
        steerDefenders(level);
        if (lookIn > 0 && !raidActive && (lookIn -= STEP) <= 0) {
            lookAround(level);
        }
        setDirty();
    }

    /** The village only moves on while someone is around, so leaving never starves it of iron. */
    private boolean isActive(ServerLevel level) {
        if (!level.isPositionEntityTicking(center)) {
            return false;
        }
        return runWithoutPlayers || level.players().stream()
                .anyMatch(p -> p.blockPosition().closerThan(center, ACTIVE_RANGE));
    }

    public void setFast(boolean fast) {
        int before = periodLength();
        this.fast = fast;
        clock = (int) ((long) clock * periodLength() / before);
        dueIn = (int) ((long) dueIn * periodLength() / before);
        setDirty();
    }

    /** Testing aid: jump straight to the end of the current period. */
    public void skipPeriod(ServerLevel level) {
        collectFromBarrel(level);
        if (promise == Promise.MADE) {
            settleDelivery(level);
        }
        clock = 0;
        endPeriod(level);
        setDirty();
    }

    private void endPeriod(ServerLevel level) {
        period++;
        if (!lights.isEmpty() || !barriers.isEmpty()) {
            lookIn = LOOK_DELAY; // things also break when nobody is watching
        }
        if (level.getDifficulty() == Difficulty.PEACEFUL) {
            return;
        }
        if (camp == null) {
            if (period > peaceUntil) {
                tryMakeCamp(level);
            }
            return;
        }
        // A richer village draws more pillagers.
        campStrength += golems.size() >= 2 ? 2 : 1;
        growCamp(level);
        int untilRaid = raidDue - period;
        if (untilRaid <= 0) {
            raidDue = period + PERIODS_BETWEEN_RAIDS;
            startRaid(level);
        } else if (untilRaid == 1 && !raidActive) {
            say(level, "Scouts were seen to the " + directionTo(camp) + ". The pillagers will come soon.", ChatFormatting.YELLOW);
        }
    }

    // -------------------------------------------------------------- commitment

    public void answerPromise(ServerLevel level, boolean accept) {
        if (!founded || !isAlive(Founder.MARA) || promise == Promise.MADE) {
            return;
        }
        if (accept) {
            promise = Promise.MADE;
            dueIn = periodLength();
            delivered = 0;
            missedInRow = 0;
            speak(level, Founder.MARA, "Then I'll light the forge. Bring it to me, or leave it in the barrel by my door. I'm counting on you.");
        } else {
            promise = Promise.DECLINED;
            speak(level, Founder.MARA, "I understand. Better an honest no. "
                    + "If you want to help some other way, a few torches or a bit of wall would let us sleep easier.");
        }
        setDirty();
    }

    /** Takes up to what is still owed out of the stack. Returns how many ingots Mara took. */
    public int deliver(ServerLevel level, ItemStack stack) {
        if (promise != Promise.MADE || !isAlive(Founder.MARA) || !stack.is(Items.IRON_INGOT)) {
            return 0;
        }
        int taken = Math.min(stack.getCount(), owed());
        if (taken > 0) {
            stack.shrink(taken);
            delivered += taken;
            forge(level, taken);
            setDirty();
        }
        return taken;
    }

    /** Iron beyond what was promised, towards the golem on the pad. Only by hand, so the barrel can hold a reserve. */
    public int giveExtra(ServerLevel level, ItemStack stack) {
        if (promise != Promise.MADE || !isAlive(Founder.MARA) || !stack.is(Items.IRON_INGOT)) {
            return 0;
        }
        int taken = Math.min(stack.getCount(), ironForGolem(level));
        if (taken > 0) {
            stack.shrink(taken);
            forge(level, taken);
            setDirty();
        }
        return taken;
    }

    /** How much more iron finishes the golem on the pad. 0 when the village has all the golems it can keep. */
    public int ironForGolem(ServerLevel level) {
        if (golems.size() >= MAX_GOLEMS) {
            return 0;
        }
        int missing = 0;
        for (BlockPos pos : golemFrame()) {
            if (!level.getBlockState(pos).is(Blocks.IRON_BLOCK)) {
                missing++;
            }
        }
        return Math.max(0, missing * INGOTS_PER_BLOCK - looseIron);
    }

    private void collectFromBarrel(ServerLevel level) {
        if (promise != Promise.MADE || owed() == 0
                || !(level.getBlockEntity(barrel) instanceof Container container)) {
            return;
        }
        int taken = 0;
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            taken += deliver(level, container.getItem(slot));
        }
        if (taken > 0) {
            container.setChanged();
            if (owed() == 0) {
                speak(level, Founder.MARA, "That's all the iron I needed, straight from the barrel. Bless you.");
            }
        }
    }

    private void settleDelivery(ServerLevel level) {
        dueIn = periodLength();
        boolean kept = owed() == 0;
        int before = ask;
        delivered = 0;
        if (kept) {
            missedInRow = 0;
            changeTrust(Founder.MARA, 5, 2);
            forEachGolem(level, golem -> golem.heal(25));
            ask = Math.min(fairAsk(), ask + ASK_PER_GOLEM);
            if (ask > before) {
                speak(level, Founder.MARA, "You've kept your word, and there's more to look after now. Could you manage "
                        + ask + " iron from here on?");
            }
        } else {
            missedInRow++;
            changeTrust(Founder.MARA, -8, -2);
            ask = Math.min(fairAsk(), ask);
            forEachGolem(level, golem -> golem.setHealth(Math.max(10, golem.getHealth() - 25)));
            speak(level, Founder.MARA, switch (missedInRow) {
                case 1 -> "The iron didn't come. I've had to let the forge go cold. Is everything all right?";
                case 2 -> golems.isEmpty()
                        ? "No iron again. There's nothing standing between us and that road."
                        : "No iron again. The golems are rusting, and I can't mend them with promises.";
                default -> "I've stopped telling the others the iron is coming.";
            } + (ask < before ? " Bring " + ask + " next time, if that's easier." : ""));
        }
    }

    /** Nothing grows until a golem stands. After that, more golems need more upkeep, and trust lets Mara ask for more. */
    private int fairAsk() {
        if (golems.isEmpty()) {
            return FIRST_ASK;
        }
        int trusted = Math.max(0, residents.get(Founder.MARA).trust - 10) / 10;
        return Math.min(MAX_ASK, FIRST_ASK + ASK_PER_GOLEM * golems.size() + trusted);
    }

    private BlockPos[] golemFrame() {
        return new BlockPos[] {pad, pad.above(), pad.above().west(), pad.above().east()};
    }

    /** Turns iron into a golem standing half-built in plain sight. */
    private void forge(ServerLevel level, int ingots) {
        if (golems.size() >= MAX_GOLEMS) {
            return; // spent on upkeep
        }
        looseIron += ingots;
        while (looseIron >= INGOTS_PER_BLOCK) {
            BlockPos next = null;
            for (BlockPos pos : golemFrame()) {
                if (!level.getBlockState(pos).is(Blocks.IRON_BLOCK)) {
                    next = pos;
                    break;
                }
            }
            if (next != null) {
                if (!level.getBlockState(next).canBeReplaced()) {
                    return; // something is in the way; the iron waits
                }
                level.setBlockAndUpdate(next, Blocks.IRON_BLOCK.defaultBlockState());
                level.playSound(null, next, SoundEvents.ANVIL_USE, SoundSource.NEUTRAL, 0.6F, 1.0F);
                looseIron -= INGOTS_PER_BLOCK;
            }
            if (isFrameComplete(level)) {
                raiseGolem(level);
            }
        }
    }

    private boolean isFrameComplete(ServerLevel level) {
        for (BlockPos pos : golemFrame()) {
            if (!level.getBlockState(pos).is(Blocks.IRON_BLOCK)) {
                return false;
            }
        }
        return true;
    }

    private void raiseGolem(ServerLevel level) {
        for (BlockPos pos : golemFrame()) {
            level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        }
        IronGolem golem = EntityType.IRON_GOLEM.create(level);
        if (golem == null) {
            return;
        }
        golem.moveTo(pad.getX() + 0.5, pad.getY(), pad.getZ() + 0.5, 0, 0);
        golem.setPersistenceRequired();
        golems.add(golem.getUUID());
        level.addFreshEntity(golem);
        speak(level, Founder.MARA, golems.size() == 1
                ? "It stands! Your iron, my hands. We'll sleep better tonight."
                : "Another one on its feet. That makes " + golems.size() + ".");
    }

    private void forEachGolem(ServerLevel level, java.util.function.Consumer<IronGolem> action) {
        for (UUID id : golems) {
            if (level.getEntity(id) instanceof IronGolem golem && golem.isAlive()) {
                action.accept(golem);
            }
        }
    }

    // -------------------------------------------------------------------- camp

    private void tryMakeCamp(ServerLevel level) {
        for (int attempt = 0; attempt < 24; attempt++) {
            double angle = level.random.nextDouble() * Math.PI * 2;
            double distance = 56 + level.random.nextInt(17);
            BlockPos spot = SiteBuilder.surface(level,
                    center.getX() + (int) (Math.cos(angle) * distance), center.getZ() + (int) (Math.sin(angle) * distance));
            if (SiteBuilder.canCamp(level, spot)) {
                camp = spot;
                raidDue = period + PERIODS_BETWEEN_RAIDS;
                growCamp(level);
                say(level, "Smoke is rising to the " + directionTo(camp) + ". Someone has made camp there.", ChatFormatting.YELLOW);
                return;
            }
        }
        VillagerMod.LOGGER.info("No room for a pillager camp near {}; trying again next period", center);
    }

    private void growCamp(ServerLevel level) {
        SiteBuilder.buildCamp(level, camp, 1 + campStrength / 3);
        int wanted = Math.min(6, 2 + campStrength / 3);
        while (guards.size() < wanted) {
            Pillager guard = spawnPillager(level, camp);
            if (guard == null) {
                return;
            }
            guards.add(guard.getUUID());
        }
    }

    @Nullable
    private Pillager spawnPillager(ServerLevel level, BlockPos around) {
        BlockPos at = SiteBuilder.surface(level,
                around.getX() + level.random.nextInt(5) - 2, around.getZ() + level.random.nextInt(5) - 2);
        Pillager pillager = EntityType.PILLAGER.spawn(level, at, MobSpawnType.EVENT);
        if (pillager != null) {
            pillager.setPersistenceRequired();
        }
        return pillager;
    }

    private void campDestroyed(ServerLevel level) {
        camp = null;
        campStrength /= 2;
        peaceUntil = period + PEACE_PERIODS;
        say(level, "The pillager camp has fallen. There will be peace, for a while.", ChatFormatting.GREEN);
        residents.values().forEach(r -> r.trust = Math.min(100, r.trust + 10));
    }

    // -------------------------------------------------------------------- raid

    public void startRaid(ServerLevel level) {
        if (camp == null || raidActive || level.getDifficulty() == Difficulty.PEACEFUL) {
            return;
        }
        raidActive = true;
        retreating = false;
        raidNumber++;
        raidTicks = raidDeaths = 0;
        raiders.clear();
        int size = Math.min(12, 1 + campStrength / 2);
        for (int i = 0; i < size; i++) {
            Pillager raider = spawnPillager(level, camp);
            if (raider != null) {
                raider.goalSelector.addGoal(1, new OpenDoorGoal(raider, false));
                if (raider.getNavigation() instanceof GroundPathNavigation navigation) {
                    navigation.setCanOpenDoors(true);
                }
                raiders.add(raider.getUUID());
            }
        }
        ringBell(level);
        say(level, "The bell is ringing! " + raiders.size() + " pillagers are coming from the " + directionTo(camp) + "!",
                ChatFormatting.RED);
        setDirty();
    }

    /** A real ring of the bell, which sends vanilla villagers running indoors. */
    private void ringBell(ServerLevel level) {
        if (level.getBlockState(center).getBlock() instanceof BellBlock bell) {
            bell.attemptToRing(level, center, null);
        }
    }

    private void tickRaid(ServerLevel level) {
        raidTicks += STEP;
        if (!retreating && raidTicks % 200 == 0) {
            ringBell(level);
        }
        if (raiders.isEmpty()) {
            endRaid(level);
            return;
        }
        if (!retreating && (raidTicks >= RAID_TIME_LIMIT || raidDeaths >= 2 || living().isEmpty())) {
            retreating = true;
            raidTicks = 0;
        }
        boolean gone = retreating && raidTicks >= RETREAT_TIME_LIMIT;
        BlockPos goal = retreating && camp != null ? camp : center;
        for (UUID id : Set.copyOf(raiders)) {
            if (!(level.getEntity(id) instanceof Pillager raider)) {
                if (gone) {
                    raiders.remove(id);
                }
                continue;
            }
            if (retreating) {
                raider.targetSelector.removeAllGoals(g -> true);
                raider.setTarget(null);
                if (gone || raider.blockPosition().closerThan(goal, 12)) {
                    raider.discard();
                    raiders.remove(id);
                    continue;
                }
            }
            // Raiders have to get past the golems before they can go after people.
            IronGolem defender = retreating ? null : nearestGolem(level, raider);
            if (defender != null) {
                raider.setTarget(defender);
                continue;
            }
            LivingEntity target = raider.getTarget();
            if (target != null && target.isAlive()) {
                continue;
            }
            if (!retreating && raider.blockPosition().closerThan(goal, 16)) {
                raider.setTarget(nearestResident(level, raider));
            } else {
                walkTowards(level, raider, goal, 1.0);
            }
        }
        if (raiders.isEmpty()) {
            endRaid(level);
        }
    }

    private void endRaid(ServerLevel level) {
        raidActive = false;
        if (!retreating) {
            campStrength = Math.max(0, campStrength - 2);
            say(level, raidDeaths == 0 ? "The raid is broken, and everyone is still here."
                    : "The raid is broken, but not in time for everyone.", ChatFormatting.GREEN);
            if (raidDeaths == 0) {
                residents.values().forEach(r -> r.trust = Math.min(100, r.trust + 3));
            }
        } else if (raidDeaths > 0) {
            campStrength += 2; // winning feeds them
            say(level, "The pillagers have gone home with what they came for.", ChatFormatting.RED);
        } else {
            say(level, "The pillagers gave up and went home.", ChatFormatting.YELLOW);
        }
        retreating = false;
    }

    @Nullable
    private IronGolem nearestGolem(ServerLevel level, Mob from) {
        IronGolem nearest = null;
        for (UUID id : golems) {
            if (level.getEntity(id) instanceof IronGolem golem && golem.isAlive() && golem.distanceToSqr(from) <= 24 * 24
                    && (nearest == null || golem.distanceToSqr(from) < nearest.distanceToSqr(from))) {
                nearest = golem;
            }
        }
        return nearest;
    }

    @Nullable
    private LivingEntity nearestResident(ServerLevel level, Mob from) {
        LivingEntity nearest = null;
        for (Founder founder : living()) {
            if (level.getEntity(residents.get(founder).id) instanceof LivingEntity person
                    && (nearest == null || person.distanceToSqr(from) < nearest.distanceToSqr(from))) {
                nearest = person;
            }
        }
        return nearest;
    }

    /** Golems and camp guards stay near what they protect. */
    private void steerDefenders(ServerLevel level) {
        forEachGolem(level, golem -> {
            if (raidActive && !retreating && meetRaiders(level, golem)) {
                return;
            }
            if (!golem.blockPosition().closerThan(center, 32) && golem.getTarget() == null) {
                walkTowards(level, golem, center, 1.0);
            }
        });
        if (camp != null) {
            for (UUID id : guards) {
                if (level.getEntity(id) instanceof Pillager guard) {
                    guard.restrictTo(camp, 10);
                    if (guard.getTarget() == null && !guard.blockPosition().closerThan(camp, 14)) {
                        walkTowards(level, guard, camp, 0.7);
                    }
                }
            }
        }
    }

    /** Golems go out to meet raiders near the village; on their own they only notice what is right beside them. */
    private boolean meetRaiders(ServerLevel level, IronGolem golem) {
        Pillager nearest = null;
        for (UUID id : raiders) {
            if (level.getEntity(id) instanceof Pillager raider && raider.isAlive()
                    && raider.blockPosition().closerThan(center, 40)
                    && (nearest == null || raider.distanceToSqr(golem) < nearest.distanceToSqr(golem))) {
                nearest = raider;
            }
        }
        if (nearest == null) {
            return false;
        }
        if (nearest.distanceToSqr(golem) <= 14 * 14) {
            golem.setTarget(nearest);
        } else {
            walkTowards(level, golem, nearest.blockPosition(), 1.2);
        }
        return true;
    }

    /**
     * Vanilla golems can stop a step short of an enemy that stands still, just out of reach, and be shot to death there.
     * Pathfinding thinks they have arrived, so walk them the rest of the way directly. Runs every tick because a move
     * order only lasts for one.
     */
    private void closeTheGap(ServerLevel level) {
        forEachGolem(level, golem -> {
            LivingEntity target = golem.getTarget();
            if (target != null && target.isAlive() && golem.getNavigation().isDone()
                    && golem.distanceToSqr(target) < 5 * 5 && !golem.isWithinMeleeAttackRange(target)) {
                golem.getMoveControl().setWantedPosition(target.getX(), target.getY(), target.getZ(), 1.0);
            }
        });
    }

    /** Vanilla pathfinding gives up on long trips, so take them a stretch at a time. */
    private static void walkTowards(ServerLevel level, Mob mob, BlockPos goal, double speed) {
        Vec3 offset = Vec3.atBottomCenterOf(goal).subtract(mob.position()).multiply(1, 0, 1);
        Vec3 next = offset.length() <= 14 ? Vec3.atBottomCenterOf(goal) : mob.position().add(offset.normalize().scale(14));
        BlockPos step = SiteBuilder.surface(level, (int) Math.floor(next.x), (int) Math.floor(next.z));
        mob.getNavigation().moveTo(step.getX() + 0.5, step.getY(), step.getZ() + 0.5, speed);
    }

    // ----------------------------------------------------------- lights and walls

    public void onPlaced(ServerLevel level, BlockPos pos) {
        if (!founded || !Surroundings.isNear(center, pos)) {
            return;
        }
        BlockPos at = pos.immutable();
        if (Surroundings.isLight(level, at)) {
            lights.add(at);
        }
        if (Surroundings.isBarrier(level, center, at)) {
            barriers.add(at);
        }
        lookIn = LOOK_DELAY;
        setDirty();
    }

    public void onBroken(BlockPos pos) {
        if (founded && (lights.contains(pos) || barriers.contains(pos))) {
            lookIn = LOOK_DELAY;
            setDirty();
        }
    }

    /** The villagers take in what the player has built around them. Each kind of thanks is given only once. */
    private void lookAround(ServerLevel level) {
        lights.removeIf(pos -> !Surroundings.isLight(level, pos));
        barriers.removeIf(pos -> !Surroundings.isBarrier(level, center, pos));
        boolean wasWalled = walled;
        boolean wallStarted = Surroundings.sectorsCovered(level, center, barriers) >= SECTORS_NOTICED;
        walled = wallStarted && Surroundings.isWalledOff(level, center);
        lit = lights.size() >= LIGHTS_NOTICED && Surroundings.isFullyLit(level, center);

        int lightNow = lit ? 2 : lights.size() >= LIGHTS_NOTICED ? 1 : 0;
        Founder watcher = willing(Founder.ILSE, Founder.EDDA);
        if (lightNow > lightThanks && watcher != null) {
            lightThanks = lightNow;
            thankEveryone(lightNow);
            speak(level, watcher, lightNow == 1
                    ? "Those torches are yours, aren't they? I can see who's coming up the road now."
                    : "There isn't a dark corner left out there. I slept right through. I'd forgotten what that's like.");
        }
        int wallNow = walled ? 2 : wallStarted ? 1 : 0;
        Founder builder = willing(Founder.BRAM, Founder.ILSE);
        if (builder == null) {
            return;
        }
        boolean bramGone = !isAlive(Founder.BRAM);
        if (wallNow > wallThanks) {
            wallThanks = wallNow;
            thankEveryone(wallNow);
            speak(level, builder, bramGone
                    ? wallNow == 1 ? "You're building us a wall. Bram would have had opinions about it. Good ones, mostly."
                            : "It goes all the way round. I wish Bram had seen this."
                    : wallNow == 1 ? "Is that a wall you're starting? It's a bit crooked. Don't you dare stop."
                            : "It goes all the way round. I walked it twice. Nothing is strolling in here tonight.");
        } else if (wasWalled && !walled) {
            speak(level, builder, "There's a way through the wall again. Something could walk right in.");
        }
    }

    private void thankEveryone(int stage) {
        residents.values().forEach(r -> r.trust = Math.min(100, r.trust + (stage == 1 ? 3 : 8)));
    }

    /** Someone still on speaking terms with the player, preferring the given people. */
    @Nullable
    private Founder willing(Founder... preferred) {
        List<Founder> speaking = living().stream().filter(f -> residents.get(f).trust > -40).toList();
        for (Founder founder : preferred) {
            if (speaking.contains(founder)) {
                return founder;
            }
        }
        return speaking.isEmpty() ? null : speaking.getFirst();
    }

    // ------------------------------------------------------------------ deaths

    public void onDeath(ServerLevel level, LivingEntity entity, DamageSource source) {
        if (!founded) {
            return;
        }
        UUID id = entity.getUUID();
        if (raiders.remove(id)) {
            setDirty();
        } else if (guards.remove(id)) {
            if (guards.isEmpty() && camp != null) {
                campDestroyed(level);
            }
            setDirty();
        } else if (golems.remove(id)) {
            say(level, "A golem has fallen.", ChatFormatting.RED);
            setDirty();
        } else {
            Founder founder = founderOf(entity);
            if (founder != null) {
                residentDied(level, founder, source);
                setDirty();
            }
        }
    }

    private void residentDied(ServerLevel level, Founder dead, DamageSource source) {
        Resident record = residents.get(dead);
        Entity killer = source.getEntity();
        boolean murdered = killer instanceof Player;
        boolean raided = killer instanceof Pillager;
        record.alive = false;
        record.neglected = raided && missedInRow > 0;
        record.fate = murdered ? "Killed by a friend"
                : raided ? (raidActive ? "Died in raid " + raidNumber : "Shot by pillagers")
                : killer != null ? "Killed by a " + killer.getType().getDescription().getString().toLowerCase(java.util.Locale.ROOT)
                : "Lost too soon";
        if (raidActive && raided) {
            raidDeaths++;
        }

        List<Founder> survivors = living();
        for (Founder other : survivors) {
            boolean close = other.isCloseTo(dead);
            int change = murdered ? -100
                    : record.neglected ? (close ? -60 : -20)
                    : raided && promise == Promise.MADE ? 5 // they saw you try
                    : 0;
            Resident resident = residents.get(other);
            resident.trust = Math.clamp(resident.trust + change, -100, 100);
        }

        say(level, dead.displayName + " the " + dead.job + " is dead.", ChatFormatting.DARK_RED);
        if (dead == Founder.MARA) {
            promise = Promise.NONE;
        }
        if (survivors.isEmpty()) {
            say(level, "No one is left. The village is empty.", ChatFormatting.DARK_RED);
            return;
        }
        SiteBuilder.buildGrave(level, center, dead.displayName, "the " + dead.job, record.fate,
                record.neglected ? "No iron came" : "");
        Founder speaker = survivors.stream().filter(f -> f.isCloseTo(dead)).findFirst().orElse(survivors.getFirst());
        if (murdered) {
            speak(level, speaker, "You did this. We all saw you.");
        } else if (record.neglected) {
            speak(level, speaker, speaker.nameFor(dead) + "... You promised us iron. Where were you?");
        } else {
            speak(level, speaker, speaker.nameFor(dead) + "... There was nothing more anyone could have done.");
        }
    }

    public void onHurtByPlayer(ServerLevel level, Founder victim) {
        changeTrust(victim, -10, -3);
        setDirty();
    }

    private void changeTrust(Founder who, int theirs, int others) {
        residents.forEach((founder, resident) ->
                resident.trust = Math.clamp(resident.trust + (founder == who ? theirs : others), -100, 100));
    }

    // -------------------------------------------------------------- conversation

    public void talk(ServerLevel level, ServerPlayer player, Founder founder) {
        Resident self = residents.get(founder);
        if (raidActive && !retreating) {
            tell(player, founder, "Not now! Get inside!");
            return;
        }
        Founder mourned = null;
        for (Founder other : Founder.values()) {
            if (!isAlive(other) && (mourned == null || founder.isCloseTo(other))) {
                mourned = other;
            }
        }
        if (self.trust <= -40) {
            tell(player, founder, mourned != null && residents.get(mourned).neglected
                    ? "You let " + founder.nameFor(mourned) + ", die waiting for you. I have nothing to say to you."
                    : "I have nothing to say to you.");
            return;
        }
        if (founder == Founder.MARA) {
            talkToMara(level, player);
            return;
        }
        if (mourned != null) {
            tell(player, founder, founder.isCloseTo(mourned)
                    ? "I still set a place for " + founder.nameFor(mourned) + ". Silly, isn't it?"
                    : "It's quieter without " + mourned.displayName + ".");
            return;
        }
        if (promise == Promise.MADE && missedInRow > 0) {
            tell(player, founder, founder.isCloseTo(Founder.MARA)
                    ? "Mara hasn't slept. She vouched for you, you know."
                    : "Mara says the iron is late. She keeps looking down the road.");
            return;
        }
        if (!golems.isEmpty() && level.random.nextBoolean()) {
            tell(player, founder, "I walked past the golem this morning and wasn't afraid of the dark. That's your iron, isn't it?");
            return;
        }
        if (walled && level.random.nextInt(3) == 0) {
            tell(player, founder, founder == Founder.BRAM
                    ? "I go and lean on your wall some evenings. Just to check it. It's a good wall."
                    : "I took a walk after dark, all along the inside of your wall. I haven't done that since we came here.");
            return;
        }
        if (lit && level.random.nextInt(3) == 0) {
            tell(player, founder, "We leave the shutters open at night now. All that light you put up, it seems a waste not to look at it.");
            return;
        }
        if (camp != null && level.random.nextBoolean()) {
            tell(player, founder, "You can see their smoke to the " + directionTo(camp) + ". There are more of them every time I look.");
            return;
        }
        tell(player, founder, switch (founder) {
            case EDDA -> "My mother thinks I should learn the forge. I'd rather write down what happens here. Somebody should.";
            case OSWIN -> "Good soil. My sister wanted to settle by the hills, but you can't eat iron.";
            case BRAM -> "Ilse says these huts are ugly. She's right. Give me stone and a few years.";
            case ILSE -> "Bram measures everything twice and still builds it crooked. Don't tell him I said so.";
            case MARA -> "";
        });
    }

    private void talkToMara(ServerLevel level, ServerPlayer player) {
        if (promise == Promise.MADE) {
            int owed = owed();
            int more = ironForGolem(level);
            int minutes = Math.max(1, dueIn / 1200);
            tell(player, Founder.MARA, owed <= 0
                    ? "You've brought everything I asked for. I'll need more in about " + minutes + " min."
                            + (more > 0 ? " If you can spare extra now, " + more + " would finish the golem." : "")
                    : "I still need " + owed + " iron within about " + minutes + " min. My hands or the barrel, either is fine.");
            return;
        }
        int first = ironForGolem(level);
        String offer = promise == Promise.DECLINED
                ? "If you've changed your mind, the offer stands: "
                : "I can build golems to protect us, but only with steady iron. "
                + (golems.isEmpty() && first > 0 && first <= INGOTS_PER_BLOCK * STARTING_BLOCKS
                        ? "I melted down everything we could spare, and it made half of one. It needs " + first + " more. "
                        : "");
        player.sendSystemMessage(line(Founder.MARA, offer + ask + " ingots, every "
                + (fast ? "two minutes" : "day") + ", to begin with, for as long as you're able. Don't say yes unless you mean it. ")
                .append(button("[I promise]", "/village promise", ChatFormatting.GREEN))
                .append(" ")
                .append(button("[I can't]", "/village decline", ChatFormatting.GRAY)));
    }

    /** Gives a villager a totem to hold on to. Returns whether they took it. */
    public boolean giveTotem(ServerPlayer player, Founder founder, Villager villager, ItemStack stack) {
        if (villager.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) {
            tell(player, founder, "I still carry the one you gave me. Give it to someone who has none.");
            return false;
        }
        villager.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND, stack.split(1));
        villager.setGuaranteedDrop(net.minecraft.world.entity.EquipmentSlot.OFFHAND);
        Resident resident = residents.get(founder);
        resident.trust = Math.min(100, resident.trust + 25);
        tell(player, founder, "This is... do you know what this is worth? I'll keep it on me. Always.");
        setDirty();
        return true;
    }

    public void onTotemUsed(ServerLevel level, Founder founder) {
        speak(level, founder, "I was gone. I felt it. Your totem... I'm still here because of you.");
        Resident resident = residents.get(founder);
        resident.trust = Math.min(100, resident.trust + 25);
        setDirty();
    }

    public Component status() {
        StringBuilder text = new StringBuilder("Village at ").append(center.toShortString())
                .append(", period ").append(period).append(fast ? " (fast)" : "").append('\n');
        residents.forEach((founder, r) -> text.append(founder.displayName).append(" the ").append(founder.job).append(": ")
                .append(r.alive ? "trust " + r.trust : r.fate).append('\n'));
        text.append("Iron: ").append(promise == Promise.MADE
                ? delivered + "/" + ask + ", due in " + dueIn / STEP + "s, missed in a row: " + missedInRow
                : "no promise").append('\n');
        text.append("Golems: ").append(golems.size()).append('\n');
        text.append("Your lights: ").append(lights.size()).append(lit ? " (no dark ground left)" : "")
                .append(", wall: ").append(walled ? "closed" : barriers.isEmpty() ? "none" : "open").append('\n');
        text.append("Camp: ").append(camp == null ? "none" : camp.toShortString() + ", strength " + campStrength
                + ", guards " + guards.size() + ", next raid in " + Math.max(1, raidDue - period) + " period(s)");
        if (raidActive) {
            text.append("\nRaid ").append(raidNumber).append(": ").append(raiders.size()).append(" raiders left");
        }
        return Component.literal(text.toString());
    }

    // ----------------------------------------------------------------- messages

    private static MutableComponent line(Founder founder, String text) {
        return Component.literal(founder.displayName + ": ").withStyle(ChatFormatting.AQUA)
                .append(Component.literal(text).withStyle(ChatFormatting.WHITE));
    }

    private static Component button(String label, String command, ChatFormatting color) {
        return Component.literal(label).withStyle(style -> style.withColor(color)
                .withClickEvent(new net.minecraft.network.chat.ClickEvent(
                        net.minecraft.network.chat.ClickEvent.Action.RUN_COMMAND, command)));
    }

    static void tell(ServerPlayer player, Founder founder, String text) {
        player.sendSystemMessage(line(founder, text));
    }

    private void speak(ServerLevel level, Founder founder, String text) {
        broadcast(level, line(founder, text));
    }

    private void say(ServerLevel level, String text, ChatFormatting color) {
        broadcast(level, Component.literal(text).withStyle(color));
    }

    private void broadcast(ServerLevel level, Component message) {
        VillagerMod.LOGGER.info("[village] {}", message.getString());
        for (ServerPlayer player : level.players()) {
            if (player.blockPosition().closerThan(center, ACTIVE_RANGE)) {
                player.sendSystemMessage(message);
            }
        }
    }

    private String directionTo(BlockPos pos) {
        String[] names = {"east", "southeast", "south", "southwest", "west", "northwest", "north", "northeast"};
        double angle = Math.atan2(pos.getZ() - center.getZ(), pos.getX() - center.getX());
        return names[Math.floorMod((int) Math.round(angle / (Math.PI / 4)), 8)];
    }

    // ------------------------------------------------------------------- saving

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putBoolean("founded", founded);
        tag.put("center", NbtUtils.writeBlockPos(center));
        tag.put("barrel", NbtUtils.writeBlockPos(barrel));
        tag.put("pad", NbtUtils.writeBlockPos(pad));
        CompoundTag people = new CompoundTag();
        residents.forEach((founder, resident) -> {
            CompoundTag entry = new CompoundTag();
            if (resident.id != null) {
                entry.putUUID("id", resident.id);
            }
            entry.putBoolean("alive", resident.alive);
            entry.putInt("trust", resident.trust);
            entry.putString("fate", resident.fate);
            entry.putBoolean("neglected", resident.neglected);
            people.put(founder.name(), entry);
        });
        tag.put("residents", people);
        tag.putBoolean("fast", fast);
        tag.putInt("clock", clock);
        tag.putInt("period", period);
        tag.putString("promise", promise.name());
        tag.putInt("ask", ask);
        tag.putInt("dueIn", dueIn);
        tag.putInt("delivered", delivered);
        tag.putInt("missedInRow", missedInRow);
        tag.putInt("looseIron", looseIron);
        tag.put("golems", writeIds(golems));
        if (camp != null) {
            tag.put("camp", NbtUtils.writeBlockPos(camp));
        }
        tag.putInt("campStrength", campStrength);
        tag.putInt("peaceUntil", peaceUntil);
        tag.putInt("raidDue", raidDue);
        tag.put("guards", writeIds(guards));
        tag.putInt("raidNumber", raidNumber);
        tag.putBoolean("raidActive", raidActive);
        tag.putBoolean("retreating", retreating);
        tag.putInt("raidTicks", raidTicks);
        tag.putInt("raidDeaths", raidDeaths);
        tag.put("raiders", writeIds(raiders));
        tag.putLongArray("lights", lights.stream().mapToLong(BlockPos::asLong).sorted().toArray());
        tag.putLongArray("barriers", barriers.stream().mapToLong(BlockPos::asLong).sorted().toArray());
        tag.putInt("lookIn", lookIn);
        tag.putBoolean("lit", lit);
        tag.putBoolean("walled", walled);
        tag.putInt("lightThanks", lightThanks);
        tag.putInt("wallThanks", wallThanks);
        return tag;
    }

    public static Settlement load(CompoundTag tag, HolderLookup.Provider registries) {
        Settlement s = new Settlement();
        s.founded = tag.getBoolean("founded");
        s.center = NbtUtils.readBlockPos(tag, "center").orElse(BlockPos.ZERO);
        s.barrel = NbtUtils.readBlockPos(tag, "barrel").orElse(BlockPos.ZERO);
        s.pad = NbtUtils.readBlockPos(tag, "pad").orElse(BlockPos.ZERO);
        CompoundTag people = tag.getCompound("residents");
        for (Founder founder : Founder.values()) {
            if (people.contains(founder.name())) {
                CompoundTag entry = people.getCompound(founder.name());
                Resident resident = new Resident();
                resident.id = entry.hasUUID("id") ? entry.getUUID("id") : null;
                resident.alive = entry.getBoolean("alive");
                resident.trust = entry.getInt("trust");
                resident.fate = entry.getString("fate");
                resident.neglected = entry.getBoolean("neglected");
                s.residents.put(founder, resident);
            }
        }
        s.fast = tag.getBoolean("fast");
        s.clock = tag.getInt("clock");
        s.period = tag.getInt("period");
        s.promise = tag.contains("promise") ? Promise.valueOf(tag.getString("promise")) : Promise.NONE;
        // Villages from before the promise could grow keep the amount they agreed on.
        s.ask = tag.contains("ask") ? tag.getInt("ask") : s.promise == Promise.MADE ? MAX_ASK : FIRST_ASK;
        s.dueIn = tag.getInt("dueIn");
        s.delivered = tag.getInt("delivered");
        s.missedInRow = tag.getInt("missedInRow");
        s.looseIron = tag.getInt("looseIron");
        readIds(tag, "golems", s.golems);
        s.camp = NbtUtils.readBlockPos(tag, "camp").orElse(null);
        s.campStrength = tag.getInt("campStrength");
        s.peaceUntil = tag.getInt("peaceUntil");
        s.raidDue = tag.contains("raidDue") ? tag.getInt("raidDue")
                : s.period + PERIODS_BETWEEN_RAIDS - s.period % PERIODS_BETWEEN_RAIDS;
        readIds(tag, "guards", s.guards);
        s.raidNumber = tag.getInt("raidNumber");
        s.raidActive = tag.getBoolean("raidActive");
        s.retreating = tag.getBoolean("retreating");
        s.raidTicks = tag.getInt("raidTicks");
        s.raidDeaths = tag.getInt("raidDeaths");
        readIds(tag, "raiders", s.raiders);
        for (long pos : tag.getLongArray("lights")) {
            s.lights.add(BlockPos.of(pos));
        }
        for (long pos : tag.getLongArray("barriers")) {
            s.barriers.add(BlockPos.of(pos));
        }
        s.lookIn = tag.getInt("lookIn");
        s.lit = tag.getBoolean("lit");
        s.walled = tag.getBoolean("walled");
        s.lightThanks = tag.getInt("lightThanks");
        s.wallThanks = tag.getInt("wallThanks");
        return s;
    }

    private static ListTag writeIds(Set<UUID> ids) {
        ListTag list = new ListTag();
        ids.forEach(id -> list.add(NbtUtils.createUUID(id)));
        return list;
    }

    private static void readIds(CompoundTag tag, String key, Set<UUID> into) {
        for (Tag id : tag.getList(key, Tag.TAG_INT_ARRAY)) {
            into.add(NbtUtils.loadUUID(id));
        }
    }
}
