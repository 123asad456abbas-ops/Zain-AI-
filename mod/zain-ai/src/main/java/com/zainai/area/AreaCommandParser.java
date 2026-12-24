package com.zainai.area;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Interprets natural-language English and Roman Urdu Builder Wand commands
 * into validated AreaTask specifications, task control actions, or Saved Area preset commands.
 * Preserves original casing of saved area names and handles "Zain, ..." prefixes cleanly.
 */
public final class AreaCommandParser {
    public enum ControlAction {
        NONE,
        CONFIRM,
        ALLOW_PROTECTED,
        CANCEL,
        PAUSE,
        RESUME,
        STOP,
        RESET_SELECTION,
        SAVE_AREA,
        LIST_AREAS,
        SELECT_AREA,
        SHOW_AREA_COORDS,
        HIGHLIGHT_AREA,
        RENAME_AREA,
        DELETE_AREA,
        UPDATE_AREA,
        PROTECT_AREA,
        UNPROTECT_AREA,
        APPROVE_AREA,
        UNDO_LAST,
        QUEUE_LIST,
        QUEUE_CLEAR,
        EXPAND_SEL,
        SHRINK_SEL,
        SHIFT_SEL,
        COPY_AREA,
        PASTE_AREA,
        ROTATE_CLIPBOARD,
        MIRROR_CLIPBOARD,
        EXPORT_AREAS,
        IMPORT_AREAS
    }

    public record ParsedAreaCommand(
        ControlAction control,
        AreaTaskType taskType,
        Integer targetY,
        Integer depth,
        String targetBlockId,
        String filterBlockId,
        String presetName,
        String newPresetName,
        boolean explicitApproved,
        String direction,
        Integer amount
    ) {
        public ParsedAreaCommand(
            ControlAction control,
            AreaTaskType taskType,
            Integer targetY,
            Integer depth,
            String targetBlockId,
            String filterBlockId
        ) {
            this(control, taskType, targetY, depth, targetBlockId, filterBlockId, "", "", false, "", null);
        }

        public ParsedAreaCommand(
            ControlAction control,
            AreaTaskType taskType,
            Integer targetY,
            Integer depth,
            String targetBlockId,
            String filterBlockId,
            String presetName,
            String newPresetName,
            boolean explicitApproved
        ) {
            this(control, taskType, targetY, depth, targetBlockId, filterBlockId, presetName, newPresetName, explicitApproved, "", null);
        }

        public boolean isControl() {
            return control != ControlAction.NONE;
        }

        public boolean hasPresetTarget() {
            return presetName != null && !presetName.isBlank();
        }
    }

    private static final Pattern LEAD_ZAIN_PATTERN = Pattern.compile("^(?i:zain)[,:\\s]+");
    private static final Pattern TRAIL_PUNCT_PATTERN = Pattern.compile("[!?.,]+$");

    // Preset management patterns (case-insensitive, capturing original-cased names)
    private static final Pattern SAVE_PATTERN = Pattern.compile(
        "^(?i:save)\\s+(?i:this\\s+)?(?i:(?:area|selection|region))?\\s*(?i:as|named|name)\\s+(.+)$");
    private static final Pattern SAVE_URDU_PATTERN = Pattern.compile(
        "^(?i:(?:is|ye)\\s+(?:area|region|selection)\\s+ko)\\s+(.+?)\\s+(?i:ke\\s+naam\\s+se\\s+)?(?i:save\\s+karo|save\\s+kar\\s+do)$");
    private static final Pattern LIST_PATTERN = Pattern.compile(
        "^(?i:(?:show|list|view|get)\\s+(?:me\\s+)?(?:my\\s+|all\\s+)?saved\\s+(?:areas|regions|presets|selections)|my\\s+saved\\s+(?:areas|presets)|saved\\s+(?:areas|presets)(?:\\s+dikhao|\\s+list)?)$");
    private static final Pattern SELECT_PATTERN = Pattern.compile(
        "^(?i:(?:select|load|switch\\s+to|use)(?:\\s+(?:saved\\s+)?(?:area|preset|region))?)\\s+(.+)$");
    private static final Pattern COORDS_PATTERN = Pattern.compile(
        "^(?i:(?:show|get|what\\s+are)(?:\\s+the)?\\s+)(.+?)\\s+(?i:(?:coordinates|coords|bounds|position|positions|size))$");
    private static final Pattern COORDS_OF_PATTERN = Pattern.compile(
        "^(?i:(?:coordinates|coords|bounds)\\s+(?:of|for)\\s+)(.+)$");
    private static final Pattern HIGHLIGHT_PATTERN = Pattern.compile(
        "^(?i:(?:highlight|outline|show\\s+outline\\s+(?:of|for)|mark)(?:\\s+(?:area|preset|region))?)\\s+(.+)$");
    private static final Pattern RENAME_PATTERN = Pattern.compile(
        "^(?i:rename)(?:\\s+(?:area|preset|region))?\\s+(.+?)\\s+(?i:to|as)\\s+(.+)$");
    private static final Pattern DELETE_PATTERN = Pattern.compile(
        "^(?i:(?:delete|remove)(?:\\s+(?:saved\\s+)?(?:area|preset|region))?)\\s+(.+)$");
    private static final Pattern UPDATE_PATTERN = Pattern.compile(
        "^(?i:(?:update|overwrite)(?:\\s+(?:saved\\s+)?(?:area|preset|region))?)\\s+(.+?)(?:\\s+(?i:(?:selection|coords|coordinates|bounds)))?$");
    private static final Pattern UNPROTECT_PATTERN = Pattern.compile(
        "^(?i:(?:unprotect|unlock)(?:\\s+(?:saved\\s+)?(?:area|preset|region))?)\\s+(.+)$");
    private static final Pattern PROTECT_PATTERN = Pattern.compile(
        "^(?i:(?:protect|lock)(?:\\s+(?:saved\\s+)?(?:area|preset|region))?)\\s+(.+)$");
    private static final Pattern APPROVE_PATTERN = Pattern.compile(
        "^(?i:(?:approve)(?:\\s+(?:clearing|clear|area|preset|region))?)\\s+(.+)$");

