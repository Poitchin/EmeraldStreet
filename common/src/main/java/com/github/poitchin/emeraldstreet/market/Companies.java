package com.github.poitchin.emeraldstreet.market;

import com.github.poitchin.emeraldstreet.market.Exchange.Employed;
import com.github.poitchin.emeraldstreet.market.Exchange.Result;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Player companies, as the {@link Exchange} runs them: founding, staff and the pool, raises, offers, scandals and strikes, funding,
 * profit, growth, closing, small business loans, and each day's business. It shares the exchange's accounts and ledger.
 */
final class Companies {
    private final Exchange exchange;
    private final Map<UUID, UUID> shownIds = new HashMap<>();

    Companies(Exchange exchange) {
        this.exchange = exchange;
    }

    /**
     * The account of a company's owner, with what they've put into companies worked out if their save is from before corporate tax:
     * the capital they paid for themselves, if they own one, so that it comes back tax-free.
     */
    Account owner(UUID owner) {
        Account account = exchange.account(owner);
        if (account.companyBasisUnset()) {
            PlayerCompany company = exchange.companies.get(owner);
            account.setCompanyBasis(company == null ? 0 : company.capitalCents() - company.borrowedCents());
        }
        return account;
    }

    /**
     * Notes that a player is online today, which lets their company run tonight. The server calls this for everyone online before
     * each step, by that step's own day. Nobody gets an account by being seen.
     */
    public void markSeen(UUID player) {
        Account account = exchange.accounts.get(player);
        if (account != null) {
            account.see(exchange.today());
            PlayerCompany company = exchange.companies.get(player);
            if (company != null) {
                long minCapital = company.type().map(BusinessType::capitalCents).orElse(company.capitalCents());
                if (company.capitalCents() < minCapital) {
                    long freeVault = Math.max(0, company.vaultCents() - company.wagesDueCents());
                    if (freeVault >= minCapital) {
                        company.restoreCapital(minCapital);
                    }
                }
                company.listing().ifPresent(listing -> {
                    if (listing.offlineDays() > 0 || listing.receivership()) {
                        boolean stillShort = listing.receivership() && company.capitalCents() < minCapital;
                        company.setListing(listing.withOffline(0, stillShort));
                    }
                });
            }
        }
    }

    /**
     * Whether the owner's company is waiting for them: private and its owner hasn't been online today, or listed and paused after the
     * Interim CEO window or in Receivership. Its staff can't be approached meanwhile, or logging off would invite a raid. A healthy listed
     * company keeps running during the Interim CEO grace window since shareholders depend on it.
     */
    public boolean dormant(UUID owner) {
        PlayerCompany company = exchange.companies.get(owner);
        if (company == null) {
            return false;
        }
        if (company.listing().map(l -> l.receivership() || (exchange.dormancyEnabled && l.offlinePaused())).orElse(false)) {
            return true;
        }
        return exchange.dormancyEnabled && company.listing().isEmpty() && exchange.account(owner).lastSeenDay() < exchange.today();
    }

    /** Whether a company name is acceptable, apart from being taken. */
    public static boolean validName(String name) {
        return name.equals(name.strip()) && name.length() >= PlayerCompany.MIN_NAME_LENGTH && name.length() <= PlayerCompany.MAX_NAME_LENGTH
                && name.chars().allMatch(c -> Character.isLetterOrDigit(c) || " &'-.".indexOf(c) >= 0)
                && !name.contains("  ");
    }

    /**
     * Founds a company with the type's capital from the player's own cash, which can't be borrowed, plus a fee that is gone for
     * good. The capital stays locked in the company's vault until it closes.
     * <p>
     * With {@code borrow} the Treasury lends all but {@link Treasury#LOAN_DEPOSIT} of the capital. The vault
     * still starts with the whole capital as runway, the loan is repaid from anything above it before the owner can take profit, and
     * closing repays it before the owner gets anything. What a vault can't repay is written off, and the owner can't borrow again for
     * {@link Treasury#LOAN_BAN_DAYS}.
     */
    public Result foundCompany(UUID owner, String typeId, String name, boolean borrow) {
        if (!exchange.companiesEnabled) {
            return Result.COMPANIES_DISABLED;
        }
        if (exchange.companies.containsKey(owner)) {
            return Result.ALREADY_FOUNDED;
        }
        BusinessType type = BusinessType.byId(typeId);
        if (type == null) {
            return Result.UNKNOWN_BUSINESS;
        }
        if (!validName(name)) {
            return Result.BAD_NAME;
        }
        if (exchange.companies.values().stream().anyMatch(company -> company.name().equalsIgnoreCase(name))) {
            return Result.NAME_TAKEN;
        }
        long loan = borrow ? Treasury.loanFor(type) : 0;
        if (borrow) {
            if (type.decision() == Venture.KIND) {
                return Result.STARTUP_CANT_BORROW;
            }
            if (!exchange.loansEnabled) {
                return Result.LOANS_DISABLED;
            }
            if (exchange.treasury.banDaysLeft(owner, exchange.today()) > 0) {
                return Result.LOAN_BANNED;
            }
            if (exchange.treasury.balance() < loan) {
                return Result.TREASURY_SHORT;
            }
        }
        Account account = owner(owner);
        long own = type.capitalCents() - loan;
        if (exchange.brokerage.withdrawable(owner, account) < own + type.feeCents()) {
            return Result.INSUFFICIENT_FUNDS;
        }
        long before = account.balance();
        account.putIntoCompany(own + type.feeCents());
        account.addIncome(-type.feeCents());
        exchange.ledger.add(Ledger.Line.FOUNDING_FEES, type.feeCents());
        exchange.taxOffice.applyPolicies(account, Policy.Flow.FOUNDING_FEE, type.id(), type.feeCents());
        account.addBalance(-own);
        account.recordActivity(exchange.today(), "firm_found", account.balance() - before);
        exchange.ledger.add(Ledger.Line.IN_COMPANIES, type.capitalCents());
        if (loan > 0) {
            exchange.treasury.pay(loan);
            exchange.ledger.add(Ledger.Line.LOANS_LENT, loan);
        }
        // Each world, owner and founding gets its own luck, so that nobody can look up how a company will do.
        long seed = (exchange.market.seed() * 31 + owner.getMostSignificantBits()) * 31 + owner.getLeastSignificantBits() + exchange.market.currentStep() * 1_000_003L;
        PlayerCompany.Legacy legacy = exchange.legacies.getOrDefault(owner, PlayerCompany.Legacy.NONE);
        PlayerCompany company = PlayerCompany.found(name, type, seed, exchange.today(), legacy, loan);
        exchange.companies.put(owner, company);
        topUpPool();
        // The former staff have moved into the company. A startup took the idea, and any other type leaves it for later. Cover-ups
        // stay with the owner.
        keepLegacy(owner, legacy.takenOverBy(type));
        account.addAchievement(Achievements.UNDER_NEW_MANAGEMENT);
        return Result.OK;
    }

    /**
     * Everyone who could be hired: free members of the hiring pool, sorted by name so the list doesn't shuffle. Someone works for
     * one company at a time, so on a busy server the good ones go first. Decoupled from NPC stock traders.
     */
    public List<Person> applicants() {
        return exchange.pool.free(employed());
    }

    /** Everyone on a company's books. */
    private Set<UUID> employed() {
        Set<UUID> employed = new HashSet<>();
        exchange.companies.values().forEach(company -> company.staff().forEach(person -> employed.add(person.person())));
        return employed;
    }

    /** The person with this ID: someone in the pool, or a non-retired legacy trader already on a company's books. Null for anyone else. */
    public Person person(UUID id) {
        Pool.Member member = exchange.pool.member(id);
        if (member != null) {
            return member.person;
        }
        Trader trader = exchange.desk.trader(id);
        return trader == null || exchange.desk.retired(trader) ? null : trader.person();
    }

    /**
     * The ID clients know this person by. Their own never leaves the server, because everything hidden about them is drawn from it
     * by code anyone can read. This one is mixed with the market's seed, which never leaves the server either.
     */
    UUID shownId(UUID personId) {
        Objects.requireNonNull(personId);
        return shownIds.computeIfAbsent(personId,
                id -> UUID.nameUUIDFromBytes((exchange.market.seed() + "/shown/" + id).getBytes(StandardCharsets.UTF_8)));
    }

