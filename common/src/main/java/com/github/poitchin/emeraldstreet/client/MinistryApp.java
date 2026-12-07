package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.market.Money;
import com.github.poitchin.emeraldstreet.market.Treasury;
import com.github.poitchin.emeraldstreet.network.TerminalUpdate;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import static com.github.poitchin.emeraldstreet.client.TerminalStyle.*;

/** The Ministry app: this player's tax and the Treasury on one page, and the Ministry's policies on the other. */
final class MinistryApp extends TerminalApp {
    private Tabs tabs;
    private Scroller taxPage;
    private Scroller policyList;
    private boolean policyPage;

    MinistryApp(TerminalScreen screen) {
        super(screen);
    }

    @Override
    void init(int x, int y) {
        tabs = new Tabs(x, y, pageWidth(), page -> setPolicyPage(page == 1), Component.translatable("emeraldstreet.ministry.tax_page"),
                Component.translatable("emeraldstreet.ministry.policy_page"));
        tabs.select(policyPage ? 1 : 0);
        y = tabs.bottom();
        int height = top() + pageBottom() - y;
        taxPage = new Scroller(x, y, pageWidth(), height);
        policyList = new Scroller(x, y, pageWidth(), height);
    }

    @Override
    void refresh(boolean shown) {
        tabs.refresh(shown);
        taxPage.refresh(shown && !policyPage);
        policyList.refresh(shown && policyPage);
    }

    @Override
    void scroll(int rows) {
        (policyPage ? policyList : taxPage).scroll(rows);
    }

    @Override
    void viewChanged() {
        if (!shown()) {
            taxPage.reset();
            policyList.reset();
        }
    }

    @Override
    void extract(GuiGraphicsExtractor graphics, int left, int top, int mouseX, int mouseY) {
        extractBalance(graphics, left, top);
        tabs.draw(graphics);
        if (policyPage) {
            extractPolicies(graphics);
        } else {
            extractMinistry(graphics);
        }
    }

    private void setPolicyPage(boolean policyPage) {
        this.policyPage = policyPage;
        taxPage.reset();
        policyList.reset();
        refreshWidgets();
    }