    // Named-area task execution patterns (preserve original name casing)
    private static final Pattern NAMED_LEVEL_PATTERN = Pattern.compile(
        "^(?i:level)\\s+(.+?)\\s+(?i:to\\s+y(?:\\s*level|\\s*coord|\\s*=)?\\s*)(-?\\d{1,3})$");
    private static final Pattern NAMED_FLATTEN_PATTERN = Pattern.compile(
        "^(?i:(?:flatten|equalize))\\s+(.+)$");
    private static final Pattern NAMED_FILL_PATTERN = Pattern.compile(
        "^(?i:fill)\\s+(.+?)\\s+(?i:with|using|of)\\s+([a-zA-Z0-9_ ]+)$");
    private static final Pattern NAMED_DIG_DEPTH_PATTERN = Pattern.compile(
        "^(?i:(?:dig|excavate|mine))\\s+(.+?)\\s+(\\d{1,2})\\s*(?i:(?:blocks?|b)?\\s*deep)$");
    private static final Pattern NAMED_DIG_PATTERN = Pattern.compile(
        "^(?i:(?:dig|excavate))\\s+(.+)$");
    private static final Pattern NAMED_CLEAR_PATTERN = Pattern.compile(
        "^(?i:clear)\\s+(?:(?i:the)\\s+)?((?i:approved)\\s+)?(.+)$");
    private static final Pattern NAMED_WALL_PATTERN = Pattern.compile(
        "^(?i:(?:build|make|create))\\s+(?:(?i:a)\\s+)?(?i:wall)(?:\\s+(?i:with|of|using)\\s+([a-zA-Z0-9_ ]+?))?\\s+(?i:inside|in|around|at|on)\\s+(.+?)(?:\\s+(?i:with|of|using)\\s+([a-zA-Z0-9_ ]+))?$");
    private static final Pattern NAMED_FLOOR_PATTERN = Pattern.compile(
        "^(?i:(?:build|make|create|place))\\s+(?:(?i:a)\\s+)?(?i:floor)(?:\\s+(?i:with|of|using)\\s+([a-zA-Z0-9_ ]+?))?\\s+(?i:inside|in|at|on)\\s+(.+?)(?:\\s+(?i:with|of|using)\\s+([a-zA-Z0-9_ ]+))?$");
    private static final Pattern NAMED_PATH_PATTERN = Pattern.compile(
        "^(?i:(?:build|make|create))\\s+(?:(?i:a)\\s+)?(?i:path)(?:\\s+(?i:with|of|using)\\s+([a-zA-Z0-9_ ]+?))?\\s+(?i:inside|in|along|at|on)\\s+(.+?)(?:\\s+(?i:with|of|using)\\s+([a-zA-Z0-9_ ]+))?$");
    private static final Pattern NAMED_FOUNDATION_PATTERN = Pattern.compile(
        "^(?i:(?:build|make|create))\\s+(?:(?i:a)\\s+)?(?i:foundation)(?:\\s+(?i:with|of|using)\\s+([a-zA-Z0-9_ ]+?))?\\s+(?i:inside|in|at|on)\\s+(.+?)(?:\\s+(?i:with|of|using)\\s+([a-zA-Z0-9_ ]+))?$");
    private static final Pattern NAMED_PREPARE_PATTERN = Pattern.compile(
        "^(?i:(?:prepare\\s+ground|prep\\s+ground|ready\\s+ground))\\s+(?i:in|for|at)\\s+(.+)$");
    private static final Pattern NAMED_FILL_HOLES_PATTERN = Pattern.compile(
        "^(?i:fill\\s+holes)\\s+(?i:in|inside|at)\\s+(.+?)(?:\\s+(?i:with|using)\\s+([a-zA-Z0-9_ ]+))?$");
    private static final Pattern NAMED_VEG_PATTERN = Pattern.compile(
        "^(?i:(?:remove|clear)\\s+(?:all\\s+)?(?:grass(?:\\s+and\\s+vegetation)?|vegetation|weeds|plants))\\s+(?i:in|inside|from|at)\\s+(.+)$");
    private static final Pattern NAMED_REPLACE_PATTERN = Pattern.compile(
        "^(?i:replace)\\s+(?:(?i:only)\\s+)?([a-zA-Z0-9_ ]+?)\\s+(?i:with|by|to)\\s+([a-zA-Z0-9_ ]+?)\\s+(?i:in|inside|across)\\s+(.+)$");
    private static final Pattern NAMED_HOLLOW_PATTERN = Pattern.compile(
        "^(?i:(?:build|make|create))\\s+(?:(?i:a)\\s+)?(?i:hollow(?:\\s+box)?)(?:\\s+(?i:with|of|using)\\s+([a-zA-Z0-9_ ]+?))?\\s+(?i:inside|in|around|at|on)\\s+(.+?)(?:\\s+(?i:with|of|using)\\s+([a-zA-Z0-9_ ]+))?$");
    private static final Pattern NAMED_CYLINDER_PATTERN = Pattern.compile(
        "^(?i:(?:build|make|create))\\s+(?:(?i:a)\\s+)?(?i:cylinder|tower)(?:\\s+(?i:with|of|using)\\s+([a-zA-Z0-9_ ]+?))?\\s+(?i:inside|in|at|on)\\s+(.+?)(?:\\s+(?i:with|of|using)\\s+([a-zA-Z0-9_ ]+))?$");
    private static final Pattern NAMED_ROOF_PATTERN = Pattern.compile(
        "^(?i:(?:build|make|create))\\s+(?:(?i:a)\\s+)?(?i:roof)(?:\\s+(?i:with|of|using)\\s+([a-zA-Z0-9_ ]+?))?\\s+(?i:inside|in|on|over|at)\\s+(.+?)(?:\\s+(?i:with|of|using)\\s+([a-zA-Z0-9_ ]+))?$");

    // Roman Urdu saved-area management & named-task patterns
    private static final Pattern LIST_URDU_PATTERN = Pattern.compile(
        "^(?i:(?:mere|sab|saare|sare)?\\s*saved\\s+(?:areas|presets|regions)(?:\\s+dikhao|\\s+batao|\\s+list)?|(?:mere|sab)\\s+areas\\s+(?:dikhao|batao))$");
    private static final Pattern RENAME_URDU_PATTERN = Pattern.compile(
        "^(.+?)\\s+(?i:ka\\s+naam\\s+badal\\s+(?:kar|ke)|ko\\s+rename\\s+(?:kar\\s+ke|kar))\\s+(.+?)\\s+(?i:karo|kar\\s+do|rakho|rakh\\s+do)$");
    private static final Pattern DELETE_URDU_PATTERN = Pattern.compile(
        "^(.+?)\\s+(?i:(?:ko\\s+)?(?:delete|hatao|hata\\s+do|mitao|mita\\s+do)(?:\\s+karo|\\s+kar\\s+do)?)$");
    private static final Pattern UPDATE_URDU_PATTERN = Pattern.compile(
        "^(.+?)\\s+(?i:(?:ko\\s+)?update\\s+(?:karo|kar\\s+do))$");
    private static final Pattern UNPROTECT_URDU_PATTERN = Pattern.compile(
        "^(.+?)\\s+(?i:(?:ko\\s+)?(?:unprotect|unlock)\\s+(?:karo|kar\\s+do))$");
    private static final Pattern PROTECT_URDU_PATTERN = Pattern.compile(
        "^(.+?)\\s+(?i:(?:ko\\s+)?(?:protect|lock)\\s+(?:karo|kar\\s+do))$");
    private static final Pattern SELECT_URDU_PATTERN = Pattern.compile(
        "^(.+?)\\s+(?i:(?:ko\\s+)?(?:select|load)\\s+(?:karo|kar\\s+do))$");
    private static final Pattern COORDS_URDU_PATTERN = Pattern.compile(
        "^(.+?)\\s+(?i:(?:ke|ka)\\s+(?:coords|coordinates|position|size)\\s+(?:batao|dikhao))$");
    private static final Pattern HIGHLIGHT_URDU_PATTERN = Pattern.compile(
        "^(.+?)\\s+(?i:(?:ko\\s+)?(?:highlight|dikhao)\\s+(?:karo|kar\\s+do)?)$");
    private static final Pattern NAMED_URDU_FLATTEN = Pattern.compile(
        "^(.+?)\\s+(?i:(?:ko\\s+)?(?:barabar|samtal|flatten)\\s+(?:karo|kar\\s+do))$");
    private static final Pattern NAMED_URDU_FILL = Pattern.compile(
        "^(.+?)\\s+(?i:ko)\\s+([a-zA-Z0-9_ ]+?)\\s+(?i:se\\s+(?:bharo|bhar\\s+do|fill\\s+karo))$");
    private static final Pattern NAMED_URDU_DIG_DEPTH = Pattern.compile(
        "^(.+?)\\s+(?i:ko\\s+)?(\\d{1,2})\\s*(?i:blocks?|b)?\\s*(?i:gehra|neeche|deep)\\s+(?i:khodo|khod\\s+do)$");
    private static final Pattern NAMED_URDU_DIG = Pattern.compile(
        "^(.+?)\\s+(?i:(?:ko\\s+)?(?:khodo|khod\\s+do|saaf\\s+karo))$");
    private static final Pattern NAMED_URDU_WALL = Pattern.compile(
        "^(.+?)\\s+(?i:mein|me|ke\\s+gird)\\s+(?:([a-zA-Z0-9_ ]+?)\\s+(?i:ki|se)\\s+)?(?i:deewar|wall)\\s+(?i:banao|bana\\s+do)$");
    private static final Pattern NAMED_URDU_FLOOR = Pattern.compile(
        "^(.+?)\\s+(?i:mein|me)\\s+(?:([a-zA-Z0-9_ ]+?)\\s+(?i:ka|se)\\s+)?(?i:farsh|floor)\\s+(?i:banao|bana\\s+do)$");
    private static final Pattern NAMED_URDU_ROOF = Pattern.compile(
        "^(.+?)\\s+(?i:mein|me|par)\\s+(?:([a-zA-Z0-9_ ]+?)\\s+(?i:ki|se)\\s+)?(?i:chhat|roof)\\s+(?i:banao|bana\\s+do)$");