    /** The own ID of whoever clients know by {@code shown}: someone in the pool or on a company's books, or empty for anyone else. */
    Optional<UUID> personShownAs(UUID shown) {
        Set<UUID> known = employed();
        exchange.pool.people().forEach(person -> known.add(person.id()));
        return known.stream().filter(id -> shownId(id).equals(shown)).findFirst();
    }

    /** Server-side employment history for this person. */
    public Pool.Career career(UUID id) {
        Pool.Member member = exchange.pool.member(id);
        if (member != null) {
            return member.career;
        }
        Trader trader = exchange.desk.trader(id);
        if (trader != null && trader.record().jobsQuit() > 0) {
            return new Pool.Career(0, 0, (int) trader.record().jobsQuit(), "");
        }
        return Pool.Career.NONE;
    }

    /** Brings the pool to its size for the companies open now, never dropping anyone employed. */
    void topUpPool() {
        Set<String> names = new HashSet<>();
        exchange.desk.traders().forEach(trader -> names.add(trader.name()));
        int places = exchange.companies.values().stream().mapToInt(PlayerCompany::leadPlaces).sum();
        Set<UUID> employed = employed();
        exchange.pool.topUp(exchange.market.seed(), Pool.target(exchange.companies.size(), places), employed, names);
        Set<UUID> active = new HashSet<>(employed);
        exchange.pool.free(Set.of()).forEach(person -> active.add(person.id()));
        exchange.companies.values().forEach(company -> company.pruneCheckedReferences(active));
        shownIds.keySet().retainAll(active);
    }

    /** What this person's CV and asking pay would be for this owner's company, or null if either doesn't exist. */
    public Staff applicant(UUID owner, Person person, Staff.Role role) {
        PlayerCompany company = exchange.companies.get(owner);
        BusinessType type = company == null ? null : company.type().orElse(null);
        return type == null || person == null ? null : Staff.applicant(person, type, role);
    }

    /** Hires an applicant in a role. Their pay starts accruing tomorrow, and a trader carries on trading. */
    public Result hire(UUID owner, UUID personId, Staff.Role role) {
        return exchange.withCompany(owner, company -> {
            if (!exchange.companiesEnabled) {
                return Result.COMPANIES_DISABLED;
            }
            Person person = applicants().stream().filter(candidate -> candidate.id().equals(personId)).findFirst().orElse(null);
            BusinessType type = company.type().orElse(null);
            if (person == null || type == null) {
                return Result.NO_SUCH_PERSON;
            }
            if (!company.welcomes(personId)) {
                return Result.WONT_RETURN;
            }
            if (!company.hasRoomFor(role, type)) {
                return Result.NO_VACANCY;
            }
            company.hire(Staff.applicant(person, type, role));
            exchange.pool.noteHired(personId);
            return Result.OK;
        });
    }

    /**
     * Fires someone, paying what they're owed plus {@link PlayerCompany#SEVERANCE_DAYS} days of their pay from the vault, so that
     * nobody hires and fires for a free look.
     */
    public Result fire(UUID owner, UUID personId) {
        return exchange.withCompany(owner, company -> {
            Staff person = company.employee(personId);
            if (person == null) {
                return Result.NO_SUCH_PERSON;
            }
            boolean executive = person.role() == Staff.Role.MANAGER || person.role() == Staff.Role.ACCOUNTANT;
            long severance = company.severanceFor(person);
            if (company.vaultCents() - company.wagesDueCents() < severance) {
                return Result.VAULT_TOO_LOW;
            }
            double bookBefore = company.bookPerShare();
            payStaff(company, personId, company.fire(person));
            exchange.pool.noteLeft(personId, company.name(), false);
            noteListingCost(company, bookBefore);
            exchange.listings.refreshBook(company);
            if (executive && severance > 0) {
                exchange.account(owner).addAchievement(Achievements.GOLDEN_PARACHUTE);
            }
            return Result.OK;
        });
    }

    /**
     * Pays {@link PlayerCompany#REFERENCE_DAYS} days of base worker pay from the vault to check a candidate's or rival employee's
     * references. Non-refundable; recorded on {@link Ledger.Line#REFERENCE_FEES} and persisted per candidate per company.
     */
    public Result checkReference(UUID owner, UUID personId) {
        return exchange.withCompany(owner, company -> {
            if (!exchange.companiesEnabled) {
                return Result.COMPANIES_DISABLED;
            }
            BusinessType type = company.type().orElse(null);
            if (type == null) {
                return Result.UNKNOWN_BUSINESS;
            }
            if (company.listing().map(Listing::receivership).orElse(false)) {
                return Result.IN_RECEIVERSHIP;
            }
            boolean isApplicant = applicants().stream().anyMatch(candidate -> candidate.id().equals(personId));
            boolean isRival = !isApplicant && rivalStaff(owner).stream().anyMatch(entry -> entry.person().id().equals(personId));
            if (!isApplicant && !isRival) {
                return Result.NO_SUCH_PERSON;
            }
            if (!company.welcomes(personId)) {
                return Result.WONT_RETURN;
            }
            if (company.referenceChecked(personId)) {
                return Result.ALREADY_CHECKED;
            }
            long fee = PlayerCompany.referenceFeeCents(type);
            if (company.vaultCents() - company.wagesDueCents() < fee) {
                return Result.VAULT_TOO_LOW;
            }
            double bookBefore = company.bookPerShare();
            company.payFromVault(fee);
            exchange.ledger.add(Ledger.Line.REFERENCE_FEES, fee);
            exchange.ledger.add(Ledger.Line.IN_COMPANIES, -fee);
            exchange.taxOffice.applyPolicies(company, Policy.Flow.COMPANY_LOSSES, fee);
            noteListingCost(company, bookBefore);
            exchange.listings.refreshBook(company);
            company.markReferenceChecked(personId);
            exchange.account(owner).addAchievement(Achievements.DUE_DILIGENCE);
            return Result.OK;
        });
    }

    /** The deterministic reference check report for a candidate this company has already paid to check, if any. */
    public Optional<Staff.Reference> reference(UUID owner, UUID personId) {
        PlayerCompany company = exchange.companies.get(owner);
        if (company == null || !company.referenceChecked(personId)) {
            return Optional.empty();
        }
        BusinessType type = company.type().orElse(null);
        Person who = person(personId);
        if (type == null || who == null) {
            return Optional.empty();
        }
        return Optional.of(Staff.reference(who, type, company.seed()));
    }

    /**
     * Moves an existing employee into an open slot in another role, scaling pay and expectations by the role pay-scale ratio,
     * applying promotion lift or demotion sting, and enforcing a {@link Staff#TRANSFER_COOLDOWN_DAYS}-day cooldown.
     */
    public Result transferRole(UUID owner, UUID personId, Staff.Role newRole) {
        return exchange.withCompany(owner, company -> {
            if (!exchange.companiesEnabled) {
                return Result.COMPANIES_DISABLED;
            }
            BusinessType type = company.type().orElse(null);
            Staff staff = company.employee(personId);
            if (type == null || staff == null) {
                return Result.NO_SUCH_PERSON;
            }
            if (staff.role() == newRole) {
                return Result.SAME_ROLE;
            }
            if (!company.hasRoomFor(newRole, type)) {
                return Result.NO_VACANCY;
            }
            boolean striking = company.strike().map(strike -> strike.striking(personId)).orElse(false);
            if (striking || staff.requestCents() > 0 || offerFor(personId).isPresent()) {
                return Result.CANNOT_TRANSFER;
            }
            if (!staff.canTransfer(company.clock())) {
                return Result.TRANSFER_COOLDOWN;
            }
            company.transfer(staff, newRole);
            return Result.OK;
        });
    }

