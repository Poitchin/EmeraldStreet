package com.github.poitchin.emeraldstreet.content;

import com.github.poitchin.emeraldstreet.Constants;
import com.github.poitchin.emeraldstreet.market.Exchange;
import com.github.poitchin.emeraldstreet.market.Luxury;
import com.github.poitchin.emeraldstreet.network.ClubMembers;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.jspecify.annotations.Nullable;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * The Emerald Club's mark: a small emerald after a paid-up member's name wherever the game writes it, in chat, over their
 * head and in the player list, as the rankings already show it. Membership is public there, so every client is told who is in.
 *
 * <p>The server keeps the online members, worked out from the exchange each second and sent to everyone when it changes and to each
 * player as they arrive. The client keeps what it was last sent. Each side decorates names with its own set ({@code mixin/PlayerMixin}
 * on a player's display name, {@code mixin/PlayerTabOverlayMixin} on the player list), so a singleplayer game's two sides never share
 * one. It's only words: the mark changes nothing a name is used for.
 */
public final class ClubMark {
    /** The emerald, one character of the {@code emeraldstreet:club} font, which draws vanilla's emerald at the height of a letter. */
    private static final String GLYPH = "";
    private static final FontDescription FONT = new FontDescription.Resource(Constants.id("club"));
    /** How often the server looks again, in ticks: a lapse or a new member shows within a second. */
    private static final int CHECK_TICKS = 20;

    /** The client's current server connection, set by {@code client/TerminalClient#init} so common code never names a client class. */
    public static Supplier<@Nullable Object> clientConnection = () -> null;

    private static volatile Set<UUID> server = Set.of();
    private static volatile Set<UUID> client = Set.of();
    private static volatile @Nullable Object clientFrom;

    private ClubMark() {
    }

    private static Set<UUID> clientMembers() {
        Object connection = clientConnection.get();
        return connection != null && connection == clientFrom ? client : Set.of();
    }

    /** The mark itself: the emerald, saying what it is when hovered. */
    public static Component mark() {
        return Component.literal(GLYPH).withStyle(style -> style.withFont(FONT).withColor(ChatFormatting.WHITE)
                .withHoverEvent(new HoverEvent.ShowText(Component.translatable("emeraldstreet.rankings.club"))));
    }

    /** The name with the mark after it, if this player is a paid-up member on their own side; otherwise the name as it was. */
    public static Component decorate(Player player, Component name) {
        Set<UUID> members = player.level().isClientSide() ? clientMembers() : server;
        return members.contains(player.getUUID()) ? withMark(name) : name;
    }

    /** A name for the client's player list, by the player's ID. */
    public static Component decorateClient(UUID player, Component name) {
        return clientMembers().contains(player) ? withMark(name) : name;
    }

    /** Whether the client was told this player is a member: the Terminal greets its own player as one. */
    public static boolean memberOnClient(UUID player) {
        return clientMembers().contains(player);
    }

    private static MutableComponent withMark(Component name) {
        return Component.empty().append(name).append(" ").append(mark());
    }

    /** What the server last sent this client, bound to the connection it came on. */
    public static void received(ClubMembers members) {
        client = Set.copyOf(members.members());
        clientFrom = clientConnection.get();
    }

    /**
     * Each second, on the server thread: the online players whose membership is paid this week. When that changed, everyone is told; a
     * newcomer is told by {@link #welcome} as they arrive.
     */
    public static void tick(MinecraftServer server, Exchange exchange) {
        if (server.getTickCount() % CHECK_TICKS != 0) {
            return;
        }
        Set<UUID> now = new HashSet<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (exchange.luxuryPaidUp(player.getUUID(), Luxury.EMERALD_CLUB)) {
                now.add(player.getUUID());
            }
        }
        if (now.equals(ClubMark.server)) {
            return;
        }
        ClubMark.server = Set.copyOf(now);
        ClientboundCustomPayloadPacket packet = packet();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            player.connection.send(packet);
        }
    }

    /** A player just arrived: who is in the club as they see it. */
    public static void welcome(ServerPlayer player) {
        player.connection.send(packet());
    }

    private static ClientboundCustomPayloadPacket packet() {
        return new ClientboundCustomPayloadPacket(new ClubMembers(java.util.List.copyOf(server)));
    }

    /** The server stopped: the next one starts with nobody marked. */
    public static void forget() {
        server = Set.of();
    }

    /** Clears client-side member cache on disconnect. */
    public static void clearClient() {
        client = Set.of();
        clientFrom = null;
    }
}
