package com.zainai.item;

import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainState;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * Recall horn item: right-click to call Zain back to the player (or summon if missing).
 */
public final class CompanionHornItem extends Item {
    public CompanionHornItem(Properties props) {
        super(props);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!level.isClientSide && level instanceof ServerLevel serverLevel && player instanceof ServerPlayer sp) {
            ZainEntity zain = ZainEntity.findOrSummon(serverLevel, sp);
            if (zain != null) {
                zain.recallToOwner(sp);
                zain.setZainState(ZainState.RETURN_TO_PLAYER);
                sp.displayClientMessage(Component.translatable("msg.zainai.recalled"), true);
            }
            player.getCooldowns().addCooldown(this, 40);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }
}
