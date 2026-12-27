package dev.villagermod;

import java.util.Map;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/** The five people of the prototype village. */
public enum Founder {
    MARA("Mara", "smith"),
    EDDA("Edda", "scribe"),
    OSWIN("Oswin", "farmer"),
    BRAM("Bram", "mason"),
    ILSE("Ilse", "shepherd");

    public final String displayName;
    public final String job;

    Founder(String displayName, String job) {
        this.displayName = displayName;
        this.job = job;
    }

    /** What each person calls the people closest to them. */
    private static final Map<Founder, Map<Founder, String>> TIES = Map.of(
            MARA, Map.of(EDDA, "my daughter", OSWIN, "my brother"),
            EDDA, Map.of(MARA, "my mother", OSWIN, "my uncle"),
            OSWIN, Map.of(MARA, "my sister", EDDA, "my niece"),
            BRAM, Map.of(ILSE, "my wife"),
            ILSE, Map.of(BRAM, "my husband"));

    public boolean isCloseTo(Founder other) {
        return TIES.get(this).containsKey(other);
    }

    public String nameFor(Founder other) {
        String tie = TIES.get(this).get(other);
        return tie == null ? other.displayName : other.displayName + ", " + tie;
    }

    public VillagerProfession profession() {
        return switch (this) {
            case MARA -> VillagerProfession.WEAPONSMITH;
            case EDDA -> VillagerProfession.LIBRARIAN;
            case OSWIN -> VillagerProfession.FARMER;
            case BRAM -> VillagerProfession.MASON;
            case ILSE -> VillagerProfession.SHEPHERD;
        };
    }

    public Block workstation() {
        return switch (this) {
            case MARA -> Blocks.GRINDSTONE;
            case EDDA -> Blocks.LECTERN;
            case OSWIN -> Blocks.COMPOSTER;
            case BRAM -> Blocks.STONECUTTER;
            case ILSE -> Blocks.LOOM;
        };
    }
}
