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
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.BlockEntityRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.ClientTooltipComponentCallback;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.LivingEntityRenderLayerRegistrationCallback;
import net.fabricmc.fabric.api.client.rendering.v1.ModelLayerRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.PictureInPictureRendererRegistry;
import com.github.poitchin.emeraldstreet.content.ModContent;
import com.github.poitchin.emeraldstreet.content.WalletTooltip;
import net.minecraft.client.renderer.entity.VillagerRenderer;
import net.minecraft.client.renderer.entity.ZombieVillagerRenderer;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.function.Consumer;

public class EmeraldStreetFabricClient implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        TerminalClient.init();
        TerminalClient.registerReceivers(EmeraldStreetFabricClient::receive);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> TerminalClient.disconnected());
        ClientReceiveMessageEvents.ALLOW_GAME.register((message, overlay) -> overlay || TerminalClient.showsChat(message));
        KeyMappingHelper.registerKeyMapping(SettingsScreen.KEY);
        ClientTickEvents.END_CLIENT_TICK.register(SettingsScreen::tick);
        BlockRenderers.register(BlockEntityRendererRegistry::register);
        ModelLayerRegistry.registerModelLayer(OfficeChairModel.LAYER, OfficeChairModel::createBodyLayer);
        EntityRendererRegistry.register(ModContent.officeChair(), OfficeChairRenderer::new);
        EntityRendererRegistry.register(ModContent.thrownFizzBottle(), net.minecraft.client.renderer.entity.ThrownItemRenderer::new);
        LivingEntityRenderLayerRegistrationCallback.EVENT.register((type, renderer, layers, context) -> {
            if (renderer instanceof VillagerRenderer villager) {
                layers.register(BankerVisorLayer.villager(villager));
            } else if (renderer instanceof ZombieVillagerRenderer zombieVillager) {
                layers.register(BankerVisorLayer.zombieVillager(zombieVillager));
            }
        });
        PictureInPictureRendererRegistry.register(context -> new ClubCardRenderer());
        PictureInPictureRendererRegistry.register(context -> new CertificateRenderer());
        PictureInPictureRendererRegistry.register(context -> new DeedRenderer());
        ClientTooltipComponentCallback.EVENT.register(data -> data instanceof WalletTooltip wallet ? new ClientWalletTooltip(wallet) : null);
    }

    private static <T extends CustomPacketPayload> void receive(CustomPacketPayload.Type<T> type, Consumer<T> handler) {
        ClientPlayNetworking.registerGlobalReceiver(type, (payload, context) -> handler.accept(payload));
    }
}
