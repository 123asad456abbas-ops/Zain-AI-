package com.zainai.expansion;

import com.zainai.ZainAiMod;
import com.zainai.config.ZainConfig;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.level.ExplosionEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Automatic base defense and creeper blast crater tracking:
 *  - Closes open wooden doors around home/base during night, raids, or nearby hostiles.
 *  - Records destroyed blocks from creeper explosions near base/Zain/owner so Zain can
 *    physically walk over and repair them using real blocks from his backpack.
 */
@Mod.EventBusSubscriber(modid = ZainAiMod.MOD_ID)
public final class ZainBaseDefenseManager {
    public record RepairEntry(
        String dimensionId,
        BlockPos pos,
        BlockState state,
        long createdGameTime
    ) {}

    private static final int MAX_REPAIR_QUEUE = 192;
    private static final int MAX_SNAPSHOT_PER_BLAST = 64;
    private static final long REPAIR_MAX_AGE_TICKS = 12000L; // 10 minutes

    private static final Deque<RepairEntry> REPAIR_QUEUE = new ConcurrentLinkedDeque<>();

    private ZainBaseDefenseManager() {}

    public static void resetSessionState() {
        REPAIR_QUEUE.clear();
    }

    public static boolean hasPendingRepairs(String dimensionId) {
        if (REPAIR_QUEUE.isEmpty()) return false;
        for (RepairEntry entry : REPAIR_QUEUE) {
            if (dimensionId == null || dimensionId.equals(entry.dimensionId())) {
                return true;
            }
        }
        return false;
    }

    public static int getPendingRepairCount(String dimensionId) {
        int count = 0;
        for (RepairEntry entry : REPAIR_QUEUE) {
            if (dimensionId == null || dimensionId.equals(entry.dimensionId())) {
                count++;
            }
        }
        return count;
    }

    public static RepairEntry peekRepairNear(ServerLevel sl, BlockPos center, double maxDist) {
        String dimId = sl.dimension().location().toString();
        long now = sl.getGameTime();
        double maxDistSq = maxDist * maxDist;

        RepairEntry best = null;
        int bestY = Integer.MAX_VALUE;
        double bestDistSq = Double.MAX_VALUE;

        for (RepairEntry entry : REPAIR_QUEUE) {
            if (now - entry.createdGameTime() > REPAIR_MAX_AGE_TICKS) {
                REPAIR_QUEUE.remove(entry);
                continue;
            }
            if (!dimId.equals(entry.dimensionId())) continue;
            BlockPos p = entry.pos();
            if (!sl.hasChunkAt(p)) continue;
            double dSq = center.distSqr(p);
            if (dSq > maxDistSq) continue;

            // Already repaired by player or world change
            BlockState current = sl.getBlockState(p);
            if (current.getBlock() == entry.state().getBlock()) {
                REPAIR_QUEUE.remove(entry);
                continue;
            }

            // Fill bottom-to-top, nearest first
            if (p.getY() < bestY || (p.getY() == bestY && dSq < bestDistSq)) {
                best = entry;
                bestY = p.getY();
                bestDistSq = dSq;
            }
        }
        return best;
    }

    public static void removeRepair(RepairEntry entry) {
        if (entry != null) {
            REPAIR_QUEUE.remove(entry);
        }
    }