    /** This player's tax, and the Treasury, as aligned figure rows grouped by rules (matching the Bank app). */
    private void extractMinistry(GuiGraphicsExtractor graphics) {
        TerminalUpdate.Tax tax = state().tax();
        taxPage.begin(graphics);
        int x = taxPage.x();
        int width = large() ? Math.min(taxPage.inner(), 270) : taxPage.inner();
        int y = taxPage.top() + 2;
        if (tax.ratePercent() > 0) {
            y = figure(graphics, x, width, y, Component.translatable("emeraldstreet.ministry.row.rate"),
                    Component.translatable("emeraldstreet.ministry.row.rate_val", tax.ratePercent()), textColor(), textColor(), Glossary.TAX.help());
            y = figure(graphics, x, width, y, Component.translatable("emeraldstreet.ministry.row.next"),
                    Component.translatable("emeraldstreet.time.in", duration(tax.hoursToTaxDay())), mutedColor(), mutedColor(), null);
        } else {
            y = figure(graphics, x, width, y, Component.translatable("emeraldstreet.ministry.row.rate"),
                    Component.translatable("emeraldstreet.ministry.row.suspended"), downColor(), downColor(), Glossary.TAX.help());
        }
        y = figureRule(graphics, x, width, y);
        if (tax.carried() > 0) {
            y = figure(graphics, x, width, y, Component.translatable("emeraldstreet.ministry.row.carried"),
                    Component.literal(Money.format(tax.carried())), downColor(), downColor(), Glossary.CARRIED.help());
        } else {
            y = figure(graphics, x, width, y, Component.translatable("emeraldstreet.ministry.row.taxable"),
                    Component.literal(signedArrow(tax.taxable())), textColor(), changeColor(tax.taxable()), Glossary.REALIZED.help());
        }
        if (tax.arrears() > 0) {
            y = figure(graphics, x, width, y,
                    Component.translatable(tax.frozen() ? "emeraldstreet.ministry.row.frozen" : "emeraldstreet.ministry.row.arrears"),
                    Component.literal(Money.format(tax.arrears())), downColor(), downColor(), Glossary.ARREARS.help());
        } else {
            int owedColor = tax.owed() > 0 ? costColor() : mutedColor();
            y = figure(graphics, x, width, y, Component.translatable("emeraldstreet.ministry.row.owed"),
                    Component.literal(Money.format(tax.owed())), owedColor, owedColor, null);
        }
        y = figure(graphics, x, width, y, Component.translatable("emeraldstreet.ministry.row.paid"),
                Component.literal(Money.format(tax.paid())), mutedColor(), mutedColor(), null);
        TerminalUpdate.Owing owing = tax.owing();
        if (owing.companyGains() > 0 || owing.companyBasis() > 0 || owing.corporatePaid() > 0) {
            y = figureRule(graphics, x, width, y);
            y = figure(graphics, x, width, y, Component.translatable("emeraldstreet.ministry.row.company_gains"),
                    Component.literal(Money.format(owing.companyGains())),
                    owing.companyGains() > 0 ? textColor() : mutedColor(),
                    owing.companyGains() > 0 ? textColor() : mutedColor(), Glossary.CORPORATE_TAX.help());
            y = figure(graphics, x, width, y, Component.translatable("emeraldstreet.ministry.row.company_basis"),
                    Component.literal(Money.format(owing.companyBasis())), mutedColor(), mutedColor(), Glossary.BASIS.help());
            y = figure(graphics, x, width, y, Component.translatable("emeraldstreet.ministry.row.corporate_paid"),
                    Component.literal(Money.format(owing.corporatePaid())), mutedColor(), mutedColor(), null);
        }
        y = figureRule(graphics, x, width, y);
        y = figure(graphics, x, width, y, Component.translatable("emeraldstreet.ministry.row.treasury"),
                Component.literal(Money.format(tax.treasury())), costColor(), costColor(), Glossary.TREASURY.help());
        y = figure(graphics, x, width, y, Component.translatable("emeraldstreet.ministry.row.collected"),
                Component.literal(Money.format(tax.collected())), mutedColor(), mutedColor(), null);
        if (owing.corporateCollected() > 0) {
            y = figure(graphics, x, width, y, Component.translatable("emeraldstreet.ministry.row.corporate_collected"),
                    Component.literal(Money.format(owing.corporateCollected())), mutedColor(), mutedColor(), null);
        }
        Component loanVal = !tax.loans() ? Component.translatable("emeraldstreet.ministry.row.loans_off")
                : tax.loanBanDays() > 0 ? Component.translatable("emeraldstreet.ministry.row.loans_banned", tax.loanBanDays())
                : Component.translatable("emeraldstreet.ministry.row.loans_val", Money.format(tax.loansOut()), Math.round(Treasury.LOAN_MONTHLY_RATE * 100));
        int loanColor = tax.loanBanDays() > 0 ? downColor() : mutedColor();
        y = figure(graphics, x, width, y, Component.translatable("emeraldstreet.ministry.row.loans"), loanVal, loanColor, loanColor, null);
        taxPage.end(graphics, y + 2);
    }

    /** The Ministry's measures, which every player can see. */
    private void extractPolicies(GuiGraphicsExtractor graphics) {
        TerminalUpdate.Tax tax = state().tax();
        TerminalUpdate.Policies policies = tax.policies();
        policyList.begin(graphics);
        Column column = new Column(graphics, font(), policyList.x(), policyList.top() + 2, policyList.inner());
        if (!policies.enabled()) {
            column.text(Component.translatable("emeraldstreet.ministry.policies_off"), mutedColor());
        } else {
            column.text(Component.translatable("emeraldstreet.ministry.reading_" + policies.reading(), policies.daysToReview()), textColor());
        }
        column.gap(2);
        for (TerminalUpdate.Measure measure : policies.measures()) {
            Component name = Component.translatable("emeraldstreet.policy." + measure.id());
            Component effect = Component.translatable("emeraldstreet.policy." + measure.id() + ".effect");
            Component line = measure.startsIn() > 0
                    ? Component.translatable("emeraldstreet.ministry.measure_soon", name, effect, measure.startsIn())
                    : Component.translatable("emeraldstreet.ministry.measure_on", name, effect, measure.endsIn());
            // A grant or a levy is told by its arrow as well as its colour.
            column.text(Component.literal(arrow(measure.stance())).append(line), measure.stance() > 0 ? upColor() : downColor()).gap(2);
        }
        if (policies.measures().isEmpty()) {
            column.text(Component.translatable(policies.enabled() ? "emeraldstreet.ministry.policies" : "emeraldstreet.ministry.motto"), mutedColor());
        }
        policyList.end(graphics, column.y() + 2);
    }
}
