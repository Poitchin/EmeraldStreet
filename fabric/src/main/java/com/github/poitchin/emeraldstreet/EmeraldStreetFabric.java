package com.github.poitchin.emeraldstreet;

import com.github.poitchin.emeraldstreet.content.ModContent;
import com.github.poitchin.emeraldstreet.content.VillageExchange;
import com.github.poitchin.emeraldstreet.network.Payloads;
import com.github.poitchin.emeraldstreet.server.CoverClaims;
import com.github.poitchin.emeraldstreet.server.DataFolder;
import com.github.poitchin.emeraldstreet.server.ModCommands;
import com.github.poitchin.emeraldstreet.server.ModLoot;
import com.github.poitchin.emeraldstreet.server.TerminalService;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.creativetab.v1.FabricCreativeModeTab;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.loot.v3.LootTableEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.api.object.builder.v1.world.poi.PoiHelper;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;

import java.util.function.Supplier;

public class EmeraldStreetFabric implements ModInitializer {

    @Override
    public void onInitialize() {
        DataFolder.modLoaded = FabricLoader.getInstance()::isModLoaded;
        ModContent.tabBuilder = () -> FabricCreativeModeTab.builder().displayItems((parameters, output) -> ModContent.tabItems().forEach(output::accept));
        ModContent.register(EmeraldStreetFabric::register);
        PoiHelper.register(ModContent.BANKER_ID, 1, 1, ModContent.terminal(), ModContent.gildedTerminal());

        PayloadTypeRegistry.serverboundPlay().register(Payloads.SERVERBOUND.type(), Payloads.SERVERBOUND.codec());
        Payloads.CLIENTBOUND.forEach(EmeraldStreetFabric::registerClientbound);
        ServerPlayNetworking.registerGlobalReceiver(Payloads.SERVERBOUND.type(),
                (action, context) -> TerminalService.handle(context.player(), action));

        ServerTickEvents.END_SERVER_TICK.register(TerminalService::tick);
        // Before the level loads, so before any village is generated.
        ServerLifecycleEvents.SERVER_STARTING.register(server -> VillageExchange.addToVillages(server.registryAccess()));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> TerminalService.stopped());
        // A policy's claims: what was on them before a totem gets its say, claimed once the death is certain.
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
            if (entity instanceof ServerPlayer player) {
                CoverClaims.dying(player);
            }
            return true;
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof ServerPlayer player) {
                CoverClaims.died(player, source);
            }
        });
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> TerminalService.respawned(newPlayer));
        LootTableEvents.MODIFY.register((key, tableBuilder, source, registries) ->
                ModLoot.modify(key.identifier(), tableBuilder::withPool));
        CommandRegistrationCallback.EVENT.register((dispatcher, buildContext, selection) -> ModCommands.register(dispatcher));
    }

    @SuppressWarnings("unchecked")
    private static <T> void register(ResourceKey<? extends Registry<T>> key, Identifier id, Supplier<T> value) {
        Registry<T> registry = (Registry<T>) BuiltInRegistries.REGISTRY.getValueOrThrow((ResourceKey) key);
        Registry.register(registry, id, value.get());
    }

    private static <T extends CustomPacketPayload> void registerClientbound(Payloads.Payload<T> payload) {
        PayloadTypeRegistry.clientboundPlay().register(payload.type(), payload.codec());
    }
}
