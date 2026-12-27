package dev.villagermod;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingConversionEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingUseTotemEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

@EventBusSubscriber(modid = VillagerMod.MOD_ID)
public final class VillageEvents {
    private VillageEvents() {}

    @SubscribeEvent
    static void onTick(LevelTickEvent.Post event) {
        if (event.getLevel() instanceof ServerLevel level) {
            Settlement.get(level).tick(level);
        }
    }

    /** Empty hand talks, iron delivers, a totem is a gift. Anything else trades as usual. */
    @SubscribeEvent
    static void onInteract(PlayerInteractEvent.EntityInteract event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !(event.getEntity() instanceof ServerPlayer player)
                || !(event.getTarget() instanceof Villager villager) || event.getHand() != InteractionHand.MAIN_HAND) {
            return;
        }
        Settlement settlement = Settlement.get(level);
        Founder founder = settlement.founderOf(villager);
        if (founder == null) {
            return;
        }
        ItemStack held = player.getMainHandItem();
        if (held.is(Items.TOTEM_OF_UNDYING)) {
            settlement.giveTotem(player, founder, villager, held);
        } else if (founder == Founder.MARA && held.is(Items.IRON_INGOT) && settlement.promise() == Settlement.Promise.MADE) {
            // What was promised comes first. Only another click gives more than that.
            boolean extra = settlement.owed() == 0;
            int golemsBefore = settlement.golemCount();
            int taken = extra ? settlement.giveExtra(level, held) : settlement.deliver(level, held);
            int owed = settlement.owed();
            int more = settlement.ironForGolem(level);
            boolean raised = settlement.golemCount() > golemsBefore;
            Settlement.tell(player, founder, taken == 0 ? "I have all I need for now. Keep it for next time."
                    : owed > 0 ? "Good iron. " + owed + " more and we're square."
                    : raised ? "Look at that. You did this as much as I did."
                    : extra ? "More than you promised? It goes straight into the golem. " + more + " to go."
                    : "That's all of it. You kept your word." + (more > 0
                            ? " If you can spare extra, " + more + " more would finish the golem." : ""));
        } else if (held.isEmpty()) {
            settlement.talk(level, player, founder);
        } else {
            return;
        }
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
    }

    @SubscribeEvent
    static void onDeath(LivingDeathEvent event) {
        if (event.getEntity().level() instanceof ServerLevel level) {
            Settlement.get(level).onDeath(level, event.getEntity(), event.getSource());
        }
    }

    @SubscribeEvent
    static void onDamage(LivingDamageEvent.Post event) {
        if (event.getEntity().level() instanceof ServerLevel level && event.getSource().getEntity() instanceof ServerPlayer) {
            Settlement settlement = Settlement.get(level);
            Founder founder = settlement.founderOf(event.getEntity());
            if (founder != null) {
                settlement.onHurtByPlayer(level, founder);
            }
        }
    }

    @SubscribeEvent
    static void onTotem(LivingUseTotemEvent event) {
        if (event.getEntity().level() instanceof ServerLevel level) {
            Settlement settlement = Settlement.get(level);
            Founder founder = settlement.founderOf(event.getEntity());
            if (founder != null) {
                settlement.onTotemUsed(level, founder);
            }
        }
    }

    @SubscribeEvent
    static void onPlace(BlockEvent.EntityPlaceEvent event) {
        if (event.getLevel() instanceof ServerLevel level && event.getEntity() instanceof ServerPlayer) {
            Settlement.get(level).onPlaced(level, event.getPos());
        }
    }

    @SubscribeEvent
    static void onBreak(BlockEvent.BreakEvent event) {
        if (event.getLevel() instanceof ServerLevel level) {
            Settlement.get(level).onBroken(event.getPos());
        }
    }

    /** Settlers die for good; none of them come back as zombies or witches yet. */
    @SubscribeEvent
    static void onConversion(LivingConversionEvent.Pre event) {
        if (event.getEntity().level() instanceof ServerLevel level && event.getEntity() instanceof Villager villager) {
            Settlement settlement = Settlement.get(level);
            for (Founder founder : Founder.values()) {
                Settlement.Resident resident = settlement.resident(founder);
                if (resident != null && villager.getUUID().equals(resident.id())) {
                    event.setCanceled(true);
                }
            }
        }
    }

    /** Vanilla villagers conjure golems for free, which would make iron promises pointless. */
    @SubscribeEvent
    static void onJoin(EntityJoinLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel level && !event.loadedFromDisk()
                && event.getEntity() instanceof IronGolem golem && golem.getSpawnType() == MobSpawnType.MOB_SUMMONED) {
            Settlement settlement = Settlement.get(level);
            if (settlement.isFounded() && golem.blockPosition().closerThan(settlement.center(), 96)) {
                event.setCanceled(true);
            }
        }
    }

    // ----------------------------------------------------------------- commands

    @SubscribeEvent
    static void onCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("village")
                .then(Commands.literal("found").executes(c -> {
                    ServerPlayer player = c.getSource().getPlayerOrException();
                    String error = Settlement.get(player.serverLevel()).found(player.serverLevel(), player.blockPosition());
                    if (error != null) {
                        c.getSource().sendFailure(Component.literal(error));
                        return 0;
                    }
                    return 1;
                }))
                .then(Commands.literal("promise").executes(c -> withVillage(c, (l, s) -> s.answerPromise(l, true))))
                .then(Commands.literal("decline").executes(c -> withVillage(c, (l, s) -> s.answerPromise(l, false))))
                .then(Commands.literal("status").executes(c -> withVillage(c, (l, s) ->
                        c.getSource().sendSuccess(s::status, false))))
                .then(Commands.literal("fast").executes(c -> withVillage(c, (l, s) -> {
                    s.setFast(true);
                    c.getSource().sendSuccess(() -> Component.literal("Village time: one period every 2 minutes."), false);
                })))
                .then(Commands.literal("normal").executes(c -> withVillage(c, (l, s) -> {
                    s.setFast(false);
                    c.getSource().sendSuccess(() -> Component.literal("Village time: one period every 20 minutes."), false);
                })))
                .then(Commands.literal("skip").executes(c -> withVillage(c, (l, s) -> {
                    s.skipPeriod(l);
                    c.getSource().sendSuccess(() -> Component.literal("Skipped to the next period."), false);
                }))));
    }

    private interface VillageAction {
        void run(ServerLevel level, Settlement settlement);
    }

    private static int withVillage(CommandContext<CommandSourceStack> context, VillageAction action) throws CommandSyntaxException {
        ServerLevel level = context.getSource().getLevel();
        Settlement settlement = Settlement.get(level);
        if (!settlement.isFounded()) {
            context.getSource().sendFailure(Component.literal("There is no village yet. Stand on open ground and use /village found."));
            return 0;
        }
        action.run(level, settlement);
        return 1;
    }
}
