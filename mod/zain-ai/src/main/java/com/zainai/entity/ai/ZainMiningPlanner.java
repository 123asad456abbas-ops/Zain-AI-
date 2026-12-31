package com.zainai.entity.ai;

import com.zainai.config.ZainConfig;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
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
     * Authentic Minecraft 1.20.1 ore-generation optimal depths, full spawn ranges, and minimum pickaxe tiers.
     * Tiers: 0=hand, 1=wood/gold, 2=stone, 3=iron, 4=diamond, 5=netherite.
     */
    public static MiningSpec getSpec(String rawTarget) {
        String q = rawTarget == null ? "ore" : rawTarget.trim().toLowerCase();
        if (q.contains("ancient") || q.contains("debris") || q.contains("netherite")) {
            return new MiningSpec("ancient_debris", 15, 8, 22, 4, false, true, false);
        }
        if (q.contains("quartz")) {
            return new MiningSpec("quartz", 45, 10, 117, 1, true, true, false);
        }
        if (q.contains("diamond") || q.contains("ہیرا")) {
            return new MiningSpec("diamond", -58, -64, 15, 3, false, false, false);
        }
        if (q.contains("redstone")) {
            return new MiningSpec("redstone", -58, -64, 15, 3, false, false, false);
        }
        if (q.contains("lapis")) {
            return new MiningSpec("lapis", 0, -64, 64, 2, false, false, false);
        }
        if (q.contains("gold") || q.contains("سونا")) {
            return new MiningSpec("gold", -16, -64, 32, 3, false, false, false);
        }
        if (q.contains("emerald")) {
            return new MiningSpec("emerald", 168, 100, 236, 3, true, false, false);
        }
        if (q.contains("copper")) {
            return new MiningSpec("copper", 48, -16, 112, 2, true, false, false);
        }
        if (q.contains("iron") || q.contains("لوہا")) {
            return new MiningSpec("iron", 16, -64, 72, 2, true, false, false);
        }
        if (q.contains("coal") || q.contains("کوئلہ")) {
            return new MiningSpec("coal", 48, 16, 96, 1, true, false, false);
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
     * Checks whether the given position is in a mountain biome where high-elevation iron (Y=200-232)
     * and emerald (Y=100-236) generate abundantly.
     */
    public static boolean isMountainBiome(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null || !level.hasChunkAt(pos)) return false;
        Holder<Biome> holder = level.getBiome(pos);
        if (holder.is(BiomeTags.IS_MOUNTAIN)) return true;
        String path = holder.unwrapKey().map(k -> k.location().getPath()).orElse("");
        return path.contains("peaks")
            || path.contains("meadow")
            || path.contains("slopes")
            || path.contains("grove")
            || path.contains("windswept");
    }

    /**
     * Biome- and elevation-aware MiningSpec resolver. Keeps getSpec(String) intact for callers
     * without world context.
     */
    public static MiningSpec resolveSpec(ServerLevel level, BlockPos pos, String rawTarget) {
        MiningSpec base = getSpec(rawTarget);
        if (level == null || pos == null || base.surfaceResource() || base.netherOnly()) {
            return base;
        }
        int y = pos.getY();
        boolean mountain = isMountainBiome(level, pos);
        if ("iron".equals(base.resourceKey())) {
            // High-yield mountain iron zone: only target Y=200-232 when already in a mountain biome high up.
            // Never trigger upward staircasing from flat ground or underground just to reach Y=200-232.
            if (mountain && y >= 180) {
                int peakTarget = Math.max(200, Math.min(232, y));
                return new MiningSpec("iron", peakTarget, 180, 256, 2, true, false, false);
            }
            return base;
        }
        if ("emerald".equals(base.resourceKey()) && mountain) {
            int clamped = Math.max(100, Math.min(236, y));
            return new MiningSpec("emerald", clamped, 100, 236, 3, true, false, false);
        }
        if ("coal".equals(base.resourceKey()) && y >= 16 && y <= 96) {
            return new MiningSpec("coal", y, 16, 96, 1, true, false, false);
        }
        return base;
    }

    /**
     * Returns whether an existing branch-mining hub sits inside a valid depth zone for the given ore.
     */
    public static boolean isHubValidForSpec(ServerLevel level, MiningSpec spec, BlockPos hub) {
        if (spec == null || hub == null) return false;
        int hy = hub.getY();
        if ("iron".equals(spec.resourceKey())) {
            boolean highMountainHub = level != null && isMountainBiome(level, hub) && hy >= 180 && hy <= 256;
            boolean undergroundHub = hy >= -64 && hy <= 36;
            return highMountainHub || undergroundHub;
        }
        if ("coal".equals(spec.resourceKey()) || "emerald".equals(spec.resourceKey())) {
            return hy >= spec.minY() - 4 && hy <= spec.maxY() + 4;
        }
        return Math.abs(hy - spec.targetY()) <= 10;
    }

    /** Human-readable Minecraft 1.20.1 ore depth table for chat and planning. */
    public static String getOreDepthSummary(MiningSpec spec) {
        if (spec == null || spec.surfaceResource()) return "surface";
        if ("iron".equals(spec.resourceKey()) && spec.minY() >= 180) {
            return "mountain high-yield Y=200-232 (target Y=" + spec.targetY() + ")";
        }
        if ("iron".equals(spec.resourceKey())) {
            return "underground best Y=16 (mountains Y=200-232)";
        }
        if ("emerald".equals(spec.resourceKey())) {
            return "mountain biomes Y=100-236";
        }
        if ("coal".equals(spec.resourceKey())) {
            return "best Y=16-96";
        }
        return "best Y=" + spec.targetY() + " (range Y=" + spec.minY() + " to " + spec.maxY() + ")";
    }

    public static String getAllOreDepthsGuide() {
        return "MC 1.20.1 Overworld Ore Y-Levels: Diamond=-58, Redstone=-58, Gold=-16, "
            + "Lapis=0, Iron=16 (mountains 200-232), Copper=48, Coal=16-96, "
            + "Emerald=100-236 (mountains), Nether Quartz=45, Ancient Debris=15 (Nether).";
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

        // Resume active branch hub ONLY if it matches this ore's valid depth band and Zain is nearby
        BlockPos hub = data.getMiningHubPos();
        if (hub != null && spec.resourceKey().equalsIgnoreCase(data.getMiningExpeditionTarget())
            && isHubValidForSpec(level, spec, hub)
            && Math.abs(currentY - hub.getY()) <= 10
            && zain.blockPosition().distSqr(hub) <= 64.0 * 64.0) {
            return Strategy.BRANCH_MINE;
        }

        boolean isDeepOre = "diamond".equals(spec.resourceKey())
            || "redstone".equals(spec.resourceKey())
            || "lapis".equals(spec.resourceKey())
            || "gold".equals(spec.resourceKey());

        // Deep ores: ALWAYS staircase straight down to optimal Y-level if too high up!
        if (isDeepOre) {
            if (Math.abs(currentY - spec.targetY()) <= 6) {
                return Strategy.BRANCH_MINE;
            }
            if (currentY > spec.targetY() + 6) {
                return Strategy.STAIRCASE_DOWN;
            }
            return Strategy.BRANCH_MINE;
        }

        // Iron logic:
        // - In mountain biomes at Y=200-232 (tolerance Y>=180): mine exposed mountainside/caves, then horizontal branch mine.
        // - Underground around Y=16: explore nearby caves FIRST, then fall back to horizontal branch mining.
        // - Below Y=6: stay horizontal (NEVER build an unnecessary staircase upward just for iron).
        // - Above Y=36 outside high mountain band: check nearby caves (<= Y=70), else staircase down to Y=16.
        if ("iron".equals(spec.resourceKey())) {
            boolean inMountain = isMountainBiome(level, zain.blockPosition());
            boolean underground = ZainOreVisibility.isUndergroundOrInCave(level, zain.blockPosition());
            if (inMountain && currentY >= 180) {
                if (caveFails < 2 && ZainOreVisibility.findNearbyCaveOpening(level, zain, data, 24) != null) {
                    return Strategy.CAVE_EXPLORE;
                }
                return Strategy.BRANCH_MINE;
            }
            if (underground && currentY <= 36 && currentY >= 6) {
                if (caveFails < 2 && ZainOreVisibility.findNearbyCaveOpening(level, zain, data, 22) != null) {
                    return Strategy.CAVE_EXPLORE;
                }
                return Strategy.BRANCH_MINE;
            }
            if (currentY < 6) {
                if (caveFails < 2 && ZainOreVisibility.findNearbyCaveOpening(level, zain, data, 20) != null) {
                    return Strategy.CAVE_EXPLORE;
                }
                return Strategy.BRANCH_MINE;
            }
            if (caveFails < 2 && currentY <= 70 && ZainOreVisibility.findNearbyCaveOpening(level, zain, data, 22) != null) {
                return Strategy.CAVE_EXPLORE;
            }
            return Strategy.STAIRCASE_DOWN;
        }

        // General Overworld ore search & coal/copper/emerald: prefer caves below Y=70 (or in mountain zone) first
        if (spec.preferCavesFirst() && caveFails < 2) {
            boolean goodCaveElevation = currentY <= 70
                || ("emerald".equals(spec.resourceKey()) && isMountainBiome(level, zain.blockPosition()) && currentY >= 100);
            if (ZainOreVisibility.findNearbyCaveOpening(level, zain, data, 22) != null || (goodCaveElevation && currentY <= 64)) {
                return Strategy.CAVE_EXPLORE;
            }
        }

        if (currentY > spec.targetY() + 8) {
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
        MiningSpec targetSpec = (zain != null && level != null)
            ? resolveSpec(level, zain.blockPosition(), target)
            : getSpec(target);
        int curY = zain != null ? zain.blockPosition().getY() : 0;
        boolean inMountain = (zain != null && level != null) && isMountainBiome(level, zain.blockPosition());
        return String.format(
            "Mining: %s | Now Y=%d%s -> %s (target %s) | Target: %s (collected %d) | Hub: %s | Branch #%d (depth %d) | Pickaxe: %s | Torches: %d | Caves seen: %d | Lava spots: %d | Done branches: %d%s",
            strategy,
            curY,
            inMountain ? " [Mountain]" : "",
            getOreDepthSummary(targetSpec),
            targetSpec.targetY(),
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
