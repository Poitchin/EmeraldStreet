package com.github.poitchin.emeraldstreet.content;

import net.minecraft.core.particles.ItemParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrowableItemProjectile;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;

/**
 * An empty bottle of Nether Fizz in flight, thrown by {@link NetherFizzItem.Empty}. Thrown harder than a splash potion and falling as one does, it shatters on the
 * first block or creature it meets: the sound of breaking glass and a burst of green shards, and nothing left to pick up. A creature
 * hit is knocked back and takes no harm, as from a snowball, so a bottle bought in the Shop is no weapon.
 */
public class ThrownFizzBottle extends ThrowableItemProjectile {
    /** The entity event that tells clients to scatter the shards, the same number vanilla's snowball uses. */
    private static final byte SHATTERED = 3;
    private static final int SHARDS = 10;

    public ThrownFizzBottle(EntityType<? extends ThrownFizzBottle> type, Level level) {
        super(type, level);
    }

    public ThrownFizzBottle(Level level, LivingEntity thrower, ItemStack bottle) {
        super(ModContent.thrownFizzBottle(), thrower, level, bottle);
    }

    @Override
    protected Item getDefaultItem() {
        return ModContent.emptyNetherFizz();
    }

    /** A splash potion's weight: it drops sooner than a snowball. */
    @Override
    protected double getDefaultGravity() {
        return 0.05;
    }

    @Override
    protected void onHitEntity(EntityHitResult hit) {
        super.onHitEntity(hit);
        hit.getEntity().hurt(damageSources().thrown(this, getOwner()), 0.0F);
    }

    @Override
    protected void onHit(HitResult hit) {
        super.onHit(hit);
        if (!level().isClientSide()) {
            level().playSound(null, getX(), getY(), getZ(), SoundEvents.GLASS_BREAK, SoundSource.NEUTRAL, 1.0F,
                    0.9F + random.nextFloat() * 0.2F);
            level().broadcastEntityEvent(this, SHATTERED);
            discard();
        }
    }

    @Override
    public void handleEntityEvent(byte event) {
        if (event != SHATTERED) {
            super.handleEntityEvent(event);
            return;
        }
        ItemParticleOption shard = new ItemParticleOption(ParticleTypes.ITEM, getItem().getItem());
        for (int i = 0; i < SHARDS; i++) {
            level().addParticle(shard, getX(), getY(), getZ(), (random.nextDouble() - 0.5) * 0.2, random.nextDouble() * 0.15,
                    (random.nextDouble() - 0.5) * 0.2);
        }
    }
}
