package com.github.poitchin.emeraldstreet.content;

import com.github.poitchin.emeraldstreet.Constants;
import com.github.poitchin.emeraldstreet.market.Edition;
import com.github.poitchin.emeraldstreet.market.Keepsake;
import com.google.common.base.Suppliers;
import com.google.common.collect.ImmutableSet;
import java.util.Set;
import java.util.function.Supplier;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.equipment.ArmorMaterial;
import net.minecraft.world.item.equipment.ArmorMaterials;
import net.minecraft.world.item.equipment.ArmorType;
import net.minecraft.world.item.equipment.EquipmentAssets;
import net.minecraft.world.item.trading.TradeSet;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;

/**
 * The mod's blocks and items. They are created on first use rather than in a static initializer, because NeoForge only
 * allows that during its registry event.
 */
public final class ModContent {
    public static final Identifier TERMINAL_ID = Constants.id("trading_terminal");
    /** The mod's own creative tab, with the Terminal on it. */
    public static final Identifier TAB_ID = Constants.id("emerald_street");
    /**
     * How a creative tab of the mod's own is started on this loader, which places it among the tabs itself, with {@link #tabItems} as its
     * items: set by each loader before {@link #register}. Vanilla's own builder takes a fixed row and column, which every loader leaves to
     * modded tabs' paging, and the items are added there because vanilla's {@code CreativeModeTab.Output} is protected outside the loaders.
     */
    public static Supplier<CreativeModeTab.Builder> tabBuilder;

    public static final Identifier BANKER_ID = Constants.id("banker");
    public static final ResourceKey<PoiType> BANKER_POI = ResourceKey.create(Registries.POINT_OF_INTEREST_TYPE, BANKER_ID);
    private static final int BANKER_LEVELS = 5;

    public static final Identifier NEWSPAPER_ID = Constants.id("newspaper");
    public static final Identifier HANDBOOK_ID = Constants.id("traders_handbook");
    public static final Identifier PAPER_STACK_ID = Constants.id("paper_stack");
    /** The processor that makes a vanilla market stall the news stall ({@link NewsStallProcessor}). */
    public static final Identifier NEWS_STALL_ID = Constants.id("news_stall");
    public static final Identifier PINNED_PAPERS_ID = Constants.id("pinned_papers");
    /** The data component a paper's edition is saved in. */
    public static final Identifier EDITION_ID = Constants.id("edition");

    /** The data component a certificate or a trophy keeps what it was printed with in. */
    public static final Identifier KEEPSAKE_ID = Constants.id("keepsake");
    public static final Identifier SHARE_CERTIFICATE_ID = Constants.id("share_certificate");
    public static final Identifier FOUNDERS_CERTIFICATE_ID = Constants.id("founders_certificate");
    public static final Identifier TROPHY_ID = Constants.id("employee_trophy");

    public static final Identifier TAPE_ID = Constants.id("ticker_tape");
    public static final Identifier BELL_ID = Constants.id("trading_bell");

    /** The data component every luxury the Shop hands over names its buyer in ({@link Purchase}). */
    public static final Identifier PURCHASE_ID = Constants.id("bought_by");
    public static final Identifier BANK_CARD_ID = Constants.id("bank_card");
    public static final Identifier GIFT_CARD_ID = Constants.id("gift_card");
    public static final Identifier COUPON_ID = Constants.id("coupon");
    public static final Identifier WALLET_ID = Constants.id("wallet");
    public static final Identifier SUIT_JACKET_ID = Constants.id("suit_jacket");
    public static final Identifier SUIT_TROUSERS_ID = Constants.id("suit_trousers");
    public static final Identifier NETHER_FIZZ_ID = Constants.id("nether_fizz");
    public static final Identifier OPEN_NETHER_FIZZ_ID = Constants.id("open_nether_fizz");
    public static final Identifier EMPTY_NETHER_FIZZ_ID = Constants.id("empty_nether_fizz");
    public static final Identifier THROWN_FIZZ_BOTTLE_ID = Constants.id("thrown_fizz_bottle");
    public static final Identifier PORTRAIT_ID = Constants.id("portrait");
    public static final Identifier EMERALD_CLUB_CARD_ID = Constants.id("emerald_club_card");
    public static final Identifier TOP_HAT_ID = Constants.id("top_hat");
    public static final Identifier GILDED_TERMINAL_ID = Constants.id("gilded_terminal");
    public static final Identifier OFFICE_DESK_ID = Constants.id("office_desk");
    /** The executive chair: the entity standing in the office, and the item that sets it down. */
    public static final Identifier OFFICE_CHAIR_ID = Constants.id("office_chair");
    public static final Identifier NAME_PLAQUE_ID = Constants.id("name_plaque");
    public static final Identifier ESTATE_DEED_ID = Constants.id("estate_deed");
    public static final Identifier GOLD_LEAF_CAKE_ID = Constants.id("gold_leaf_cake");

