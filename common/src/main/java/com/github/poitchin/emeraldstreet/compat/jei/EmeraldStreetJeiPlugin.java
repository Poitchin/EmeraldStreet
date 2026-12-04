package com.github.poitchin.emeraldstreet.compat.jei;

import com.github.poitchin.emeraldstreet.Constants;
import com.github.poitchin.emeraldstreet.content.ModContent;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.registration.IRecipeRegistration;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * Optional JEI integration, loaded only when JEI is installed.
 *
 * <p>NeoForge discovers {@link JeiPlugin} automatically; Fabric loads it through the {@code jei_mod_plugin}
 * entrypoint in {@code fabric.mod.json}.
 */
@JeiPlugin
public final class EmeraldStreetJeiPlugin implements IModPlugin {
    private static final Identifier PLUGIN_UID = Constants.id("jei_plugin");

    @Override
    public Identifier getPluginUid() {
        return PLUGIN_UID;
    }

    @Override
    public void registerRecipes(IRecipeRegistration registration) {
        addInfo(registration, ModContent.terminalItem(), "jei.emeraldstreet.info.trading_terminal");
        addInfo(registration, ModContent.paperStackItem(), "jei.emeraldstreet.info.paper_stack");
        addInfo(registration, ModContent.newspaper(), "jei.emeraldstreet.info.newspaper");
        addInfo(registration, ModContent.tapeItem(), "jei.emeraldstreet.info.ticker_tape");
        addInfo(registration, ModContent.bellItem(), "jei.emeraldstreet.info.trading_bell");

        addInfo(registration, ModContent.shareCertificate(), "jei.emeraldstreet.info.share_certificate");
        addInfo(registration, ModContent.foundersCertificate(), "jei.emeraldstreet.info.founders_certificate");
        addInfo(registration, ModContent.trophyItem(), "jei.emeraldstreet.info.employee_trophy");
        addInfo(registration, ModContent.bankCardItem(), "jei.emeraldstreet.info.bank_card");
        addInfo(registration, ModContent.giftCardItem(), "jei.emeraldstreet.info.gift_card");
        addInfo(registration, ModContent.couponItem(), "jei.emeraldstreet.info.coupon");

        addInfo(registration, ModContent.suitJacket(), "jei.emeraldstreet.info.suit");
        addInfo(registration, ModContent.suitTrousers(), "jei.emeraldstreet.info.suit");
        addInfo(registration, ModContent.topHat(), "jei.emeraldstreet.info.top_hat");
        addInfo(registration, ModContent.gildedTerminalItem(), "jei.emeraldstreet.info.gilded_terminal");
        addInfo(registration, ModContent.netherFizz(), "jei.emeraldstreet.info.nether_fizz");
        addInfo(registration, ModContent.openNetherFizz(), "jei.emeraldstreet.info.open_nether_fizz");
        addInfo(registration, ModContent.emptyNetherFizz(), "jei.emeraldstreet.info.empty_nether_fizz");
        addInfo(registration, ModContent.goldLeafCakeItem(), "jei.emeraldstreet.info.gold_leaf_cake");
        addInfo(registration, ModContent.portraitItem(), "jei.emeraldstreet.info.portrait");
        addInfo(registration, ModContent.officeDeskItem(), "jei.emeraldstreet.info.office_desk");
        addInfo(registration, ModContent.officeChairItem(), "jei.emeraldstreet.info.office_chair");
        addInfo(registration, ModContent.namePlaqueItem(), "jei.emeraldstreet.info.name_plaque");
        addInfo(registration, ModContent.estateDeed(), "jei.emeraldstreet.info.estate_deed");
        addInfo(registration, ModContent.emeraldClubCard(), "jei.emeraldstreet.info.emerald_club_card");
        addInfo(registration, ModContent.wallet(), "jei.emeraldstreet.info.wallet");
    }

    private static void addInfo(IRecipeRegistration registration, Item item, String translationKey) {
        registration.addItemStackInfo(new ItemStack(item), Component.translatable(translationKey));
    }
}
