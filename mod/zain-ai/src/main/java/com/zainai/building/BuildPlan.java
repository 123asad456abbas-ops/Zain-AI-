package com.zainai.building;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Validated block-by-block construction plan with permission gate,
 * material tally, dimension calculation, and preview metadata.
 */
public final class BuildPlan {
    private final String name;
    private final String explanation;
    private final BlockPos origin;
    private final List<BuildStep> steps;
    private int currentIndex;
    private boolean approved;
    private final boolean previewEnabled;
    private final int width;
    private final int height;
    private final int depth;
    private String dimensionId = "minecraft:overworld";
    private boolean terrainPrepared = false;
    private int foundationY = 0;
    private String structureType = "building";

    public BuildPlan(
        String name,
        String explanation,
        BlockPos origin,
        List<BuildStep> steps,
        boolean approved,
        boolean previewEnabled
    ) {
        this.name = name == null || name.isBlank() ? "Custom Structure" : name.trim();
        this.explanation = explanation == null ? "" : explanation.trim();
        this.origin = origin == null ? BlockPos.ZERO : origin.immutable();
        this.steps = new ArrayList<>(steps == null ? List.of() : steps);
        this.currentIndex = 0;
        this.approved = approved;
        this.previewEnabled = previewEnabled;

        int minX = 0, maxX = 0, minY = 0, maxY = 0, minZ = 0, maxZ = 0;
        boolean first = true;
        for (BuildStep step : this.steps) {
            if (first) {
                minX = maxX = step.getDx();
                minY = maxY = step.getDy();
                minZ = maxZ = step.getDz();
                first = false;
            } else {
                minX = Math.min(minX, step.getDx());
                maxX = Math.max(maxX, step.getDx());
                minY = Math.min(minY, step.getDy());
                maxY = Math.max(maxY, step.getDy());
                minZ = Math.min(minZ, step.getDz());
                maxZ = Math.max(maxZ, step.getDz());
            }
        }
        this.width = this.steps.isEmpty() ? 0 : (maxX - minX + 1);
        this.height = this.steps.isEmpty() ? 0 : (maxY - minY + 1);
        this.depth = this.steps.isEmpty() ? 0 : (maxZ - minZ + 1);
    }

    public String getName() { return name; }
    public String getExplanation() { return explanation; }
    public BlockPos getOrigin() { return origin; }
    public List<BuildStep> getSteps() { return Collections.unmodifiableList(steps); }
    public int getCurrentIndex() { return currentIndex; }
    public void setCurrentIndex(int index) { this.currentIndex = Math.max(0, Math.min(index, steps.size())); }
    public boolean isApproved() { return approved; }
    public void setApproved(boolean approved) { this.approved = approved; }
    public boolean isPreviewEnabled() { return previewEnabled; }
    public int getWidth() { return width; }
    public int getHeight() { return height; }
    public int getDepth() { return depth; }
    public String getDimensionId() { return dimensionId; }
    public void setDimensionId(String dimensionId) {
        if (dimensionId != null && !dimensionId.isBlank()) {
            this.dimensionId = dimensionId;
        }
    }
    public boolean isTerrainPrepared() { return terrainPrepared; }
    public void setTerrainPrepared(boolean terrainPrepared) { this.terrainPrepared = terrainPrepared; }
    public int getFoundationY() { return foundationY; }
    public void setFoundationY(int foundationY) { this.foundationY = foundationY; }
    public String getStructureType() { return structureType == null || structureType.isBlank() ? "building" : structureType; }
    public void setStructureType(String structureType) {
        if (structureType != null && !structureType.isBlank()) {
            this.structureType = structureType.trim().toLowerCase();
        }
    }
    public boolean isComplete() { return currentIndex >= steps.size(); }

    public int getRemainingBlockCount() {
        return Math.max(0, steps.size() - currentIndex);
    }

    public int getCompletionPercent() {
        if (steps.isEmpty()) return 0;
        return Math.min(100, Math.round((currentIndex * 100.0f) / steps.size()));
    }

    /** Maps the next pending BuildStep's layer to the 7 human-readable construction stages. */
    public String getCurrentStageName() {
        if (isComplete()) return "Final Inspection";
        BuildStep next = peekNextStep();
        if (next == null || next.getLayer() == null) return "Foundation";
        return switch (next.getLayer().trim().toLowerCase()) {
            case "terrain", "clear", "prep", "support", "pillar", "foundation", "path" -> "Foundation";
            case "floor", "garden" -> "Floor";
            case "walls", "structure", "porch" -> "Walls";
            case "door", "window", "openings" -> "Doors & Windows";
            case "roof", "chimney" -> "Roof";
            case "interior", "decor", "lighting", "finishing" -> "Interior";
            default -> "Walls";
        };
    }

    public BuildPlan withRebasedOriginAndSteps(BlockPos newOrigin, List<BuildStep> newSteps, int foundationY) {
        BuildPlan copy = new BuildPlan(name, explanation, newOrigin, newSteps, approved, previewEnabled);
        copy.setCurrentIndex(0);
        copy.setDimensionId(this.dimensionId);
        copy.setTerrainPrepared(true);
        copy.setFoundationY(foundationY);
        copy.setStructureType(this.structureType);
        return copy;
    }

    /** Architectural stage order: terrain -> foundation -> floor -> walls -> openings -> roof -> interior -> lighting/decor. */
    public static int stageOrder(String layer) {
        if (layer == null) return 3;
        return switch (layer.trim().toLowerCase()) {
            case "terrain", "clear", "prep" -> 0;
            case "support", "pillar", "foundation", "path" -> 1;
            case "floor", "garden" -> 2;
            case "walls", "structure", "porch" -> 3;
            case "door", "window", "openings" -> 4;
            case "roof", "chimney" -> 5;
            case "interior", "decor" -> 6;
            case "lighting", "finishing" -> 7;
            default -> 3;
        };
    }

