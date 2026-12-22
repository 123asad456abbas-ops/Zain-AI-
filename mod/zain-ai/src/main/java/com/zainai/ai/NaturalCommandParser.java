package com.zainai.ai;

import com.zainai.entity.ZainState;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Local bilingual (English + Roman Urdu + Urdu script) survival intent parser.
 * Supports natural commands with optional quantities (e.g., "collect 20 oak logs",
 * "give me 5 iron", "attack that zombie", "protect me", "come back home").
 */
public final class NaturalCommandParser {
    private static final Pattern NUMBER_PATTERN = Pattern.compile("\\b(\\d{1,3})\\b");

    public record ParsedIntent(ZainState mode, String parameter, int count, String reply) {}

    private NaturalCommandParser() {}

    public static ParsedIntent parse(String message) {
        return parse(message, false);
    }

    /**
     * Parses explicit player commands. When {@code requireStrictImperative} is true
     * (used alongside live Gemini replies and normal chat), only clear command phrases match.
     */
    public static ParsedIntent parse(String message, boolean requireStrictImperative) {
        if (message == null || message.isBlank()) return null;
        String m = message.toLowerCase().trim();
        int qty = extractQuantity(m, 0);

        // Open Inventory / Backpack GUI
        if (containsAny(m, "open backpack", "open bag", "open inventory", "open inv", "check inventory",
                "bag kholo", "inv kholo", "inv dikhao", "inventory dikhao", "show inventory", "saman dikhao", "بیگ کھولو")
            || (!requireStrictImperative && containsAny(m, "backpack", "inventory", "بیگ"))) {
            return new ParsedIntent(null, "OPEN_BACKPACK", 0, "Mera inventory khol raha hoon!");
        }

        // Remember fact
        if (m.startsWith("remember ") || m.startsWith("yaad rakhna ") || m.startsWith("yaad rakho ")) {
            String fact = message.replaceFirst("(?i)^(remember|yaad rakhna|yaad rakho)\\s+", "").trim();
            return new ParsedIntent(null, "REMEMBER:" + fact, 0, "Theek hai, yaad rakh liya: " + fact);
        }

        // Equip armor, shield, weapons, and best tools (from backpack or nearby chests)
        if (containsAny(m, "wear armor", "wear armour", "put on armor", "put on armour", "equip armor", "equip armour",
                "equip gear", "equip tools", "get tools", "armor pehno", "armour pehno", "gear pehno",
                "tools lao", "tools pehno", "weapon pehno", "shield pehno", "آرمر پہنو")) {
            return new ParsedIntent(null, "EQUIP_GEAR", 0, "Best armor, shield aur tools check kar ke pehn raha hoon!");
        }

        // Deposit / store surplus items into nearby chest/barrel
        if (containsAny(m, "deposit ", "store items", "store extra", "store surplus", "put in chest", "put in barrel",
                "chest mein rakh", "chest me rakh", "chest mein saman", "chest me saman", "saman rakh do",
                "extra saman rakh", "save items in chest", "چیسٹ میں رکھو")) {
            return new ParsedIntent(null, "DEPOSIT_CHEST", 0, "Extra saman paas wale chest mein rakhne ja raha hoon!");
        }

        // Fetch specific item from nearby chest / base storage
        boolean mentionsContainer = containsAny(m, "chest", "barrel", "base", "storage", "box", "shulker", "چیسٹ");
        boolean wantsFetch = containsAny(m, "from ", "se ", "bring ", "fetch ", "get ", "lao", "la do", "lado", "nikaal", "nikal", "give ", "لادو");
        if (mentionsContainer && wantsFetch && containsItemKeyword(m) && !containsAny(m, "craft", "build")) {
            String item = extractItemQuery(m);
            int fetchCount = qty > 0 ? Math.min(64, qty) : 8;
            if (!item.isEmpty()) {
                return new ParsedIntent(null, "FETCH_CHEST:" + item, fetchCount,
                    "Chest se " + fetchCount + "x " + item.replace('_', ' ') + " la raha hoon!");
            }
        }

        // Gather-and-deliver command (e.g., "bring me 20 oak logs", "collect 10 iron for me")
        boolean isDeliverCommand = containsAny(m, "bring me", "collect for me", "gather for me", "fetch me", "la do", "le aao");
        if (isDeliverCommand && containsItemKeyword(m) && !mentionsContainer) {
            String item = extractItemQuery(m);
            int delivCount = qty > 0 ? Math.min(64, qty) : 16;
            if (!item.isEmpty()) {
                return new ParsedIntent(null, "DELIVER:" + item, delivCount,
                    "Bag check kar ke baaki " + item.replace('_', ' ') + " collect kar ke la raha hoon!");
            }
        }

        // Behaviour mode switches
        if (containsAny(m, "companion mode", "buddy mode")) {
            return new ParsedIntent(null, "MODE:COMPANION", 0, "Companion mode ON — main tumhare saath rahunga.");
        }
        if (containsAny(m, "autonomous mode", "survival mode")) {
            return new ParsedIntent(null, "MODE:AUTONOMOUS", 0, "Autonomous survival mode ON!");
        }
        if (containsAny(m, "team mode", "adventure mode", "team adventure")) {
            return new ParsedIntent(null, "MODE:TEAM_ADVENTURE", 0, "Team Adventure mode ON!");
        }

        // Pause / Cancel / Permission shortcuts
        if (m.equals("pause") || m.equals("cancel task")) {
            return new ParsedIntent(null, "PAUSE", 0, "Active task rok diya dost!");
        }
        if (m.equals("approve") || m.equals("yes proceed") || m.equals("go ahead")) {
            return new ParsedIntent(null, "APPROVE", 0, "Approved! Start kar raha hoon.");
        }
        if (m.equals("deny") || m.equals("cancel plan")) {
            return new ParsedIntent(null, "DENY", 0, "Cancelled!");
        }

        // Give / drop / throw requested item from Zain's REAL backpack (physically drops toward player!)
        boolean isGiveCommand = containsAny(m, "give me", "give ", "hand me", "drop me", "drop ", "throw me", "throw ",
            "toss me", "toss ", "pass me", "share ", "mujhe ", "muje ", "de do", "dedo", "idhar do",
            "fenk", "phenk", "pheko", "drop kar", "zameen par", "zameen pe", "مجھے دو");
        boolean hasUrduGive = (m.matches(".*\\b(do|dedo|de do|chahiye|chaie|fenko|phenko|pheko)\\b.*") || m.contains("مجھے")) && containsItemKeyword(m);
        if (isGiveCommand && containsItemKeyword(m) || (!requireStrictImperative && hasUrduGive)) {
            String item = extractItemQuery(m);
            int giveCount = qty > 0 ? Math.min(64, qty) : 4;
            // Avoid catching "craft ... do" or "ghar banao"
            if (!item.isEmpty() && !containsAny(m, "craft", "build", "mine", "collect", "gather")) {
                return new ParsedIntent(null, "GIVE:" + item, giveCount, "Check kar ke " + item + " drop kar raha hoon!");
            }
        }

        // Set home / return home
        if (containsAny(m, "set home", "save home", "remember home", "yahan ghar set", "home set karo")) {
            return new ParsedIntent(null, "SET_HOME", 0, "Is jagah ko apna ghar (home) save kar liya!");
        }
        if (containsAny(m, "come back home", "go home", "return home", "head home", "ghar wapas", "ghar chalo", "گھر چلو")) {
            return new ParsedIntent(null, "GO_HOME", 0, "Chalo ghar wapas chalte hain!");
        }

        // Protect / Guard player
        if (containsAny(m, "protect me", "guard me", "defend me", "save me", "cover me", "meri hifazat", "bachao", "مجھے بچاؤ")) {
            return new ParsedIntent(null, "PROTECT", 0, "Main tumhari hifazat kar raha hoon, mere peeche raho!");
        }

        // Attack specific mob
        if (containsAny(m, "attack ", "kill ", "fight ", "hit ", "destroy ", "ko maro", "maro usay", "مارو")) {
            String mob = extractMobTarget(m);
            if (!mob.isEmpty()) {
                return new ParsedIntent(null, "ATTACK:" + mob, 0, "Abhi " + mob + " ko sambhalta hoon!");
            }
        }

        // Explicit emote triggers
        if (containsAny(m, "wave ", "say hi", "hello zain", "salaam", "salam", "assalam")) {
            if (!requireStrictImperative) {
                return new ParsedIntent(null, "EMOTE:WAVE", 0, "Assalam-o-Alaikum dost!");
            }
        }

        // Smelt / Furnace
        if (containsAny(m, "smelt ", "use furnace", "pighlao", "garam karo", "cook food", "cook meat", "بھٹی")
            || (!requireStrictImperative && (m.equals("smelt") || m.contains("furnace")))) {
            return new ParsedIntent(ZainState.CRAFT, "smelt", 0, "Paas wale furnace mein smelt karne ja raha hoon!");
        }

        // Stay / Stop
        if (m.equals("stay") || m.equals("stop") || m.equals("ruko") || m.equals("ruk jao")
            || containsAny(m, "stay here", "wait here", "stop here", "yahan ruko", "hold position", "رکو", "یہاں رکو")) {
            return new ParsedIntent(ZainState.STAY, "", 0, "Theek hai, yahin ruka hoon!");
        }

        // Return / Recall
        if (m.equals("return") || m.equals("recall") || m.equals("come") || m.equals("aao")
            || containsAny(m, "come back", "come here", "wapas aao", "idhar aao", "واپس آؤ", "آ جاؤ")) {
            return new ParsedIntent(ZainState.RETURN_TO_PLAYER, "", 0, "Main wapas aa raha hoon!");
        }

        // Follow
        if (m.equals("follow")
            || containsAny(m, "follow me", "come with me", "walk with me", "mere saath chalo", "mere sath", "peeche aao", "ساتھ چلو")) {
            return new ParsedIntent(ZainState.FOLLOW, "", 0, "Right behind you dost!");
        }

        // Explore
        if (m.equals("explore") || m.equals("scout")
            || containsAny(m, "explore this area", "go explore", "explore around", "find village", "find cave", "explore karo", "dhoondo", "تلاش کرو")) {
            return new ParsedIntent(ZainState.EXPLORE, "", 0, "Aas paas ka area scout karne ja raha hoon!");
        }

        // Mine / Collect / Find (supports exact quantities like "collect 20 oak logs" & "find iron")
        boolean hasMineVerb = containsAny(m, "mine ", "dig ", "chop ", "gather ", "collect ", "find ", "get ",
            "bring ", "fetch ", "todo", "kaato", "nikalo", "lao", "کان کنی");
        boolean isBareMine = m.equals("mine") || m.equals("tunnel") || m.equals("surang");
        if (hasMineVerb || isBareMine || (!requireStrictImperative && containsAny(m, "tunnel", "surang"))) {
            String target = extractMineTarget(m);
            if (target != null) {
                int targetQty = qty > 0 ? Math.min(64, qty) : 0;
                String reply = targetQty > 0
                    ? targetQty + "x " + target + " collect karne ja raha hoon!"
                    : "Chalo " + target + " dhoond kar mine karte hain!";
                return new ParsedIntent(ZainState.MINE, target, targetQty, reply);
            }
        }

        // Farm
        if (m.equals("farm") || m.equals("harvest")
            || containsAny(m, "go farm", "harvest wheat", "harvest crop", "kheti karo", "کھیتی")) {
            return new ParsedIntent(ZainState.FARM, "", 0, "Crops check karne ja raha hoon!");
        }

        // Craft
        boolean hasCraftVerb = containsAny(m, "craft ", "make a ", "make an ", "make me ", "make torch", "make pick",
            "make sword", "make shield", "make bread", "make bed", "make boat", "make armor", "make bow", "make arrow",
            "make crafting table", "make furnace", "make chest", "banao", "کرافٹ");
        if (hasCraftVerb || (!requireStrictImperative && m.equals("craft"))) {
            if (!containsAny(m, "house", "shelter", "cottage", "tower", "ghar", "گھر")) {
                String item = extractCraftItem(m);
                return new ParsedIntent(ZainState.CRAFT, item, 0, "Backpack check karke " + item + " craft karta hoon!");
            }
        }

        // Build
        boolean hasBuildVerb = containsAny(m, "build ", "construct ", "ghar banao", "house banao", "shelter banao",
            "cottage banao", "tower banao", "bridge banao", "castle banao", "portal banao", "small house", "تعمیر");
        if (hasBuildVerb || (!requireStrictImperative && m.equals("build"))) {
            String struct = "cottage";
            if (containsAny(m, "shelter", "night")) struct = "shelter";
            else if (containsAny(m, "bridge", "pul")) struct = "bridge";
            else if (containsAny(m, "portal", "nether")) struct = "portal";
            else if (containsAny(m, "castle", "keep", "qila")) struct = "castle";
            else if (containsAny(m, "wall", "deewar")) struct = "wall";
            else if (containsAny(m, "dock", "harbour", "harbor")) struct = "dock";
            else if (containsAny(m, "farm", "garden")) struct = "farm";
            else if (containsAny(m, "tower", "watch")) struct = "watchtower";
            return new ParsedIntent(ZainState.BUILD, struct, 0, struct + " ka plan aur preview tayar kar raha hoon!");
        }

        return null;
    }