    /**
     * Pays a one-off bonus of {@link Staff#BONUS_DAYS} days of their pay from the vault, lifting morale and adding to their
     * savings, once every {@link Staff#BONUS_COOLDOWN_DAYS} company-clock days.
     */
    public Result payBonus(UUID owner, UUID personId) {
        return exchange.withCompany(owner, company -> {
            if (!exchange.companiesEnabled) {
                return Result.COMPANIES_DISABLED;
            }
            if (company.listing().map(Listing::receivership).orElse(false)) {
                return Result.IN_RECEIVERSHIP;
            }
            Staff staff = company.employee(personId);
            if (staff == null) {
                return Result.NO_SUCH_PERSON;
            }
            if (company.strike().map(strike -> strike.striking(personId)).orElse(false)) {
                return Result.CANNOT_BONUS;
            }
            if (!staff.canBonus(company.clock())) {
                return Result.BONUS_COOLDOWN;
            }
            long bonus = staff.bonusCents();
            if (company.vaultCents() - company.wagesDueCents() < bonus) {
                return Result.VAULT_TOO_LOW;
            }
            double bookBefore = company.bookPerShare();
            company.payFromVault(bonus);
            payStaff(company, personId, bonus);
            staff.giveBonus(company.clock());
            noteListingCost(company, bookBefore);
            exchange.listings.refreshBook(company);
            return Result.OK;
        });
    }

    /**
     * Grants or refuses a member of staff's request for a raise. They hear the answer on payday, and until then it can be changed.
     *
     * @param cents the pay the owner saw them ask for, so that an answer can't land on a different request
     */
    public Result answerRaise(UUID owner, UUID personId, boolean grant, long cents) {
        return exchange.withCompany(owner, company -> {
            Staff person = company.employee(personId);
            if (person == null) {
                return Result.NO_SUCH_PERSON;
            }
            if (person.requestCents() == 0 || person.requestCents() != cents) {
                return Result.NO_SUCH_REQUEST;
            }
            person.answerRequest(grant);
            return Result.OK;
        });
    }

    /** Everyone working at a company other than this owner's, sorted by name, so the list doesn't shuffle. */
    public List<Employed> rivalStaff(UUID owner) {
        List<Employed> employed = new ArrayList<>();
        exchange.companies.forEach((employerOwner, employer) -> {
            if (!employerOwner.equals(owner)) {
                for (Staff staff : employer.staff()) {
                    Person person = person(staff.person());
                    if (person != null) {
                        employed.add(new Employed(person, employerOwner, employer, staff));
                    }
                }
            }
        });
        employed.sort(Comparator.comparing(entry -> entry.person().name()));
        return employed;
    }

    /** The open offer to this trader, from whichever company made it. There's at most one. */
    public Optional<Offer> offerFor(UUID trader) {
        return exchange.companies.values().stream().flatMap(company -> company.offer().stream()).filter(offer -> offer.trader().equals(trader)).findFirst();
    }

    /** Which company made the open offer to this trader. */
    public Optional<PlayerCompany> offeredBy(UUID trader) {
        return exchange.companies.values().stream().filter(company -> company.offer().filter(offer -> offer.trader().equals(trader)).isPresent()).findFirst();
    }

    /**
     * Offers a job to someone working at another player's company, paying the headhunter's retainer from the vault at once. They
     * decide at their employer's next payday whether to take it to their boss.
     *
     * @param payCents a day's pay, from their asking pay for that role here to {@link Offer#MAX_MULTIPLE} times it
     */
    public Result makeOffer(UUID owner, UUID personId, Staff.Role role, long payCents) {
        return exchange.withCompany(owner, company -> {
            if (!exchange.companiesEnabled) {
                return Result.COMPANIES_DISABLED;
            }
            BusinessType type = company.type().orElse(null);
            Employed target = rivalStaff(owner).stream().filter(entry -> entry.person().id().equals(personId)).findFirst().orElse(null);
            if (type == null || target == null) {
                return Result.NO_SUCH_PERSON;
            }
            if (company.offer().isPresent()) {
                return Result.OFFER_OPEN;
            }
            if (dormant(target.employerOwner())) {
                return Result.UNAVAILABLE;
            }
            long day = exchange.today();
            // Their own days are on their company's clock.
            if (!target.staff().approachable(target.employer().clock()) || offerFor(personId).isPresent()) {
                return Result.NOT_APPROACHABLE;
            }
            if (!company.welcomes(personId)) {
                return Result.WONT_RETURN;
            }
            if (!company.hasRoomFor(role, type)) {
                return Result.NO_VACANCY;
            }
            long asking = Staff.applicant(target.person(), type, role).payCents();
            if (payCents < asking || payCents > Offer.MAX_MULTIPLE * asking) {
                return Result.BAD_OFFER;
            }
            Offer offer = new Offer(personId, target.employerOwner(), role, payCents, day, Offer.NOT_YET, Offer.NO_ANSWER);
            // The vault must be able to pay the fee and a week of the new wage, or a rival could tie someone up with an empty promise.
            if (company.vaultCents() - company.wagesDueCents() < offer.retainerCents() + offer.feeCents() + PlayerCompany.PAYDAY_INTERVAL * payCents) {
                return Result.VAULT_TOO_LOW;
            }
            payHeadhunter(company, offer.retainerCents());
            company.setOffer(offer);
            return Result.OK;
        });
    }

    /**
     * Matches a rival's offer to a member of staff, or lets them go. Their boss's answer is heard on payday and can be changed until
     * then, and silence lets them go.
     *
     * @param payCents the offer the owner saw, so that an answer can't land on a different one
     */
    public Result answerOffer(UUID owner, UUID personId, boolean match, long payCents) {
        return exchange.withCompany(owner, company -> {
            if (company.employee(personId) == null) {
                return Result.NO_SUCH_PERSON;
            }
            PlayerCompany rival = offeredBy(personId).orElse(null);
            Offer offer = rival == null ? null : rival.offer().orElseThrow();
            if (offer == null || !offer.tempted() || !offer.employer().equals(owner) || offer.payCents() != payCents) {
                return Result.NO_SUCH_OFFER;
            }
            rival.setOffer(offer.answered(match));
            return Result.OK;
        });
    }

    // Scandals. See Scandal.

    /**
     * Grants or refuses the striking staff's demands, all together. They hear the answer on payday, and until then it can be changed.
     * Silence is a refusal.
     */
    public Result answerStrike(UUID owner, boolean grant) {
        return exchange.withCompany(owner, company -> {
            if (company.strike().isEmpty()) {
                return Result.NO_STRIKE;
            }
            company.answerStrike(grant ? Staff.GRANTED : Staff.REFUSED);
            return Result.OK;
        });
    }

    /**
     * Brings the owner's staff out on strike today, whatever their mood, as long as two of them have been there a week. Only for an
     * operator's test command and tests, never for players.
     */
    public Result forceStrike(UUID owner) {
        return exchange.withCompany(owner, company -> {
            if (company.strike().isPresent()) {
                return Result.STRIKE_OPEN;
            }
            Optional<PlayerCompany.StaffNews> started = company.forceStrike(outlooks(company));
            if (started.isEmpty()) {
                return Result.NO_SUCH_PERSON;
            }
            noteStaffNews(exchange.account(owner), company, started.get(), new ArrayList<>());
            exchange.pensionFund.refreshOrders(exchange, company);
            return Result.OK;
        });
    }

    /**
     * Discloses creative accounting that came to light, or covers it up. The answer is acted on at payday and can be changed until
     * then, and silence discloses.
     */
    public Result answerScandal(UUID owner, int answer) {
        return exchange.withCompany(owner, company -> {
            if (company.scandal().isEmpty()) {
                return Result.NO_SCANDAL;
            }
            if (answer != Scandal.DISCLOSE && answer != Scandal.COVER_UP) {
                return Result.BAD_QUANTITY;
            }
            company.answerScandal(answer);
            return Result.OK;
        });
    }

    /**
     * Brings creative accounting to light at the owner's company, as an accountant's might. Only for an operator's test command and
     * tests, never for players.
     */
    public Result forceScandal(UUID owner) {
        return exchange.withCompany(owner, company -> {
            if (!company.discover()) {
                return Result.SCANDAL_OPEN;
            }
            noteScandal(exchange.account(owner), company);
            exchange.pensionFund.refreshOrders(exchange, company);
            return Result.OK;
        });
    }

