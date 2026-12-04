package com.github.poitchin.emeraldstreet.content;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ItemParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Continuation;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.BlockAttachedEntity;
import net.minecraft.world.entity.decoration.Cushion;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * The corner office's executive chair: a high-backed leather chair on a swivel base. It's an entity standing on a block, built the
 * way vanilla's {@link Cushion} is, so it has no block outline and faces any way: set down by {@link OfficeChairItem} facing whoever
 * placed it, it stays while something under it holds it up, as a cushion does, and drops as its item when that goes, when it burns,
 * when lightning strikes it, or when it's punched (in creative, a punch takes it without a drop). Used by hand, the player sits in
 * it, the chair itself carrying them, at the cushion's height.
 *
 * <p>The base stays as it was set down and only the seat turns: the entity's yaw is the base's, and {@link #swivel()} how far the
 * seat is turned from it, synced to every client and saved, so a structure that turns the chair turns its seat with it. While
 * someone sits, the seat turns with their body, settling onto it as they sit down; when they get up it stays where they left it.
 */
public class OfficeChair extends BlockAttachedEntity {
    /** The cushion's top, in blocks: where the sitter sits. Move it with the model's seat. */
    public static final float SEAT_HEIGHT = 9.0F / 16.0F;
    private static final EntityDataAccessor<Float> DATA_SWIVEL = SynchedEntityData.defineId(OfficeChair.class, EntityDataSerializers.FLOAT);
    private static final int LIGHTNING_DROP_INVULNERABLE_TICKS = 20;
    /** How much of what's left of the turn a seat makes in a tick as it settles under someone sitting down, or as a client catches up. */
    private static final float SETTLE = 0.5F;

    /** Where the seat faces now and a tick ago, in degrees, on each side; on a client what is drawn. */
    private float seatYaw;
    private float seatYawO;
    /** How far the seat is still turned from the sitter's body as it settles under them. */
    private float lag;
    private boolean placed;
    private boolean turnedThisTick;
    private @Nullable Entity followed;

    public OfficeChair(EntityType<? extends OfficeChair> type, Level level) {
        super(type, level);
    }

    /** How far the seat is turned from the base, in degrees. */
    public float swivel() {
        return entityData.get(DATA_SWIVEL);
    }

    /** Where the seat faces, in degrees, as of `partialTicks` into this tick. */
    public float seatYaw(float partialTicks) {
        return placed ? Mth.rotLerp(partialTicks, seatYawO, seatYaw) : getYRot() + swivel();
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(DATA_SWIVEL, 0.0F);
    }

    @Override
    public void tick() {
        super.tick();
        if (isRemoved()) {
            return;
        }
        seatYawO = seatYaw;
        turnedThisTick = false;
        if (!placed) {
            seatYaw = seatYawO = getYRot() + swivel();
            placed = true;
        }
        if (getFirstPassenger() == null) {
            turnSeat(null);
        }
    }

    /** The sitter has had its tick, so its body faces where it will be drawn: the seat turns to it now, not a tick behind. */
    @Override
    protected void positionRider(Entity passenger, Entity.MoveFunction moveFunction) {
        super.positionRider(passenger, moveFunction);
        if (placed && passenger == getFirstPassenger()) {
            turnSeat(passenger);
        }
    }

    /**
     * Turns the seat once a tick: with someone in it, to their body, the gap left as they sat down closing by {@link #SETTLE} each
     * tick; empty, toward the yaw the server synced, which on the server is where the seat already is. The server keeps its turn in
     * {@link #DATA_SWIVEL}. Each client follows its own copy of the sitter, so the seat never lags behind the body it's drawn under.
     */
    private void turnSeat(@Nullable Entity sitter) {
        if (turnedThisTick) {
            return;
        }
        turnedThisTick = true;
        if (sitter != null) {
            float body = sitter instanceof LivingEntity living ? living.yBodyRot : sitter.getYRot();
            if (sitter != followed) {
                lag = Mth.wrapDegrees(seatYaw - body);
            }
            lag = Math.abs(lag) < 0.5F ? 0.0F : lag * (1.0F - SETTLE);
            seatYaw = body + lag;
        } else {
            float gap = Mth.wrapDegrees(getYRot() + swivel() - seatYaw);
            seatYaw += Math.abs(gap) < 0.5F ? gap : gap * SETTLE;
        }
        followed = sitter;
        if (!level().isClientSide()) {
            float turned = Mth.wrapDegrees(seatYaw - getYRot());
            if (Math.abs(Mth.wrapDegrees(turned - swivel())) > 0.05F) {
                entityData.set(DATA_SWIVEL, turned);
            }
        }
    }

    /** A structure placed mirrored mirrors the seat's turn as well as the base's. */
    @Override
    public float mirror(Mirror mirror) {
        if (mirror != Mirror.NONE) {
            entityData.set(DATA_SWIVEL, -swivel());
        }
        return super.mirror(mirror);
    }

    // -- Sitting, as on a cushion. ------------------------------------------------------------------------------------------------

    @Override
    public InteractionResult interact(Player player, InteractionHand hand, Vec3 location) {
        if (player.isSecondaryUseActive() || isVehicle()) {
            return InteractionResult.PASS;
        } else if (!level().isClientSide() && player.startRiding(this)) {
            playSound(ModSounds.OFFICE_CHAIR_SIT.event(), 1.0F, 1.0F);
            return InteractionResult.SUCCESS_SERVER;
        } else {
            return InteractionResult.CONSUME;
        }
    }

    @Override
    protected void removePassenger(Entity passenger) {
        super.removePassenger(passenger);
        if (!level().isClientSide() && getRemovalReason() == null) {
            playSound(ModSounds.OFFICE_CHAIR_GET_UP.event(), 1.0F, 1.0F);
        }
    }

    /**
     * Off the chair's front, sides or back, as the seat faces, where there's room and a floor; otherwise wherever vanilla would put
     * them. A cushion lets its sitter stand up on top of it, but the chair is half again as tall as a block and nothing to stand on.
     */
    @Override
    public Vec3 getDismountLocationForPassenger(LivingEntity passenger) {
        Optional<BlockPos> found = dismountCandidate(
                blockPosition(),
                Direction.fromYRot(seatYaw(1.0F)),
                at -> level().getBlockState(at).getCollisionShape(level(), at).isEmpty(),
                at -> !level().getBlockState(at).getCollisionShape(level(), at).isEmpty());
        return found.map(Vec3::atBottomCenterOf).orElseGet(() -> super.getDismountLocationForPassenger(passenger));
    }

    /** First horizontal neighbour with two open blocks (preferring one with a floor underneath): front, right, left, then back. */
    public static Optional<BlockPos> dismountCandidate(BlockPos chair, Direction facing, Predicate<BlockPos> isOpen, Predicate<BlockPos> hasFloor) {
        List<Direction> order = List.of(facing, facing.getClockWise(), facing.getCounterClockWise(), facing.getOpposite());
        for (Direction dir : order) {
            BlockPos candidate = chair.relative(dir);
            if (isOpen.test(candidate) && isOpen.test(candidate.above()) && hasFloor.test(candidate.below())) {
                return Optional.of(candidate);
            }
        }
        for (Direction dir : order) {
            BlockPos candidate = chair.relative(dir);
            if (isOpen.test(candidate) && isOpen.test(candidate.above())) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    // -- Breaking, burning and dropping, as a cushion does. -----------------------------------------------------------------------

    @Override
    public void dropItem(ServerLevel level, @Nullable Entity causedBy) {
        playSound(ModSounds.OFFICE_CHAIR_BREAK.event(), 1.0F, 1.0F);
        showBreakingParticles(level);
        if (level.getGameRules().get(GameRules.ENTITY_DROPS) && !(causedBy instanceof Player player && player.hasInfiniteMaterials())) {
            ItemStack stack = new ItemStack(ModContent.officeChairItem());
            stack.set(DataComponents.CUSTOM_NAME, getCustomName());
            ItemEntity item = spawnAtLocation(level, stack);
            if (item != null && causedBy instanceof LightningBolt) {
                item.setInvulnerableTime(LIGHTNING_DROP_INVULNERABLE_TICKS);
            }
        }
    }

    private static boolean isBreakingDeniedFor(DamageSource source) {
        return source.getEntity() instanceof Player player && !player.mayBuild();
    }

    private boolean isBreakingDeniedAtPosFor(ServerLevel level, DamageSource source) {
        return source.getEntity() instanceof Player player && !level.mayInteract(player, pos);
    }

    @Override
    public boolean hurtServer(ServerLevel level, DamageSource source, float damage) {
        return !isBreakingDeniedFor(source) && !isBreakingDeniedAtPosFor(level, source) && super.hurtServer(level, source, damage);
    }

    @Override
    public boolean hurtClient(DamageSource source) {
        return !isBreakingDeniedFor(source) && super.hurtClient(source);
    }

    @Override
    public ItemStack getPickResult() {
        return new ItemStack(ModContent.officeChairItem());
    }

    @Override
    protected void tickAtCheckInterval() {
        if (level() instanceof ServerLevel level) {
            BlockPos at = blockPosition();
            FluidState fluid = level.getBlockState(at).getFluidState();
            if (collidedWithFluid(fluid, at, position(), position())) {
                fluid.entityInside(level, at, this, insideEffectCollector);
                insideEffectCollector.applyAndClear(this);
            }
            destroyIfInFire(level);
        }
    }

    public void destroyIfInFire(ServerLevel level) {
        if (!isRemoved()) {
            level.findBlocksIn(getBoundingBox().nextDeflated()).filterState(state -> state.is(BlockTags.FIRE)).forEachUntil((at, state) -> {
                hurtServer(level, damageSources().inFire(), 1.0F);
                return Continuation.ABORT;
            });
        }
    }

    @Override
    public void thunderHit(ServerLevel level, LightningBolt lightningBolt) {
        if (!isRemoved()) {
            kill(level, lightningBolt);
            dropItem(level, lightningBolt);
        }
    }

    /** Leather scraps: the item model's particle, the chair's leather. */
    private void showBreakingParticles(ServerLevel level) {
        level.sendParticles(new ItemParticleOption(ParticleTypes.ITEM, ModContent.officeChairItem()), getX(), getY(0.5), getZ(), 10,
                getBbWidth() / 4.0F, getBbHeight() / 4.0F, getBbWidth() / 4.0F, 0.05);
    }

    // -- Standing on a block, as a cushion does. ----------------------------------------------------------------------------------

    /** Whether a chair can be set down in this box: something under it to stand on, and its feet not sunk into a block. */
    public static boolean canBePlacedAt(Level level, AABB box) {
        return Cushion.canBePlacedAt(level, box);
    }

    @Override
    public boolean survives() {
        return Cushion.wouldSurviveAt(level(), getBoundingBox());
    }

    @Override
    public void setPos(double x, double y, double z) {
        setPosRaw(x, y, z);
        super.setPos(x, y, z);
    }

    @Override
    protected void recalculateBoundingBox() {
        setBoundingBox(makeBoundingBox());
    }

    @Override
    protected void addAdditionalSaveData(ValueOutput output) {
        super.addAdditionalSaveData(output);
        output.putFloat("swivel", swivel());
    }

    @Override
    protected void readAdditionalSaveData(ValueInput input) {
        super.readAdditionalSaveData(input);
        entityData.set(DATA_SWIVEL, Mth.wrapDegrees(input.getFloatOr("swivel", 0.0F)));
        placed = false;
    }
}
