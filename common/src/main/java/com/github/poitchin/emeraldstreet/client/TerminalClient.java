package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.content.CertificateItem;
import com.github.poitchin.emeraldstreet.content.BankCardItem;
import com.github.poitchin.emeraldstreet.content.ClubCardItem;
import com.github.poitchin.emeraldstreet.content.EstateDeedItem;
import com.github.poitchin.emeraldstreet.content.ClubMark;
import com.github.poitchin.emeraldstreet.network.ClubMembers;
import com.github.poitchin.emeraldstreet.network.MerchantShop;
import com.github.poitchin.emeraldstreet.content.HandbookItem;
import com.github.poitchin.emeraldstreet.content.NewspaperItem;
import com.github.poitchin.emeraldstreet.network.TerminalActivity;
import com.github.poitchin.emeraldstreet.network.TerminalClosed;
import com.github.poitchin.emeraldstreet.network.TerminalRankings;
import com.github.poitchin.emeraldstreet.network.TerminalCompany;
import com.github.poitchin.emeraldstreet.network.TerminalGlance;
import com.github.poitchin.emeraldstreet.content.TerminalBlockEntity;
import com.github.poitchin.emeraldstreet.network.TerminalNotice;
import com.github.poitchin.emeraldstreet.network.TerminalStatement;
import com.github.poitchin.emeraldstreet.network.TerminalUpdate;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.function.Consumer;

/** Client-side packet handling. Only loaders' client entrypoints may refer to this class. */
public final class TerminalClient {
    private TerminalClient() {
    }

    /** A loader's way of handling a packet on the client's main thread, as a method reference: a generic method can't be a lambda. */
    public interface Receivers {
        <T extends CustomPacketPayload> void receive(CustomPacketPayload.Type<T> type, Consumer<T> handler);
    }

    /** What the client does with each packet the server sends ({@code network/Payloads.CLIENTBOUND}). */
    public static void registerReceivers(Receivers receivers) {
        receivers.receive(TerminalUpdate.TYPE, TerminalClient::onUpdate);
        receivers.receive(TerminalClosed.TYPE, TerminalClient::onClosed);
        receivers.receive(TerminalNotice.TYPE, TerminalClient::onNotice);
        receivers.receive(TerminalRankings.TYPE, TerminalClient::onRankings);
        receivers.receive(TerminalStatement.TYPE, TerminalClient::onStatement);
        receivers.receive(TerminalActivity.TYPE, TerminalClient::onActivity);
        receivers.receive(TerminalCompany.TYPE, TerminalClient::onCompany);
        receivers.receive(TerminalGlance.TYPE, TerminalClient::onGlance);
        receivers.receive(ClubMembers.TYPE, ClubMark::received);
        receivers.receive(MerchantShop.TYPE, shop -> MerchantShop.received(shop.containerId(), shop.shop()));
    }

    /** Clears connection-scoped client state and level caches on disconnect / world leave. */
    public static void disconnected() {
        Glance.clear();
        ClubMark.clearClient();
        TerminalAmbience.clear();
        TickerTapeRenderer.clearCaches();
        MerchantShop.clearClient();
        TerminalApp.lastSent = null;
        NoticeStrip.INSTANCE.clear();
    }

    public static void onUpdate(TerminalUpdate update) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.gui.screen() instanceof TerminalScreen screen) {
            screen.apply(update);
        } else if (update.opening()) {
            minecraft.gui.setScreen(new TerminalScreen(update));
        }
    }

    public static void onRankings(TerminalRankings rankings) {
        if (Minecraft.getInstance().gui.screen() instanceof TerminalScreen screen) {
            screen.applyRankings(rankings);
        }
    }

    public static void onStatement(TerminalStatement statement) {
        if (Minecraft.getInstance().gui.screen() instanceof TerminalScreen screen) {
            screen.applyStatement(statement);
        }
    }

    public static void onActivity(TerminalActivity activity) {
        if (Minecraft.getInstance().gui.screen() instanceof TerminalScreen screen) {
            screen.applyActivity(activity);
        }
    }

    public static void onCompany(TerminalCompany company) {
        if (Minecraft.getInstance().gui.screen() instanceof TerminalScreen screen) {
            screen.applyCompany(company);
        }
    }

    /** Whether a message the server sent goes in the chat: the player can turn the mod's own lines off. */
    public static boolean showsChat(Component message) {
        return ClientPrefs.showsChat(message);
    }

    /** Sets up what the client does for common code: opening a paper's page and the handbook, holding up a club card. Called from each loader's client entrypoint. */
    public static void init() {
        NewspaperItem.reader = NewspaperScreen::open;
        HandbookItem.reader = HandbookScreen::open;
        ClubCardItem.viewer = ClubCardScreen::open;
        BankCardItem.viewer = BankCardScreen::open;
        CertificateItem.viewer = CertificateScreen::open;
        EstateDeedItem.viewer = DeedScreen::open;
        TerminalBlockEntity.ambience = TerminalAmbience::tick;
        ClubMark.clientConnection = () -> Minecraft.getInstance().getConnection();
    }

    /**
     * A notice, at the foot of the Terminal's screen: at once if it's open, with a sound, and otherwise when it's next opened, silently. An urgent one rings the mod's bell, a margin warning or call a bass note, and a fill chimes, each one of the mod's own sound
     * events, which a resource pack can replace.
     */
    public static void onNotice(TerminalNotice notice) {
        TerminalScreen screen = Minecraft.getInstance().gui.screen() instanceof TerminalScreen open ? open : null;
        // The Settings page can keep these to urgent notices, or off. The Inbox has every notice whichever, and shows it already if open.
        if (ClientPrefs.showsNotice(ClientPrefs.notices(), notice.urgent()) && (screen == null || !screen.showingInbox())) {
            NoticeStrip.INSTANCE.add(notice);
        }
        if (screen != null) {
            TerminalSounds.notice(notice.key(), notice.urgent());
        }
    }

    /** The market at a glance, kept for the tape and the Terminal's face. */
    public static void onGlance(TerminalGlance glance) {
        Glance.receive(glance);
    }

    public static void onClosed(TerminalClosed closed) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.gui.screen() instanceof TerminalScreen) {
            minecraft.gui.setScreen(null);
        }
    }
}
