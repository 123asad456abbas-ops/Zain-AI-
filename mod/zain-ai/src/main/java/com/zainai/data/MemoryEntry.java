package com.zainai.data;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;

/**
 * Single persistent memory record (adventure, preference, landmark, or promise).
 */
public final class MemoryEntry {
    public enum Category {
        ADVENTURE,
        PREFERENCE,
        LANDMARK,
        CONVERSATION,
        BUILD
    }

    private final Category category;
    private final String text;
    private final long epochMillis;

    public MemoryEntry(Category category, String text, long epochMillis) {
        this.category = category == null ? Category.ADVENTURE : category;
        this.text = text == null ? "" : text.trim();
        this.epochMillis = epochMillis;
    }

    public Category getCategory() {
        return category;
    }

    public String getText() {
        return text;
    }

    public long getEpochMillis() {
        return epochMillis;
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putString("Category", category.name());
        tag.putString("Text", text);
        tag.putLong("Time", epochMillis);
        return tag;
    }

    public static MemoryEntry fromTag(CompoundTag tag) {
        Category cat = Category.ADVENTURE;
        try {
            cat = Category.valueOf(tag.getString("Category"));
        } catch (IllegalArgumentException ignored) {}
        return new MemoryEntry(cat, tag.getString("Text"), tag.getLong("Time"));
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeEnum(category);
        buf.writeUtf(text, 256);
        buf.writeLong(epochMillis);
    }

    public static MemoryEntry decode(FriendlyByteBuf buf) {
        return new MemoryEntry(buf.readEnum(Category.class), buf.readUtf(256), buf.readLong());
    }
}
