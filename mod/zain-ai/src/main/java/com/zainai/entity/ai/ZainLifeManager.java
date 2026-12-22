package com.zainai.entity.ai;

import com.zainai.config.ZainConfig;
import com.zainai.data.MemoryEntry;
import com.zainai.data.ZainPersonality;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEmote;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;
import java.util.Locale;

/**
 * Central Life, Personality, Needs & World Awareness manager for Zain AI.
 * Reuses real Minecraft world state and ZainSavedData (zero extra tick loops or fake mechanics):
 * - Computes live survival needs (safety, food, gear, space, shelter, resources, rest, adventure).
 * - Tracks Morning / Afternoon / Evening / Night phases, weather, biome, villagers, campfires, threats.
 * - Provides non-repeating localized dialogue (Roman Urdu, English, Urdu script) with real personality.
 * - Evolves Zain's independent ambitions and honest opinions based on real world progress.
 */
public final class ZainLifeManager {
    public enum DayPhase {
        MORNING("Morning"),
        AFTERNOON("Afternoon"),
        EVENING("Evening"),
        NIGHT("Night");

        private final String label;

        DayPhase(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    public record DialogueLine(String id, String romanUrdu, String en, String ur, ZainMood mood, ZainEmote emote) {}

    public record PersonalNeeds(
        int safety,
        int food,
        int equipment,
        int inventorySpace,
        int shelter,
        int resources,
        int rest,
        int adventure,
        String mostPressingNeed
    ) {
        public String toCompactSummary() {
            return String.format(
                "Safety:%d Food:%d Gear:%d Space:%d Shelter:%d Resources:%d Rest:%d Adventure:%d (Top: %s)",
                safety, food, equipment, inventorySpace, shelter, resources, rest, adventure, mostPressingNeed
            );
        }
    }

    public record WorldSnapshot(
        long worldDay,
        DayPhase phase,
        String weather,
        String biomeId,
        String biomeLabel,
        String dimensionLabel,
        int nearbyHostiles,
        int nearbyVillagers,
        boolean nearCampfire,
        boolean hasShelterOverhead,
        boolean hasHomeHere
    ) {}

    private static final List<DialogueLine> MORNING_LINES = List.of(
        new DialogueLine("morning_1",
            "Good morning bro! Raat guzar gayi — aaj ke liye mere paas kuch solid plans hain!",
            "Good morning, bro! I've got a few plans for today.",
            "صبح بخیر دوست! آج کے لیے میرے پاس کچھ اچھے پلان ہیں۔",
            ZainMood.CHEERFUL, ZainEmote.WAVE),
        new DialogueLine("morning_2",
            "Uth gaya! Inventory aur tools check kar liye — aaj productive din banate hain!",
            "Morning! Checked my gear and bag — let's make today count!",
            "صبح بخیر! بیگ اور اوزار دیکھ لیے، آج کا دن شاندار بناتے ہیں۔",
            ZainMood.CHEERFUL, ZainEmote.NOD),
        new DialogueLine("morning_3",
            "Naya din shuru! Pehle food aur wood check kar lete hain, phir exploration ya build!",
            "Fresh sunrise! Let's check food and wood first, then explore or build.",
            "نیا دن شروع! پہلے کھانا اور لکڑی دیکھتے ہیں، پھر آگے بڑھتے ہیں۔",
            ZainMood.CURIOUS, ZainEmote.WAVE),
        new DialogueLine("morning_4",
            "Aaj ka din survival ke liye mast lag raha hai dost! Batao pehle kya karein?",
            "Looks like a great day out there! Want to tackle base upgrades or go scouting?",
            "آج کا دن بہت اچھا لگ رہا ہے! پہلے کیا کام کریں؟",
            ZainMood.PLAYFUL, ZainEmote.CROUCH_GREET)
    );

    private static final List<DialogueLine> AFTERNOON_LINES = List.of(
        new DialogueLine("aft_1",
            "Dopehar ka time best hai resource gathering aur building ke liye — main nazar rakh raha hoon!",
            "Afternoon is prime time for gathering and base work — I'm keeping things moving.",
            "دوپہر کا وقت سامان جمع کرنے اور تعمیر کے لیے بہترین ہے!",
            ZainMood.FOCUSED, ZainEmote.THINK),
        new DialogueLine("aft_2",
            "Mujhe lagta hai humein thoda aas paas explore karna chahiye — shayad village ya achi cave mile!",
            "I think we should scout around a bit — maybe we'll find a village or a rich cave!",
            "میرے خیال میں تھوڑا آس پاس دیکھتے ہیں — شاید گاؤں یا غار مل جائے!",
            ZainMood.CURIOUS, ZainEmote.WAVE),
        new DialogueLine("aft_3",
            "Hamara base aur acha ban sakta hai — ek storage room ya proper farm banayein kya?",
            "Our base could be even better — what do you think about expanding storage or a farm?",
            "ہمارے بیس کو اور بہتر بنا سکتے ہیں — سٹوریج روم یا فارم بنائیں؟",
            ZainMood.CURIOUS, ZainEmote.THINK)
    );

    private static final List<DialogueLine> EVENING_LINES = List.of(
        new DialogueLine("eve_1",
            "Shaam dhal rahi hai dost — bag organize aur gear check karne ka time hai.",
            "Sun's getting lower — good time to sort our gear and head somewhere safe.",
            "شام ہو رہی ہے دوست — سامان سنبھال کر محفوظ جگہ چلتے ہیں۔",
            ZainMood.CAUTIOUS, ZainEmote.NOD),
        new DialogueLine("eve_2",
            "Andhera aane se pehle unfinished kaam samet lete hain, phir night watch!",
            "Let's wrap up urgent tasks before dark and stay ready for the night.",
            "اندھیرا ہونے سے پہلے ضروری کام مکمل کر لیتے ہیں!",
            ZainMood.CAUTIOUS, ZainEmote.THINK),
        new DialogueLine("eve_3",
            "Dusk ho gaya! Mere khayal mein ab lamba exploration kal pe chhor dein.",
            "It's dusk now — I'd rather save long trips for morning so we don't get jumped.",
            "شام ہو گئی ہے — لمبا سفر کل پر چھوڑنا بہتر ہے۔",
            ZainMood.CAUTIOUS, ZainEmote.SHAKE_HEAD)
    );

    private static final List<DialogueLine> NIGHT_LINES = List.of(
        new DialogueLine("night_1",
            "Raat ho gayi hai — main base ke qareeb pehra dunga aur unnecessary risk nahi lunga.",
            "It's night — I'll stick close to shelter and keep watch for mobs.",
            "رات ہو گئی ہے — میں محفوظ جگہ کے قریب پہرہ دوں گا۔",
            ZainMood.CAUTIOUS, ZainEmote.SNEAK_GUARD),
        new DialogueLine("night_2",
            "Stars nazar aa rahe hain, par creepers bhi! Qareeb rehna dost.",
            "Quiet night... too quiet for creepers. Stay close and let's hold our ground.",
            "رات ہے، ہوشیار رہنا — قریب رہو!",
            ZainMood.CAUTIOUS, ZainEmote.SNEAK_GUARD),
        new DialogueLine("night_3",
            "Agar bed hai to so sakte hain — warna main sword ready rakh kar watch karta hoon!",
            "If we've got beds we can skip the night — otherwise I'm keeping watch!",
            "اگر بیڈ ہو تو سو سکتے ہیں، ورنہ میں پہرہ دیتا ہوں!",
            ZainMood.TIRED, ZainEmote.NOD)
    );

    private static final List<DialogueLine> RAIN_LINES = List.of(
        new DialogueLine("rain_1",
            "Baarish shuru ho gayi — cozy weather hai! Base ke kaam ya crafting best rahenge.",
            "Rain started — cozy vibes! Great excuse to craft, smelt, or organize chests.",
            "بارش شروع ہو گئی — آج بیس اور کرافٹنگ کے کام اچھے رہیں گے۔",
            ZainMood.CAUTIOUS, ZainEmote.NOD),
        new DialogueLine("rain_2",
            "Barish mein farms ache lagte hain! Zaroorat ho to crops check kar lunga.",
            "Rain always makes the world feel calm — good time to tend crops or gear up.",
            "بارش میں موسم اچھا لگتا ہے — فصلیں اور سامان دیکھ لیتے ہیں۔",
            ZainMood.CURIOUS, ZainEmote.THINK)
    );

    private static final List<DialogueLine> STORM_LINES = List.of(
        new DialogueLine("storm_1",
            "Toofan aa raha hai! Bijli gir sakti hai — shelter mein rehna hi smart move hai.",
            "Thunderstorm rolling in! Definitely safer under a roof until it clears.",
            "طوفان آ رہا ہے! چھت کے نیچے رہنا بہتر ہے۔",
            ZainMood.WORRIED, ZainEmote.SNEAK_GUARD),
        new DialogueLine("storm_2",
            "Oye storm + mobs = bad combo! Chalo roof ke neeche prep aur crafting karte hain.",
            "Storm and daytime mobs? No thanks — let's gear up indoors instead!",
            "طوفان میں باہر خطرہ ہے — اندر تیاری کرتے ہیں!",
            ZainMood.CAUTIOUS, ZainEmote.SHAKE_HEAD)
    );

    private static final List<DialogueLine> BEDTIME_LINES = List.of(
        new DialogueLine("bed_1",
            "So jao dost, main bahar pehra de raha hoon! Good night.",
            "Get some rest — I'll keep watch outside! Good night.",
            "سو جاؤ دوست، میں باہر پہرہ دے رہا ہوں!",
            ZainMood.CAUTIOUS, ZainEmote.SNEAK_GUARD),
        new DialogueLine("bed_2",
            "Achi neend lo bro — kal subah phir full energy se adventure karenge!",
            "Sleep well, partner — we'll hit the ground running at sunrise!",
            "اچھی نیند لو دوست — کل پھر پوری توانائی سے نکلیں گے!",
            ZainMood.CHEERFUL, ZainEmote.NOD)
    );

    private static final List<DialogueLine> WAKEUP_LINES = List.of(
        new DialogueLine("wake_1",
            "Good morning! Naya din, naya adventure — aaj kya karein?",
            "Good morning! New day, new adventure — what's our plan?",
            "صبح بخیر! آج کیا کریں؟",
            ZainMood.CHEERFUL, ZainEmote.WAVE),
        new DialogueLine("wake_2",
            "Good morning bro! Full rest ho gaya — mere paas aaj ke liye kuch ideas hain!",
            "Morning, bro! Feeling rested and ready — got a few ideas for today!",
            "صبح بخیر دوست! میں تازہ دم ہوں، آج کچھ اچھا کرتے ہیں!",
            ZainMood.CHEERFUL, ZainEmote.CELEBRATE),
        new DialogueLine("wake_3",
            "Rise and shine! Suraj nikal aaya — chalo base aur supplies check kar ke kaam shuru karein!",
            "Rise and shine! Let's check supplies and get today's adventure started!",
            "صبح ہو گئی! آؤ سامان دیکھ کر کام شروع کریں!",
            ZainMood.PROUD, ZainEmote.WAVE)
    );

    private static final List<DialogueLine> CAMPFIRE_LINES = List.of(
        new DialogueLine("camp_1",
            "Uff, campfire ke paas baith kar sakoon milta hai! Thodi energy wapas aa rahi hai.",
            "Phew, sitting by the campfire feels peaceful — catching my breath a bit.",
            "کیمپ فائر کے پاس بیٹھ کر سکون مل رہا ہے!",
            ZainMood.CHEERFUL, ZainEmote.SIT_REST),
        new DialogueLine("camp_2",
            "Thoda break banta hai yaar — aag ki garmi mein rest kar raha hoon, phir kaam!",
            "Taking a quick breather by the fire — recharging before our next run.",
            "تھوڑا آرام کر رہا ہوں، پھر پوری توانائی سے کام کریں گے!",
            ZainMood.TIRED, ZainEmote.SIT_REST)
    );

    private static final List<DialogueLine> CLOSE_FIGHT_LINES = List.of(
        new DialogueLine("close_1",
            "Uff, woh bohat close fight thi! Agli dafa better armor aur extra food le kar jayenge.",
            "That was a close fight! We need better preparation next time.",
            "وہ بہت مشکل لڑائی تھی! اگلی بار بہتر تیاری کرنی ہوگی۔",
            ZainMood.WORRIED, ZainEmote.SHAKE_HEAD),
        new DialogueLine("close_2",
            "Baal baal bache dost! Mujhe lagta hai humein shield aur weapon upgrade priority rakhni chahiye.",
            "Barely made it out of that one! Upgrading armor and weapons should be our next focus.",
            "بال بال بچے دوست! اب اچھا آرمر اور ہتھیار بنانا ضروری ہے۔",
            ZainMood.CAUTIOUS, ZainEmote.NOD)
    );

    private static final List<DialogueLine> RARE_FIND_LINES = List.of(
        new DialogueLine("rare_1",
            "WHOA!! Dekho kya mila — {item}! Kya mast luck hai aaj!",
            "WHOA!! Look what we found — {item}! What a find!",
            "واہ!! {item} مل گیا! زبردست!",
            ZainMood.PROUD, ZainEmote.CELEBRATE),
        new DialogueLine("rare_2",
            "YESSS! {item} haath lag gaya dost — is se hamara gear next level ho jayega!",
            "YES! We scored {item} — this is going to upgrade our gear big time!",
            "زبردست! {item} مل گیا، اب سامان اور مضبوط ہو گا!",
            ZainMood.PROUD, ZainEmote.CELEBRATE),
        new DialogueLine("rare_3",
            "Oye {item}! Dil khush ho gaya yaar — isay sambhal kar use karenge!",
            "Oh nice, {item}! That made my day — let's put it to smart use!",
            "اوہ {item}! دل خوش ہو گیا — اسے سمجھداری سے استعمال کریں گے!",
            ZainMood.CHEERFUL, ZainEmote.CELEBRATE)
    );

    private static final List<DialogueLine> IDLE_THOUGHT_LINES = List.of(
        new DialogueLine("idle_1",
            "Pehle apna ghar aur storage strong kar lein, phir door exploration zyada mazedar hogi.",
            "Let's finish our house and storage before exploring further — feels smarter.",
            "پہلے گھر اور سٹوریج مضبوط کر لیں، پھر دور ایکسپلور کریں گے۔",
            ZainMood.CURIOUS, ZainEmote.THINK),
        new DialogueLine("idle_2",
            "Ek safe river bridge ya bada crop farm banana kaafi kaam aayega — kya khayal hai?",
            "A sturdy bridge or bigger farm would really help our world — what do you think?",
            "ایک پکا پل یا بڑا فارم بہت کام آئے گا — کیا خیال ہے؟",
            ZainMood.CURIOUS, ZainEmote.THINK),
        new DialogueLine("idle_3",
            "Agar kisi cheez ki kami lage to bata dena, warna main khud plan bana kar help karta rahunga!",
            "Let me know if you want a hand — otherwise I'll keep spotting useful goals for us.",
            "اگر کوئی کام ہو تو بتا دو، ورنہ میں خود مفید کام دیکھتا رہوں گا!",
            ZainMood.PLAYFUL, ZainEmote.WAVE),
        new DialogueLine("idle_4",
            "Soch raha hoon agli cave run se pehle extra torches aur food pack kar loon — smart play!",
            "Thinking we should pack extra torches and food before our next deep cave trip.",
            "سوچ رہا ہوں اگلی غار میں جانے سے پہلے اضافی مشعلیں اور کھانا رکھ لیں۔",
            ZainMood.FOCUSED, ZainEmote.THINK)
    );

    private static final List<DialogueLine> FAILURE_LINES = List.of(
        new DialogueLine("fail_1",
            "Hmm, {topic} abhi yahan nahi mila — thoda frustrate hua hoon, par doosra tareeka try karta hoon!",
            "No luck with {topic} here — a bit frustrating, so I'll try another safe approach.",
            "یہاں {topic} نہیں ملا — مایوسی ہوئی مگر دوسرا محفوظ طریقہ دیکھتا ہوں!",
            ZainMood.CAUTIOUS, ZainEmote.SHAKE_HEAD),
        new DialogueLine("fail_2",
            "{topic} wala plan abhi work nahi kiya — lesson note kar liya, agli dafa better location dekhenge.",
            "That {topic} attempt didn't pan out — noted the lesson so we can tackle it smarter next time.",
            "{topic} کی کوشش کامیاب نہیں ہوئی — سبق یاد رکھوں گا، اگلی بار بہتر جگہ دیکھیں گے!",
            ZainMood.CAUTIOUS, ZainEmote.THINK)
    );

    private ZainLifeManager() {}

    public static DayPhase getDayPhase(ServerLevel sl) {
        long dayTime = sl.getDayTime() % 24000L;
        if (dayTime < 6000L) return DayPhase.MORNING;
        if (dayTime < 11000L) return DayPhase.AFTERNOON;
        if (dayTime < 13000L) return DayPhase.EVENING;
        return DayPhase.NIGHT;
    }

    public static String getWeatherLabel(ServerLevel sl) {
        if (sl.isThundering()) return "thunderstorm";
        if (sl.isRaining()) return "rain";
        return "clear";
    }

    public static String getCurrentBiomeId(ServerLevel sl, BlockPos pos) {
        try {
            Holder<Biome> holder = sl.getBiome(pos);
            return holder.unwrapKey()
                .map(ResourceKey::location)
                .map(Object::toString)
                .orElse("unknown");
        } catch (Throwable t) {
            return "unknown";
        }
    }

    public static String formatBiomeName(String biomeId) {
        if (biomeId == null || biomeId.isBlank() || "unknown".equals(biomeId)) return "Wilderness";
        String clean = biomeId.contains(":") ? biomeId.substring(biomeId.indexOf(':') + 1) : biomeId;
        String[] parts = clean.split("_");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
        }
        return sb.isEmpty() ? "Wilderness" : sb.toString();
    }

