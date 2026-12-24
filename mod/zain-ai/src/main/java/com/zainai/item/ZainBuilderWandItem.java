package com.zainai.item;

import com.zainai.area.AreaSelection;
import com.zainai.area.AreaTaskController;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Custom Zain Builder Wand item:
 * - Left-click a block to set Position 1 (without breaking the block).
 * - Right-click a block to set Position 2.
 * - Shift + Right-click air to clear the current selection.
 */
public final class ZainBuilderWandItem extends Item {
    public ZainBuilderWandItem(Properties props) {
        super(props);
    }

    @Override
    public boolean canAttackBlock(BlockState state, Level level, BlockPos pos, Player player) {
        return false; // Prevent breaking blocks while selecting Position 1
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Level level = ctx.getLevel();
        if (!level.isClientSide() && ctx.getPlayer() instanceof ServerPlayer sp) {
            BlockPos clicked = ctx.getClickedPos().immutable();
            String dim = level.dimension().location().toString();
            if (sp.isShiftKeyDown()) {
                AreaTaskController.clearSelection(sp);
            } else {
                AreaSelection sel = AreaTaskController.setPos2(sp, dim, clicked);
                if (sel != null) {
                    AreaTaskController.sendSelectionFeedback(sp, sel, "Position 2", clicked);
                }
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide());
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player.isShiftKeyDown()) {
            if (!level.isClientSide() && player instanceof ServerPlayer sp) {
                AreaTaskController.clearSelection(sp);
            }
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
        }
        if (!level.isClientSide() && player instanceof ServerPlayer sp) {
            AreaTaskController.syncToPlayer(sp, true);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("msg.zainai.wand.pos1"));
        tooltip.add(Component.translatable("msg.zainai.wand.pos2"));
        tooltip.add(Component.translatable("msg.zainai.wand.open_gui"));
        tooltip.add(Component.translatable("msg.zainai.wand.reset"));
        tooltip.add(Component.translatable("msg.zainai.wand.chat_hint"));
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        return true;
    }
}