    /** The suit's cloth: leather armour's protection, wear and everything else, in charcoal wool with an emerald tie. */
    private static final ArmorMaterial SUIT = new ArmorMaterial(ArmorMaterials.LEATHER.durability(), ArmorMaterials.LEATHER.defense(),
            ArmorMaterials.LEATHER.enchantmentValue(), ArmorMaterials.LEATHER.equipSound(), ArmorMaterials.LEATHER.toughness(),
            ArmorMaterials.LEATHER.knockbackResistance(), ArmorMaterials.LEATHER.repairIngredient(),
            ResourceKey.create(EquipmentAssets.ROOT_ID, Constants.id("suit")));
    /** The top hat's felt: leather's protection, wear and everything else, like the suit it's worn with. */
    private static final ArmorMaterial HAT_FELT = new ArmorMaterial(ArmorMaterials.LEATHER.durability(), ArmorMaterials.LEATHER.defense(),
            ArmorMaterials.LEATHER.enchantmentValue(), ArmorMaterials.LEATHER.equipSound(), ArmorMaterials.LEATHER.toughness(),
            ArmorMaterials.LEATHER.knockbackResistance(), ArmorMaterials.LEATHER.repairIngredient(),
            ResourceKey.create(EquipmentAssets.ROOT_ID, Constants.id("top_hat")));


    private ModContent() {
    }

    /** Claiming the Terminal makes a villager a Banker. Trades are data: see data/emeraldstreet/trade_set/banker. */
    public static VillagerProfession createBanker() {
        Int2ObjectMap<ResourceKey<TradeSet>> trades = new Int2ObjectOpenHashMap<>();
        for (int level = 1; level <= BANKER_LEVELS; level++) {
            trades.put(level, ResourceKey.create(Registries.TRADE_SET, Constants.id("banker/level_" + level)));
        }
        return new VillagerProfession(Component.translatable("entity.emeraldstreet.villager.banker"),
                poi -> poi.is(BANKER_POI), poi -> poi.is(BANKER_POI), ImmutableSet.of(), ImmutableSet.of(),
                SoundEvents.VILLAGER_WORK_LIBRARIAN, trades);
    }

