package com.github.poitchin.emeraldstreet;

import com.github.poitchin.emeraldstreet.client.BankerVisorLayer;
import com.github.poitchin.emeraldstreet.client.BlockRenderers;
import com.github.poitchin.emeraldstreet.client.CertificateRenderer;
import com.github.poitchin.emeraldstreet.client.ClientWalletTooltip;
import com.github.poitchin.emeraldstreet.client.ClubCardRenderer;
import com.github.poitchin.emeraldstreet.client.DeedRenderer;
import com.github.poitchin.emeraldstreet.client.OfficeChairModel;
import com.github.poitchin.emeraldstreet.client.OfficeChairRenderer;
import com.github.poitchin.emeraldstreet.client.SettingsScreen;
import com.github.poitchin.emeraldstreet.client.TerminalClient;
import com.github.poitchin.emeraldstreet.content.ModContent;
import com.github.poitchin.emeraldstreet.content.WalletTooltip;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.VillagerRenderer;
import net.minecraft.client.renderer.entity.ZombieVillagerRenderer;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.entity.EntityTypes;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterClientTooltipComponentFactoriesEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RegisterPictureInPictureRenderersEvent;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.registration.HandlerThread;

import java.util.function.Consumer;

@Mod(value = Constants.MOD_ID, dist = Dist.CLIENT)
public class EmeraldStreetNeoForgeClient {

    public EmeraldStreetNeoForgeClient(IEventBus modBus, ModContainer container) {
        TerminalClient.init();
        NeoForge.EVENT_BUS.addListener(ClientPlayerNetworkEvent.LoggingOut.class, event -> TerminalClient.disconnected());
        NeoForge.EVENT_BUS.addListener(ClientChatReceivedEvent.System.class, event -> {
            if (!event.isOverlay() && !TerminalClient.showsChat(event.getMessage())) {
                event.setCanceled(true);
            }
        });
        // The settings, from the mods list's Config key or a key of their own.
        container.registerExtensionPoint(IConfigScreenFactory.class, (mod, last) -> new SettingsScreen(last));
        modBus.addListener(RegisterKeyMappingsEvent.class, event -> event.register(SettingsScreen.KEY));
        NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, event -> SettingsScreen.tick(Minecraft.getInstance()));
        modBus.addListener(RegisterClientPayloadHandlersEvent.class, event -> TerminalClient.registerReceivers(new TerminalClient.Receivers() {
            @Override
            public <T extends CustomPacketPayload> void receive(CustomPacketPayload.Type<T> type, Consumer<T> handler) {
                event.register(type, HandlerThread.MAIN, (payload, context) -> handler.accept(payload));
            }
        }));
        modBus.addListener(EntityRenderersEvent.RegisterRenderers.class,
                event -> {
                    BlockRenderers.register(event::registerBlockEntityRenderer);
                    event.registerEntityRenderer(ModContent.officeChair(), OfficeChairRenderer::new);
                    event.registerEntityRenderer(ModContent.thrownFizzBottle(), net.minecraft.client.renderer.entity.ThrownItemRenderer::new);
                });
        modBus.addListener(EntityRenderersEvent.AddLayers.class, event -> {
            VillagerRenderer villager = event.getRenderer(EntityTypes.VILLAGER);
            if (villager != null) {
                villager.addLayer(BankerVisorLayer.villager(villager));
            }
            ZombieVillagerRenderer zombieVillager = event.getRenderer(EntityTypes.ZOMBIE_VILLAGER);
            if (zombieVillager != null) {
                zombieVillager.addLayer(BankerVisorLayer.zombieVillager(zombieVillager));
            }
        });
        modBus.addListener(EntityRenderersEvent.RegisterLayerDefinitions.class,
                event -> event.registerLayerDefinition(OfficeChairModel.LAYER, OfficeChairModel::createBodyLayer));
        modBus.addListener(RegisterPictureInPictureRenderersEvent.class, event -> {
            event.register(ClubCardRenderer.State.class, ClubCardRenderer::new);
            event.register(CertificateRenderer.State.class, CertificateRenderer::new);
            event.register(DeedRenderer.State.class, DeedRenderer::new);
        });
        modBus.addListener(RegisterClientTooltipComponentFactoriesEvent.class,
                event -> event.register(WalletTooltip.class, ClientWalletTooltip::new));
    }
}