    private void noteStaffNews(Account account, PlayerCompany company, PlayerCompany.StaffNews staffNews, List<News> news) {
        switch (staffNews.kind()) {
            case LEAVING -> account.addNotice("company_staff_leaving", staffNews.name(), company.name());
            case ASKED -> account.addNotice("company_raise_asked", staffNews.name(), company.name(), Money.format(staffNews.cents()));
            case IGNORED -> account.addNotice("company_raise_ignored", staffNews.name());
            case QUIT, WALKED_OUT -> {
                if (exchange.pool.contains(staffNews.person())) {
                    exchange.pool.noteLeft(staffNews.person(), company.name(), true);
                } else {
                    Trader trader = exchange.desk.trader(staffNews.person());
                    if (trader != null) {
                        trader.record().noteQuit();
                    }
                }
                if (staffNews.kind() == PlayerCompany.StaffNews.Kind.QUIT) {
                    account.addNotice("company_staff_quit_" + staffNews.line(), staffNews.name(), company.name());
                }
            }
            case STRIKE_STARTED -> {
                account.addNotice("strike_started", Integer.toString(staffNews.line()), company.name(),
                        Money.format(staffNews.cents()));
                account.addAchievement(Achievements.INDUSTRIAL_RELATIONS);
                notifyShareholders(company, "shareholder_strike");
                news.add(exchange.market.report("strike_started", -1, company.name()));
            }
            case STRIKE_GRANTED -> account.addNotice("strike_granted", company.name());
            case STRIKE_REFUSED -> account.addNotice("strike_refused", company.name());
        }
    }

    private void noteScandal(Account account, PlayerCompany company) {
        Scandal found = company.scandal().orElseThrow();
        account.addNotice("scandal_found", company.name(), Long.toString(company.daysToAnswer()), Money.format(found.discloseCents()),
                Money.format(found.coverUpCents()));
    }

    /** The owner's cover-ups that might still come out, from any of their companies. */
    public List<Scandal.CoverUp> coverUps(UUID owner) {
        return exchange.legacies.getOrDefault(owner, PlayerCompany.Legacy.NONE).coverUps();
    }

    /** What the owner's cover-ups would cost them all together if they all came out, which is held back from withdrawals. */
    long coverUpRisk(UUID owner) {
        return coverUps(owner).stream().mapToLong(Scandal.CoverUp::exposedCents).sum();
    }

    /**
     * Charges the cost of a scandal that's been answered: disclosing makes a headline, and covering up leaves a cover-up with the
     * owner. What the vault paid is already in the day's losses, or {@code paid} for a company that's closing.
     */
    private void settleScandal(UUID owner, PlayerCompany company, Scandal settled, long paid, List<News> news) {
        Account account = exchange.account(owner);
        if (settled.coveredUp()) {
            List<Scandal.CoverUp> kept = new ArrayList<>(coverUps(owner));
            kept.add(company.coverUp(settled, exchange.today()));
            keepLegacy(owner, exchange.legacies.getOrDefault(owner, PlayerCompany.Legacy.NONE).withCoverUps(kept));
            account.addNotice("scandal_covered_up", company.name(), Money.format(paid), Long.toString(Scandal.HIDDEN_DAYS));
            account.addAchievement(Achievements.WINDOW_DRESSING);
        } else {
            account.addNotice("scandal_disclosed", company.name(), Money.format(paid));
            notifyShareholders(company, "shareholder_scandal");
            news.add(exchange.market.report("company_restating", -1, company.name()));
        }
    }

    /**
     * Brings out today's cover-ups. The company that made one pays its part from the vault if it's still open, and whatever the
     * vault can't pay, and the fine, are charged to the owner in full. What takes their balance below 0 becomes arrears, as unpaid tax
     * does. Cover-ups past their {@link Scandal#HIDDEN_DAYS} are forgotten.
     */
    private void exposeCoverUps(UUID owner, long day, List<News> news) {
        List<Scandal.CoverUp> coverUps = coverUps(owner);
        if (coverUps.isEmpty()) {
            return;
        }
        List<Scandal.CoverUp> kept = new ArrayList<>();
        for (Scandal.CoverUp coverUp : coverUps) {
            if (coverUp.exposedOn(day, knowerMood(owner, coverUp))) {
                expose(owner, coverUp, news);
            } else if (coverUp.buriedAfter(day)) {
                exchange.account(owner).addNotice("scandal_buried", coverUp.company());
            } else {
                kept.add(coverUp);
            }
        }
        keepLegacy(owner, exchange.legacies.getOrDefault(owner, PlayerCompany.Legacy.NONE).withCoverUps(kept));
    }

    /**
     * The mood that decides whether a cover-up comes out today: that of the accountant who knows, as the owner last read it, if they
     * still work at the company that covered it up. Once they've left, or it's closed, they talk.
     */
    int knowerMood(UUID owner, Scandal.CoverUp coverUp) {
        if (coverUp.accountant().isEmpty()) {
            return Scandal.UNKNOWN;
        }
        PlayerCompany company = exchange.companies.get(owner);
        Staff knower = company == null || company.seed() != coverUp.companySeed() ? null : company.employee(coverUp.accountant().get());
        if (knower == null) {
            return Scandal.GONE;
        }
        return knower.mood() == Staff.NO_MOOD ? Scandal.UNREVIEWED : knower.mood();
    }

    private void expose(UUID owner, Scandal.CoverUp coverUp, List<News> news) {
        Account account = owner(owner);
        long cost = coverUp.costCents();
        long fromVault = 0;
        PlayerCompany company = exchange.companies.get(owner);
        if (company != null && company.seed() == coverUp.companySeed()) {
            // A listed company's loss is every share's, as anything its vault pays is.
            fromVault = company.payExposure(cost);
            exchange.ledger.add(Ledger.Line.COMPANY_LOSSES, fromVault);
            exchange.ledger.add(Ledger.Line.IN_COMPANIES, -fromVault);
            exchange.taxOffice.applyPolicies(company, Policy.Flow.COMPANY_LOSSES, fromVault);
            exchange.listings.refreshBook(company);
            company.listing().ifPresent(l -> exchange.pensionFund.noteExposed(l.ticker(), exchange.today()));
            notifyShareholders(company, "shareholder_cover_up");
        }
        long charged = cost - fromVault;
        if (charged > 0) {
            // Paying a company's cost is putting money into companies, as a loan shortfall is.
            account.putIntoCompany(charged);
            account.addBalance(-charged);
            exchange.ledger.add(Ledger.Line.COVER_UPS, charged);
        }
        long fine = coverUp.fineCents();
        if (fine > 0) {
            account.payFine(fine);
            exchange.ledger.add(Ledger.Line.FINES, fine);
            exchange.treasury.collect(fine);
        }
        // Whatever took the balance below 0 is arrears, as unpaid tax is, so a cost the owner can't pay stays a debt and is never forgiven.
        account.noteLateArrears(Math.max(0, charged) + fine, fine);
        account.addNotice("scandal_exposed", coverUp.company(), Money.format(fromVault + charged), Money.format(fine));
        account.addAchievement(Achievements.NO_COMMENT);
        String name = account.name().isEmpty() ? "?" : account.name();
        int line = (int) Math.floorMod(coverUp.seed(), (long) Scandal.EXPOSED_LINES);
        news.add(exchange.market.report("cover_up_exposed_" + line, -1, coverUp.company(), name));
    }

    /** The headhunter's retainer or fee, which leaves the vault for good, like a founding fee. */
    private void payHeadhunter(PlayerCompany company, long cents) {
        double bookBefore = company.bookPerShare();
        company.payFromVault(cents);
        exchange.ledger.add(Ledger.Line.HEADHUNTER_FEES, cents);
        exchange.ledger.add(Ledger.Line.IN_COMPANIES, -cents);
        exchange.taxOffice.applyPolicies(company, Policy.Flow.COMPANY_LOSSES, cents);
        noteListingCost(company, bookBefore);
        exchange.listings.refreshBook(company);
    }

    /** Records a business cost paid from the vault outside a day's run so founder carry isn't charged on earning it back. */
    private void noteListingCost(PlayerCompany company, double bookBefore) {
        double costPerShare = bookBefore - company.bookPerShare();
        company.listing().ifPresent(listing -> company.setListing(listing.cost(costPerShare, exchange.pensionFund.shares(listing.ticker()))));
    }

    /** Offers whose trader no longer works where they did when it was made, because they quit, were fired, retired or the company closed. */
    private void lapseOffers() {
        for (PlayerCompany company : exchange.companies.values()) {
            Offer offer = company.offer().orElse(null);
            if (offer == null) {
                continue;
            }
            PlayerCompany employer = exchange.companies.get(offer.employer());
            Staff staff = employer == null ? null : employer.employee(offer.trader());
            Person person = person(offer.trader());
            if (staff == null || person == null) {
                String name = staff != null ? staff.name() : person != null ? person.name() : "";
                company.setOffer(null);
                accountOfCompany(company).ifPresent(account -> account.addNotice("poach_lapsed", name));
            }
        }
    }

