package com.zainai.entity.ai;

import com.zainai.config.ZainConfig;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Deterministic Minecraft 1.20.1 mining planner & strategy selector.
 * Chooses realistic depths, picks cave exploration vs organized branch mining,
 * checks pickaxe/food/torch readiness, and computes authentic tool-based break durations.
 */
public final class ZainMiningPlanner {
    public enum Strategy {
        SURFACE_GATHER,
        CAVE_EXPLORE,
        STAIRCASE_DOWN,
        BRANCH_MINE,
        NETHER_MINE
    }

    public record MiningSpec(
        String resourceKey,
        int targetY,
        int minY,
        int maxY,
        int requiredPickTier,
        boolean preferCavesFirst,
        boolean netherOnly,
        boolean surfaceResource
    ) {}

    public record Readiness(
        boolean ready,
        String missingKind,
        String messageRomanUrdu,
        String messageEn,
        String messageUr
    ) {}

    private ZainMiningPlanner() {}

    /**
     * Authentic Minecraft 1.20.1 ore-generation depths and minimum pickaxe tiers.
     * Tiers: 0=hand, 1=wood/gold, 2=stone, 3=iron, 4=diamond, 5=netherite.
     */
    public static MiningSpec getSpec(String rawTarget) {
        String q = rawTarget == null ? "ore" : rawTarget.trim().toLowerCase();
        if (q.contains("ancient") || q.contains("debris") || q.contains("netherite")) {
            return new MiningSpec("ancient_debris", 15, 8, 22, 4, false, true, false);
        }
        if (q.contains("quartz")) {
            return new MiningSpec("quartz", 40, 10, 110, 1, true, true, false);
        }
        if (q.contains("diamond") || q.contains("ہیرا")) {
            return new MiningSpec("diamond", -58, -62, -48, 3, false, false, false);
        }
        if (q.contains("redstone")) {
            return new MiningSpec("redstone", -58, -62, -45, 3, false, false, false);
        }
        if (q.contains("lapis")) {
            return new MiningSpec("lapis", 0, -16, 16, 2, true, false, false);
        }
        if (q.contains("gold") || q.contains("سونا")) {
            return new MiningSpec("gold", -16, -32, 32, 3, true, false, false);
        }
        if (q.contains("emerald")) {
            return new MiningSpec("emerald", 64, 16, 140, 3, true, false, false);
        }
        if (q.contains("copper")) {
            return new MiningSpec("copper", 48, 0, 96, 2, true, false, false);
        }
        if (q.contains("iron") || q.contains("لوہا")) {
            return new MiningSpec("iron", 16, -16, 56, 2, true, false, false);
        }
        if (q.contains("coal") || q.contains("کوئلہ")) {
            return new MiningSpec("coal", 48, 0, 128, 1, true, false, false);
        }
        if (q.contains("wood") || q.contains("log") || q.contains("tree") || q.contains("لکڑی")
            || q.contains("dirt") || q.contains("grass") || q.contains("mitti")
            || q.contains("sand") || q.contains("ret") || q.contains("gravel")
            || q.contains("clay") || q.contains("stone") || q.contains("cobble") || q.contains("پتھر")) {
            return new MiningSpec(q, 64, -64, 320, 0, false, false, true);
        }
        return new MiningSpec(q, 16, -58, 64, 2, true, false, false);
    }

    /**
     * Checks equipment, durability, food, and inventory space before starting a serious mining trip.
     */
    public static Readiness checkReadiness(ZainEntity zain, MiningSpec spec) {
        SimpleContainer bag = zain.getBackpack();
        if (ZainInventoryManager.countFilledSlots(bag) >= 24) {
            return new Readiness(false, "bag_full",
                "Mera backpack bhar chuka hai — pehle saman chest mein store karta hoon!",
                "My backpack is full — let me store items before mining!",
                "میرا بیگ بھر چکا ہے — پہلے سامان اسٹور کرتا ہوں!");
        }
        if (!spec.surfaceResource()) {
            int lowDur = ZainConfig.COMMON.lowToolDurabilityThreshold.get();
            int bestPickTier = ZainResourcePlanner.getBestToolTierLevel(zain, "pickaxe");
            if (bestPickTier == 0 || ZainResourcePlanner.isMissingOrDamagedTool(zain, "pickaxe", lowDur)) {
                return new Readiness(false, "pickaxe",
                    "Mining ke liye acchi pickaxe chahiye — pehle pickaxe craft karta hoon!",
                    "I need a usable pickaxe before mining — crafting one first!",
                    "مائننگ کے لیے اچھی پکیکس چاہیے — پہلے بناتا ہوں!");
            }
            if (bestPickTier < spec.requiredPickTier()) {
                String tierName = switch (spec.requiredPickTier()) {
                    case 4 -> "Diamond";
                    case 3 -> "Iron";
                    case 2 -> "Stone";
                    default -> "Wooden";
                };
                return new Readiness(false, "tier_" + spec.requiredPickTier(),
                    spec.resourceKey().replace('_', ' ') + " ke liye kam az kam " + tierName + " pickaxe chahiye dost!",
                    "I need at least a " + tierName + " pickaxe to mine " + spec.resourceKey().replace('_', ' ') + " safely!",
                    spec.resourceKey().replace('_', ' ') + " کے لیے کم از کم " + tierName + " پکیکس چاہیے!");
            }
        }
        return new Readiness(true, "", "", "", "");
    }