    private static int extractQuantity(String lower, int defaultVal) {
        Matcher matcher = NUMBER_PATTERN.matcher(lower);
        if (matcher.find()) {
            try {
                return Integer.parseInt(matcher.group(1));
            } catch (NumberFormatException ignored) {}
        }
        return defaultVal;
    }

    private static String extractMineTarget(String m) {
        if (containsAny(m, "tunnel", "surang")) return "tunnel";
        if (containsAny(m, "dark oak", "jungle log", "acacia log", "mangrove log", "cherry log")) return "wood";
        if (containsAny(m, "oak log", "oak wood")) return "oak_log";
        if (containsAny(m, "spruce log", "spruce wood")) return "spruce_log";
        if (containsAny(m, "birch log", "birch wood")) return "birch_log";
        if (containsAny(m, "wood", "tree", "log", "lakri", "لکڑی")) return "wood";
        if (containsAny(m, "iron", "loha", "لوہا")) return "iron";
        if (containsAny(m, "coal", "کوئلہ")) return "coal";
        if (containsAny(m, "diamond", "heera", "ہیرا")) return "diamond";
        if (containsAny(m, "gold", "sona", "سونا")) return "gold";
        if (containsAny(m, "copper")) return "copper";
        if (containsAny(m, "stone", "cobble", "pathar", "پتھر")) return "stone";
        if (containsAny(m, "ore", "mine", "dig", "tunnel")) return "ore";
        return null;
    }