    // Selection manipulation & utility patterns
    private static final Pattern EXPAND_PATTERN = Pattern.compile(
        "^(?i:expand)(?:\\s+(?i:selection|area))?\\s+(up|down|north|south|east|west|all|horiz|horizontal|vert|vertical|sides|u|d|n|s|e|w)(?:\\s+(\\d{1,2}))?$");
    private static final Pattern EXPAND_NUM_PATTERN = Pattern.compile(
        "^(?i:expand)(?:\\s+(?i:selection|area))?\\s+(\\d{1,2})$");
    private static final Pattern SHRINK_PATTERN = Pattern.compile(
        "^(?i:shrink)(?:\\s+(?i:selection|area))?\\s+(up|down|north|south|east|west|all|u|d|n|s|e|w)(?:\\s+(\\d{1,2}))?$");
    private static final Pattern SHRINK_NUM_PATTERN = Pattern.compile(
        "^(?i:shrink)(?:\\s+(?i:selection|area))?\\s+(\\d{1,2})$");
    private static final Pattern SHIFT_PATTERN = Pattern.compile(
        "^(?i:(?:shift|move))(?:\\s+(?i:selection|area))?\\s+(up|down|north|south|east|west|u|d|n|s|e|w)(?:\\s+(\\d{1,2}))?$");
    private static final Pattern MIRROR_PATTERN = Pattern.compile(
        "^(?i:mirror)(?:\\s+(?i:clipboard|copy))?(?:\\s+(x|z))?$");

    // Existing generic task patterns
    private static final Pattern Y_LEVEL_PATTERN = Pattern.compile("\\by(?:\\s*level|\\s*coord|\\s*=)?\\s*(-?\\d{1,3})\\b");
    private static final Pattern DEPTH_PATTERN = Pattern.compile("\\b(\\d{1,2})\\s*(?:blocks?|b)?\\s*(?:deep|gehra)\\b");
    private static final Pattern REPLACE_PATTERN = Pattern.compile("\\breplace\\s+(?:only\\s+)?([a-z0-9_ ]+?)\\s+(?:with|by|to)\\s+([a-z0-9_ ]+?)(?:\\s+(?:in|inside|across|here|this).*)?$");
    private static final Pattern REMOVE_ONLY_PATTERN = Pattern.compile("\\b(?:remove|clear|break|mine)\\s+(?:only\\s+|all\\s+)?(?:the\\s+)?([a-z0-9_ ]+?)(?:\\s+(?:in|inside|from|across|here|this).*)?$");
    private static final Pattern FILL_WITH_PATTERN = Pattern.compile("\\b(?:fill|place|cover|lay|make|build|create)\\b.*?(?:with|of|using)\\s+([a-z0-9_ ]+?)(?:\\s+(?:in|inside|across|here|this|between|along).*)?$");

    private static final Map<String, String> BLOCK_ALIASES = new LinkedHashMap<>();

    static {
        BLOCK_ALIASES.put("cobble", "minecraft:cobblestone");
        BLOCK_ALIASES.put("cobblestone", "minecraft:cobblestone");
        BLOCK_ALIASES.put("pathar", "minecraft:cobblestone");
        BLOCK_ALIASES.put("stone", "minecraft:stone");
        BLOCK_ALIASES.put("smooth stone", "minecraft:smooth_stone");
        BLOCK_ALIASES.put("smooth_stone", "minecraft:smooth_stone");
        BLOCK_ALIASES.put("stone bricks", "minecraft:stone_bricks");
        BLOCK_ALIASES.put("stone brick", "minecraft:stone_bricks");
        BLOCK_ALIASES.put("stone_bricks", "minecraft:stone_bricks");
        BLOCK_ALIASES.put("bricks", "minecraft:bricks");
        BLOCK_ALIASES.put("brick", "minecraft:bricks");
        BLOCK_ALIASES.put("dirt", "minecraft:dirt");
        BLOCK_ALIASES.put("mitti", "minecraft:dirt");
        BLOCK_ALIASES.put("grass", "minecraft:grass_block");
        BLOCK_ALIASES.put("grass block", "minecraft:grass_block");
        BLOCK_ALIASES.put("grass_block", "minecraft:grass_block");
        BLOCK_ALIASES.put("sand", "minecraft:sand");
        BLOCK_ALIASES.put("sandstone", "minecraft:sandstone");
        BLOCK_ALIASES.put("gravel", "minecraft:gravel");
        BLOCK_ALIASES.put("glass", "minecraft:glass");
        BLOCK_ALIASES.put("planks", "minecraft:oak_planks");
        BLOCK_ALIASES.put("wood", "minecraft:oak_planks");
        BLOCK_ALIASES.put("oak planks", "minecraft:oak_planks");
        BLOCK_ALIASES.put("oak_planks", "minecraft:oak_planks");
        BLOCK_ALIASES.put("spruce planks", "minecraft:spruce_planks");
        BLOCK_ALIASES.put("spruce_planks", "minecraft:spruce_planks");
        BLOCK_ALIASES.put("birch planks", "minecraft:birch_planks");
        BLOCK_ALIASES.put("birch_planks", "minecraft:birch_planks");
        BLOCK_ALIASES.put("dark oak planks", "minecraft:dark_oak_planks");
        BLOCK_ALIASES.put("dark_oak_planks", "minecraft:dark_oak_planks");
        BLOCK_ALIASES.put("oak log", "minecraft:oak_log");
        BLOCK_ALIASES.put("oak_log", "minecraft:oak_log");
        BLOCK_ALIASES.put("deepslate", "minecraft:deepslate");
        BLOCK_ALIASES.put("cobbled deepslate", "minecraft:cobbled_deepslate");
        BLOCK_ALIASES.put("cobbled_deepslate", "minecraft:cobbled_deepslate");
        BLOCK_ALIASES.put("andesite", "minecraft:andesite");
        BLOCK_ALIASES.put("granite", "minecraft:granite");
        BLOCK_ALIASES.put("diorite", "minecraft:diorite");
        BLOCK_ALIASES.put("path", "minecraft:dirt_path");
        BLOCK_ALIASES.put("dirt path", "minecraft:dirt_path");
        BLOCK_ALIASES.put("dirt_path", "minecraft:dirt_path");
        BLOCK_ALIASES.put("coarse dirt", "minecraft:coarse_dirt");
        BLOCK_ALIASES.put("coarse_dirt", "minecraft:coarse_dirt");
        BLOCK_ALIASES.put("moss", "minecraft:moss_block");
        BLOCK_ALIASES.put("moss block", "minecraft:moss_block");
        BLOCK_ALIASES.put("leaves", "minecraft:oak_leaves");
        BLOCK_ALIASES.put("terracotta", "minecraft:terracotta");
        BLOCK_ALIASES.put("clay", "minecraft:clay");
        BLOCK_ALIASES.put("snow", "minecraft:snow_block");
        BLOCK_ALIASES.put("netherrack", "minecraft:netherrack");
        BLOCK_ALIASES.put("quartz", "minecraft:quartz_block");
        BLOCK_ALIASES.put("obsidian", "minecraft:obsidian");
    }

