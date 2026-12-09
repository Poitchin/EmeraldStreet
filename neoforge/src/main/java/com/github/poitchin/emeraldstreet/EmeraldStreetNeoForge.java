package com.github.poitchin.emeraldstreet;

import com.github.poitchin.emeraldstreet.content.ModContent;
import com.github.poitchin.emeraldstreet.content.VillageExchange;
import com.github.poitchin.emeraldstreet.network.Payloads;
import com.github.poitchin.emeraldstreet.server.CoverClaims;
import com.github.poitchin.emeraldstreet.server.DataFolder;
import com.github.poitchin.emeraldstreet.server.ModCommands;
import com.github.poitchin.emeraldstreet.server.ModLoot;
import com.github.poitchin.emeraldstreet.server.TerminalService;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.LootTableLoadEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import net.neoforged.neoforge.registries.RegisterEvent;

import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Mod(Constants.MOD_ID)
public class EmeraldStreetNeoForge {

    public EmeraldStreetNeoForge(IEventBus modBus) {
        DataFolder.modLoaded = id -> ModList.get().isLoaded(id);
        ModContent.tabBuilder = () -> CreativeModeTab.builder().displayItems((parameters, output) -> ModContent.tabItems().forEach(output::accept));
        modBus.addListener(RegisterEvent.class, event -> {
            // Each value is only made during its own registry's event.
            ModContent.register(new ModContent.Registrar() {
                @Override
                public <T> void register(ResourceKey<? extends Registry<T>> registry, Identifier id, Supplier<T> value) {
                    event.register(registry, id, value);
                }
            });
            event.register(Registries.POINT_OF_INTEREST_TYPE, ModContent.BANKER_ID, () -> new PoiType(
                    Stream.of(ModContent.terminal(), ModContent.gildedTerminal())
                            .flatMap(block -> block.getStateDefinition().getPossibleStates().stream()).collect(Collectors.toUnmodifiableSet()), 1, 1));
        });
        modBus.addListener(RegisterPayloadHandlersEvent.class, event -> {
            PayloadRegistrar registrar = event.registrar("1");
            registrar.playToServer(Payloads.SERVERBOUND.type(), Payloads.SERVERBOUND.codec(), (action, context) -> {
                if (context.player() instanceof ServerPlayer player) {
                    TerminalService.handle(player, action);
                }
            });
            for (Payloads.Payload<?> payload : Payloads.CLIENTBOUND) {
                playToClient(registrar, payload);
            }
        });

        NeoForge.EVENT_BUS.addListener(ServerTickEvent.Post.class, event -> TerminalService.tick(event.getServer()));
        // Before the level loads, so before any village is generated.
        NeoForge.EVENT_BUS.addListener(ServerAboutToStartEvent.class, event -> VillageExchange.addToVillages(event.getServer().registryAccess()));
        NeoForge.EVENT_BUS.addListener(ServerStoppedEvent.class, event -> TerminalService.stopped());
        // A policy's claims. Last, and never for a death another mod cancelled; before the drops, after any totem.
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, false, LivingDeathEvent.class, event -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                CoverClaims.dying(player);
                CoverClaims.died(player, event.getSource());
            }
        });
        NeoForge.EVENT_BUS.addListener(PlayerEvent.PlayerRespawnEvent.class, event -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                TerminalService.respawned(player);
            }
        });
        NeoForge.EVENT_BUS.addListener(LootTableLoadEvent.class, event ->
                ModLoot.modify(event.getName(), pool -> event.getTable().addPool(pool.build())));
        NeoForge.EVENT_BUS.addListener(RegisterCommandsEvent.class, event -> ModCommands.register(event.getDispatcher()));
    }

    private static <T extends CustomPacketPayload> void playToClient(PayloadRegistrar registrar, Payloads.Payload<T> payload) {
        registrar.playToClient(payload.type(), payload.codec());
    }
}
