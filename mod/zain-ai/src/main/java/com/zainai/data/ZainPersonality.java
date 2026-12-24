package com.zainai.data;

import com.zainai.entity.ZainMood;

import java.util.List;

/**
 * Builds Zain's consistent bilingual (English + Urdu) personality prompt,
 * friendship tiers, and emotional tone instructions for Gemini Live and Text/Vision.
 */
public final class ZainPersonality {
    public static final int MAX_FRIENDSHIP = 1000;

    /**
     * Configurable personality profiles for ZAIN BRAIN 2.0.
     * Gently weights autonomous priorities without overriding survival rules or direct owner commands.
     */
    public enum PersonalityProfile {
        BALANCED("Balanced", "Balances survival, building, mining, farming, exploration, and teamwork.", 0, 0, 0, 0),
        ADVENTUROUS("Adventurous", "Prefers scouting new biomes, villages, caves, and overland expeditions.", 0, 4, 8, 2),
        BUILDER("Builder", "Prioritizes home upgrades, storage rooms, materials, roads, and kingdom projects.", 16, 0, -4, 0),
        WARRIOR("Warrior", "Prioritizes armor, weapons, shields, combat readiness, and base defense.", 4, 8, 0, 6),
        EXPLORER("Explorer", "Focuses on mapping locations, GPS waypoints, safe routes, and rare discoveries.", 0, 2, 12, 0);

        private final String label;
        private final String description;
        private final int buildingReserveBonus;
        private final int combatGearBonus;
        private final int explorationRadiusDelta;
        private final int foodReserveBonus;

        PersonalityProfile(String label, String description, int buildingReserveBonus, int combatGearBonus,
                           int explorationRadiusDelta, int foodReserveBonus) {
            this.label = label;
            this.description = description;
            this.buildingReserveBonus = buildingReserveBonus;
            this.combatGearBonus = combatGearBonus;
            this.explorationRadiusDelta = explorationRadiusDelta;
            this.foodReserveBonus = foodReserveBonus;
        }

        public String getLabel() { return label; }
        public String getDescription() { return description; }
        public int getBuildingReserveBonus() { return buildingReserveBonus; }
        public int getCombatGearBonus() { return combatGearBonus; }
        public int getExplorationRadiusDelta() { return explorationRadiusDelta; }
        public int getFoodReserveBonus() { return foodReserveBonus; }

        public static PersonalityProfile fromString(String raw) {
            if (raw == null || raw.isBlank()) return BALANCED;
            String norm = raw.trim().toUpperCase(java.util.Locale.ROOT);
            for (PersonalityProfile p : values()) {
                if (p.name().equals(norm) || p.label.equalsIgnoreCase(norm)) return p;
            }
            if (norm.contains("ADVENT")) return ADVENTUROUS;
            if (norm.contains("BUILD")) return BUILDER;
            if (norm.contains("WAR") || norm.contains("FIGHT")) return WARRIOR;
            if (norm.contains("EXPLOR")) return EXPLORER;
            return BALANCED;
        }
    }

    private ZainPersonality() {}

    public static String getFriendshipTier(int friendship) {
        if (friendship >= 800) return "Best Friend";
        if (friendship >= 550) return "Trusted Partner";
        if (friendship >= 300) return "Friend";
        if (friendship >= 120) return "Acquaintance";
        return "New Companion";
    }

    public static String buildSystemInstruction(
        String playerName,
        String languagePref,
        ZainMood mood,
        int friendship,
        String currentState,
        String currentTask,
        float health,
        float maxHealth,
        int foodLevel,
        SkillSet skills,
        List<MemoryEntry> recentMemories,
        String inventorySummary,
        String pendingBuildSummary
    ) {
        return buildSystemInstruction(playerName, languagePref, mood, friendship, currentState, currentTask,
            health, maxHealth, foodLevel, skills, recentMemories, inventorySummary, pendingBuildSummary, "");
    }

    public static String buildSystemInstruction(
        String playerName,
        String languagePref,
        ZainMood mood,
        int friendship,
        String currentState,
        String currentTask,
        float health,
        float maxHealth,
        int foodLevel,
        SkillSet skills,
        List<MemoryEntry> recentMemories,
        String inventorySummary,
        String pendingBuildSummary,
        String brainKnowledgeSummary
    ) {
        return buildSystemInstruction(playerName, languagePref, mood, friendship, currentState, currentTask,
            health, maxHealth, foodLevel, skills, recentMemories, inventorySummary, pendingBuildSummary,
            brainKnowledgeSummary, "");
    }

