package com.github.poitchin.emeraldstreet.content;

import com.github.poitchin.emeraldstreet.market.Achievements;
import com.github.poitchin.emeraldstreet.server.TerminalService;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.stats.Stats;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Vintage Nether Fizz, in three states. Sealed, a use pops the cork: a pop and a shower of sparks and green sparkle ahead of whoever
 * opened it, seen by everyone nearby, and the bottle in hand is now an {@link Open} one, still the buyer's. Open, it's drunk, as long as
 * a potion takes, and feeds like a honey bottle, its vanilla twin. One is a warm glow and nothing more; another within
 * {@link #ROUND_TICKS} sways the world (vanilla's {@link MobEffects#NAUSEA}, longer with each bottle up to {@link #MOST_NAUSEA_TICKS}),
 * and one more while it sways puts the lights out for a moment ({@link MobEffects#BLINDNESS}). Each bottle brings a line over the
 * hotbar from its brewer, a reminder to drink responsibly that grows more nervous as the round goes on, so the drinker is warned before
 * it bites without being handed the rules. Milk clears it, as it clears any effect. Drunk, it leaves an {@link Empty} bottle, which is
 * good for nothing but throwing, like a snowball, to shatter where it lands.
 * <p>
 * Food leaves nothing on the drinker to say they've just had one, so the server remembers when each drinker last finished a bottle,
 * for a round's length; nothing is saved, and {@link #forget} drops it when the server stops. The celebration is the whole product,
 * which is why it's the one luxury people buy again.
 */
public class NetherFizzItem extends LuxuryItem {
    /** How fast an empty leaves the hand, in blocks a tick: a splash potion's is 0.5, a snowball's 1.5. */
    public static final float THROW_SPEED = 1.0F;
    /** A second between corks, so a stack is a celebration rather than a hose. */
    private static final int COOLDOWN_TICKS = 20;
    private static final int SPARKS = 24;
    private static final int SPARKLE = 14;
    /** How long after a bottle the next counts as another in the same round: a minute. */
    public static final int ROUND_TICKS = 60 * 20;
    /** How much longer the world sways for each bottle past the first: twenty seconds. */
    public static final int NAUSEA_TICKS = 20 * 20;
    /** The longest the world sways, however many more: a minute. */
    public static final int MOST_NAUSEA_TICKS = 60 * 20;
    /** The moment the lights go out: five seconds. */
    public static final int BLINDNESS_TICKS = 5 * 20;
    /**
     * How long an empty left by drinking settles before it can be thrown: a second. A held use key repeats once the drink ends, so
     * without it, holding the button through the last bottle would throw its empty straight away.
     */
    public static final int EMPTY_SETTLES_TICKS = 20;

    /** Each drinker's last bottle finished, by game time, while it's within a round. Server thread only; never saved. */
    private static final Map<UUID, Long> LAST_BOTTLE = new HashMap<>();

    /** How far into a round a bottle is: the first, the one that sways the world, or one more while it already sways. */
    public enum Round {
        FIRST, SWAYING, BLIND;

        /** The brewer's line over the hotbar for this bottle: a reminder to drink responsibly, more nervous each time. */
        String key() {
            return "emeraldstreet.fizz." + name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /** Where a bottle falls: swaying already makes it one more, and a bottle within a round of the last makes it another. */
    public static Round round(boolean drankRecently, boolean swaying) {
        return swaying ? Round.BLIND : drankRecently ? Round.SWAYING : Round.FIRST;
    }

    /** How long the world sways after a bottle past the first, from how long it had left (0 for not at all). */
    public static int nauseaAfter(int ticksLeft) {
        return Math.min(Math.max(ticksLeft, 0) + NAUSEA_TICKS, MOST_NAUSEA_TICKS);
    }

    /** Forgets every drinker's last bottle: called when the server stops. */
    public static void forget() {
        LAST_BOTTLE.clear();
    }

    public NetherFizzItem(Properties properties) {
        super(properties);
    }

    /**
     * Pops the cork: the pop and the spray, and one bottle from the hand comes back open, with whatever the sealed one carried, such
     * as who bought it.
     */
    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        ItemStack bottle = player.getItemInHand(hand);
        if (level instanceof ServerLevel server) {
            spray(server, player);
            server.playSound(null, player.getX(), player.getEyeY(), player.getZ(), ModSounds.FIZZ_POPPED.event(), SoundSource.PLAYERS, 1.0F,
                    0.9F + server.getRandom().nextFloat() * 0.2F);
        }
        player.getCooldowns().addCooldown(bottle, COOLDOWN_TICKS);
        // The bottle in hand is the one opened, in creative too: vanilla's filled-result would keep it sealed there and hand over a copy.
        ItemStack opened = bottle.transmuteCopy(ModContent.openNetherFizz(), 1);
        bottle.shrink(1);
        if (bottle.isEmpty()) {
            return InteractionResult.SUCCESS.heldItemTransformedTo(opened);
        }
        // Into the inventory beside the rest, or dropped at the feet with no room, as a filled bucket would be.
        if (!player.getInventory().add(opened)) {
            player.drop(opened, false, net.minecraft.util.Prediction.PREDICTED);
        }
        return InteractionResult.SUCCESS;
    }

    /**
     * An opened bottle, drunk by the item's consumable component like any drink: drunk to the end, the component feeds the drinker,
     * plays the sound, uses the bottle and hands back the empty, which settles a moment ({@link #EMPTY_SETTLES_TICKS}); then what the
     * round brings, and the brewer's reminder over the hotbar.
     */
    public static class Open extends LuxuryItem {
        public Open(Properties properties) {
            super(properties);
        }

        @Override
        public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity drinker) {
            if (level instanceof ServerLevel server) {
                drink(server, drinker);
            }
            // On both sides, so the client, which finishes the drink by its own count, doesn't throw the empty before the server says.
            if (drinker instanceof Player player) {
                player.getCooldowns().addCooldown(ModContent.emptyNetherFizz().getDefaultInstance(), EMPTY_SETTLES_TICKS);
            }
            return super.finishUsingItem(stack, level, drinker);
        }
    }

    /** The empty bottle: thrown, heavier than a snowball, it shatters on whatever it hits ({@link ThrownFizzBottle}). */
    public static class Empty extends LuxuryItem {
        public Empty(Properties properties) {
            super(properties);
        }

        @Override
        public InteractionResult use(Level level, Player player, InteractionHand hand) {
            ItemStack bottle = player.getItemInHand(hand);
            level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.SPLASH_POTION_THROW, SoundSource.PLAYERS, 0.5F,
                    0.4F / (level.getRandom().nextFloat() * 0.4F + 0.8F));
            if (level instanceof ServerLevel server) {
                // Thrown with a little force: twice a splash potion's speed, short of a snowball's, since a bottle is heavier, and only a
                // little upward, so it flies at what it's aimed at rather than lobbing over it.
                Projectile.spawnProjectileFromRotation(ThrownFizzBottle::new, server, bottle, player, -10.0F, THROW_SPEED, 1.0F);
            }
            player.awardStat(Stats.ITEM_USED.get(this));
            bottle.consume(1, player);
            return InteractionResult.SUCCESS;
        }
    }

    private static void drink(ServerLevel level, LivingEntity drinker) {
        long now = level.getGameTime();
        LAST_BOTTLE.values().removeIf(last -> now - last > ROUND_TICKS);
        Long last = LAST_BOTTLE.put(drinker.getUUID(), now);
        MobEffectInstance swaying = drinker.getEffect(MobEffects.NAUSEA);
        Round round = round(last != null, swaying != null);
        if (round != Round.FIRST) {
            drinker.addEffect(new MobEffectInstance(MobEffects.NAUSEA, nauseaAfter(swaying == null ? 0 : swaying.getDuration())));
        }
        if (round == Round.BLIND) {
            drinker.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, BLINDNESS_TICKS));
            if (drinker instanceof ServerPlayer serverPlayer) {
                TerminalService.award(serverPlayer, Achievements.LIQUIDATED);
            }
        }
        if (drinker instanceof Player player) {
            player.sendOverlayMessage(Component.translatable(round.key()));
        }
    }

    /** Sparks thrown forward along where the player looks, fanned out a little, then a cloud of green sparkle where they land. */
    private static void spray(ServerLevel level, Player player) {
        RandomSource random = level.getRandom();
        Vec3 look = player.getLookAngle();
        Vec3 mouth = player.getEyePosition().add(look.scale(0.6)).subtract(0, 0.2, 0);
        for (int i = 0; i < SPARKS; i++) {
            Vec3 direction = look.add(random.nextGaussian() * 0.15, 0.15 + random.nextGaussian() * 0.15, random.nextGaussian() * 0.15).normalize();
            // A count of 0 sends the offsets as the particle's velocity, scaled by the speed.
            level.sendParticles(ParticleTypes.FIREWORK, mouth.x, mouth.y, mouth.z, 0, direction.x, direction.y, direction.z,
                    0.25 + random.nextDouble() * 0.2);
        }
        Vec3 landing = mouth.add(look.scale(1.8));
        level.sendParticles(ParticleTypes.HAPPY_VILLAGER, landing.x, landing.y, landing.z, SPARKLE, 0.6, 0.4, 0.6, 0.0);
    }
}
