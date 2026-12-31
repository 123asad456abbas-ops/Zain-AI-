package com.zainai.entity.ai;

import com.zainai.brain.ZainUnifiedBrainEngine;
import com.zainai.config.ZainConfig;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.goal.Goal;

import java.util.EnumSet;

/**
 * Thin Minecraft Goal adapter for {@link ZainUnifiedBrainEngine}.
 *
 * Responsibilities strictly limited to:
 *   1. Triggering ZainUnifiedBrainEngine at the configured evaluation interval.
 *   2. Reporting GoalSelector stop/lifecycle events back to the Unified Brain.
 *   3. Tracking the active authorization token assigned by the Unified Brain.
 *
 * Never selects high-level tasks, never calls ZainBrainCore/ZainCognitiveEngine
 * as competing decision-makers, and never overrides active Unified Brain tasks.
 */
public class ZainAutonomousBrainGoal extends Goal {
    private final ZainEntity zain;
    private int decisionTicker = 20;
    private long lastAuthToken = 0L;

    public ZainAutonomousBrainGoal(ZainEntity zain) {
        this.zain = zain;
        this.setFlags(EnumSet.noneOf(Flag.class));
    }

    @Override
    public boolean canUse() {
        return zain.isAutonomous();
    }

    @Override
    public void start() {
        decisionTicker = 1;
    }

    @Override
    public void stop() {
        lastAuthToken = 0L;
        if (zain.level() instanceof ServerLevel sl) {
            ZainUnifiedBrainEngine.onBrainGoalStopped(zain.getUUID(), sl.getGameTime(), "brain goal adapter stopped");
        }
    }

    @Override
    public void tick() {
        if (!(zain.level() instanceof ServerLevel sl)) return;
        ZainSavedData data = ZainSavedData.get(sl);
        int interval = data.isIndependentMode()
            ? 12
            : Math.max(20, ZainConfig.COMMON.brainDecisionIntervalTicks.get());
        if (--decisionTicker > 0) return;
        decisionTicker = interval;

        ServerPlayer owner = zain.getOwnerPlayer();
        ZainUnifiedBrainEngine.CycleResult result =
            ZainUnifiedBrainEngine.runCycle(zain, sl, data, owner);

        if (result.authorization() != null) {
            lastAuthToken = result.authorization().authToken();
        }
        if (data.isIndependentMode()
            && result.activeTask() != null
            && result.activeTask().actionKind() == com.zainai.brain.ZainCognitiveEngine.ActionKind.EXPLORE) {
            decisionTicker = 60;
        }
    }

    public long getLastAuthToken() {
        return lastAuthToken;
    }
}