    private Optional<Account> accountOfCompany(PlayerCompany company) {
        return exchange.companies.entrySet().stream().filter(entry -> entry.getValue() == company).findFirst().map(entry -> exchange.account(entry.getKey()));
    }

    /**
     * On an employer's payday, after wages: each rival's offer to their staff is decided. A new one is taken to the boss or turned
     * down, and one already with the boss is matched, or they leave. Letting them go and saying nothing take the same path.
     */
    private void settleOffers(UUID employerOwner, PlayerCompany employer, List<News> news) {
        Account boss = exchange.account(employerOwner);
        // A payday on the employer's own clock, which every day kept for their staff is on.
        long day = employer.clock();
        for (UUID rivalOwner : exchange.companies.keySet().stream().sorted().toList()) {
            PlayerCompany rival = exchange.companies.get(rivalOwner);
            Offer offer = rival.offer().orElse(null);
            if (offer == null || !offer.employer().equals(employerOwner)) {
                continue;
            }
            Staff person = employer.employee(offer.trader());
            Person who = person(offer.trader());
            if (person == null || who == null) {
                continue;
            }
            Account poacher = exchange.account(rivalOwner);
            if (!offer.tempted()) {
                if (person.tempted(offer.payCents(), who.loyalty())) {
                    person.withdrawRequest();
                    rival.setOffer(offer.tempt(day));
                    boss.addNotice("poach_tempted", person.name(), rival.name(), Money.format(offer.payCents()));
                    poacher.addNotice("poach_considering", person.name());
                } else {
                    person.noteApproach(day);
                    rival.setOffer(null);
                    poacher.addNotice("poach_declined", person.name());
                }
                continue;
            }
            if (day <= offer.temptedDay()) {
                continue;
            }
            rival.setOffer(null);
            if (offer.answer() == Offer.MATCH) {
                person.match(offer.payCents(), day);
                poacher.addNotice("poach_matched", person.name(), employer.name());
                boss.addNotice("poach_kept", person.name());
                continue;
            }
            BusinessType type = rival.type().orElse(null);
            if (type == null || !rival.hasRoomFor(offer.role(), type) || !rival.welcomes(offer.trader())
                    || rival.vaultCents() - rival.wagesDueCents() < offer.feeCents()) {
                // The rival can't take them after all, and they stay where they are.
                person.noteApproach(day);
                poacher.addNotice("poach_fell_through", person.name());
                boss.addNotice("poach_stayed", person.name());
                continue;
            }
            payStaff(employer, offer.trader(), employer.release(person));
            exchange.pool.noteLeft(offer.trader(), employer.name(), false);
            exchange.listings.refreshBook(employer);
            payHeadhunter(rival, offer.feeCents());
            rival.hire(Staff.poached(who, type, offer.role(), offer.payCents(), rival.clock()));
            exchange.pool.noteHired(offer.trader());
            poacher.addNotice("poach_joined", person.name(), rival.name());
            poacher.addAchievement(Achievements.TALENT_ACQUISITION);
            boss.addNotice("poach_left", person.name(), rival.name());
            news.add(exchange.market.report("company_poached", 0, person.name(), rival.name(), employer.name()));
        }
    }

    /**
     * What each of a company's staff brings from their own life: a trader's trading, valued here, so it's done once a day, or a pool
     * person's savings.
     */
    private Map<UUID, Staff.Outlook> outlooks(PlayerCompany company) {
        Map<UUID, Staff.Outlook> outlooks = new HashMap<>();
        for (Staff person : company.staff()) {
            Trader trader = exchange.desk.trader(person.person());
            Pool.Member member = exchange.pool.member(person.person());
            if (trader != null) {
                outlooks.put(person.person(), Staff.Outlook.of(trader, exchange.brokerage.margin(trader.id()).value()));
            } else if (member != null) {
                outlooks.put(person.person(), Staff.Outlook.of(member.person, member.savingsCents));
            }
        }
        return outlooks;
    }

    /**
     * Moves wages that have already left a vault out of the players' money and into the traders' book: into a trader's account,
     * where the NPC can gamble them like any other money it has, or to a pool person's savings, which aren't money anyone can spend.
     */
    private void payStaff(PlayerCompany company, UUID person, long cents) {
        if (cents == 0) {
            return;
        }
        exchange.ledger.add(Ledger.Line.COMPANY_WAGES, cents);
        exchange.ledger.add(Ledger.Line.IN_COMPANIES, -cents);
        if (exchange.pool.contains(person)) {
            exchange.pool.pay(person, cents);
            exchange.desk.book().add(Ledger.Line.HIRED_WAGES, cents);
        } else {
            Account account = exchange.account(person);
            account.addBalance(cents);
            exchange.ledgerOf(account).add(Ledger.Line.WAGES_EARNED, cents);
        }
        exchange.taxOffice.applyPolicies(company, Policy.Flow.COMPANY_WAGES, cents);
    }

    /**
     * Moves whole emeralds of the owner's cash into the vault, to make payroll or fund growth. On a listed company, new founder shares
     * are minted at the current book value per share so funding never gifts part of the deposit to public shareholders. Returns how many
     * whole emeralds it moved.
     */
    public long fundCompany(UUID owner, long emeralds) {
        PlayerCompany company = exchange.companies.get(owner);
        if (company == null) {
            return 0;
        }
        long moved = Math.clamp(emeralds, 0, exchange.brokerage.withdrawable(owner, exchange.account(owner)) / Money.CENTS_PER_EMERALD) * Money.CENTS_PER_EMERALD;
        if (moved <= 0) {
            return 0;
        }
        double bookBefore = company.bookPerShare();
        owner(owner).putIntoCompany(moved);
        exchange.account(owner).addBalance(-moved);
        exchange.account(owner).recordActivity(exchange.today(), "firm_in", -moved);
        company.addToVault(moved);
        company.listing().ifPresent(listing -> {
            double perShare = bookBefore > 0 ? bookBefore : Listing.LISTING_PRICE_CENTS;
            long maxAdded = Math.max(0, Long.MAX_VALUE / 4 - listing.totalShares());
            long added = Math.min((long) Math.floor(moved / perShare), maxAdded);
            if (added > 0) {
                company.setListing(listing.withFounderShares(listing.founderShares() + added));
            }
        });
        long minCapital = company.type().map(BusinessType::capitalCents).orElse(company.capitalCents());
        if (company.capitalCents() < minCapital) {
            long freeVault = Math.max(0, company.vaultCents() - company.wagesDueCents());
            company.restoreCapital(Math.min(minCapital, Math.max(company.capitalCents(), freeVault)));
            if (company.capitalCents() >= minCapital) {
                company.listing().filter(Listing::receivership)
                        .ifPresent(listing -> company.setListing(listing.withOffline(0, false)));
            }
        }
        exchange.ledger.add(Ledger.Line.IN_COMPANIES, moved);
        exchange.listings.refreshBook(company);
        return moved / Money.CENTS_PER_EMERALD;
    }

    /**
     * Moves profit above the locked capital and the wages owed into the owner's cash. Once the company is listed it's a dividend, shared by
     * every share, and the owner gets their founder shares' part. Returns how many cents the owner got.
     */
    public long takeCompanyProfit(UUID owner) {
        return takeCompanyProfit(owner, 0);
    }

    /**
     * Moves up to {@code wantedCents} (or all spare profit when {@code wantedCents <= 0}) above locked capital and wages owed out of
     * the vault. On a listed company it's a dividend shared pro-rata across all shares. Returns how many cents the owner got.
     */
    public long takeCompanyProfit(UUID owner, long wantedCents) {
        PlayerCompany company = exchange.companies.get(owner);
        if (company == null || company.listing().map(Listing::receivership).orElse(false)) {
            return 0;
        }
        long cap = Exchange.MAX_BALANCE_CENTS - exchange.account(owner).balance();
        long limit = wantedCents > 0 ? Math.min(wantedCents, cap) : cap;
        long taken = company.takeProfit(limit);
        long own = taken - exchange.listings.payShareholders(company, taken, "company_dividend");
        company.listing().ifPresent(listing -> {
            if (listing.primaryCreditCents() > company.profitAvailableCents()) {
                company.setListing(listing.withPrimaryCredit(company.profitAvailableCents()));
            }
        });
        // Only the owner's starting capital is locked personal basis; growth locks vault earnings, not personal cash.
        long locked = Math.max(0, company.type().map(BusinessType::capitalCents).orElse(company.capitalCents()) - company.borrowedCents());
        owner(owner).takeFromCompany(own, locked);
        exchange.account(owner).addBalance(own);
        exchange.account(owner).recordActivity(exchange.today(), "firm_out", own);
        exchange.ledger.add(Ledger.Line.IN_COMPANIES, -own);
        exchange.listings.refreshBook(company);
        return own;
    }