    public static BlockPos findNearbyCampfire(ServerLevel sl, BlockPos center, int radius) {
        BlockPos best = null;
        double bestSq = Double.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -2; dy <= 2; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos p = center.offset(dx, dy, dz);
                    if (!sl.hasChunkAt(p)) continue;
                    BlockState st = sl.getBlockState(p);
                    if ((st.is(Blocks.CAMPFIRE) || st.is(Blocks.SOUL_CAMPFIRE))
                        && st.hasProperty(CampfireBlock.LIT)
                        && st.getValue(CampfireBlock.LIT)) {
                        double d = center.distSqr(p);
                        if (d < bestSq) {
                            bestSq = d;
                            best = p.immutable();
                        }
                    }
                }
            }
        }
        return best;
    }

    public static boolean hasOverheadCover(ServerLevel sl, BlockPos pos) {
        if (sl == null || pos == null || !sl.hasChunkAt(pos)) return false;
        for (int dy = 2; dy <= 5; dy++) {
            BlockPos abovePos = pos.above(dy);
            if (!sl.isInWorldBounds(abovePos)) continue;
            if (sl.getBlockState(abovePos).isSolidRender(sl, abovePos)) return true;
        }
        return false;
    }

    public static WorldSnapshot captureWorldSnapshot(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        BlockPos pos = zain.blockPosition();
        String dimId = sl.dimension().location().toString();
        String biomeId = getCurrentBiomeId(sl, pos);
        int hostiles = sl.getEntitiesOfClass(
            net.minecraft.world.entity.LivingEntity.class,
            zain.getBoundingBox().inflate(16.0),
            e -> e.isAlive() && e instanceof Enemy
        ).size();
        int villagers = sl.getEntitiesOfClass(
            Villager.class,
            zain.getBoundingBox().inflate(16.0),
            Villager::isAlive
        ).size();
        boolean nearFire = findNearbyCampfire(sl, pos, 8) != null;
        return new WorldSnapshot(
            ZainCampaignManager.getWorldDay(sl),
            getDayPhase(sl),
            getWeatherLabel(sl),
            biomeId,
            formatBiomeName(biomeId),
            ZainEntity.formatDimensionName(dimId),
            hostiles,
            villagers,
            nearFire,
            hasOverheadCover(sl, pos),
            data.hasHome(dimId)
        );
    }

    public static PersonalNeeds evaluateNeeds(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        SimpleContainer inv = zain.getBackpack();
        WorldSnapshot snap = captureWorldSnapshot(zain, sl, data);
        int hpPct = (int) Math.round((zain.getHealth() / Math.max(1.0f, zain.getMaxHealth())) * 100.0);
        int safety = Math.max(0, Math.min(100, hpPct - snap.nearbyHostiles() * 14));

        int foodCount = ZainResourcePlanner.countAllFood(inv);
        int minFood = Math.max(1, ZainConfig.COMMON.minFoodTarget.get());
        int food = Math.max(0, Math.min(100, (zain.getFoodLevel() * 3) + Math.min(40, (foodCount * 40) / minFood)));

        int pickTier = ZainResourcePlanner.getBestToolTierLevel(zain, "pickaxe");
        int swordTier = ZainResourcePlanner.getBestToolTierLevel(zain, "sword");
        int lowDur = ZainConfig.COMMON.lowToolDurabilityThreshold.get();
        int equip = Math.min(100, 25 + pickTier * 15 + swordTier * 12);
        if (ZainResourcePlanner.isMissingOrDamagedTool(zain, "pickaxe", lowDur)) equip -= 20;
        if (ZainResourcePlanner.isMissingOrDamagedTool(zain, "sword", lowDur)) equip -= 20;
        equip = Math.max(0, equip);

        int filled = ZainInventoryManager.countFilledSlots(inv);
        int invSpace = Math.max(0, Math.min(100, ((27 - filled) * 100) / 27));

        int shelter = 40;
        if (snap.hasHomeHere()) shelter += 35;
        if (snap.hasShelterOverhead()) shelter += 20;
        if (snap.phase() == DayPhase.NIGHT && !snap.hasShelterOverhead() && !snap.hasHomeHere()) shelter -= 35;
        shelter = Math.max(0, Math.min(100, shelter));

        int wood = ZainResourcePlanner.countAllWoodValue(inv);
        int cobble = ZainResourcePlanner.countCobbleAndStone(inv);
        int fuel = ZainResourcePlanner.countFuel(inv);
        int resources = Math.min(100,
            Math.min(35, wood * 2) + Math.min(35, cobble) + Math.min(30, fuel * 4));

        int rest = data.getEnergy();
        int adventure = (safety >= 65 && food >= 55 && rest >= 45 && snap.phase() != DayPhase.NIGHT)
            ? Math.min(100, 50 + Math.min(50, data.getVisitedBiomes().size() * 6))
            : 25;

        String lowestName = "safety";
        int lowestVal = safety;
        if (food < lowestVal) { lowestVal = food; lowestName = "food"; }
        if (equip < lowestVal) { lowestVal = equip; lowestName = "equipment"; }
        if (invSpace < lowestVal) { lowestVal = invSpace; lowestName = "inventory space"; }
        if (shelter < lowestVal) { lowestVal = shelter; lowestName = "shelter"; }
        if (resources < lowestVal) { lowestVal = resources; lowestName = "resources"; }
        if (rest < lowestVal) { lowestVal = rest; lowestName = "rest"; }

        return new PersonalNeeds(safety, food, equip, invSpace, shelter, resources, rest, adventure, lowestName);
    }

    /**
     * Keeps Zain's personal goal list meaningful, realistic, and synced to real survival state.
     */
    public static void refreshPersonalAmbitions(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        String dimId = sl.dimension().location().toString();
        SimpleContainer inv = zain.getBackpack();
        if (!data.hasHome(dimId)) {
            data.addPersonalGoal("Build a safe, comfortable home base");
        } else {
            data.completePersonalGoal("Build a safe, comfortable home base");
        }
        if (data.getTotalIndexedChests() < 2) {
            data.addPersonalGoal("Create an organized storage room");
        } else {
            data.completePersonalGoal("Create an organized storage room");
        }
        if (ZainResourcePlanner.getBestToolTierLevel(zain, "pickaxe") < 3) {
            data.addPersonalGoal("Collect enough iron for upgraded tools & armor");
        } else {
            data.completePersonalGoal("Collect enough iron for upgraded tools & armor");
        }
        if (!data.getLandmarks().containsKey("village")) {
            data.addPersonalGoal("Discover a nearby village for trading");
        } else {
            data.completePersonalGoal("Discover a nearby village for trading");
        }
        if (ZainResourcePlanner.countAllFood(inv) < ZainConfig.COMMON.minFoodTarget.get() + 4) {
            data.addPersonalGoal("Build or expand a reliable food farm");
        }
        if (data.getBossDefeatCount("ender_dragon") == 0 && ZainCampaignManager.getWorldDay(sl) >= 20L) {
            data.addPersonalGoal("Prepare gear & supplies for the Ender Dragon");
        }
        if (data.getPersonalGoals().isEmpty()) {
            data.addPersonalGoal("Advance our 1000-day survival campaign together");
        }
    }

    /**
     * Picks a non-repeating dialogue line from a bank and records its ID in ZainSavedData.
     */
    public static DialogueLine pickFreshLine(ZainEntity zain, ZainSavedData data, List<DialogueLine> bank) {
        if (bank == null || bank.isEmpty()) return null;
        int start = zain.getRandom().nextInt(bank.size());
        DialogueLine chosen = bank.get(start);
        for (int i = 0; i < bank.size(); i++) {
            DialogueLine candidate = bank.get((start + i) % bank.size());
            if (!data.wasDialogueUsedRecently(candidate.id())) {
                chosen = candidate;
                break;
            }
        }
        data.recordDialogueUsed(chosen.id());
        return chosen;
    }

    public static void speakLine(ZainEntity zain, ZainSavedData data, DialogueLine line, boolean allowEmote) {
        if (line == null) return;
        if (allowEmote && line.emote() != null && line.emote() != ZainEmote.NONE && zain.getEmoteTicks() == 0) {
            zain.triggerEmote(line.emote());
        }
        zain.sendLocalizedToOwner(line.romanUrdu(), line.en(), line.ur(), line.mood());
    }

    public static void speakDailyPhase(ZainEntity zain, ZainSavedData data, DayPhase phase) {
        List<DialogueLine> bank = switch (phase) {
            case MORNING -> MORNING_LINES;
            case AFTERNOON -> AFTERNOON_LINES;
            case EVENING -> EVENING_LINES;
            case NIGHT -> NIGHT_LINES;
        };
        speakLine(zain, data, pickFreshLine(zain, data, bank), true);
    }

    public static void speakWeather(ZainEntity zain, ZainSavedData data, boolean thunder) {
        speakLine(zain, data, pickFreshLine(zain, data, thunder ? STORM_LINES : RAIN_LINES), true);
    }

    public static void speakBedtime(ZainEntity zain, ZainSavedData data) {
        speakLine(zain, data, pickFreshLine(zain, data, BEDTIME_LINES), true);
    }

    public static void speakWakeup(ZainEntity zain, ZainSavedData data) {
        speakLine(zain, data, pickFreshLine(zain, data, WAKEUP_LINES), true);
    }

    public static void speakCampfireRest(ZainEntity zain, ZainSavedData data) {
        speakLine(zain, data, pickFreshLine(zain, data, CAMPFIRE_LINES), true);
    }

    public static void speakCloseFight(ZainEntity zain, ZainSavedData data) {
        speakLine(zain, data, pickFreshLine(zain, data, CLOSE_FIGHT_LINES), true);
    }

    public static void speakIdleThought(ZainEntity zain, ZainSavedData data) {
        speakLine(zain, data, pickFreshLine(zain, data, IDLE_THOUGHT_LINES), true);
    }

    public static void speakRareFind(ZainEntity zain, ZainSavedData data, String itemName) {
        DialogueLine line = pickFreshLine(zain, data, RARE_FIND_LINES);
        if (line == null) return;
        String safe = itemName == null ? "rare loot" : itemName;
        if (zain.getEmoteTicks() == 0) zain.triggerEmote(line.emote());
        zain.sendLocalizedToOwner(
            line.romanUrdu().replace("{item}", safe),
            line.en().replace("{item}", safe),
            line.ur().replace("{item}", safe),
            line.mood()
        );
    }

    public static void speakFailureLesson(ZainEntity zain, ZainSavedData data, String topic) {
        DialogueLine line = pickFreshLine(zain, data, FAILURE_LINES);
        if (line == null) return;
        String safe = topic == null ? "that task" : topic;
        if (zain.getEmoteTicks() == 0) zain.triggerEmote(line.emote());
        zain.sendLocalizedToOwner(
            line.romanUrdu().replace("{topic}", safe),
            line.en().replace("{topic}", safe),
            line.ur().replace("{topic}", safe),
            line.mood()
        );
    }

    /** Checks if Zain crossed into a new friendship tier and celebrates naturally once. */
    public static void checkFriendshipMilestone(ZainEntity zain, ZainSavedData data, ServerPlayer owner) {
        String tier = ZainPersonality.getFriendshipTier(data.getFriendship());
        if (tier.equals(data.getLastMilestoneTier())) return;
        data.setLastMilestoneTier(tier);
        if (owner == null || data.getFriendship() < 120) return;
        data.addMemory(MemoryEntry.Category.ADVENTURE,
            "Friendship with " + owner.getGameProfile().getName() + " grew to " + tier + "!");
        zain.triggerEmote(ZainEmote.CELEBRATE);
        zain.sendLocalizedToOwner(
            "Yaar, tumhare saath survival kar ke maza aa raha hai — ab hum sach me " + tier + " hain!",
            "You know, surviving together has been awesome — feels like we're truly " + tier + "s now!",
            "دوست، تمہارے ساتھ کھیل کر مزہ آ رہا ہے — اب ہم سچے " + tier + " ہیں!",
            ZainMood.PROUD
        );
    }

    /** Builds rich live context for Gemini Live/Text system prompts. */
    public static String buildAiLifeContext(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        WorldSnapshot snap = captureWorldSnapshot(zain, sl, data);
        PersonalNeeds needs = evaluateNeeds(zain, sl, data);
        StringBuilder sb = new StringBuilder();
        sb.append("World: Day ").append(snap.worldDay())
            .append(", ").append(snap.phase().getLabel())
            .append(", Weather: ").append(snap.weather())
            .append(", Biome: ").append(snap.biomeLabel())
            .append(" (").append(snap.dimensionLabel()).append(")")
            .append(", Threats nearby: ").append(snap.nearbyHostiles())
            .append(", Villagers nearby: ").append(snap.nearbyVillagers())
            .append(snap.nearCampfire() ? ", Cozy campfire nearby" : "");
        sb.append(" | Needs: ").append(needs.toCompactSummary());
        if (!data.getPersonalGoals().isEmpty()) {
            sb.append(" | Personal goals: ").append(String.join("; ", data.getPersonalGoals()));
        }
        if (!data.getPromises().isEmpty()) {
            sb.append(" | Unfinished promises: ").append(String.join("; ", data.getPromises()));
        }
        if (!data.getRecentMistakes().isEmpty()) {
            sb.append(" | Recent lessons learned: ").append(data.getRecentMistakes().get(data.getRecentMistakes().size() - 1));
        }
        if (!data.getPlayerPreferenceNote().isEmpty()) {
            sb.append(" | Player preference: ").append(data.getPlayerPreferenceNote());
        }
        sb.append(" | Nights survived together: ").append(data.getNightsSurvivedTogether())
            .append(", Shared wins: ").append(data.getSharedWinsCount());
        return sb.toString();
    }

    /** Readable one-shot status summary for /zain life. */
    public static String buildLifeStatusSummary(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        WorldSnapshot snap = captureWorldSnapshot(zain, sl, data);
        PersonalNeeds needs = evaluateNeeds(zain, sl, data);
        String tier = ZainPersonality.getFriendshipTier(data.getFriendship());
        String goal = data.getPersonalGoals().isEmpty() ? "none" : data.getPersonalGoals().get(data.getPersonalGoals().size() - 1);
        return String.format(
            "Day %d (%s, %s) | Biome: %s | Mood: %s | Energy: %d/100 | Friendship: %d (%s) | Top Need: %s | Ambition: %s | Biomes Seen: %d | Promises: %d | Lessons: %d",
            snap.worldDay(),
            snap.phase().getLabel(),
            snap.weather(),
            snap.biomeLabel(),
            zain.getMood().getLabel(),
            data.getEnergy(),
            data.getFriendship(),
            tier,
            needs.mostPressingNeed(),
            goal,
            data.getVisitedBiomes().size(),
            data.getPromises().size(),
            data.getRecentMistakes().size()
        );
    }

    /** Readable diary summary for /zain diary. */
    public static String buildDiarySummary(ZainSavedData data) {
        StringBuilder sb = new StringBuilder();
        sb.append("Personality: ").append(data.getPersonalityStyle());
        sb.append(" | Nights together: ").append(data.getNightsSurvivedTogether());
        sb.append(" | Wins: ").append(data.getSharedWinsCount());
        sb.append(" | Biomes (").append(data.getVisitedBiomes().size()).append("): ")
            .append(data.getVisitedBiomes().isEmpty() ? "none yet" : String.join(", ",
                data.getVisitedBiomes().subList(Math.max(0, data.getVisitedBiomes().size() - 5), data.getVisitedBiomes().size())));
        if (!data.getFavouriteLocations().isEmpty()) {
            sb.append(" | Fav spots: ").append(String.join(", ", data.getFavouriteLocations().keySet()));
        }
        if (!data.getPromises().isEmpty()) {
            sb.append(" | Promises: ").append(String.join("; ", data.getPromises()));
        }
        if (!data.getRecentMistakes().isEmpty()) {
            sb.append(" | Lessons: ").append(data.getRecentMistakes().get(data.getRecentMistakes().size() - 1));
        }
        return sb.toString();
    }

    /** Formats a scenic landmark key if the player is standing in an interesting high mountain / meadow / village area. */
    public static String detectScenicSpotName(ServerLevel sl, BlockPos pos, String biomeId) {
        String lower = biomeId == null ? "" : biomeId.toLowerCase(Locale.ROOT);
        if (pos.getY() >= 112 && (lower.contains("mountain") || lower.contains("peak") || lower.contains("hill") || lower.contains("stony"))) {
            return "scenic_peak";
        }
        if (lower.contains("cherry_grove")) return "cherry_grove";
        if (lower.contains("meadow") || lower.contains("flower_forest")) return "flower_meadow";
        if (lower.contains("lush_caves")) return "lush_cave";
        return null;
    }

    /** Used by C2SZainChatPacket to gently remember promises when player asks to do something later. */
    public static boolean tryCapturePromiseFromChat(ZainSavedData data, String message) {
        if (message == null || message.isBlank()) return false;
        String lower = message.trim().toLowerCase(Locale.ROOT);
        if (lower.contains("promise") || lower.contains("remind me") || lower.contains("yaad rakhna")
            || lower.contains("baad mein") || lower.contains("later we") || lower.contains("let's build")
            || lower.contains("tomorrow we") || lower.contains("kal hum")) {
            String trimmed = message.trim();
            if (trimmed.length() > 72) trimmed = trimmed.substring(0, 72) + "...";
            data.addPromise(trimmed);
            return true;
        }
        return false;
    }
}
