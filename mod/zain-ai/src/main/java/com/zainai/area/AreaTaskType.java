package com.zainai.area;

/**
 * Supported custom Builder Wand terrain, digging, placement, and structure tasks.
 */
public enum AreaTaskType {
    // Terrain
    FLATTEN("Flatten Area", true),
    LEVEL_Y("Level Area to Y", true),
    CLEAR_VEGETATION("Clear Grass & Vegetation", false),
    FILL_HOLES("Fill Holes", false),
    PREPARE_GROUND("Prepare Ground", true),

    // Mining & Digging
    DIG_AREA("Dig Selected Area", true),
    DIG_DEPTH("Dig to Depth", true),
    DIG_BETWEEN("Dig Pos1 to Pos2", true),
    DIG_TUNNEL("Dig Tunnel", true),
    REMOVE_BLOCK("Remove Specific Block", true),

    // Block Placement
    FILL_BLOCK("Fill Area", true),
    REPLACE_BLOCK("Replace Blocks", true),
    BUILD_FLOOR("Build Floor", false),

    // Structures
    BUILD_WALL("Build Boundary Wall", false),
    BUILD_PATH("Build Straight Path", false),
    BUILD_FOUNDATION("Build Foundation", false),
    BUILD_HOLLOW("Build Hollow Box", false),
    BUILD_CYLINDER("Build Cylinder", false),
    BUILD_ROOF("Build Gabled Roof", false),

    // Utility
    UNDO_RESTORE("Undo Last Edit", false),
    PASTE_CLIPBOARD("Paste Clipboard", false);

    private final String displayName;
    private final boolean destructiveByDefault;

    AreaTaskType(String displayName, boolean destructiveByDefault) {
        this.displayName = displayName;
        this.destructiveByDefault = destructiveByDefault;
    }

    public String getDisplayName() { return displayName; }
    public boolean isDestructiveByDefault() { return destructiveByDefault; }

    public static AreaTaskType fromName(String raw) {
        if (raw == null || raw.isBlank()) return FLATTEN;
        try {
            return AreaTaskType.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException ignored) {
            return FLATTEN;
        }
    }
}