    /** Answers one of the owner's choices for their company's {@link Decision}. Each choice says what it does. */
    public Result decide(UUID owner, Decision.Choice choice) {
        return exchange.withCompany(owner, company -> {
            return company.decision().map(decision -> decision.answer(choice)).orElseGet(choice::unanswered);
        });
    }

    /**
     * Closes the company: staff get what they're owed and their severance, then the Treasury what's left of its loan, and the owner
     * gets the rest of the vault.
     */
    public Result closeCompany(UUID owner) {
        return exchange.withCompany(owner, company -> {
            windUp(owner, company, new ArrayList<>());
            return Result.OK;
        });
    }

    /**
     * Closes a company: its scandal is settled as answered so far, staff get what they're owed and their severance, then the
     * Treasury what's left of its loan, a listed company's shareholders their part, and the owner the rest of the vault.
     */
    private void windUp(UUID owner, PlayerCompany company, List<News> news) {
        owner(owner);
        Scandal scandal = company.scandal().orElse(null);
        if (scandal != null) {
            // Closing before payday settles it as answered so far, so it can't be closed away.
            long paid = company.settleScandal();
            exchange.ledger.add(Ledger.Line.COMPANY_LOSSES, paid);
            exchange.ledger.add(Ledger.Line.IN_COMPANIES, -paid);
            exchange.taxOffice.applyPolicies(company, Policy.Flow.COMPANY_LOSSES, paid);
            // The headline is in the market's news, and reaches chat with the next hour's.
            settleScandal(owner, company, scandal, paid, news);
        }
        rememberCompany(owner, company);
        company.staff().forEach(person -> exchange.pool.noteLeft(person.person(), company.name(), false));
        company.windUp().forEach((trader, cents) -> payStaff(company, trader, cents));
        repayToTreasury(company.settleLoan());
        chargeOwner(owner, company);
        writeOff(owner, company);
        long paid = exchange.listings.settleListing(company, company.vaultCents());
        company.payFromVault(paid);
        exchange.ledger.add(Ledger.Line.IN_COMPANIES, -paid);
        long rest = company.vaultCents();
        // Past the balance cap the remainder is lost, which only matters to someone who already is the economy.
        long returned = Math.min(rest, Exchange.MAX_BALANCE_CENTS - exchange.account(owner).balance());
        exchange.account(owner).takeFromCompany(returned, 0);
        exchange.account(owner).addBalance(returned);
        exchange.account(owner).recordActivity(exchange.today(), "firm_out", returned);
        exchange.ledger.add(Ledger.Line.COMPANY_LOSSES, rest - returned);
        exchange.ledger.add(Ledger.Line.IN_COMPANIES, -rest);
        exchange.companies.remove(owner);
    }

    /**
     * A buyer has paid for a startup, already in its vault: it closes as if its owner had closed it, and everyone hears. The idea was
     * sold with it, so the owner's next startup starts with a fresh one.
     */
    private void sell(UUID owner, PlayerCompany company, long price, List<News> news) {
        Account account = exchange.account(owner);
        String idea = company.decision(Venture.class).map(Venture::ideaArg).orElse("");
        account.addNotice("venture_acquired", company.name(), Money.format(price), idea);
        account.addAchievement(Achievements.EXIT_STRATEGY);
        news.add(exchange.market.report("company_acquired", 1, company.name(), idea));
        windUp(owner, company, news);
        forgetIdea(owner);
    }

    /** Clears any carried startup idea so the owner's next startup pitches a fresh one (used on sale and bankruptcy, never voluntary close). */
    private void forgetIdea(UUID owner) {
        PlayerCompany.Legacy kept = exchange.legacies.get(owner);
        if (kept != null && kept.decisions().containsKey(Venture.KIND.field())) {
            Map<String, Decision> decisions = new LinkedHashMap<>(kept.decisions());
            decisions.remove(Venture.KIND.field());
            keepLegacy(owner, new PlayerCompany.Legacy(kept.formerStaff(), decisions, kept.coverUps()));
        }
    }

    /** The most this company could lock into its capital now, from spare money in its vault, after the growth fee. */
    public static long growthRoomCents(PlayerCompany company) {
        return company.type().filter(type -> type.decision() != Venture.KIND)
                .map(type -> Growth.most(type, company.capitalCents(), company.profitAvailableCents(),
                        Growth.maxCapital(company), Growth.feeSlope(company),
                        company.listing().map(Listing::primaryCreditCents).orElse(0L))).orElse(0L);
    }

    /**
     * Locks {@code cents} of spare money in a company's vault into its capital, which grows everything it does: see
     * {@link PlayerCompany#scale()}. The money stays in the vault until the company closes and can't buy shares back, so book value is
     * unchanged by it, but the growth fee leaves the vault for the {@link Treasury}, and rises with the company's size: see {@link Growth}.
     * Private companies cap at {@link Growth#PRIVATE_MAX_SCALE}; listed companies unlock {@link Growth#MAX_SCALE}, a gentler fee slope
     * scaled by public float, and waived fees on capital funded by primary public share issuance. Nothing grows while a loan is owed, since
     * spare money repays it first.
     *
     * @param cents what to lock, or 0 or less for as much as the spare money allows after the fee
     */
    public Result expandCompany(UUID owner, long cents) {
        if (!exchange.companiesEnabled) {
            return Result.COMPANIES_DISABLED;
        }
        return exchange.withCompany(owner, company -> {
            BusinessType type = company.type().orElse(null);
            if (type == null) {
                return Result.UNKNOWN_BUSINESS;
            }
            if (type.decision() == Venture.KIND) {
                return Result.STARTUP_CANT_GROW;
            }
            if (company.listing().map(Listing::receivership).orElse(false)) {
                return Result.IN_RECEIVERSHIP;
            }
            long maxCap = Growth.maxCapital(company);
            long room = maxCap - company.capitalCents();
            if (room <= 0 || cents > room) {
                return Result.FULL_SIZE;
            }
            double slope = Growth.feeSlope(company);
            long credit = company.listing().map(Listing::primaryCreditCents).orElse(0L);
            long amount = cents > 0 ? cents : Growth.most(type, company.capitalCents(), company.profitAvailableCents(), maxCap, slope, credit);
            long fee = Growth.fee(type, company.capitalCents(), amount, slope, credit);
            if (amount <= 0 || amount + fee > company.profitAvailableCents()) {
                return Result.NO_SPARE;
            }
            int places = company.leadPlaces();
            double scaleBefore = company.scale();
            double bookBefore = company.bookPerShare();
            company.expand(amount);
            if (credit > 0) {
                long used = Math.min(amount, credit);
                company.setListing(company.listing().orElseThrow().withPrimaryCredit(credit - used));
            }
            if (company.leadPlaces() > places) {
                // Someone to fill the new place.
                topUpPool();
            }
            if (fee > 0) {
                // A cost of growing, paid to the Treasury: the sink that stops the rich running away with ever larger companies.
                company.payFromVault(fee);
                exchange.ledger.add(Ledger.Line.GROWTH_FEES, fee);
                exchange.ledger.add(Ledger.Line.IN_COMPANIES, -fee);
                exchange.treasury.collect(fee);
                exchange.taxOffice.applyPolicies(company, Policy.Flow.GROWTH_FEE, fee);
            }
            // The fee is a cost of the business, so the carry is only paid once the company has earned it back.
            noteListingCost(company, bookBefore);
            exchange.listings.refreshBook(company);
            int milestone = crossedMilestone(scaleBefore, company.scale());
            if (milestone > 0) {
                notifyShareholders(company, "shareholder_milestone", Integer.toString(milestone));
            }
            exchange.account(owner).addAchievement(Achievements.SCALING_UP);
            return Result.OK;
        });
    }