    private static final Supplier<Block> TERMINAL = Suppliers.memoize(() -> new TradingTerminalBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK, TERMINAL_ID))
            .mapColor(MapColor.EMERALD)
            .strength(3.5F)
            .requiresCorrectToolForDrops()
            .sound(SoundType.METAL)));

    public static Block terminal() {
        return TERMINAL.get();
    }

    private static final Supplier<Item> TERMINAL_ITEM = Suppliers.memoize(() -> new BlockItem(terminal(), new Item.Properties()
            .setId(ResourceKey.create(Registries.ITEM, TERMINAL_ID))
            .useBlockDescriptionPrefix()));

    public static Item terminalItem() {
        return TERMINAL_ITEM.get();
    }

    private static final Supplier<DataComponentType<Edition>> EDITION = Suppliers.memoize(() -> DataComponentType.<Edition>builder().persistent(Edition.CODEC)
            .networkSynchronized(ByteBufCodecs.fromCodecWithRegistries(Edition.CODEC)).cacheEncoding().build());

    /** A paper's edition: saved with the item and sent to clients, which translate it. */
    public static DataComponentType<Edition> edition() {
        return EDITION.get();
    }

    private static final Supplier<Item> NEWSPAPER = Suppliers.memoize(() -> new NewspaperItem(new Item.Properties()
            .setId(ResourceKey.create(Registries.ITEM, NEWSPAPER_ID))
            .stacksTo(16)));

    public static Item newspaper() {
        return NEWSPAPER.get();
    }

    private static final Supplier<Item> HANDBOOK = Suppliers.memoize(() -> new HandbookItem(new Item.Properties()
            .setId(ResourceKey.create(Registries.ITEM, HANDBOOK_ID))
            .stacksTo(1)));

    /** The Trader's Handbook. */
    public static Item handbook() {
        return HANDBOOK.get();
    }

    private static final Supplier<Block> PAPER_STACK = Suppliers.memoize(() -> new PaperStackBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK, PAPER_STACK_ID))
            .mapColor(MapColor.WOOL)
            .strength(0.8F)
            .noOcclusion()
            .sound(SoundType.WOOL)));

    public static Block paperStack() {
        return PAPER_STACK.get();
    }

    private static final Supplier<Block> PINNED_PAPERS = Suppliers.memoize(() -> new PinnedPapersBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK, PINNED_PAPERS_ID))
            .mapColor(MapColor.WOOL)
            .strength(0.2F)
            .noOcclusion()
            .noCollision()
            .pushReaction(PushReaction.POPPED)
            .sound(SoundType.WOOL)));

    /** Papers pinned to a wall: no item of its own, since it's made by using a paper on a wall while sneaking. */
    public static Block pinnedPapers() {
        return PINNED_PAPERS.get();
    }

    private static final Supplier<BlockEntityType<PinnedPapersBlockEntity>> PINNED_PAPERS_ENTITY = Suppliers.memoize(() -> new BlockEntityType<>(PinnedPapersBlockEntity::new, Set.of(pinnedPapers())));

    /** Keeps each pinned paper as it was pinned. Registered under the block's own ID. */
    public static BlockEntityType<PinnedPapersBlockEntity> pinnedPapersEntity() {
        return PINNED_PAPERS_ENTITY.get();
    }

    private static final Supplier<Item> PAPER_STACK_ITEM = Suppliers.memoize(() -> new BlockItem(paperStack(), new Item.Properties()
            .setId(ResourceKey.create(Registries.ITEM, PAPER_STACK_ID))
            .useBlockDescriptionPrefix()));

    public static Item paperStackItem() {
        return PAPER_STACK_ITEM.get();
    }

    private static final Supplier<BlockEntityType<TerminalBlockEntity>> TERMINAL_ENTITY = Suppliers.memoize(() -> new BlockEntityType<>(TerminalBlockEntity::new, Set.of(terminal(), gildedTerminal())));

    /** The Terminal's block entity, which only lets the client draw its face. Registered under the Terminal's own ID. */
    public static BlockEntityType<TerminalBlockEntity> terminalEntity() {
        return TERMINAL_ENTITY.get();
    }

    private static final Supplier<Block> TAPE = Suppliers.memoize(() -> new TickerTapeBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK, TAPE_ID))
            .mapColor(MapColor.COLOR_BLACK)
            .strength(1.0F)
            .noOcclusion()
            .noCollision()
            .pushReaction(PushReaction.POPPED)
            .sound(SoundType.METAL)));

    public static Block tape() {
        return TAPE.get();
    }

    private static final Supplier<Item> TAPE_ITEM = Suppliers.memoize(() -> new BlockItem(tape(), new Item.Properties()
            .setId(ResourceKey.create(Registries.ITEM, TAPE_ID))
            .useBlockDescriptionPrefix()));

    public static Item tapeItem() {
        return TAPE_ITEM.get();
    }

    private static final Supplier<BlockEntityType<TickerTapeBlockEntity>> TAPE_ENTITY = Suppliers.memoize(() -> new BlockEntityType<>(TickerTapeBlockEntity::new, Set.of(tape())));

    public static BlockEntityType<TickerTapeBlockEntity> tapeEntity() {
        return TAPE_ENTITY.get();
    }

    private static final Supplier<Block> BELL = Suppliers.memoize(() -> new TradingBellBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK, BELL_ID))
            .mapColor(MapColor.GOLD)
            .strength(3.0F)
            .requiresCorrectToolForDrops()
            .noOcclusion()
            .sound(SoundType.ANVIL)));

    public static Block bell() {
        return BELL.get();
    }

    private static final Supplier<Item> BELL_ITEM = Suppliers.memoize(() -> new BlockItem(bell(), new Item.Properties()
            .setId(ResourceKey.create(Registries.ITEM, BELL_ID))
            .useBlockDescriptionPrefix()));

    public static Item bellItem() {
        return BELL_ITEM.get();
    }

    private static final Supplier<BlockEntityType<TradingBellBlockEntity>> BELL_ENTITY = Suppliers.memoize(() -> new BlockEntityType<>(TradingBellBlockEntity::new, Set.of(bell())));

    public static BlockEntityType<TradingBellBlockEntity> bellEntity() {
        return BELL_ENTITY.get();
    }

    private static final Supplier<DataComponentType<Keepsake>> KEEPSAKE = Suppliers.memoize(() -> DataComponentType.<Keepsake>builder().persistent(Keepsake.CODEC)
            .networkSynchronized(ByteBufCodecs.fromCodecWithRegistries(Keepsake.CODEC)).cacheEncoding().build());

    /** What a certificate or a trophy was printed with: saved with the item and sent to clients, which translate it. */
    public static DataComponentType<Keepsake> keepsake() {
        return KEEPSAKE.get();
    }

    private static final Supplier<Item> SHARE_CERTIFICATE = Suppliers.memoize(() -> new CertificateItem(new Item.Properties()
            .setId(ResourceKey.create(Registries.ITEM, SHARE_CERTIFICATE_ID))
            .stacksTo(1)));

    public static Item shareCertificate() {
        return SHARE_CERTIFICATE.get();
    }

    private static final Supplier<Item> FOUNDERS_CERTIFICATE = Suppliers.memoize(() -> new CertificateItem(new Item.Properties()
            .setId(ResourceKey.create(Registries.ITEM, FOUNDERS_CERTIFICATE_ID))
            .stacksTo(1)));

    public static Item foundersCertificate() {
        return FOUNDERS_CERTIFICATE.get();
    }

    private static final Supplier<Block> TROPHY = Suppliers.memoize(() -> new TrophyBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK, TROPHY_ID))
            .mapColor(MapColor.GOLD)
            .strength(1.0F)
            .noOcclusion()
            .sound(SoundType.METAL)));

    public static Block trophy() {
        return TROPHY.get();
    }

    private static final Supplier<Item> TROPHY_ITEM = Suppliers.memoize(() -> new TrophyItem(trophy(), new Item.Properties()
            .setId(ResourceKey.create(Registries.ITEM, TROPHY_ID))
            .useBlockDescriptionPrefix()
            .stacksTo(1)));

    public static Item trophyItem() {
        return TROPHY_ITEM.get();
    }

    private static final Supplier<BlockEntityType<TrophyBlockEntity>> TROPHY_ENTITY = Suppliers.memoize(() -> new BlockEntityType<>(TrophyBlockEntity::new, Set.of(trophy())));

    /** Keeps the trophy's engraving while it stands. Registered under the block's own ID. */
    public static BlockEntityType<TrophyBlockEntity> trophyEntity() {
        return TROPHY_ENTITY.get();
    }

    /** The item a keepsake is printed on, with it engraved. */
    public static ItemStack keepsakeStack(Keepsake printed) {
        ItemStack stack = new ItemStack(switch (printed.kind()) {
            case SHARES -> shareCertificate();
            case FOUNDER -> foundersCertificate();
            case TROPHY -> trophyItem();
        });
        stack.set(keepsake(), printed);
        stack.set(net.minecraft.core.component.DataComponents.RARITY, keepsakeRarity(printed.kind()));
        return stack;
    }

    /**
     * How a printed keepsake's name is coloured: a share certificate anyone can print is uncommon, a founding or a week won is rare.
     * Set on the printed stack only, so a blank one from the creative tab stays plain.
     */
    public static net.minecraft.world.item.Rarity keepsakeRarity(Keepsake.Kind kind) {
        return kind == Keepsake.Kind.SHARES ? net.minecraft.world.item.Rarity.UNCOMMON : net.minecraft.world.item.Rarity.RARE;
    }

    private static final Supplier<DataComponentType<Purchase>> PURCHASE = Suppliers.memoize(() -> DataComponentType.<Purchase>builder().persistent(Purchase.CODEC)
            .networkSynchronized(ByteBufCodecs.fromCodecWithRegistries(Purchase.CODEC)).cacheEncoding().build());

    /** Who bought a luxury: saved with the item and sent to clients, for the tooltip. */
    public static DataComponentType<Purchase> purchase() {
        return PURCHASE.get();
    }

    private static final Supplier<DataComponentType<BankCard>> BANK_CARD_DATA = Suppliers.memoize(() -> DataComponentType.<BankCard>builder()
            .persistent(BankCard.CODEC).networkSynchronized(ByteBufCodecs.fromCodecWithRegistries(BankCard.CODEC)).cacheEncoding().build());

    /** Whose account a bank card spends: saved with the card, sent to clients for its face and tooltip, and read back by the server. */
    public static DataComponentType<BankCard> bankCard() {
        return BANK_CARD_DATA.get();
    }

    private static final Supplier<Item> BANK_CARD = Suppliers.memoize(() -> new BankCardItem(new Item.Properties()
            .setId(ResourceKey.create(Registries.ITEM, BANK_CARD_ID))
            .stacksTo(1)));

    /** The exchange's bank card, issued at the Terminal. Never crafted. */
    public static Item bankCardItem() {
        return BANK_CARD.get();
    }

    private static final Supplier<DataComponentType<GiftCard>> GIFT_CARD_DATA = Suppliers.memoize(() -> DataComponentType.<GiftCard>builder()
            .persistent(GiftCard.CODEC).networkSynchronized(ByteBufCodecs.fromCodecWithRegistries(GiftCard.CODEC)).cacheEncoding().build());

    /** A gift card's remaining emerald balance. */
    public static DataComponentType<GiftCard> giftCard() {
        return GIFT_CARD_DATA.get();
    }

    private static final Supplier<Item> GIFT_CARD = Suppliers.memoize(() -> new GiftCardItem(new Item.Properties()
            .setId(ResourceKey.create(Registries.ITEM, GIFT_CARD_ID))
            .stacksTo(1)));

    /** A prepaid gift card found in chests or dropped by mobs. */
    public static Item giftCardItem() {
        return GIFT_CARD.get();
    }

    private static final Supplier<DataComponentType<Coupon>> COUPON_DATA = Suppliers.memoize(() -> DataComponentType.<Coupon>builder()
            .persistent(Coupon.CODEC).networkSynchronized(ByteBufCodecs.fromCodecWithRegistries(Coupon.CODEC)).cacheEncoding().build());

    /** A coupon's target merchant shop and discount percentage. */
    public static DataComponentType<Coupon> coupon() {
        return COUPON_DATA.get();
    }

    private static final Supplier<Item> COUPON = Suppliers.memoize(() -> new CouponItem(new Item.Properties()
            .setId(ResourceKey.create(Registries.ITEM, COUPON_ID))
            .stacksTo(1)));

    /** A one-use profession discount coupon found in chests or dropped by mobs. */
    public static Item couponItem() {
        return COUPON.get();
    }

    /** A fresh gift card loaded with {@code emeralds}. */
    public static ItemStack giftCardStack(int emeralds) {
        ItemStack stack = new ItemStack(giftCardItem());
        stack.set(giftCard(), GiftCard.full(emeralds));
        return stack;
    }

    /** A one-use coupon for {@code shop} giving {@code percent}% off. */
    public static ItemStack couponStack(String shop, int percent) {
        ItemStack stack = new ItemStack(couponItem());
        stack.set(coupon(), new Coupon(shop, percent));
        return stack;
    }

    private static final Supplier<DataComponentType<WalletContents>> WALLET_CONTENTS = Suppliers.memoize(() -> DataComponentType.<WalletContents>builder()
            .persistent(WalletContents.CODEC).networkSynchronized(ByteBufCodecs.fromCodecWithRegistries(WalletContents.CODEC)).cacheEncoding().build());

    /** The cards in a wallet. */
    public static DataComponentType<WalletContents> walletContents() {
        return WALLET_CONTENTS.get();
    }

    private static final Supplier<Item> WALLET = Suppliers.memoize(() -> new WalletItem(new Item.Properties()
            .setId(ResourceKey.create(Registries.ITEM, WALLET_ID))
            .stacksTo(1)));

    /** A leather wallet that holds the mod's cards, crafted. */
    public static Item wallet() {
        return WALLET.get();
    }

    /** A card for this account, embossed with its owner's name and the account's latest card number. */
    public static ItemStack bankCardStack(java.util.UUID owner, String name, int number, String design) {
        ItemStack stack = blankCardStack(design);
        stack.set(bankCard(), new BankCard(owner, name, number, CardDesign.known(design)));
        return stack;
    }

    /**
     * A card in one look with no account on it, as the creative tab shows each look: it pays for nothing, as no account honours it.
     * The icon in an inventory wears the look: items/bank_card.json picks it by this string. Only drawn, never read back.
     */
    public static ItemStack blankCardStack(String design) {
        ItemStack stack = new ItemStack(bankCardItem());
        stack.set(net.minecraft.core.component.DataComponents.CUSTOM_MODEL_DATA, new net.minecraft.world.item.component.CustomModelData(
                java.util.List.of(), java.util.List.of(), java.util.List.of(CardDesign.known(design)), java.util.List.of()));
        return stack;
    }

    /** The look a card is drawn in: its account's, or a blank card's own from its icon string, else the plain one. Only drawn. */
    public static String cardLook(ItemStack stack) {
        BankCard card = stack.get(bankCard());
        if (card != null) {
            return CardDesign.known(card.design());
        }
        net.minecraft.world.item.component.CustomModelData icon = stack.get(net.minecraft.core.component.DataComponents.CUSTOM_MODEL_DATA);
        return CardDesign.known(icon == null || icon.strings().isEmpty() ? CardDesign.EMERALD : icon.strings().get(0));
    }

    /**
     * A luxury's item. Its name is coloured by what it cost (uncommon, rare, or epic for a limited edition), so other players can
     * see it; the colour does nothing else. Luxuries handed over as vanilla items get theirs in their luxury file.
     */
    private static Item.Properties luxury(Identifier id) {
        return new Item.Properties().setId(ResourceKey.create(Registries.ITEM, id));
    }

    private static final Supplier<Item> SUIT_JACKET = Suppliers.memoize(() -> new LuxuryItem(luxury(SUIT_JACKET_ID).rarity(net.minecraft.world.item.Rarity.UNCOMMON).humanoidArmor(SUIT, ArmorType.CHESTPLATE)));

    public static Item suitJacket() {
        return SUIT_JACKET.get();
    }

    private static final Supplier<Item> SUIT_TROUSERS = Suppliers.memoize(() -> new LuxuryItem(luxury(SUIT_TROUSERS_ID).rarity(net.minecraft.world.item.Rarity.UNCOMMON).humanoidArmor(SUIT, ArmorType.LEGGINGS)));

    public static Item suitTrousers() {
        return SUIT_TROUSERS.get();
    }

    /** Sealed, as the Shop hands it over: a use pops it open. Stacks to 16, like the honey bottle it's drunk like once open. */
    private static final Supplier<Item> NETHER_FIZZ = Suppliers.memoize(() -> new NetherFizzItem(luxury(NETHER_FIZZ_ID).stacksTo(16)));

    /**
     * Vintage Nether Fizz, sealed: a use pops the cork, with a pop and a shower of green sparkle that everyone nearby sees, and leaves an
     * open bottle.
     */
    public static Item netherFizz() {
        return NETHER_FIZZ.get();
    }

    /**
     * Drunk like a honey bottle, its vanilla twin: the same food, and like one it stacks to 16, but leaves an empty Fizz bottle rather
     * than the glass bottle. Always drinkable, full or not, since it's drunk to celebrate rather than to eat.
     */
    private static final Supplier<Item> OPEN_NETHER_FIZZ = Suppliers.memoize(() -> new NetherFizzItem.Open(luxury(OPEN_NETHER_FIZZ_ID).stacksTo(16)
            .food(new net.minecraft.world.food.FoodProperties.Builder().nutrition(6).saturationModifier(0.1F).alwaysEdible().build(),
                    net.minecraft.world.item.component.Consumables.defaultDrink().build())
            .usingConvertsTo(emptyNetherFizz())));

    /** An opened bottle of Fizz, for drinking: a few too many in a round sway the world. */
    public static Item openNetherFizz() {
        return OPEN_NETHER_FIZZ.get();
    }

    private static final Supplier<Item> EMPTY_NETHER_FIZZ = Suppliers.memoize(() -> new NetherFizzItem.Empty(luxury(EMPTY_NETHER_FIZZ_ID).stacksTo(16)));

    /** What's left once a Fizz is drunk: thrown, it shatters where it lands. */
    public static Item emptyNetherFizz() {
        return EMPTY_NETHER_FIZZ.get();
    }

    private static final Supplier<net.minecraft.world.entity.EntityType<ThrownFizzBottle>> THROWN_FIZZ_BOTTLE = Suppliers.memoize(() ->
            net.minecraft.world.entity.EntityType.Builder.<ThrownFizzBottle>of(ThrownFizzBottle::new, net.minecraft.world.entity.MobCategory.MISC)
                    .noLootTable().sized(0.25F, 0.25F).clientTrackingRange(4).updateInterval(10)
                    .build(ResourceKey.create(Registries.ENTITY_TYPE, THROWN_FIZZ_BOTTLE_ID)));

    /** An empty Fizz bottle in flight, which shatters on whatever it hits. */
    public static net.minecraft.world.entity.EntityType<ThrownFizzBottle> thrownFizzBottle() {
        return THROWN_FIZZ_BOTTLE.get();
    }

    private static final Supplier<Block> PORTRAIT = Suppliers.memoize(() -> new PortraitBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK, PORTRAIT_ID))
            .mapColor(MapColor.GOLD)
            .strength(0.5F)
            .noOcclusion()
            .noCollision()
            .pushReaction(PushReaction.POPPED)
            .sound(SoundType.WOOD)));

    public static Block portrait() {
        return PORTRAIT.get();
    }

    private static final Supplier<Item> PORTRAIT_ITEM = Suppliers.memoize(() -> new LuxuryItem.Placed(portrait(), luxury(PORTRAIT_ID).rarity(net.minecraft.world.item.Rarity.RARE).useBlockDescriptionPrefix().stacksTo(1)));

    public static Item portraitItem() {
        return PORTRAIT_ITEM.get();
    }

    private static final Supplier<BlockEntityType<LuxuryBlockEntity>> PORTRAIT_ENTITY = Suppliers.memoize(() -> new BlockEntityType<>((pos, state) -> new LuxuryBlockEntity(portraitEntity(), pos, state), Set.of(portrait())));

    /** Keeps who the portrait is of. Registered under the block's own ID. */
    public static BlockEntityType<LuxuryBlockEntity> portraitEntity() {
        return PORTRAIT_ENTITY.get();
    }

    private static final Supplier<Item> EMERALD_CLUB_CARD = Suppliers.memoize(() -> new ClubCardItem(luxury(EMERALD_CLUB_CARD_ID).rarity(net.minecraft.world.item.Rarity.RARE).stacksTo(1)));

    /** The Emerald Club's gold card, with the member's name and face, held up to look at when used. The membership is the weekly charge, not the card. */
    public static Item emeraldClubCard() {
        return EMERALD_CLUB_CARD.get();
    }

    private static final Supplier<Item> TOP_HAT = Suppliers.memoize(() -> new LuxuryItem(luxury(TOP_HAT_ID).rarity(net.minecraft.world.item.Rarity.UNCOMMON).humanoidArmor(HAT_FELT, ArmorType.HELMET)));

    /** A top hat with a monocle tucked in its band. A helmet as good as leather's, like the suit. */
    public static Item topHat() {
        return TOP_HAT.get();
    }

    private static final Supplier<Block> GILDED_TERMINAL = Suppliers.memoize(() -> new TradingTerminalBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK, GILDED_TERMINAL_ID))
            .mapColor(MapColor.GOLD)
            .strength(3.5F)
            .requiresCorrectToolForDrops()
            .sound(SoundType.METAL)));

    /** The same Terminal in gold and green, with "Premium" in the corner of its screen. It does everything the plain one does, and no more. */
    public static Block gildedTerminal() {
        return GILDED_TERMINAL.get();
    }

    private static final Supplier<Item> GILDED_TERMINAL_ITEM = Suppliers.memoize(() -> new LuxuryItem.Placed(gildedTerminal(), luxury(GILDED_TERMINAL_ID).rarity(net.minecraft.world.item.Rarity.RARE).useBlockDescriptionPrefix()));

    public static Item gildedTerminalItem() {
        return GILDED_TERMINAL_ITEM.get();
    }

    /** Whether a block is a Terminal, plain or gilded. */
    public static boolean isTerminal(net.minecraft.world.level.block.state.BlockState state) {
        return state.getBlock() instanceof TradingTerminalBlock;
    }

    private static final Supplier<Block> OFFICE_DESK = Suppliers.memoize(() -> new OfficeDeskBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK, OFFICE_DESK_ID))
            .mapColor(MapColor.COLOR_BROWN)
            .strength(2.0F)
            .noOcclusion()
            .sound(SoundType.WOOD)));

    /** The corner office's desk, three blocks wide. */
    public static Block officeDesk() {
        return OFFICE_DESK.get();
    }

    private static final Supplier<Item> OFFICE_DESK_ITEM = Suppliers.memoize(() -> new LuxuryItem.Placed(officeDesk(), luxury(OFFICE_DESK_ID).rarity(net.minecraft.world.item.Rarity.RARE).useBlockDescriptionPrefix()));

    public static Item officeDeskItem() {
        return OFFICE_DESK_ITEM.get();
    }

    // Sized as vanilla's cushion is to its block: the chair's footprint, 14 pixels square, and up to the top of its back, 24 pixels.
    // Its sitter sits on the cushion. Like a cushion, it never moves, so it sends no position updates; its seat's turn is synced data.
    private static final Supplier<net.minecraft.world.entity.EntityType<OfficeChair>> OFFICE_CHAIR = Suppliers.memoize(() ->
            net.minecraft.world.entity.EntityType.Builder.<OfficeChair>of(OfficeChair::new, net.minecraft.world.entity.MobCategory.MISC)
                    .noLootTable().sized(14.0F / 16.0F, 24.0F / 16.0F).passengerAttachments(OfficeChair.SEAT_HEIGHT)
                    .clientTrackingRange(10).updateInterval(Integer.MAX_VALUE).dontTrackDeltas()
                    .build(ResourceKey.create(Registries.ENTITY_TYPE, OFFICE_CHAIR_ID)));

    /** The corner office's high-backed leather chair, which a player can sit in and swivel. */
    public static net.minecraft.world.entity.EntityType<OfficeChair> officeChair() {
        return OFFICE_CHAIR.get();
    }

    private static final Supplier<Item> OFFICE_CHAIR_ITEM = Suppliers.memoize(() -> new OfficeChairItem(luxury(OFFICE_CHAIR_ID).rarity(net.minecraft.world.item.Rarity.RARE)));

    public static Item officeChairItem() {
        return OFFICE_CHAIR_ITEM.get();
    }

    private static final Supplier<Block> NAME_PLAQUE = Suppliers.memoize(() -> new NamePlaqueBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK, NAME_PLAQUE_ID))
            .mapColor(MapColor.GOLD)
            .strength(0.5F)
            .noOcclusion()
            .sound(SoundType.METAL)));

    /** The corner office's brass name plaque, which keeps the name it was bought with, like a keepsake. */
    public static Block namePlaque() {
        return NAME_PLAQUE.get();
    }

    private static final Supplier<Item> NAME_PLAQUE_ITEM = Suppliers.memoize(() -> new LuxuryItem.Placed(namePlaque(), luxury(NAME_PLAQUE_ID).rarity(net.minecraft.world.item.Rarity.RARE).useBlockDescriptionPrefix().stacksTo(1)));

    public static Item namePlaqueItem() {
        return NAME_PLAQUE_ITEM.get();
    }

    private static final Supplier<BlockEntityType<LuxuryBlockEntity>> NAME_PLAQUE_ENTITY = Suppliers.memoize(() -> new BlockEntityType<>((pos, state) -> new LuxuryBlockEntity(namePlaqueEntity(), pos, state), Set.of(namePlaque())));

    /** Keeps whose name is on the plaque. Registered under the block's own ID. */
    public static BlockEntityType<LuxuryBlockEntity> namePlaqueEntity() {
        return NAME_PLAQUE_ENTITY.get();
    }

    private static final Supplier<Item> ESTATE_DEED = Suppliers.memoize(() -> new EstateDeedItem(luxury(ESTATE_DEED_ID).rarity(net.minecraft.world.item.Rarity.EPIC).stacksTo(1)));

    /** The framed title deed to a Nether estate. Paper, with no coordinates on it, because there is no estate. Used, it's held up to read. */
    public static Item estateDeed() {
        return ESTATE_DEED.get();
    }

    private static final Supplier<Block> GOLD_LEAF_CAKE = Suppliers.memoize(() -> new GoldLeafCakeBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK, GOLD_LEAF_CAKE_ID))
            .mapColor(MapColor.GOLD)
            .forceSolidOn()
            .strength(0.5F)
            .pushReaction(PushReaction.POPPED)
            .noLootTable()
            .sound(SoundType.WOOL)));

    /** A cake with gold on top, which feeds like a cake and calls every slice artisanal. */
    public static Block goldLeafCake() {
        return GOLD_LEAF_CAKE.get();
    }

    private static final Supplier<Item> GOLD_LEAF_CAKE_ITEM = Suppliers.memoize(() -> new LuxuryItem.Placed(goldLeafCake(), luxury(GOLD_LEAF_CAKE_ID).useBlockDescriptionPrefix().stacksTo(1)));

    public static Item goldLeafCakeItem() {
        return GOLD_LEAF_CAKE_ITEM.get();
    }

    /** The luxuries, in the Shop's order. */
    public static java.util.List<Item> luxuryItems() {
        return java.util.List.of(suitJacket(), suitTrousers(), topHat(), gildedTerminalItem(), netherFizz(),
                goldLeafCakeItem(), portraitItem(), officeDeskItem(), officeChairItem(), namePlaqueItem(), estateDeed(), emeraldClubCard());
    }

    /**
     * The mod's creative tab: everything it adds, the Terminal first. Its panel is vanilla's item tab with the name lettered over the grid
     * in place of the game's title.
     */
    public static CreativeModeTab creativeTab() {
        return tabBuilder.get().title(Component.translatable("itemGroup.emeraldstreet")).icon(() -> new ItemStack(terminalItem()))
                .backgroundTexture(Constants.id("textures/gui/creative_tab.png")).hideTitle().build();
    }

    /**
     * What goes in the mod's creative tab, in order: the Exchange's blocks, its paper and the handbook, then what a player keeps (the
     * keepsakes, the wallet and a blank card in every look), then the Shop's luxuries in the Shop's order. The first nine fill the top
     * row, so the wallet starts the second.
     */
    public static java.util.List<ItemStack> tabItems() {
        java.util.List<ItemStack> stacks = new java.util.ArrayList<>();
        for (Item item : java.util.List.of(terminalItem(), tapeItem(), bellItem(), paperStackItem(), newspaper(), handbook(),
                shareCertificate(), foundersCertificate(), trophyItem(), wallet())) {
            stacks.add(new ItemStack(item));
        }
        CardDesign.ALL.forEach(design -> stacks.add(blankCardStack(design)));
        stacks.add(giftCardStack(16));
        stacks.add(couponStack(Coupon.ANY, 50));
        for (Item item : luxuryItems()) {
            stacks.add(new ItemStack(item));
            // The Fizz once popped and once drunk, beside the sealed bottle: never sold, but there to drink or throw.
            if (item == netherFizz()) {
                stacks.add(new ItemStack(openNetherFizz()));
                stacks.add(new ItemStack(emptyNetherFizz()));
            }
        }
        return stacks;
    }

    /**
     * A loader's registration. On NeoForge it only asks for a value during that value's own registry event; on Fabric it asks at once,
     * in the order {@link #register} lists them. A generic method can't be a lambda, so each loader passes a method reference or a class.
     */
    public interface Registrar {
        <T> void register(ResourceKey<? extends Registry<T>> registry, Identifier id, Supplier<T> value);
    }

    /**
     * Everything the mod registers, except the Banker's job site, whose block states each loader maps its own way. Blocks come before
     * the items and block entities made from them.
     */
    public static void register(Registrar registrar) {
        registrar.register(Registries.DATA_COMPONENT_TYPE, EDITION_ID, ModContent::edition);
        registrar.register(Registries.DATA_COMPONENT_TYPE, KEEPSAKE_ID, ModContent::keepsake);
        registrar.register(Registries.DATA_COMPONENT_TYPE, PURCHASE_ID, ModContent::purchase);
        registrar.register(Registries.DATA_COMPONENT_TYPE, BANK_CARD_ID, ModContent::bankCard);
        registrar.register(Registries.DATA_COMPONENT_TYPE, GIFT_CARD_ID, ModContent::giftCard);
        registrar.register(Registries.DATA_COMPONENT_TYPE, COUPON_ID, ModContent::coupon);
        registrar.register(Registries.DATA_COMPONENT_TYPE, WALLET_ID, ModContent::walletContents);

        registrar.register(Registries.BLOCK, TERMINAL_ID, ModContent::terminal);
        registrar.register(Registries.BLOCK, PAPER_STACK_ID, ModContent::paperStack);
        registrar.register(Registries.BLOCK, PINNED_PAPERS_ID, ModContent::pinnedPapers);
        registrar.register(Registries.BLOCK, TAPE_ID, ModContent::tape);
        registrar.register(Registries.BLOCK, BELL_ID, ModContent::bell);
        registrar.register(Registries.BLOCK, TROPHY_ID, ModContent::trophy);
        registrar.register(Registries.BLOCK, PORTRAIT_ID, ModContent::portrait);
        registrar.register(Registries.BLOCK, GILDED_TERMINAL_ID, ModContent::gildedTerminal);
        registrar.register(Registries.BLOCK, OFFICE_DESK_ID, ModContent::officeDesk);
        registrar.register(Registries.BLOCK, NAME_PLAQUE_ID, ModContent::namePlaque);
        registrar.register(Registries.BLOCK, GOLD_LEAF_CAKE_ID, ModContent::goldLeafCake);

        registrar.register(Registries.ITEM, TERMINAL_ID, ModContent::terminalItem);
        registrar.register(Registries.ITEM, PAPER_STACK_ID, ModContent::paperStackItem);
        registrar.register(Registries.ITEM, NEWSPAPER_ID, ModContent::newspaper);
        registrar.register(Registries.ITEM, HANDBOOK_ID, ModContent::handbook);
        registrar.register(Registries.ITEM, TAPE_ID, ModContent::tapeItem);
        registrar.register(Registries.ITEM, BELL_ID, ModContent::bellItem);
        registrar.register(Registries.ITEM, SHARE_CERTIFICATE_ID, ModContent::shareCertificate);
        registrar.register(Registries.ITEM, FOUNDERS_CERTIFICATE_ID, ModContent::foundersCertificate);
        registrar.register(Registries.ITEM, TROPHY_ID, ModContent::trophyItem);
        registrar.register(Registries.ITEM, BANK_CARD_ID, ModContent::bankCardItem);
        registrar.register(Registries.ITEM, GIFT_CARD_ID, ModContent::giftCardItem);
        registrar.register(Registries.ITEM, COUPON_ID, ModContent::couponItem);
        registrar.register(Registries.ITEM, WALLET_ID, ModContent::wallet);
        registrar.register(Registries.ITEM, SUIT_JACKET_ID, ModContent::suitJacket);
        registrar.register(Registries.ITEM, SUIT_TROUSERS_ID, ModContent::suitTrousers);
        registrar.register(Registries.ITEM, NETHER_FIZZ_ID, ModContent::netherFizz);
        // The empty before the open, which turns into it when drunk.
        registrar.register(Registries.ITEM, EMPTY_NETHER_FIZZ_ID, ModContent::emptyNetherFizz);
        registrar.register(Registries.ITEM, OPEN_NETHER_FIZZ_ID, ModContent::openNetherFizz);
        registrar.register(Registries.ITEM, PORTRAIT_ID, ModContent::portraitItem);
        registrar.register(Registries.ITEM, EMERALD_CLUB_CARD_ID, ModContent::emeraldClubCard);
        registrar.register(Registries.ITEM, TOP_HAT_ID, ModContent::topHat);
        registrar.register(Registries.ITEM, GILDED_TERMINAL_ID, ModContent::gildedTerminalItem);
        registrar.register(Registries.ITEM, OFFICE_DESK_ID, ModContent::officeDeskItem);
        registrar.register(Registries.ITEM, OFFICE_CHAIR_ID, ModContent::officeChairItem);
        registrar.register(Registries.ITEM, NAME_PLAQUE_ID, ModContent::namePlaqueItem);
        registrar.register(Registries.ITEM, ESTATE_DEED_ID, ModContent::estateDeed);
        registrar.register(Registries.ITEM, GOLD_LEAF_CAKE_ID, ModContent::goldLeafCakeItem);

        registrar.register(Registries.ENTITY_TYPE, OFFICE_CHAIR_ID, ModContent::officeChair);
        registrar.register(Registries.ENTITY_TYPE, THROWN_FIZZ_BOTTLE_ID, ModContent::thrownFizzBottle);

        registrar.register(Registries.BLOCK_ENTITY_TYPE, TERMINAL_ID, ModContent::terminalEntity);
        registrar.register(Registries.BLOCK_ENTITY_TYPE, TAPE_ID, ModContent::tapeEntity);
        registrar.register(Registries.BLOCK_ENTITY_TYPE, BELL_ID, ModContent::bellEntity);
        registrar.register(Registries.BLOCK_ENTITY_TYPE, PINNED_PAPERS_ID, ModContent::pinnedPapersEntity);
        registrar.register(Registries.BLOCK_ENTITY_TYPE, TROPHY_ID, ModContent::trophyEntity);
        registrar.register(Registries.BLOCK_ENTITY_TYPE, PORTRAIT_ID, ModContent::portraitEntity);
        registrar.register(Registries.BLOCK_ENTITY_TYPE, NAME_PLAQUE_ID, ModContent::namePlaqueEntity);

        registrar.register(Registries.STRUCTURE_PROCESSOR, NEWS_STALL_ID, () -> NewsStallProcessor.CODEC);
        for (ModSounds sound : ModSounds.values()) {
            registrar.register(Registries.SOUND_EVENT, sound.id, sound::event);
        }
        registrar.register(Registries.VILLAGER_PROFESSION, BANKER_ID, ModContent::createBanker);
        registrar.register(Registries.CREATIVE_MODE_TAB, TAB_ID, ModContent::creativeTab);
    }
}