    public BuildStep peekNextStep() {
        return currentIndex < steps.size() ? steps.get(currentIndex) : null;
    }

    public void advanceStep() {
        if (currentIndex < steps.size()) {
            currentIndex++;
        }
    }

    public int countDestructiveSteps() {
        int count = 0;
        for (BuildStep step : steps) {
            if (step.isRequiresClearing() || "minecraft:air".equals(step.getBlockId())) {
                count++;
            }
        }
        return count;
    }

    public boolean requiresPermission(int largeThreshold) {
        return steps.size() > largeThreshold || countDestructiveSteps() > 0;
    }

    public Map<String, Integer> getMaterialCounts() {
        Map<String, Integer> tally = new LinkedHashMap<>();
        for (BuildStep step : steps) {
            String baseId = BlueprintParser.stripProperties(step.getBlockId());
            if ("minecraft:air".equals(baseId)) continue;
            tally.merge(baseId, 1, Integer::sum);
        }
        return tally;
    }

    public String toMaterialSummary() {
        Map<String, Integer> counts = getMaterialCounts();
        StringBuilder sb = new StringBuilder();
        int shown = 0;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (shown >= 6) {
                sb.append("...");
                break;
            }
            if (!sb.isEmpty()) sb.append(", ");
            String shortName = e.getKey().replace("minecraft:", "");
            sb.append(e.getValue()).append("x ").append(shortName);
            shown++;
        }
        return sb.toString();
    }

    public String toSummaryLine() {
        return name + " (" + width + "x" + height + "x" + depth + ", "
            + currentIndex + "/" + steps.size() + " blocks, "
            + (approved ? "Approved" : "Awaiting Approval") + ")";
    }

    /** Replaces matching block IDs using learned player material preferences. */
    public BuildPlan applyMaterialPreferences(Map<String, String> replacements) {
        if (replacements == null || replacements.isEmpty()) return this;
        List<BuildStep> updated = new ArrayList<>(steps.size());
        for (BuildStep step : steps) {
            String spec = step.getBlockId();
            int bracket = spec.indexOf('[');
            String baseId = bracket >= 0 ? spec.substring(0, bracket) : spec;
            String props = bracket >= 0 ? spec.substring(bracket) : "";
            String replacement = replacements.get(baseId);
            updated.add(replacement != null ? step.withBlockId(replacement + props) : step);
        }
        BuildPlan copy = new BuildPlan(name, explanation, origin, updated, approved, previewEnabled);
        copy.setCurrentIndex(currentIndex);
        copy.setDimensionId(this.dimensionId);
        return copy;
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putString("Name", name);
        tag.putString("Explanation", explanation);
        tag.putLong("Origin", origin.asLong());
        tag.putInt("Index", currentIndex);
        tag.putBoolean("Approved", approved);
        tag.putBoolean("Preview", previewEnabled);
        tag.putString("Dimension", dimensionId);
        tag.putBoolean("TerrainPrepared", terrainPrepared);
        tag.putInt("FoundationY", foundationY);
        tag.putString("StructureType", getStructureType());
        ListTag list = new ListTag();
        for (BuildStep step : steps) {
            list.add(step.toTag());
        }
        tag.put("Steps", list);
        return tag;
    }

    public static BuildPlan fromTag(CompoundTag tag) {
        if (tag == null || !tag.contains("Steps")) return null;
        List<BuildStep> steps = new ArrayList<>();
        ListTag list = tag.getList("Steps", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            steps.add(BuildStep.fromTag(list.getCompound(i)));
        }
        BuildPlan plan = new BuildPlan(
            tag.getString("Name"),
            tag.getString("Explanation"),
            BlockPos.of(tag.getLong("Origin")),
            steps,
            tag.getBoolean("Approved"),
            tag.getBoolean("Preview")
        );
        plan.setCurrentIndex(tag.getInt("Index"));
        if (tag.contains("Dimension")) {
            plan.setDimensionId(tag.getString("Dimension"));
        }
        if (tag.contains("TerrainPrepared")) {
            plan.setTerrainPrepared(tag.getBoolean("TerrainPrepared"));
        }
        if (tag.contains("FoundationY")) {
            plan.setFoundationY(tag.getInt("FoundationY"));
        }
        if (tag.contains("StructureType")) {
            plan.setStructureType(tag.getString("StructureType"));
        }
        return plan;
    }

    public void encodePreview(FriendlyByteBuf buf) {
        buf.writeUtf(name, 64);
        buf.writeUtf(explanation, 512);
        buf.writeBlockPos(origin);
        buf.writeVarInt(currentIndex);
        buf.writeBoolean(approved);
        buf.writeUtf(dimensionId, 64);
        buf.writeVarInt(Math.min(steps.size(), 400));
        int count = Math.min(steps.size(), 400);
        for (int i = 0; i < count; i++) {
            steps.get(i).encode(buf);
        }
    }

    public static BuildPlan decodePreview(FriendlyByteBuf buf) {
        String name = buf.readUtf(64);
        String explanation = buf.readUtf(512);
        BlockPos origin = buf.readBlockPos();
        int idx = buf.readVarInt();
        boolean approved = buf.readBoolean();
        String dim = buf.readUtf(64);
        int count = buf.readVarInt();
        List<BuildStep> steps = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            steps.add(BuildStep.decode(buf));
        }
        BuildPlan plan = new BuildPlan(name, explanation, origin, steps, approved, true);
        plan.setCurrentIndex(idx);
        plan.setDimensionId(dim);
        return plan;
    }
}