    private static String extractCraftItem(String m) {
        if (containsAny(m, "crafting table", "workbench", "table", "bench")) return "table";
        if (containsAny(m, "pick")) return "pickaxe";
        if (containsAny(m, "shovel", "spade")) return "shovel";
        if (containsAny(m, "hoe")) return "hoe";
        if (containsAny(m, "axe")) return "axe";
        if (containsAny(m, "sword")) return "sword";
        if (containsAny(m, "shield")) return "shield";
        if (containsAny(m, "bread")) return "bread";
        if (containsAny(m, "chest")) return "chest";
        if (containsAny(m, "furnace")) return "furnace";
        if (containsAny(m, "plank")) return "planks";
        if (containsAny(m, "bed")) return "bed";
        if (containsAny(m, "door")) return "door";
        if (containsAny(m, "boat")) return "boat";
        if (containsAny(m, "bucket")) return "bucket";
        if (containsAny(m, "flint", "lighter")) return "flint";
        if (containsAny(m, "arrow")) return "arrow";
        if (containsAny(m, "bow")) return "bow";
        if (containsAny(m, "helmet", "cap")) return "helmet";
        if (containsAny(m, "legging", "pants")) return "leggings";
        if (containsAny(m, "boot")) return "boots";
        if (containsAny(m, "chestplate", "armor", "armour")) return "chestplate";
        if (containsAny(m, "stick")) return "stick";
        return "torch";
    }

