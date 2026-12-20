package com.zainai.entity.ai;

import net.minecraft.core.BlockPos;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Remembers actions and target positions that recently failed so Zain
 * never wastes ticks repeating unreachable blocks or broken paths.
 */
public final class ActionCooldownTracker {
    private static final class Entry {
        int failures;
        long retryAfterTick;

        Entry(int failures, long retryAfterTick) {
            this.failures = failures;
            this.retryAfterTick = retryAfterTick;
        }
    }

    private final Map<Long, Entry> failedPositions = new HashMap<>();
    private final Map<String, Entry> failedActions = new HashMap<>();

    public void recordPositionFailure(BlockPos pos, long gameTick) {
        long key = pos.asLong();
        Entry prev = failedPositions.get(key);
        int fails = prev == null ? 1 : Math.min(6, prev.failures + 1);
        long backoff = 100L * (1L << (fails - 1)); // 5s, 10s, 20s, ... capped
        failedPositions.put(key, new Entry(fails, gameTick + Math.min(backoff, 2400L)));
    }

    public boolean isPositionBlocked(BlockPos pos, long gameTick) {
        Entry e = failedPositions.get(pos.asLong());
        return e != null && gameTick < e.retryAfterTick;
    }

    public void clearPosition(BlockPos pos) {
        failedPositions.remove(pos.asLong());
    }

    public void recordActionFailure(String actionKey, long gameTick) {
        if (actionKey == null) return;
        Entry prev = failedActions.get(actionKey);
        int fails = prev == null ? 1 : Math.min(5, prev.failures + 1);
        long backoff = 80L * (1L << (fails - 1));
        failedActions.put(actionKey, new Entry(fails, gameTick + Math.min(backoff, 1600L)));
    }

    public boolean isActionBlocked(String actionKey, long gameTick) {
        Entry e = failedActions.get(actionKey);
        return e != null && gameTick < e.retryAfterTick;
    }

    public void prune(long gameTick) {
        Iterator<Map.Entry<Long, Entry>> posIt = failedPositions.entrySet().iterator();
        while (posIt.hasNext()) {
            if (gameTick >= posIt.next().getValue().retryAfterTick) posIt.remove();
        }
        Iterator<Map.Entry<String, Entry>> actIt = failedActions.entrySet().iterator();
        while (actIt.hasNext()) {
            if (gameTick >= actIt.next().getValue().retryAfterTick) actIt.remove();
        }
    }
}