    /**
     * How far the owner's company's vault is short of its loan, which is held back from withdrawals: the owner answers for it when
     * the company closes, so emptying the account first would leave the Treasury to pay for a failure. It can still go into the
     * vault or into shares.
     */
    public long loanGap(UUID owner) {
        PlayerCompany company = exchange.companies.get(owner);
        return company == null ? 0 : Math.max(0, company.loanCents() - company.vaultCents());
    }

    /**
     * Charges what a closing company's vault couldn't repay to its owner, up to what closing everything in their account would leave,
     * so that a failure costs a borrower what it would have cost them to pay for the company themselves. Cash waiting in their
     * order-book bids is theirs too, as the rankings and tax count it: while the rest falls short, their bids are cancelled, oldest
     * first, and refunded to pay, so that the cash can't leave through a bid a friend fills. The balance can go below 0, as a margin
     * loan against their shares. Only what's beyond that is {@link #writeOff written off}.
     */
    private void chargeOwner(UUID owner, PlayerCompany company) {
        long owed = company.loanCents();
        if (owed == 0) {
            return;
        }
        Account account = owner(owner);
        long worth = exchange.market.hasUnresolved() ? account.balance() : exchange.brokerage.margin(owner).value();
        for (OrderBook.Entry bid : exchange.orderBook.bidsBy(owner)) {
            if (worth >= owed) {
                break;
            }
            if (exchange.listings.cancelBookOrder(owner, bid.id()) == Result.OK) {
                worth += bid.escrowedCents();
                account.addNotice("loan_bid_cancelled", Long.toString(bid.shares()), bid.ticker(), company.name());
            }
        }
        long charged = Math.clamp(worth, 0, owed);
        if (charged > 0) {
            company.coverLoan(charged);
            account.putIntoCompany(charged);
            account.addBalance(-charged);
            exchange.ledger.add(Ledger.Line.LOANS_REPAID, charged);
            exchange.treasury.collect(charged);
            account.addNotice("loan_charged", company.name(), Money.format(charged));
        }
    }

    /** Moves a loan repayment that has already left a vault into the Treasury. */
    private void repayToTreasury(long cents) {
        if (cents > 0) {
            exchange.ledger.add(Ledger.Line.IN_COMPANIES, -cents);
            exchange.ledger.add(Ledger.Line.LOANS_REPAID, cents);
            exchange.treasury.collect(cents);
        }
    }

    /** Writes off what a closing company still owes, which bars its owner from borrowing for a while. The Treasury already lent it. */
    private void writeOff(UUID owner, PlayerCompany company) {
        long lost = company.writeOffLoan();
        if (lost > 0) {
            exchange.ledger.add(Ledger.Line.LOANS_WRITTEN_OFF, lost);
            exchange.treasury.recordDefault(owner, exchange.today());
            exchange.account(owner).addNotice("loan_default", company.name(), Money.format(lost), Long.toString(Treasury.LOAN_BAN_DAYS));
            exchange.account(owner).addAchievement(Achievements.HAIRCUT);
        }
    }

    /** Keeps what the owner's next company takes over from this one, just before it closes. */
    private void rememberCompany(UUID owner, PlayerCompany company) {
        PlayerCompany.Legacy legacy = company.legacy(exchange.today(), exchange.legacies.getOrDefault(owner, PlayerCompany.Legacy.NONE));
        keepLegacy(owner, legacy);
    }

    private void keepLegacy(UUID owner, PlayerCompany.Legacy legacy) {
        if (legacy.isEmpty()) {
            exchange.legacies.remove(owner);
        } else {
            exchange.legacies.put(owner, legacy);
        }
    }

    /** Forgets what an owner's next company would take over. Only for an operator's test command, never for players. */
    public void forgetCompanyHistory(UUID owner) {
        // Cover-ups aren't history, and stay.
        keepLegacy(owner, PlayerCompany.Legacy.NONE.withCoverUps(coverUps(owner)));
    }