    private AreaCommandParser() {}

    public static ParsedAreaCommand parse(String rawMessage, boolean hasCompleteSelection, boolean hasAreaTask) {
        return parse(rawMessage, hasCompleteSelection, hasAreaTask, false, false);
    }

    public static ParsedAreaCommand parse(
        String rawMessage,
        boolean hasCompleteSelection,
        boolean hasAreaTask,
        boolean hasPendingPresetAction,
        boolean hasAnySavedPresets
    ) {
        if (rawMessage == null || rawMessage.isBlank()) return null;
        String orig = rawMessage.trim().replaceAll("\\s+", " ");
        orig = TRAIL_PUNCT_PATTERN.matcher(orig).replaceAll("").trim();
        orig = LEAD_ZAIN_PATTERN.matcher(orig).replaceFirst("").trim();
        String lower = orig.toLowerCase(Locale.ROOT);

        // 1. Task & preset confirmation/control commands
        if (hasAreaTask || hasPendingPresetAction) {
            if (lower.equals("confirm") || lower.equals("yes") || lower.equals("haan") || lower.equals("ha")
                || lower.equals("confirm task") || lower.equals("start area") || lower.equals("start task")
                || lower.equals("shuru karo") || lower.equals("confirm delete") || lower.equals("confirm update")
                || lower.equals("confirm overwrite")) {
                return new ParsedAreaCommand(ControlAction.CONFIRM, null, null, null, null, null);
            }
            if (lower.equals("cancel") || lower.equals("cancel task") || lower.equals("cancel area")
                || lower.equals("abort") || lower.equals("nahi") || lower.equals("no")) {
                return new ParsedAreaCommand(ControlAction.CANCEL, null, null, null, null, null);
            }
        }
        if (hasAreaTask) {
            if (lower.equals("allow protected") || lower.equals("confirm protected")
                || lower.equals("override protection")) {
                return new ParsedAreaCommand(ControlAction.ALLOW_PROTECTED, null, null, null, null, null);
            }
            if (lower.equals("pause") || lower.equals("pause task") || lower.equals("pause area")
                || lower.equals("ruko") || lower.equals("hold")) {
                return new ParsedAreaCommand(ControlAction.PAUSE, null, null, null, null, null);
            }
            if (lower.equals("resume") || lower.equals("resume task") || lower.equals("resume area")
                || lower.equals("continue") || lower.equals("jari rakho")) {
                return new ParsedAreaCommand(ControlAction.RESUME, null, null, null, null, null);
            }
            if (lower.equals("stop") || lower.equals("stop task") || lower.equals("stop area")
                || lower.equals("band karo")) {
                return new ParsedAreaCommand(ControlAction.STOP, null, null, null, null, null);
            }
        }
        if (lower.equals("reset selection") || lower.equals("clear selection") || lower.equals("deselect")) {
            return new ParsedAreaCommand(ControlAction.RESET_SELECTION, null, null, null, null, null);
        }
        // Global Undo / Queue / Clipboard / Export-Import commands
        if (lower.equals("undo") || lower.equals("undo last") || lower.equals("undo area")
            || lower.equals("undo last task") || lower.equals("rollback")
            || lower.equals("pichla kaam wapas karo") || lower.equals("pichla kaam undo karo")
            || lower.equals("wapas karo") || lower.equals("revert")) {
            return new ParsedAreaCommand(ControlAction.UNDO_LAST, null, null, null, null, null);
        }
        if (lower.equals("show queue") || lower.equals("area queue") || lower.equals("list queue")
            || lower.equals("queue") || lower.equals("queue dikhao")) {
            return new ParsedAreaCommand(ControlAction.QUEUE_LIST, null, null, null, null, null);
        }
        if (lower.equals("clear queue") || lower.equals("empty queue") || lower.equals("queue saaf karo")) {
            return new ParsedAreaCommand(ControlAction.QUEUE_CLEAR, null, null, null, null, null);
        }
        if (lower.equals("copy") || lower.equals("copy area") || lower.equals("copy selection") || lower.equals("area copy karo")) {
            return new ParsedAreaCommand(ControlAction.COPY_AREA, null, null, null, null, null);
        }
        if (lower.equals("paste") || lower.equals("paste area") || lower.equals("paste here") || lower.equals("paste clipboard")
            || lower.equals("yahan paste karo") || lower.equals("paste karo")) {
            return new ParsedAreaCommand(ControlAction.PASTE_AREA, null, null, null, null, null);
        }
        if (lower.equals("rotate") || lower.equals("rotate clipboard") || lower.equals("rotate copy") || lower.equals("ghuma do")) {
            return new ParsedAreaCommand(ControlAction.ROTATE_CLIPBOARD, null, null, null, null, null);
        }
        Matcher mirM = MIRROR_PATTERN.matcher(lower);
        if (mirM.matches()) {
            String axis = mirM.group(1) == null ? "x" : mirM.group(1);
            return new ParsedAreaCommand(ControlAction.MIRROR_CLIPBOARD, null, null, null, null, null, "", "", false, axis, null);
        }
        if (lower.equals("export areas") || lower.equals("export presets") || lower.equals("export saved areas")) {
            return new ParsedAreaCommand(ControlAction.EXPORT_AREAS, null, null, null, null, null);
        }
        if (lower.equals("import areas") || lower.equals("import presets") || lower.equals("import saved areas")) {
            return new ParsedAreaCommand(ControlAction.IMPORT_AREAS, null, null, null, null, null);
        }
        Matcher expM = EXPAND_PATTERN.matcher(lower);
        if (expM.matches()) {
            int amt = expM.group(2) != null ? clampAmount(safeParseInt(expM.group(2))) : 1;
            return new ParsedAreaCommand(ControlAction.EXPAND_SEL, null, null, null, null, null, "", "", false, expM.group(1), amt);
        }
        Matcher expN = EXPAND_NUM_PATTERN.matcher(lower);
        if (expN.matches()) {
            return new ParsedAreaCommand(ControlAction.EXPAND_SEL, null, null, null, null, null, "", "", false, "all", clampAmount(safeParseInt(expN.group(1))));
        }
        Matcher shrM = SHRINK_PATTERN.matcher(lower);
        if (shrM.matches()) {
            int amt = shrM.group(2) != null ? clampAmount(safeParseInt(shrM.group(2))) : 1;
            return new ParsedAreaCommand(ControlAction.SHRINK_SEL, null, null, null, null, null, "", "", false, shrM.group(1), amt);
        }
        Matcher shrN = SHRINK_NUM_PATTERN.matcher(lower);
        if (shrN.matches()) {
            return new ParsedAreaCommand(ControlAction.SHRINK_SEL, null, null, null, null, null, "", "", false, "all", clampAmount(safeParseInt(shrN.group(1))));
        }
        Matcher shfM = SHIFT_PATTERN.matcher(lower);
        if (shfM.matches()) {
            int amt = shfM.group(2) != null ? clampAmount(safeParseInt(shfM.group(2))) : 1;
            return new ParsedAreaCommand(ControlAction.SHIFT_SEL, null, null, null, null, null, "", "", false, shfM.group(1), amt);
        }

        // 2. Saved Area / Selection Preset management commands (always active!)
        ParsedAreaCommand presetCmd = parsePresetManagement(orig, hasAnySavedPresets);
        if (presetCmd != null) return presetCmd;

        // 3. Named-area task execution commands (e.g., "flatten House Foundation", "dig Mining Area 5 blocks deep")
        if (hasAnySavedPresets) {
            ParsedAreaCommand namedTask = parseNamedAreaTask(orig);
            if (namedTask != null) return namedTask;
        }

        // 4. Generic selection commands (when player has a selection or explicitly says "this area")
        boolean mentionsRegion = lower.contains("this area") || lower.contains("selected area")
            || lower.contains("selected region") || lower.contains("this region")
            || lower.contains("selected boundary") || lower.contains("selected positions")
            || lower.contains("position 1") || lower.contains("pos1")
            || lower.contains("ye area") || lower.contains("is area");
        if (!hasCompleteSelection && !mentionsRegion) {
            return null;
        }

        // Replace specific blocks
        Matcher repM = REPLACE_PATTERN.matcher(lower);
        if (repM.find()) {
            String fromBlock = resolveBlockId(repM.group(1));
            String toBlock = resolveBlockId(repM.group(2));
            if (fromBlock != null && toBlock != null) {
                return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.REPLACE_BLOCK, null, null, toBlock, fromBlock);
            }
        }