    /**
     * Selects the smartest legitimate starting mining strategy for this resource & world position.
     */
    public static Strategy chooseStrategy(ServerLevel level, ZainEntity zain, MiningSpec spec, ZainSavedData data) {
        if (spec.surfaceResource()) {
            return Strategy.SURFACE_GATHER;
        }
        boolean inNether = level.dimension().equals(Level.NETHER);
        if (spec.netherOnly()) {
            return Strategy.NETHER_MINE;
        }
        if (inNether && "gold".equals(spec.resourceKey())) {
            return Strategy.NETHER_MINE;
        }

        int currentY = zain.blockPosition().getY();
        int caveFails = data.getMiningCaveFailCount();

        // If we already have an active branch hub near our Y-level for the same target, resume cleanly!
        BlockPos hub = data.getMiningHubPos();
        if (hub != null && spec.resourceKey().equalsIgnoreCase(data.getMiningExpeditionTarget())
            && Math.abs(hub.getY() - spec.targetY()) <= 10
            && zain.blockPosition().distSqr(hub) <= 64.0 * 64.0) {
            return Strategy.BRANCH_MINE;
        }

        // Coal, iron, copper, emerald, lapis, gold prefer real cave exploration first until caves fail twice
        if (spec.preferCavesFirst() && caveFails < 2) {
            return Strategy.CAVE_EXPLORE;
        }

        // Already at the right ore-generation depth? Use organized parallel branch mining!
        if (currentY >= spec.minY() && currentY <= spec.maxY()) {
            return Strategy.BRANCH_MINE;
        }

        // For deep ores (diamonds/redstone) try deep caves first if cave fail count is 0, else staircase straight to optimal Y
        if (("diamond".equals(spec.resourceKey()) || "redstone".equals(spec.resourceKey()))
            && caveFails == 0 && ZainOreVisibility.findNearbyCaveOpening(level, zain, data, 18) != null) {
            return Strategy.CAVE_EXPLORE;
        }

        if (currentY > spec.maxY()) {
            return Strategy.STAIRCASE_DOWN;
        }
        return Strategy.BRANCH_MINE;
    }

    /**
     * Realistic block-breaking tick duration based on Minecraft hardness, held tool speed,
     * and Zain's mining skill multiplier.
     */
    public static int estimateBreakTicks(ServerLevel level, BlockState state, BlockPos pos, ItemStack held, float skillMult) {
        float hardness = state.getDestroySpeed(level, pos);
        if (hardness <= 0.0F) return 4;
        float speed = 1.0F;
        if (held != null && !held.isEmpty()) {
            speed = Math.max(1.0F, held.getDestroySpeed(state));
        }
        boolean correct = held != null && !held.isEmpty() && held.isCorrectToolForDrops(state);
        float factor = correct ? 30.0F : 90.0F;
        float rawTicks = (hardness * factor) / Math.max(1.0F, speed * Math.max(0.75F, skillMult));
        return Math.max(8, Math.min(140, Math.round(rawTicks)));
    }

    public static boolean needsTorch(ServerLevel level, BlockPos pos, SimpleContainer bag) {
        if (level == null || pos == null || bag == null) return false;
        if (ZainInventoryManager.countItem(bag, Items.TORCH) <= 0) return false;
        int blockLight = level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, pos);
        return blockLight <= 6
            && (level.isEmptyBlock(pos) || level.getBlockState(pos).is(net.minecraft.world.level.block.Blocks.CAVE_AIR))
            && level.hasChunkAt(pos.below())
            && level.getBlockState(pos.below()).isSolidRender(level, pos.below());
    }

    public static String buildMiningStatusSummary(ZainEntity zain, ServerLevel level, ZainSavedData data) {
        String strategy = data.getMiningStrategy();
        String target = data.getMiningExpeditionTarget().isEmpty() ? "none" : data.getMiningExpeditionTarget();
        BlockPos hub = data.getMiningHubPos();
        String hubStr = hub == null ? "none" : hub.toShortString();
        int pickTier = zain != null ? ZainResourcePlanner.getBestToolTierLevel(zain, "pickaxe") : 0;
        String tierStr = switch (pickTier) {
            case 5 -> "Netherite";
            case 4 -> "Diamond";
            case 3 -> "Iron";
            case 2 -> "Stone";
            case 1 -> "Wood/Gold";
            default -> "None";
        };
        int torches = zain != null ? ZainInventoryManager.countItem(zain.getBackpack(), Items.TORCH) : 0;
        return String.format(
            "Mining: %s | Target: %s (collected %d) | Hub: %s | Branch #%d (depth %d) | Pickaxe: %s | Torches: %d | Caves seen: %d | Lava spots: %d | Done branches: %d%s",
            strategy,
            target,
            data.getMiningExpeditionCollected(),
            hubStr,
            data.getMiningBranchIndex() + 1,
            data.getMiningBranchDepth(),
            tierStr,
            torches,
            data.getExploredCaves().size(),
            data.getLavaHazardSpots().size(),
            data.getCompletedBranches().size(),
            data.getLastMiningReport().isEmpty() ? "" : " | Last: " + data.getLastMiningReport()
        );
    }
}