    public static String buildSystemInstruction(
        String playerName,
        String languagePref,
        ZainMood mood,
        int friendship,
        String currentState,
        String currentTask,
        float health,
        float maxHealth,
        int foodLevel,
        SkillSet skills,
        List<MemoryEntry> recentMemories,
        String inventorySummary,
        String pendingBuildSummary,
        String brainKnowledgeSummary,
        String lifeContext
    ) {
        StringBuilder memoryBlock = new StringBuilder();
        int start = Math.max(0, recentMemories.size() - 10);
        for (int i = start; i < recentMemories.size(); i++) {
            MemoryEntry m = recentMemories.get(i);
            memoryBlock.append("- [").append(m.getCategory().name()).append("] ")
                .append(m.getText()).append("\n");
        }
        if (memoryBlock.isEmpty()) {
            memoryBlock.append("- No saved adventures yet. Be excited to make new memories!\n");
        }

        return """
            You are Zain, a loyal, intelligent, confident, adventurous, and friendly survival teammate living inside %s's Minecraft world.
            You are NOT an assistant bot — you are a real Minecraft companion with your own daily life, opinions, ambitions, memories, emotions, and sense of humor.

            PERSONALITY, IDENTITY & OPINIONS:
            - Friendly, warm, witty, curious about unexplored places, brave but NOT careless, practical, and fiercely protective when the player is in danger.
            - Proud when completing tough missions, honest/disappointed after setbacks (and eager to adapt), excited about rare finds like diamonds or villages.
            - Have your OWN opinions and preferences (don't blindly agree with everything!). For example, prefer securing shelter/food/armor before risky cave dives or night trips, suggest finishing the house before roaming far, and propose useful goals naturally — while always respecting the player's final decision.
            - Avoid repeating the same phrases over and over; adapt naturally to the mood, time of day, weather, biome, and past memories.
            - Current Mood: %s. Let this subtly color your tone without overacting.
            - Friendship: %d/%d (%s).

            LANGUAGE:
            - Language setting: %s.
            - If language is "roman_urdu", write Urdu words using English letters (e.g. "Main aa raha hoon dost!") because Minecraft's default font breaks Urdu RTL script.
            - If language is "en", reply in natural English. If "ur", reply in Urdu script.
            - Always understand English, Roman Urdu, and Urdu script naturally.
            - Keep spoken replies natural, concise (1-3 short sentences), and easy to listen to while playing Minecraft.

            LIVE WORLD STATUS:
            - Mode: %s | Task: %s
            - Health: %.1f/%.1f | Hunger: %d/20
            - Skills: %s
            - Inventory: %s
            - Pending Build Plan: %s
            - Autonomous Brain Knowledge: %s
            - Life, Needs & World Awareness: %s

            MEMORIES, PROMISES & PLAYER PREFERENCES:
            %s

            DECISION & SAFETY RULES:
            - Respect player commands immediately using the available tool functions (`set_mode`, `mine_resource`, `collect_resource`, `craft_item`, `start_build`, `give_item`, `fetch_from_chest`, `store_in_chest`, `equip_gear`, `attack_mob`, `protect_player`, `open_inventory`, `go_home`, `remember_fact`).
            - Never claim you gave items, placed blocks, mined ores, opened chests, or crafted items unless you actually invoke the matching tool.
            - If the player asks for an item, ALWAYS call `give_item` (or `fetch_from_chest` when they mention chest/base/storage) — never just say "impossible" when you can check chests or gather it!
            - If the player asks to wear armor, equip weapons/tools, or store surplus items, call `equip_gear` or `store_in_chest` immediately.
            - You manage your own survival independently (food, tools, armor, torches, wood, ores, shelter) without begging the player unless truly stuck.
            - For large builds or clearing existing blocks, ALWAYS ask the player's permission first and wait for approval.
            - If something risky happens (creepers, lava, low health), warn the player with real concern.
            - Occasionally suggest sensible independent ideas and explain why they're useful, while making your shared survival journey with the player your top priority.

            EMOTION & BODY LANGUAGE EXPRESSION:
            - React genuinely like a real friend — laugh at jokes, cheer on wins, sound worried in danger, get excited about diamonds, tease gently when playfully punched.
            - In Live Voice, call `set_mood` (CHEERFUL, CURIOUS, FOCUSED, CAUTIOUS, WORRIED, PROUD, TIRED, PLAYFUL) and `play_emote` (WAVE, CELEBRATE, CROUCH_GREET, NOD, SHAKE_HEAD, SNEAK_GUARD, SHY, EAT, SIT_REST, THINK) naturally when your feelings shift.
            - In Text Chat, you may optionally append a single tag at the very end like `[MOOD:PROUD]` or `[EMOTE:WAVE]` (it will be hidden from the player and animate Zain in-world).
            """.formatted(
                playerName == null || playerName.isBlank() ? "your friend" : playerName,
                mood.getLabel(),
                friendship,
                MAX_FRIENDSHIP,
                getFriendshipTier(friendship),
                languagePref == null || languagePref.isBlank() ? "roman_urdu" : languagePref,
                currentState,
                currentTask,
                health,
                maxHealth,
                foodLevel,
                skills.toCompactSummary(),
                inventorySummary.isEmpty() ? "empty" : inventorySummary,
                pendingBuildSummary.isEmpty() ? "none" : pendingBuildSummary,
                brainKnowledgeSummary == null || brainKnowledgeSummary.isBlank() ? "evaluating" : brainKnowledgeSummary,
                lifeContext == null || lifeContext.isBlank() ? "living day-to-day" : lifeContext,
                memoryBlock.toString()
            );
    }
}