        // Terrain commands
        if (lower.contains("level") && (lower.contains("area") || lower.contains("ground") || lower.contains("region") || lower.contains(" y"))) {
            Matcher ym = Y_LEVEL_PATTERN.matcher(lower);
            Integer yVal = ym.find() ? safeParseInt(ym.group(1)) : null;
            return new ParsedAreaCommand(ControlAction.NONE, yVal != null ? AreaTaskType.LEVEL_Y : AreaTaskType.FLATTEN,
                yVal, null, "minecraft:dirt", null);
        }
        if (lower.contains("flatten") || lower.contains("equalize") || lower.contains("barabar") || lower.contains("samtal")) {
            Matcher ym = Y_LEVEL_PATTERN.matcher(lower);
            Integer yVal = ym.find() ? safeParseInt(ym.group(1)) : null;
            return new ParsedAreaCommand(ControlAction.NONE, yVal != null ? AreaTaskType.LEVEL_Y : AreaTaskType.FLATTEN,
                yVal, null, "minecraft:dirt", null);
        }
        if ((lower.contains("remove") || lower.contains("clear") || lower.contains("saaf"))
            && (lower.contains("grass") || lower.contains("vegetation") || lower.contains("weed")
                || lower.contains("plant") || lower.contains("flower") || lower.contains("ghaas"))) {
            return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.CLEAR_VEGETATION, null, null, "minecraft:air", null);
        }
        if (lower.contains("fill hole") || lower.contains("fill holes") || lower.contains("patch hole") || lower.contains("gaddhe")) {
            String block = extractWithBlock(lower, "minecraft:dirt");
            return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.FILL_HOLES, null, null, block, null);
        }
        if (lower.contains("prepare ground") || lower.contains("prep ground") || lower.contains("prepare for construction")
            || lower.contains("ready ground") || lower.contains("zameen tayar")) {
            return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.PREPARE_GROUND, null, null, "minecraft:dirt", null);
        }

        // Structures
        if (lower.contains("wall") && (lower.contains("build") || lower.contains("make") || lower.contains("create") || lower.contains("boundary") || lower.contains("banao"))) {
            String block = extractWithBlock(lower, "minecraft:cobblestone");
            return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.BUILD_WALL, null, null, block, null);
        }
        if (lower.contains("path") && (lower.contains("build") || lower.contains("make") || lower.contains("create") || lower.contains("straight") || lower.contains("rasta"))) {
            String block = extractWithBlock(lower, "minecraft:cobblestone");
            return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.BUILD_PATH, null, null, block, null);
        }
        if (lower.contains("foundation") && (lower.contains("build") || lower.contains("make") || lower.contains("create") || lower.contains("banao"))) {
            String block = extractWithBlock(lower, "minecraft:cobblestone");
            return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.BUILD_FOUNDATION, null, null, block, null);
        }
        if (lower.contains("floor") && (lower.contains("build") || lower.contains("make") || lower.contains("create") || lower.contains("place") || lower.contains("farsh"))) {
            String block = extractWithBlock(lower, "minecraft:oak_planks");
            return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.BUILD_FLOOR, null, null, block, null);
        }
        if (lower.contains("hollow") && (lower.contains("build") || lower.contains("make") || lower.contains("create") || lower.contains("box") || lower.contains("shell") || lower.contains("banao"))) {
            String block = extractWithBlock(lower, "minecraft:cobblestone");
            return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.BUILD_HOLLOW, null, null, block, null);
        }
        if ((lower.contains("cylinder") || lower.contains("tower")) && (lower.contains("build") || lower.contains("make") || lower.contains("create") || lower.contains("banao"))) {
            String block = extractWithBlock(lower, "minecraft:stone_bricks");
            return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.BUILD_CYLINDER, null, null, block, null);
        }
        if ((lower.contains("roof") || lower.contains("chhat")) && (lower.contains("build") || lower.contains("make") || lower.contains("create") || lower.contains("banao"))) {
            String block = extractWithBlock(lower, "minecraft:oak_planks");
            return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.BUILD_ROOF, null, null, block, null);
        }

        // Mining & Digging
        if (lower.contains("tunnel") && (lower.contains("dig") || lower.contains("mine") || lower.contains("make") || lower.contains("khodo"))) {
            return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.DIG_TUNNEL, null, null, "minecraft:air", null);
        }
        Matcher dm = DEPTH_PATTERN.matcher(lower);
        if (dm.find() && (lower.contains("dig") || lower.contains("excavate") || lower.contains("mine") || lower.contains("khodo"))) {
            Integer depth = safeParseInt(dm.group(1));
            int clamped = depth == null ? 3 : Math.max(1, Math.min(32, depth));
            return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.DIG_DEPTH, null, clamped, "minecraft:air", null);
        }
        if ((lower.contains("position 1") || lower.contains("pos1") || lower.contains("pos 1"))
            && (lower.contains("position 2") || lower.contains("pos2") || lower.contains("pos 2"))
            && (lower.contains("dig") || lower.contains("mine") || lower.contains("clear"))) {
            return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.DIG_BETWEEN, null, null, "minecraft:air", null);
        }
        if ((lower.contains("dig") || lower.contains("excavate") || lower.contains("khodo") || lower.contains("clear this area"))
            && (hasCompleteSelection || mentionsRegion)) {
            return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.DIG_AREA, null, null, "minecraft:air", null);
        }

        // Remove only specified block
        if (lower.contains("remove only") || (lower.contains("remove") && (mentionsRegion || hasCompleteSelection))) {
            Matcher rm = REMOVE_ONLY_PATTERN.matcher(lower);
            if (rm.find()) {
                String target = resolveBlockId(rm.group(1));
                if (target != null && !"minecraft:air".equals(target)) {
                    return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.REMOVE_BLOCK, null, null, "minecraft:air", target);
                }
            }
        }

        // Fill / Place block
        if (lower.contains("fill") || lower.contains("place dirt") || lower.contains("place stone")
            || lower.contains("place cobble") || lower.contains("cover this") || lower.contains("bhar do")) {
            String block = extractWithBlock(lower, findInlineBlock(lower, "minecraft:cobblestone"));
            return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.FILL_BLOCK, null, null, block, null);
        }

        return null;
    }

    private static ParsedAreaCommand parsePresetManagement(String orig, boolean hasAnySavedPresets) {
        if (LIST_PATTERN.matcher(orig).matches() || LIST_URDU_PATTERN.matcher(orig).matches()) {
            return new ParsedAreaCommand(ControlAction.LIST_AREAS, null, null, null, null, null);
        }

        Matcher saveM = SAVE_PATTERN.matcher(orig);
        if (saveM.matches()) {
            String name = SavedAreaPreset.cleanName(saveM.group(1));
            return new ParsedAreaCommand(ControlAction.SAVE_AREA, null, null, null, null, null, name, "", false);
        }
        Matcher saveU = SAVE_URDU_PATTERN.matcher(orig);
        if (saveU.matches()) {
            String name = SavedAreaPreset.cleanName(saveU.group(1));
            return new ParsedAreaCommand(ControlAction.SAVE_AREA, null, null, null, null, null, name, "", false);
        }

        // Roman Urdu preset management
        Matcher renU = RENAME_URDU_PATTERN.matcher(orig);
        if (renU.matches()) {
            String oldName = cleanTargetRef(renU.group(1));
            String newName = SavedAreaPreset.cleanName(renU.group(2));
            if (!isGenericWord(oldName) && !newName.isBlank()) {
                return new ParsedAreaCommand(ControlAction.RENAME_AREA, null, null, null, null, null, oldName, newName, false);
            }
        }
        if (hasAnySavedPresets) {
            Matcher unpU = UNPROTECT_URDU_PATTERN.matcher(orig);
            if (unpU.matches()) {
                String name = cleanTargetRef(unpU.group(1));
                if (!isGenericWord(name)) {
                    return new ParsedAreaCommand(ControlAction.UNPROTECT_AREA, null, null, null, null, null, name, "", false);
                }
            }
            Matcher proU = PROTECT_URDU_PATTERN.matcher(orig);
            if (proU.matches()) {
                String name = cleanTargetRef(proU.group(1));
                if (!isGenericWord(name)) {
                    return new ParsedAreaCommand(ControlAction.PROTECT_AREA, null, null, null, null, null, name, "", false);
                }
            }
            Matcher delU = DELETE_URDU_PATTERN.matcher(orig);
            if (delU.matches()) {
                String name = cleanTargetRef(delU.group(1));
                if (!isGenericWord(name) && !BLOCK_ALIASES.containsKey(name.toLowerCase(Locale.ROOT))) {
                    return new ParsedAreaCommand(ControlAction.DELETE_AREA, null, null, null, null, null, name, "", false);
                }
            }
            Matcher updU = UPDATE_URDU_PATTERN.matcher(orig);
            if (updU.matches()) {
                String name = cleanTargetRef(updU.group(1));
                if (!isGenericWord(name)) {
                    return new ParsedAreaCommand(ControlAction.UPDATE_AREA, null, null, null, null, null, name, "", false);
                }
            }
            Matcher selU = SELECT_URDU_PATTERN.matcher(orig);
            if (selU.matches()) {
                String name = cleanTargetRef(selU.group(1));
                if (!isGenericWord(name)) {
                    return new ParsedAreaCommand(ControlAction.SELECT_AREA, null, null, null, null, null, name, "", false);
                }
            }
            Matcher crdU = COORDS_URDU_PATTERN.matcher(orig);
            if (crdU.matches()) {
                String name = cleanTargetRef(crdU.group(1));
                if (!isGenericWord(name)) {
                    return new ParsedAreaCommand(ControlAction.SHOW_AREA_COORDS, null, null, null, null, null, name, "", false);
                }
            }
            Matcher hltU = HIGHLIGHT_URDU_PATTERN.matcher(orig);
            if (hltU.matches()) {
                String name = cleanTargetRef(hltU.group(1));
                if (!isGenericWord(name) && !orig.toLowerCase(Locale.ROOT).contains("saved area")) {
                    return new ParsedAreaCommand(ControlAction.HIGHLIGHT_AREA, null, null, null, null, null, name, "", false);
                }
            }
        }

        Matcher renameM = RENAME_PATTERN.matcher(orig);
        if (renameM.matches()) {
            String oldName = cleanTargetRef(renameM.group(1));
            String newName = SavedAreaPreset.cleanName(renameM.group(2));
            if (!isGenericWord(oldName) && !newName.isBlank()) {
                return new ParsedAreaCommand(ControlAction.RENAME_AREA, null, null, null, null, null, oldName, newName, false);
            }
        }

        Matcher coordsM = COORDS_PATTERN.matcher(orig);
        if (coordsM.matches()) {
            String name = cleanTargetRef(coordsM.group(1));
            if (!isGenericWord(name) && !"my".equalsIgnoreCase(name) && !"your".equalsIgnoreCase(name)) {
                return new ParsedAreaCommand(ControlAction.SHOW_AREA_COORDS, null, null, null, null, null, name, "", false);
            }
        }
        Matcher coordsOf = COORDS_OF_PATTERN.matcher(orig);
        if (coordsOf.matches()) {
            String name = cleanTargetRef(coordsOf.group(1));
            if (!isGenericWord(name)) {
                return new ParsedAreaCommand(ControlAction.SHOW_AREA_COORDS, null, null, null, null, null, name, "", false);
            }
        }

        Matcher hlM = HIGHLIGHT_PATTERN.matcher(orig);
        if (hlM.matches()) {
            String name = cleanTargetRef(hlM.group(1));
            if (!isGenericWord(name)) {
                return new ParsedAreaCommand(ControlAction.HIGHLIGHT_AREA, null, null, null, null, null, name, "", false);
            }
        }

        Matcher updM = UPDATE_PATTERN.matcher(orig);
        if (updM.matches()) {
            String name = cleanTargetRef(updM.group(1));
            if (!isGenericWord(name)) {
                return new ParsedAreaCommand(ControlAction.UPDATE_AREA, null, null, null, null, null, name, "", false);
            }
        }

        Matcher unprotM = UNPROTECT_PATTERN.matcher(orig);
        if (unprotM.matches()) {
            String name = cleanTargetRef(unprotM.group(1));
            if (!isGenericWord(name) && !"me".equalsIgnoreCase(name)) {
                return new ParsedAreaCommand(ControlAction.UNPROTECT_AREA, null, null, null, null, null, name, "", false);
            }
        }

        Matcher protM = PROTECT_PATTERN.matcher(orig);
        if (protM.matches()) {
            String name = cleanTargetRef(protM.group(1));
            if (!isGenericWord(name) && !"me".equalsIgnoreCase(name) && !"us".equalsIgnoreCase(name)
                && !"base".equalsIgnoreCase(name) && hasAnySavedPresets) {
                return new ParsedAreaCommand(ControlAction.PROTECT_AREA, null, null, null, null, null, name, "", false);
            }
            if (orig.toLowerCase(Locale.ROOT).matches("^protect\\s+(?:saved\\s+)?(?:area|preset|region)\\s+.+$")) {
                return new ParsedAreaCommand(ControlAction.PROTECT_AREA, null, null, null, null, null, name, "", false);
            }
        }

        Matcher appM = APPROVE_PATTERN.matcher(orig);
        if (appM.matches() && hasAnySavedPresets) {
            String name = cleanTargetRef(appM.group(1));
            if (!isGenericWord(name) && !"plan".equalsIgnoreCase(name) && !"build".equalsIgnoreCase(name)
                && !"task".equalsIgnoreCase(name)) {
                return new ParsedAreaCommand(ControlAction.APPROVE_AREA, null, null, null, null, null, name, "", false);
            }
        }

        // Only match delete/select when clearly targeting a saved preset or named area (avoid hijacking "remove dirt" / "select tool")
        String lower = orig.toLowerCase(Locale.ROOT);
        Matcher delM = DELETE_PATTERN.matcher(orig);
        if (delM.matches()) {
            boolean explicitPreset = lower.startsWith("delete ") || lower.contains("saved area")
                || lower.contains("preset") || lower.contains("remove area") || lower.contains("remove region");
            String name = cleanTargetRef(delM.group(1));
            if (explicitPreset && !isGenericWord(name) && !BLOCK_ALIASES.containsKey(name.toLowerCase(Locale.ROOT))) {
                if (lower.startsWith("delete ") || hasAnySavedPresets) {
                    return new ParsedAreaCommand(ControlAction.DELETE_AREA, null, null, null, null, null, name, "", false);
                }
            }
        }

        Matcher selM = SELECT_PATTERN.matcher(orig);
        if (selM.matches()) {
            boolean explicitPreset = lower.contains("area") || lower.contains("preset") || lower.contains("region")
                || lower.startsWith("select ") || lower.startsWith("load ") || lower.startsWith("switch to ");
            String name = cleanTargetRef(selM.group(1));
            if (explicitPreset && !isGenericWord(name) && !BLOCK_ALIASES.containsKey(name.toLowerCase(Locale.ROOT))) {
                if (hasAnySavedPresets || lower.contains("saved ") || lower.startsWith("select ") || lower.startsWith("load ")) {
                    return new ParsedAreaCommand(ControlAction.SELECT_AREA, null, null, null, null, null, name, "", false);
                }
            }
        }

        return null;
    }

    private static ParsedAreaCommand parseNamedAreaTask(String orig) {
        Matcher repM = NAMED_REPLACE_PATTERN.matcher(orig);
        if (repM.matches()) {
            String fromBlock = resolveBlockId(repM.group(1));
            String toBlock = resolveBlockId(repM.group(2));
            String name = cleanTargetRef(repM.group(3));
            if (fromBlock != null && toBlock != null && !isGenericWord(name)) {
                return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.REPLACE_BLOCK, null, null, toBlock, fromBlock, name, "", false);
            }
        }

        Matcher lvlM = NAMED_LEVEL_PATTERN.matcher(orig);
        if (lvlM.matches()) {
            String name = cleanTargetRef(lvlM.group(1));
            Integer yVal = safeParseInt(lvlM.group(2));
            if (!isGenericWord(name) && yVal != null) {
                return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.LEVEL_Y, yVal, null, "minecraft:dirt", null, name, "", false);
            }
        }

        Matcher flatM = NAMED_FLATTEN_PATTERN.matcher(orig);
        if (flatM.matches()) {
            String name = cleanTargetRef(flatM.group(1));
            if (!isGenericWord(name)) {
                return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.FLATTEN, null, null, "minecraft:dirt", null, name, "", false);
            }
        }

        Matcher vegM = NAMED_VEG_PATTERN.matcher(orig);
        if (vegM.matches()) {
            String name = cleanTargetRef(vegM.group(1));
            if (!isGenericWord(name)) {
                return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.CLEAR_VEGETATION, null, null, "minecraft:air", null, name, "", false);
            }
        }

        Matcher holesM = NAMED_FILL_HOLES_PATTERN.matcher(orig);
        if (holesM.matches()) {
            String name = cleanTargetRef(holesM.group(1));
            String block = holesM.group(2) != null ? resolveBlockId(holesM.group(2)) : "minecraft:dirt";
            if (!isGenericWord(name)) {
                return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.FILL_HOLES, null, null,
                    block == null ? "minecraft:dirt" : block, null, name, "", false);
            }
        }

        Matcher prepM = NAMED_PREPARE_PATTERN.matcher(orig);
        if (prepM.matches()) {
            String name = cleanTargetRef(prepM.group(1));
            if (!isGenericWord(name)) {
                return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.PREPARE_GROUND, null, null, "minecraft:dirt", null, name, "", false);
            }
        }

        Matcher wallM = NAMED_WALL_PATTERN.matcher(orig);
        if (wallM.matches()) {
            String mat = wallM.group(1) != null ? wallM.group(1) : wallM.group(3);
            String block = mat != null ? resolveBlockId(mat) : "minecraft:cobblestone";
            String name = cleanTargetRef(wallM.group(2));
            if (!isGenericWord(name)) {
                return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.BUILD_WALL, null, null,
                    block == null ? "minecraft:cobblestone" : block, null, name, "", false);
            }
        }

        Matcher floorM = NAMED_FLOOR_PATTERN.matcher(orig);
        if (floorM.matches()) {
            String mat = floorM.group(1) != null ? floorM.group(1) : floorM.group(3);
            String block = mat != null ? resolveBlockId(mat) : "minecraft:oak_planks";
            String name = cleanTargetRef(floorM.group(2));
            if (!isGenericWord(name)) {
                return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.BUILD_FLOOR, null, null,
                    block == null ? "minecraft:oak_planks" : block, null, name, "", false);
            }
        }

        Matcher pathM = NAMED_PATH_PATTERN.matcher(orig);
        if (pathM.matches()) {
            String mat = pathM.group(1) != null ? pathM.group(1) : pathM.group(3);
            String block = mat != null ? resolveBlockId(mat) : "minecraft:cobblestone";
            String name = cleanTargetRef(pathM.group(2));
            if (!isGenericWord(name)) {
                return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.BUILD_PATH, null, null,
                    block == null ? "minecraft:cobblestone" : block, null, name, "", false);
            }
        }

        Matcher foundM = NAMED_FOUNDATION_PATTERN.matcher(orig);
        if (foundM.matches()) {
            String mat = foundM.group(1) != null ? foundM.group(1) : foundM.group(3);
            String block = mat != null ? resolveBlockId(mat) : "minecraft:cobblestone";
            String name = cleanTargetRef(foundM.group(2));
            if (!isGenericWord(name)) {
                return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.BUILD_FOUNDATION, null, null,
                    block == null ? "minecraft:cobblestone" : block, null, name, "", false);
            }
        }

        Matcher digDepthM = NAMED_DIG_DEPTH_PATTERN.matcher(orig);
        if (digDepthM.matches()) {
            String name = cleanTargetRef(digDepthM.group(1));
            Integer depth = safeParseInt(digDepthM.group(2));
            if (!isGenericWord(name) && depth != null) {
                int clamped = Math.max(1, Math.min(32, depth));
                return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.DIG_DEPTH, null, clamped, "minecraft:air", null, name, "", false);
            }
        }

        Matcher digM = NAMED_DIG_PATTERN.matcher(orig);
        if (digM.matches()) {
            String name = cleanTargetRef(digM.group(1));
            if (!isGenericWord(name) && !name.toLowerCase(Locale.ROOT).startsWith("a ") && !name.toLowerCase(Locale.ROOT).equals("tunnel")) {
                return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.DIG_AREA, null, null, "minecraft:air", null, name, "", false);
            }
        }

        Matcher fillM = NAMED_FILL_PATTERN.matcher(orig);
        if (fillM.matches()) {
            String name = cleanTargetRef(fillM.group(1));
            String block = resolveBlockId(fillM.group(2));
            if (!isGenericWord(name) && block != null) {
                return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.FILL_BLOCK, null, null, block, null, name, "", false);
            }
        }

        Matcher holM = NAMED_HOLLOW_PATTERN.matcher(orig);
        if (holM.matches()) {
            String mat = holM.group(1) != null ? holM.group(1) : holM.group(3);
            String block = mat != null ? resolveBlockId(mat) : "minecraft:cobblestone";
            String name = cleanTargetRef(holM.group(2));
            if (!isGenericWord(name)) {
                return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.BUILD_HOLLOW, null, null,
                    block == null ? "minecraft:cobblestone" : block, null, name, "", false);
            }
        }

        Matcher cylM = NAMED_CYLINDER_PATTERN.matcher(orig);
        if (cylM.matches()) {
            String mat = cylM.group(1) != null ? cylM.group(1) : cylM.group(3);
            String block = mat != null ? resolveBlockId(mat) : "minecraft:stone_bricks";
            String name = cleanTargetRef(cylM.group(2));
            if (!isGenericWord(name)) {
                return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.BUILD_CYLINDER, null, null,
                    block == null ? "minecraft:stone_bricks" : block, null, name, "", false);
            }
        }

        Matcher roofM = NAMED_ROOF_PATTERN.matcher(orig);
        if (roofM.matches()) {
            String mat = roofM.group(1) != null ? roofM.group(1) : roofM.group(3);
            String block = mat != null ? resolveBlockId(mat) : "minecraft:oak_planks";
            String name = cleanTargetRef(roofM.group(2));
            if (!isGenericWord(name)) {
                return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.BUILD_ROOF, null, null,
                    block == null ? "minecraft:oak_planks" : block, null, name, "", false);
            }
        }

        // Roman Urdu named-area tasks
        Matcher uFlat = NAMED_URDU_FLATTEN.matcher(orig);
        if (uFlat.matches()) {
            String name = cleanTargetRef(uFlat.group(1));
            if (!isGenericWord(name)) {
                return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.FLATTEN, null, null, "minecraft:dirt", null, name, "", false);
            }
        }
        Matcher uFill = NAMED_URDU_FILL.matcher(orig);
        if (uFill.matches()) {
            String name = cleanTargetRef(uFill.group(1));
            String block = resolveBlockId(uFill.group(2));
            if (!isGenericWord(name) && block != null) {
                return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.FILL_BLOCK, null, null, block, null, name, "", false);
            }
        }
        Matcher uDigD = NAMED_URDU_DIG_DEPTH.matcher(orig);
        if (uDigD.matches()) {
            String name = cleanTargetRef(uDigD.group(1));
            Integer depth = safeParseInt(uDigD.group(2));
            if (!isGenericWord(name) && depth != null) {
                return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.DIG_DEPTH, null,
                    Math.max(1, Math.min(32, depth)), "minecraft:air", null, name, "", false);
            }
        }
        Matcher uDig = NAMED_URDU_DIG.matcher(orig);
        if (uDig.matches()) {
            String name = cleanTargetRef(uDig.group(1));
            if (!isGenericWord(name)) {
                return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.DIG_AREA, null, null, "minecraft:air", null, name, "", false);
            }
        }
        Matcher uWall = NAMED_URDU_WALL.matcher(orig);
        if (uWall.matches()) {
            String name = cleanTargetRef(uWall.group(1));
            String block = uWall.group(2) != null ? resolveBlockId(uWall.group(2)) : "minecraft:cobblestone";
            if (!isGenericWord(name)) {
                return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.BUILD_WALL, null, null,
                    block == null ? "minecraft:cobblestone" : block, null, name, "", false);
            }
        }
        Matcher uFloor = NAMED_URDU_FLOOR.matcher(orig);
        if (uFloor.matches()) {
            String name = cleanTargetRef(uFloor.group(1));
            String block = uFloor.group(2) != null ? resolveBlockId(uFloor.group(2)) : "minecraft:oak_planks";
            if (!isGenericWord(name)) {
                return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.BUILD_FLOOR, null, null,
                    block == null ? "minecraft:oak_planks" : block, null, name, "", false);
            }
        }
        Matcher uRoof = NAMED_URDU_ROOF.matcher(orig);
        if (uRoof.matches()) {
            String name = cleanTargetRef(uRoof.group(1));
            String block = uRoof.group(2) != null ? resolveBlockId(uRoof.group(2)) : "minecraft:oak_planks";
            if (!isGenericWord(name)) {
                return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.BUILD_ROOF, null, null,
                    block == null ? "minecraft:oak_planks" : block, null, name, "", false);
            }
        }

        Matcher clearM = NAMED_CLEAR_PATTERN.matcher(orig);
        if (clearM.matches()) {
            boolean approved = clearM.group(1) != null && !clearM.group(1).isBlank();
            String name = cleanTargetRef(clearM.group(2));
            if (!isGenericWord(name) && !name.equalsIgnoreCase("grass") && !name.equalsIgnoreCase("vegetation")
                && !name.equalsIgnoreCase("inventory") && !name.equalsIgnoreCase("chat")
                && !name.equalsIgnoreCase("selection")) {
                return new ParsedAreaCommand(ControlAction.NONE, AreaTaskType.DIG_AREA, null, null, "minecraft:air", null, name, "", approved);
            }
        }

        return null;
    }

    private static String cleanTargetRef(String raw) {
        if (raw == null) return "";
        return raw.trim()
            .replaceFirst("^(?i:the|my|saved|area|preset|region)\\s+", "")
            .replaceFirst("\\s+(?i:selection|boundary|region|preset)$", "")
            .replaceAll("\\s+", " ")
            .trim();
    }

    private static boolean isGenericWord(String s) {
        if (s == null || s.isBlank()) return true;
        String l = s.toLowerCase(Locale.ROOT).trim();
        return l.equals("this") || l.equals("this area") || l.equals("area") || l.equals("here")
            || l.equals("selected area") || l.equals("selected region") || l.equals("this region")
            || l.equals("selection") || l.equals("selected") || l.equals("it") || l.equals("that")
            || l.equals("ground") || l.equals("ye area") || l.equals("is area");
    }

    private static String extractWithBlock(String lower, String fallback) {
        Matcher m = FILL_WITH_PATTERN.matcher(lower);
        if (m.find()) {
            String resolved = resolveBlockId(m.group(1));
            if (resolved != null) return resolved;
        }
        return findInlineBlock(lower, fallback);
    }

    private static String findInlineBlock(String lower, String fallback) {
        String bestKey = null;
        for (String key : BLOCK_ALIASES.keySet()) {
            if (lower.contains(key)) {
                if (bestKey == null || key.length() > bestKey.length()) {
                    bestKey = key;
                }
            }
        }
        return bestKey != null ? BLOCK_ALIASES.get(bestKey) : fallback;
    }

    public static String resolveBlockId(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String clean = raw.trim().toLowerCase(Locale.ROOT)
            .replaceAll("^(?:the|only|all|some|a|an)\\s+", "")
            .replaceAll("\\s+(?:block|blocks)$", "")
            .trim();
        if (clean.isEmpty()) return null;
        if (BLOCK_ALIASES.containsKey(clean)) {
            return BLOCK_ALIASES.get(clean);
        }
        String underscored = clean.replace(' ', '_');
        if (BLOCK_ALIASES.containsKey(underscored)) {
            return BLOCK_ALIASES.get(underscored);
        }
        if (underscored.startsWith("minecraft:")) {
            return underscored;
        }
        return "minecraft:" + underscored;
    }

    private static Integer safeParseInt(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static int clampAmount(Integer val) {
        if (val == null) return 1;
        return Math.max(1, Math.min(32, val));
    }
}
