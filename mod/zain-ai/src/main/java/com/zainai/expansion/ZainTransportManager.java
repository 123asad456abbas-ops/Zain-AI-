package com.zainai.expansion;

import com.zainai.brain.ZainBrainCore;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ai.ZainCampaignManager;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.Blocks;

import java.util.Comparator;
import java.util.List;

/**
 * Expansion 3.0 — Legitimate Horse, Boat & Minecart Transport Intelligence.
 * Evaluates existing nearby mounts, boats, and rails, compares transport options honestly,
 * mounts/dismounts real entities, and NEVER spawns free vehicles or duplicates mounts.
 */
public final class ZainTransportManager {
    private ZainTransportManager() {}

    public static String scanTransportOptions(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        if (zain == null) return "Transport: Zain not active.";
        List<AbstractHorse> horses = sl.getEntitiesOfClass(AbstractHorse.class, zain.getBoundingBox().inflate(18.0),
            h -> h.isAlive() && h.isTamed());
        List<Boat> boats = sl.getEntitiesOfClass(Boat.class, zain.getBoundingBox().inflate(18.0), Boat::isAlive);
        List<AbstractMinecart> carts = sl.getEntitiesOfClass(AbstractMinecart.class, zain.getBoundingBox().inflate(18.0), AbstractMinecart::isAlive);
        int rails = countNearbyRails(sl, zain.blockPosition(), 10);
        boolean nearWater = hasWaterNearby(sl, zain.blockPosition(), 8);
        String dimId = sl.dimension().location().toString();
        long day = ZainCampaignManager.getWorldDay(sl);

        if (!horses.isEmpty()) {
            data.addWaypoint(new ZainBrainCore.NamedLocation("stable_horse", "TRANSPORT", dimId, horses.get(0).blockPosition(), true, day));
        }
        if (!boats.isEmpty()) {
            data.addWaypoint(new ZainBrainCore.NamedLocation("boat_dock", "TRANSPORT", dimId, boats.get(0).blockPosition(), true, day));
        }
        String riding = zain.getVehicle() != null ? zain.getVehicle().getName().getString() : "on foot";
        return String.format(
            "=== TRANSPORT === Riding: %s | TamedHorses(18m): %d | Boats(18m): %d (water=%s) | Minecarts(18m): %d (rails10m=%d)",
            riding, horses.size(), boats.size(), nearWater ? "YES" : "NO", carts.size(), rails
        );
    }

    public static String recommendMode(ZainEntity zain, ServerLevel sl, int distanceBlocks) {
        if (zain == null) return "Recommend: walking (Zain offline).";
        boolean hasBoat = !sl.getEntitiesOfClass(Boat.class, zain.getBoundingBox().inflate(18.0), Boat::isAlive).isEmpty();
        boolean nearWater = hasWaterNearby(sl, zain.blockPosition(), 10);
        boolean hasCart = !sl.getEntitiesOfClass(AbstractMinecart.class, zain.getBoundingBox().inflate(18.0), AbstractMinecart::isAlive).isEmpty();
        int rails = countNearbyRails(sl, zain.blockPosition(), 10);
        boolean hasHorse = !sl.getEntitiesOfClass(AbstractHorse.class, zain.getBoundingBox().inflate(18.0),
            h -> h.isAlive() && h.isTamed()).isEmpty();

        if (distanceBlocks <= 18) return "Recommend: WALKING (short distance " + distanceBlocks + "m — saves mount setup).";
        if (hasCart && rails >= 3) return "Recommend: MINECART (existing rail line detected nearby for " + distanceBlocks + "m).";
        if (hasBoat && nearWater) return "Recommend: BOAT (water route & boat detected nearby for " + distanceBlocks + "m).";
        if (hasHorse && distanceBlocks >= 40) return "Recommend: HORSE (tamed horse nearby for faster " + distanceBlocks + "m travel).";
        return "Recommend: SPRINT/WALK (" + distanceBlocks + "m — no ready vehicle found nearby).";
    }

    public static String tryMountNearest(ZainEntity zain, ServerLevel sl) {
        if (zain == null) return "Zain not active.";
        if (zain.getVehicle() != null) return "Already riding " + zain.getVehicle().getName().getString() + ".";

        List<AbstractHorse> horses = sl.getEntitiesOfClass(AbstractHorse.class, zain.getBoundingBox().inflate(8.0),
            h -> h.isAlive() && h.isTamed() && h.isSaddled() && h.getPassengers().isEmpty());
        if (!horses.isEmpty()) {
            horses.sort(Comparator.comparingDouble(zain::distanceToSqr));
            AbstractHorse h = horses.get(0);
            if (zain.startRiding(h, false)) return "§aMounted tamed saddled horse safely!";
        }
        List<Boat> boats = sl.getEntitiesOfClass(Boat.class, zain.getBoundingBox().inflate(6.0),
            b -> b.isAlive() && b.getPassengers().size() < 2);
        if (!boats.isEmpty()) {
            boats.sort(Comparator.comparingDouble(zain::distanceToSqr));
            if (zain.startRiding(boats.get(0), false)) return "§aBoarded nearby boat safely!";
        }
        List<AbstractMinecart> carts = sl.getEntitiesOfClass(AbstractMinecart.class, zain.getBoundingBox().inflate(6.0),
            c -> c.isAlive() && c.getPassengers().isEmpty());
        if (!carts.isEmpty()) {
            carts.sort(Comparator.comparingDouble(zain::distanceToSqr));
            if (zain.startRiding(carts.get(0), false)) return "§aBoarded nearby minecart safely!";
        }
        return "No empty tamed/saddled horse, boat, or minecart within mounting range (never spawns free vehicles).";
    }

    public static String dismountSafely(ZainEntity zain) {
        if (zain == null) return "Zain not active.";
        if (zain.getVehicle() == null) return "Zain is already on foot.";
        String vName = zain.getVehicle().getName().getString();
        zain.stopRiding();
        return "§aSafely dismounted from " + vName + ".";
    }

    private static int countNearbyRails(ServerLevel sl, BlockPos center, int r) {
        int count = 0;
        for (int dx = -r; dx <= r; dx += 2) {
            for (int dy = -2; dy <= 2; dy++) {
                for (int dz = -r; dz <= r; dz += 2) {
                    BlockPos p = center.offset(dx, dy, dz);
                    if (sl.hasChunkAt(p) && sl.getBlockState(p).getBlock() instanceof BaseRailBlock) count++;
                }
            }
        }
        return count;
    }

    private static boolean hasWaterNearby(ServerLevel sl, BlockPos center, int r) {
        for (int dx = -r; dx <= r; dx += 2) {
            for (int dy = -2; dy <= 2; dy++) {
                for (int dz = -r; dz <= r; dz += 2) {
                    BlockPos p = center.offset(dx, dy, dz);
                    if (sl.hasChunkAt(p) && sl.getBlockState(p).is(Blocks.WATER)) return true;
                }
            }
        }
        return false;
    }
}