    @SubscribeEvent
    public static void onExplosionDetonate(ExplosionEvent.Detonate event) {
        if (event.getLevel().isClientSide() || !(event.getLevel() instanceof ServerLevel sl)) return;
        if (!isRepairEnabled()) return;
        if (!(event.getExplosion().getExploder() instanceof Creeper)) return;

        ZainSavedData data = ZainSavedData.get(sl);
        String dimId = sl.dimension().location().toString();
        BlockPos origin = BlockPos.containing(event.getExplosion().getPosition());
        BlockPos home = data.getHome(dimId);
        ZainEntity zain = ZainEntity.findExisting(sl);
        ServerPlayer owner = zain != null ? zain.getOwnerPlayer() : null;

        boolean nearBase = home != null && home.distSqr(origin) <= 36.0D * 36.0D;
        boolean nearZain = zain != null && zain.isAlive() && zain.blockPosition().distSqr(origin) <= 28.0D * 28.0D;
        boolean nearOwner = owner != null && owner.blockPosition().distSqr(origin) <= 28.0D * 28.0D;
        if (!nearBase && !nearZain && !nearOwner) return;

        List<BlockPos> affected = new ArrayList<>(event.getAffectedBlocks());
        affected.sort(Comparator.comparingInt(BlockPos::getY));

        long now = sl.getGameTime();
        int queued = 0;
        for (BlockPos rawPos : affected) {
            if (queued >= MAX_SNAPSHOT_PER_BLAST) break;
            BlockPos pos = rawPos.immutable();
            BlockState st = sl.getBlockState(pos);
            if (!isSafeRepairBlock(sl, pos, st)) continue;

            while (REPAIR_QUEUE.size() >= MAX_REPAIR_QUEUE) {
                REPAIR_QUEUE.pollFirst();
            }
            REPAIR_QUEUE.addLast(new RepairEntry(dimId, pos, st, now));
            queued++;
        }

        if (queued > 0 && zain != null && zain.isAlive()) {
            zain.sendLocalizedToOwner(
                "Creeper blast! Maine " + queued + " tootay blocks note kar liye — safe hone par repair kar doonga.",
                "Creeper blast! I logged " + queued + " damaged blocks and will repair them once safe.",
                "کریپر دھماکہ! میں نے " + queued + " بلاکس نوٹ کر لیے، محفوظ ہوتے ہی مرمت کر دوں گا۔",
                ZainMood.CAUTIOUS
            );
        }
    }

    /**
     * Closes open wooden doors within base perimeter during night, raids, or nearby hostiles.
     * Avoids shutting doors on top of Zain or players.
     */
    public static int closeBaseDoorsIfUnsafe(ServerLevel sl, ZainEntity zain) {
        if (!isDefenseEnabled()) return 0;
        ZainSavedData data = ZainSavedData.get(sl);
        String dimId = sl.dimension().location().toString();
        BlockPos anchor = data.getHome(dimId);
        if (anchor == null || !sl.hasChunkAt(anchor)) return 0;
        if (zain.blockPosition().distSqr(anchor) > 32.0D * 32.0D) return 0;

        boolean night = !sl.isDay();
        boolean raid = sl.isRaided(anchor);
        boolean hostileNear = !sl.getEntitiesOfClass(
            net.minecraft.world.entity.monster.Monster.class,
            new AABB(anchor).inflate(14.0D, 6.0D, 14.0D),
            e -> e.isAlive() && e instanceof Enemy
        ).isEmpty();

        if (!night && !raid && !hostileNear) return 0;

        int closed = 0;
        int r = 12;
        BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -3; dy <= 4; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    mpos.set(anchor.getX() + dx, anchor.getY() + dy, anchor.getZ() + dz);
                    if (!sl.hasChunkAt(mpos)) continue;
                    BlockState state = sl.getBlockState(mpos);
                    if (!(state.getBlock() instanceof DoorBlock door)) continue;
                    if (!door.type().canOpenByHand()) continue;
                    if (state.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER) continue;
                    if (!state.getValue(DoorBlock.OPEN)) continue;

                    // Do not slam a door while Zain or any player stands inside its block space
                    if (zain.blockPosition().distSqr(mpos) <= 2.25D) continue;
                    boolean playerInDoor = false;
                    for (ServerPlayer sp : sl.players()) {
                        if (sp.blockPosition().distSqr(mpos) <= 2.25D) {
                            playerInDoor = true;
                            break;
                        }
                    }
                    if (playerInDoor) continue;

                    door.setOpen(zain, sl, state, mpos.immutable(), false);
                    closed++;
                }
            }
        }
        return closed;
    }

    private static boolean isSafeRepairBlock(ServerLevel sl, BlockPos pos, BlockState state) {
        if (state == null || state.isAir()) return false;
        if (!state.getFluidState().isEmpty()) return false;
        if (state.getDestroySpeed(sl, pos) < 0.0F) return false;
        if (sl.getBlockEntity(pos) != null) return false; // Never duplicate chest/furnace contents
        Block b = state.getBlock();
        return b != Blocks.TNT && b != Blocks.FIRE && b != Blocks.SOUL_FIRE && b != Blocks.BEDROCK;
    }

    private static boolean isDefenseEnabled() {
        try {
            return ZainConfig.COMMON.enableAutoBaseDefense.get();
        } catch (IllegalStateException ignored) {
            return true;
        }
    }

    private static boolean isRepairEnabled() {
        try {
            return ZainConfig.COMMON.enableCreeperRepair.get();
        } catch (IllegalStateException ignored) {
            return true;
        }
    }
}