    void runCompanies(long day, List<News> news) {
        if (!exchange.companiesEnabled) {
            return;
        }
        double trend = exchange.market.regimeTrend();
        lapseOffers();
        for (UUID owner : exchange.companies.keySet().stream().sorted().toList()) {
            PlayerCompany company = exchange.companies.get(owner);
            Account account = exchange.account(owner);
            // A trader who retired has gone home, and is paid what they were owed on the way out. Nobody in the pool retires.
            for (Staff person : company.staff()) {
                Trader trader = exchange.desk.trader(person.person());
                if (exchange.desk.ready() && !exchange.pool.contains(person.person()) && (trader == null || exchange.desk.retired(trader))) {
                    payStaff(company, person.person(), company.leave(person));
                    account.addNotice("company_staff_left", person.name(), company.name());
                }
            }
            if (exchange.dormancyEnabled && company.listing().isEmpty() && account.lastSeenDay() < day - 1) {
                // Its owner wasn't online for the day that's ending, so for the company it never happened: no earnings, wages, morale,
                // payday or loan interest, and every deadline waits. Cover-ups are on the calendar, or logging off would hide one.
                exposeCoverUps(owner, day, news);
                continue;
            }
            long minCapital = company.type().map(BusinessType::capitalCents).orElse(company.capitalCents());
            Listing activeListing = company.listing().orElse(null);
            if (activeListing != null && exchange.dormancyEnabled) {
                if (account.lastSeenDay() >= day - 1) {
                    if (activeListing.offlineDays() > 0 || activeListing.receivership()) {
                        if (company.capitalCents() < minCapital) {
                            long freeVault = Math.max(0, company.vaultCents() - company.wagesDueCents());
                            if (freeVault >= minCapital) {
                                company.restoreCapital(minCapital);
                            }
                        }
                        boolean stillShort = company.capitalCents() < minCapital;
                        company.setListing(activeListing.withOffline(0, stillShort));
                        if (stillShort) {
                            exposeCoverUps(owner, day, news);
                            continue;
                        }
                    }
                } else {
                    if (activeListing.receivership()) {
                        exposeCoverUps(owner, day, news);
                        continue;
                    }
                    int offline = activeListing.offlineDays() + 1;
                    if (offline >= Listing.RECEIVERSHIP_DAYS) {
                        if (activeListing.publicShares() == 0) {
                            exchange.listings.autoDelist(owner, company, news);
                        } else {
                            exchange.listings.enterReceivership(owner, company, offline, news);
                        }
                        exposeCoverUps(owner, day, news);
                        continue;
                    }
                    company.setListing(activeListing.withOffline(offline, false));
                    if (offline > Listing.INTERIM_MAX_DAYS) {
                        // Pause operations cleanly after the Interim CEO window until the owner returns or Receivership triggers.
                        exposeCoverUps(owner, day, news);
                        continue;
                    }
                    boolean hasManager = company.hasManager();
                    boolean coopGrace = company.type().map(t -> !t.officeStaff()).orElse(false);
                    if (hasManager || coopGrace) {
                        company.applyInterimCeo(hasManager);
                        if (offline == 1) {
                            notifyShareholders(company, "shareholder_interim_ceo");
                        }
                    }
                    if (offline == Listing.INTERIM_MAX_DAYS) {
                        String daysLeft = Integer.toString(Listing.RECEIVERSHIP_DAYS - Listing.INTERIM_MAX_DAYS);
                        account.addNotice("company_owner_away", company.name(), activeListing.ticker(), daysLeft);
                        for (Account holder : exchange.listings.holders(activeListing.ticker())) {
                            holder.addNotice("company_owner_away", company.name(), activeListing.ticker(), daysLeft);
                        }
                    }
                }
            } else if (activeListing != null && activeListing.receivership()) {
                exposeCoverUps(owner, day, news);
                continue;
            }
            if (company.capitalCents() < minCapital) {
                long freeVault = Math.max(0, company.vaultCents() - company.wagesDueCents());
                if (freeVault >= minCapital) {
                    company.restoreCapital(minCapital);
                } else {
                    exposeCoverUps(owner, day, news);
                    continue;
                }
            }
            double bookBefore = company.bookPerShare();
            company.staff().forEach(person -> exchange.pool.noteWorkedDay(person.person()));
            PlayerCompany.Day result = company.runDay(trend, outlooks(company));
            long hadLoan = company.loanCents();
            exchange.ledger.add(Ledger.Line.COMPANY_EARNINGS, result.earned());
            exchange.ledger.add(Ledger.Line.COMPANY_LOSSES, result.losses());
            exchange.ledger.add(Ledger.Line.ACQUISITIONS, result.acquired());
            exchange.ledger.add(Ledger.Line.IN_COMPANIES, result.earned() - result.losses() + result.acquired());
            exchange.taxOffice.applyPolicies(company, Policy.Flow.COMPANY_EARNINGS, result.earned());
            exchange.taxOffice.applyPolicies(company, Policy.Flow.COMPANY_LOSSES, result.losses());
            if (result.acquired() > 0) {
                exchange.taxOffice.applyPolicies(company, Policy.Flow.ACQUISITION, result.acquired());
            }
            result.paid().forEach((trader, cents) -> payStaff(company, trader, cents));
            account.addCompanyProfit(result.earned() + result.acquired() - result.losses()
                    - result.paid().values().stream().mapToLong(Long::longValue).sum());
            int walkedOut = 0;
            for (PlayerCompany.StaffNews staffNews : result.staffNews()) {
                noteStaffNews(account, company, staffNews, news);
                walkedOut += staffNews.kind() == PlayerCompany.StaffNews.Kind.WALKED_OUT ? 1 : 0;
            }
            if (walkedOut > 0) {
                account.addNotice("strike_walkout", Integer.toString(walkedOut), company.name());
                notifyShareholders(company, "shareholder_walkout");
                news.add(exchange.market.report("strike_walkout", -1, company.name()));
            }
            Optional<Decision.Told> told = result.disaster() ? company.decision().flatMap(decision -> decision.toldDisaster(company.name()))
                    : Optional.empty();
            if (told.isPresent()) {
                // A decision can tell its own disasters, as a quarry's cave-in nobody had checked for, which everyone hears about.
                account.addNotice(told.get().notice());
                news.add(exchange.market.report(told.get().headline(), -1, company.name()));
            } else if (result.disaster()) {
                account.addNotice("company_disaster_" + company.typeId(), company.name());
            }
            if (result.fraud()) {
                noteScandal(account, company);
            }
            if (result.settled() != null) {
                settleScandal(owner, company, result.settled(), Math.min(result.losses(), result.settled().costCents()), news);
            }
            exposeCoverUps(owner, day, news);
            if (result.acquired() == 0) {
                company.decision().ifPresent(decision ->
                        decision.notices(company.name(), result.earned(), result.losses(), company.capitalCents()).forEach(account::addNotice));
            }
            if (hadLoan > 0) {
                long interest = company.chargeInterest();
                exchange.ledger.add(Ledger.Line.LOAN_INTEREST, interest);
                exchange.taxOffice.applyPolicies(company, Policy.Flow.LOAN_INTEREST, interest);
                if (!result.bankrupt() && result.acquired() == 0) {
                    repayToTreasury(company.repayLoan());
                    if (company.loanCents() == 0) {
                        account.addNotice("loan_repaid", company.name());
                        account.addAchievement(Achievements.GOOD_CREDIT);
                    }
                }
            }
            if (result.bankrupt()) {
                rememberCompany(owner, company);
                forgetIdea(owner);
                company.staff().forEach(person -> exchange.pool.noteLeft(person.person(), company.name(), false));
                // The Treasury comes before the staff, who leave unpaid as usual.
                repayToTreasury(company.settleLoan());
                chargeOwner(owner, company);
                writeOff(owner, company);
                exchange.listings.settleListing(company, 0);
                long lost = company.seize();
                exchange.ledger.add(Ledger.Line.COMPANY_LOSSES, lost);
                exchange.ledger.add(Ledger.Line.IN_COMPANIES, -lost);
                exchange.companies.remove(owner);
                account.addNotice("company_bankrupt", company.name());
                news.add(exchange.market.report("company_bankrupt", -1));
            } else if (result.missed()) {
                account.addNotice("company_missed_payday", company.name(), Integer.toString(PlayerCompany.MAX_MISSED_PAYDAYS - company.missedPaydays()));
            }
            if (result.acquired() > 0) {
                sell(owner, company, result.acquired(), news);
            } else if (!result.bankrupt()) {
                // Only the day's business moves book value here: orders, payouts, funding and poaching happen between days.
                company.listing().ifPresent(listing -> {
                    Listing.CarryMint mint = listing.earnWithFund(company.bookPerShare() - bookBefore, company.bookCents(),
                            exchange.pensionFund.shares(listing.ticker()));
                    company.setListing(mint.listing().applyPendingPayout(day));
                    if (mint.fundSharesAdded() > 0) {
                        exchange.pensionFund.addShares(listing.ticker(), mint.fundSharesAdded());
                    }
                });
                if (company.isPayday()) {
                    settleOffers(owner, company, news);
                    company.listing().ifPresent(listing -> {
                        if (listing.payoutPercent() > 0 && company.profitAvailableCents() > 0) {
                            long distribute = Money.share(company.profitAvailableCents(), listing.payoutPercent(), 100);
                            if (distribute > 0) {
                                takeCompanyProfit(owner, distribute);
                            }
                        }
                        publishPaydayReport(company, listing, day, result.missed());
                    });
                }
            }
        }
        // Owners with no company open still have cover-ups that can come out.
        for (UUID owner : exchange.legacies.keySet().stream().filter(owner -> !exchange.companies.containsKey(owner)).sorted().toList()) {
            exposeCoverUps(owner, day, news);
        }
    }

    /** Notifies every public shareholder of a listed company with its name, ticker, and any extra arguments. */
    private void notifyShareholders(PlayerCompany company, String key, String... extraArgs) {
        company.listing().ifPresent(listing -> {
            String[] args = new String[2 + extraArgs.length];
            args[0] = company.name();
            args[1] = listing.ticker();
            System.arraycopy(extraArgs, 0, args, 2, extraArgs.length);
            for (Account holder : exchange.listings.holders(listing.ticker())) {
                holder.addNotice(key, args);
            }
        });
    }

    /** Highest major scale milestone (x2, x3, x5) crossed by an expansion, or 0 if none. */
    private static int crossedMilestone(double before, double after) {
        int[] milestones = {2, 3, 5};
        int crossed = 0;
        for (int milestone : milestones) {
            if (before < milestone - 1e-9 && after >= milestone - 1e-9) {
                crossed = milestone;
            }
        }
        return crossed;
    }

    /** Publishes a weekly words-only earnings report for a listed player company based on weekly net profit vs. capital. */
    private void publishPaydayReport(PlayerCompany company, Listing listing, long day, boolean missedPayday) {
        long net = company.lastWeekEarnedCents() - company.lastWeekPaidCents();
        double ratio = (double) net / Math.max(1, company.capitalCents());
        int reportResult = missedPayday || net < 0 ? -1 : ratio >= 0.05 ? 1 : 0;
        int line = (int) Math.floorMod(company.seed() * 31 + day * 1_000_003L, (long) Market.REPORT_LINES);
        exchange.market.addReport(new CompanyReport(exchange.market.currentStep(), listing.ticker(), reportResult, line));
    }

    /** What every company still owes the Treasury. */
    public long loansOutstanding() {
        return exchange.companies.values().stream().mapToLong(PlayerCompany::loanCents).sum();
    }

    /** Days before this owner can borrow again after a default, or 0 if they can now. */
    public long loanBanDays(UUID owner) {
        return exchange.treasury.banDaysLeft(owner, exchange.today());
    }

    /** The founder's part of an amount that belongs to a whole company: all of it while private, and their shares' part once listed. */
    static long ownersPart(PlayerCompany company, long cents) {
        return company.listing().map(listing -> Money.share(cents, listing.founderShares(), listing.totalShares())).orElse(cents);
    }

    /**
     * What this player's company is worth to them, for the rankings: their part of its book value, less the corporate tax that taking it
     * all out would owe. The public's part of a listed company is in their own positions already. 0 without a company.
     */
    public long companyStake(UUID owner) {
        return companyStake(owner, exchange.account(owner));
    }

    long companyStake(UUID owner, Account account) {
        PlayerCompany company = exchange.companies.get(owner);
        if (company == null) {
            return 0;
        }
        long part = ownersPart(company, company.bookCents());
        if (!exchange.taxEnabled || account.isTrader()) {
            return part;
        }
        // Through owner(), so a save from before corporate tax gets its capital back tax-free here too.
        return part - Treasury.taxOn(part - owner(owner).companyBasis());
    }
}
