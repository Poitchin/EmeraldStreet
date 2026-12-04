package com.github.poitchin.emeraldstreet.content;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PostSpawnProcessor;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * The executive chair as an item: used on the top of a block, it sets an {@link OfficeChair} down there, as vanilla's cushion item does,
 * where it would stand, with no other chair in its way. It faces whoever set it down, at whatever angle they stood; a cushion turns to
 * the nearest of four ways, but a chair that swivels has no reason to. Its tooltip is a luxury's.
 */
public class OfficeChairItem extends LuxuryItem {
    private static final double COLLISION_SHAPE_RAYCAST_EPSILON = 0.001;

    public OfficeChairItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        UseOnContext recalculated = recalculateContextForSpecialCollisionShapes(context);
        if (recalculated.getClickedFace() != Direction.UP) {
            return InteractionResult.FAIL;
        }
        Level level = context.getLevel();
        BlockPlaceContext place = new BlockPlaceContext(recalculated);
        BlockPos at = place.getClickedPos();
        Vec3 standing = Vec3.atCenterOfWithY(at, recalculated.getClickLocation().y);
        AABB box = ModContent.officeChair().getSpawnAABB(standing);
        if (!OfficeChair.canBePlacedAt(level, box)) {
            return InteractionResult.FAIL;
        }
        ItemStack stack = context.getItemInHand();
        if (level instanceof ServerLevel server) {
            if (!server.getEntitiesOfClass(OfficeChair.class, box).isEmpty()) {
                return InteractionResult.FAIL;
            }
            PostSpawnProcessor<OfficeChair> config = EntityType.createDefaultStackConfig(server, stack, context.getPlayer());
            OfficeChair chair = ModContent.officeChair().create(server, config, at, EntitySpawnReason.SPAWN_ITEM_USE, true, true);
            if (chair == null) {
                return InteractionResult.FAIL;
            }
            chair.snapTo(standing, Mth.wrapDegrees(place.getRotation() + 180.0F), 0.0F);
            server.addFreshEntity(chair);
            chair.destroyIfInFire(server);
            level.playSound(null, chair.getX(), chair.getY(), chair.getZ(), ModSounds.OFFICE_CHAIR_PLACE.event(), SoundSource.BLOCKS, 0.75F, 0.8F);
            chair.gameEvent(GameEvent.ENTITY_PLACE, context.getPlayer());
            stack.consume(1, place.getPlayer());
        }
        return InteractionResult.SUCCESS;
    }

    /** As the cushion's: a click on a cauldron, hopper or composter sets the chair on what it stands on there, not on the rim. */
    private static UseOnContext recalculateContextForSpecialCollisionShapes(UseOnContext context) {
        Player player = context.getPlayer();
        if (player == null) {
            return context;
        }
        Level level = context.getLevel();
        BlockPos clicked = context.getClickedPos();
        BlockState state = level.getBlockState(clicked);
        if (!state.is(BlockTags.CUSHION_USES_COLLISION_SHAPE)) {
            return context;
        }
        Vec3 from = player.getEyePosition();
        Vec3 ray = context.getClickLocation().subtract(from);
        Vec3 to = context.getClickLocation().add(ray.normalize().scale(COLLISION_SHAPE_RAYCAST_EPSILON));
        BlockHitResult hit = state.getCollisionShape(level, clicked).clip(from, to, clicked);
        return hit == null ? context : new UseOnContext(player, context.getHand(), hit);
    }
}
