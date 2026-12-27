package dev.villagermod;

import com.mojang.logging.LogUtils;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;

@Mod(VillagerMod.MOD_ID)
public class VillagerMod {
    public static final String MOD_ID = "villagermod";
    public static final Logger LOGGER = LogUtils.getLogger();

    public VillagerMod(IEventBus modBus) {
        LOGGER.info("Villager Mod loaded");
    }
}
