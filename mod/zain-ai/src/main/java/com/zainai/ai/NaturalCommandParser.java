package com.zainai.ai;

import com.zainai.entity.ZainState;

/**
 * Local bilingual (English + Roman Urdu + Urdu script) survival intent parser.
 * Uses strict command matching so casual conversation does not accidentally trigger actions.
 */
public final class NaturalCommandParser {
    public record ParsedIntent(ZainState mode, String parameter, String reply) {}

    private NaturalCommandParser() {}

    public static ParsedIntent parse(String message) {
        return parse(message, false);
    }

    /**
     * Parses explicit player commands. When {@code requireStrictImperative} is true
     * (used alongside live Gemini text replies), only strong imperative phrases match.
     */
    public static ParsedIntent parse(String message, boolean requireStrictImperative) {
        if (message == null || message.isBlank()) return null;
        String m = message.toLowerCase().trim();

        // Backpack / Gear GUI
        if (containsAny(m, "open backpack", "open bag", "bag kholo", "show inventory", "saman dikhao", "بیگ کھولو")
            || (!requireStrictImperative && containsAny(m, "backpack", "inventory", "بیگ"))) {
            return new ParsedIntent(null, "OPEN_BACKPACK", "Backpack khol raha hoon!");
        }
        // Remember fact
        if (m.startsWith("remember ") || m.startsWith("yaad rakhna ") || m.startsWith("yaad rakho ")) {
            String fact = message.replaceFirst("(?i)^(remember|yaad rakhna|yaad rakho)\\s+", "").trim();
            return new ParsedIntent(null, "REMEMBER:" + fact, "Theek hai, yaad rakh liya: " + fact);
        }
        // Explicit emote triggers
        if (containsAny(m, "wave ", "say hi", "hello zain", "salaam", "salam", "assalam")) {
            if (!requireStrictImperative) {
                return new ParsedIntent(null, "EMOTE:WAVE", "Assalam-o-Alaikum dost!");
            }
        }
        // Smelt / Furnace
        if (containsAny(m, "smelt ", "use furnace", "pighlao", "garam karo", "cook food", "cook meat", "بھٹی")
            || (!requireStrictImperative && (m.equals("smelt") || m.contains("furnace")))) {
            return new ParsedIntent(ZainState.CRAFT, "smelt", "Paas wale furnace mein smelt karne ja raha hoon!");
        }
        // Stay / Stop (strict requires short command or explicit phrase)
        if (m.equals("stay") || m.equals("stop") || m.equals("ruko") || m.equals("ruk jao")
            || containsAny(m, "stay here", "wait here", "yahan ruko", "hold position", "رکو", "یہاں رکو")) {
            return new ParsedIntent(ZainState.STAY, "", "Theek hai, yahin ruka hoon!");
        }
        // Return / Recall
        if (m.equals("return") || m.equals("recall") || m.equals("come") || m.equals("aao")
            || containsAny(m, "come back", "come here", "wapas aao", "idhar aao", "واپس آؤ", "آ جاؤ")) {
            return new ParsedIntent(ZainState.RETURN_TO_PLAYER, "", "Main wapas aa raha hoon!");
        }
        // Follow
        if (m.equals("follow")
            || containsAny(m, "follow me", "come with me", "mere saath chalo", "peeche aao", "ساتھ چلو")) {
            return new ParsedIntent(ZainState.FOLLOW, "", "Right behind you dost!");
        }
        // Explore
        if (m.equals("explore") || m.equals("scout")
            || containsAny(m, "go explore", "find village", "find cave", "explore karo", "dhoondo", "تلاش کرو")) {
            return new ParsedIntent(ZainState.EXPLORE, "", "Aas paas caves aur villages scout karne ja raha hoon!");
        }
        // Mine (includes tunnel mode)
        boolean hasMineVerb = containsAny(m, "mine ", "dig ", "chop ", "gather ", "collect ", "todo", "kaato", "nikalo", "کان کنی");
        boolean isBareMine = m.equals("mine") || m.equals("tunnel") || m.equals("surang");
        if (hasMineVerb || isBareMine || (!requireStrictImperative && containsAny(m, "tunnel", "surang"))) {
            String target = "ore";
            if (containsAny(m, "tunnel", "surang")) target = "tunnel";
            else if (containsAny(m, "wood", "tree", "log", "lakri", "لکڑی")) target = "wood";
            else if (containsAny(m, "iron", "loha", "لوہا")) target = "iron";
            else if (containsAny(m, "coal", "کوئلہ")) target = "coal";
            else if (containsAny(m, "diamond", "heera", "ہیرا")) target = "diamond";
            else if (containsAny(m, "stone", "cobble", "pathar", "پتھر")) target = "stone";
            return new ParsedIntent(ZainState.MINE, target, "Chalo " + target + " mine karte hain!");
        }
        // Farm
        if (m.equals("farm") || m.equals("harvest")
            || containsAny(m, "go farm", "harvest wheat", "harvest crop", "kheti karo", "کھیتی")) {
            return new ParsedIntent(ZainState.FARM, "", "Crops check karne ja raha hoon!");
        }
        // Craft
        boolean hasCraftVerb = containsAny(m, "craft ", "make a ", "make me ", "make torch", "make pick", "make sword",
            "make shield", "make bread", "make bed", "make boat", "make armor", "make bow", "make arrow", "banao", "کرافٹ");
        if (hasCraftVerb || (!requireStrictImperative && m.equals("craft"))) {
            // Avoid catching "ghar banao" / "house banao" as crafting
            if (!containsAny(m, "house", "shelter", "cottage", "tower", "ghar", "گھر")) {
                String item = "torch";
                if (containsAny(m, "pick")) item = "pickaxe";
                else if (containsAny(m, "sword")) item = "sword";
                else if (containsAny(m, "shield")) item = "shield";
                else if (containsAny(m, "bread")) item = "bread";
                else if (containsAny(m, "table")) item = "table";
                else if (containsAny(m, "chest")) item = "chest";
                else if (containsAny(m, "furnace")) item = "furnace";
                else if (containsAny(m, "plank")) item = "planks";
                else if (containsAny(m, "bed")) item = "bed";
                else if (containsAny(m, "door")) item = "door";
                else if (containsAny(m, "boat")) item = "boat";
                else if (containsAny(m, "bucket")) item = "bucket";
                else if (containsAny(m, "flint", "lighter")) item = "flint";
                else if (containsAny(m, "arrow")) item = "arrow";
                else if (containsAny(m, "bow")) item = "bow";
                else if (containsAny(m, "helmet", "cap")) item = "helmet";
                else if (containsAny(m, "legging", "pants")) item = "leggings";
                else if (containsAny(m, "boot")) item = "boots";
                else if (containsAny(m, "chestplate", "armor", "armour")) item = "chestplate";
                return new ParsedIntent(ZainState.CRAFT, item, "Backpack check karke " + item + " craft karta hoon!");
            }
        }
        // Build — requires explicit build verb + structure word (or "ghar banao")
        boolean hasBuildVerb = containsAny(m, "build ", "construct ", "ghar banao", "house banao", "shelter banao",
            "cottage banao", "tower banao", "تعمیر");
        if (hasBuildVerb || (!requireStrictImperative && m.equals("build"))) {
            String struct = "cottage";
            if (containsAny(m, "shelter", "night")) struct = "shelter";
            else if (containsAny(m, "tower", "watch")) struct = "watchtower";
            return new ParsedIntent(ZainState.BUILD, struct, struct + " ka plan aur preview tayar kar raha hoon!");
        }

        return null;
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String n : needles) {
            if (haystack.contains(n)) return true;
        }
        return false;
    }
}