    private static boolean containsItemKeyword(String m) {
        return !extractItemQuery(m).isEmpty();
    }

    private static String extractItemQuery(String m) {
        String[] known = {
            "oak log", "spruce log", "birch log", "wood", "log", "lakri", "planks", "plank",
            "cobblestone", "cobble", "stone", "pathar", "iron", "loha", "gold", "sona", "diamond", "heera",
            "emerald", "copper", "coal", "charcoal", "torch", "bread", "food", "roti", "khana",
            "beef", "porkchop", "chicken", "mutton", "cooked", "raw", "carrot", "potato", "apple",
            "stick", "arrow", "sword", "pickaxe", "pick", "shovel", "spade", "hoe", "axe",
            "shield", "bow", "armor", "armour", "helmet", "chestplate", "leggings", "boots",
            "tools", "tool", "wheat", "seed", "seeds", "wool", "chest", "furnace",
            "crafting table", "table", "bed", "door", "boat", "bucket", "glass", "string", "feather", "flint"
        };
        for (String k : known) {
            if (m.contains(k)) return k.replace(' ', '_');
        }
        return "";
    }

    private static String extractMobTarget(String m) {
        String[] mobs = {
            "zombie", "skeleton", "creeper", "spider", "enderman", "witch", "pillager",
            "slime", "drowned", "husk", "stray", "blaze", "phantom", "mob", "enemy", "that"
        };
        for (String mob : mobs) {
            if (m.contains(mob)) return mob;
        }
        return "mob";
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String n : needles) {
            if (haystack.contains(n)) return true;
        }
        return false;
    }
}


