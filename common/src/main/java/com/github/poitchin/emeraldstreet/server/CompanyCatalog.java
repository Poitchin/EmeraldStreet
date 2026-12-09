package com.github.poitchin.emeraldstreet.server;

import com.github.poitchin.emeraldstreet.Constants;
import com.github.poitchin.emeraldstreet.market.Company;
import com.github.poitchin.emeraldstreet.market.MarketEvent;
import com.github.poitchin.emeraldstreet.market.News;
import com.github.poitchin.emeraldstreet.market.Story;
import com.mojang.serialization.JsonOps;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.ResourceManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads the companies from {@code data/<namespace>/emeraldstreet/company/*.json}, and their news events from
 * {@code data/<namespace>/emeraldstreet/event/<id>.json}, and their stories from {@code data/<namespace>/emeraldstreet/story/<id>.json}. A server gets a new resource manager whenever it starts or reloads its data,
 * so comparing that needs no loader-specific reload event. A bad event or story file makes the load incomplete, as a bad company file does.
 */
final class CompanyCatalog {
    private static final String FOLDER = "emeraldstreet/company";
    private static final String EVENT_FOLDER = "emeraldstreet/event";
    private static final String STORY_FOLDER = "emeraldstreet/story";
    /** Most companies listed, since every Terminal update carries each one's price history. */
    private static final int MAX_COMPANIES = 64;

    private static ResourceManager lastManager;

    private CompanyCatalog() {
    }

    record Loaded(List<Company> companies, List<MarketEvent> events, List<Story> stories, boolean complete) {
    }

    /** Syncs companies and events when the resource manager changes. Returns delisting headlines if synced, or null if already current. */
    static List<News> sync(MinecraftServer server, ExchangeData data) {
        ResourceManager manager = server.getResourceManager();
        if (manager == lastManager) {
            return null;
        }
        lastManager = manager;
        Loaded loaded = load(manager);
        data.exchange().syncEvents(loaded.events());
        data.exchange().syncStories(loaded.stories(), loaded.complete());
        List<News> headlines = data.exchange().syncCompanies(loaded.companies(), loaded.complete());
        data.setDirty();
        WorldActivity.reset();
        return headlines;
    }

    /** The server stopped: the next one reads the files again. */
    static void forget() {
        lastManager = null;
    }

    static Loaded load(ResourceManager manager) {
        return load(manager, DataFolder.modLoaded);
    }

    static Loaded load(ResourceManager manager, java.util.function.Predicate<String> modCheck) {
        List<Company> companies = new ArrayList<>();
        Set<String> tickers = new HashSet<>();
        boolean complete = DataFolder.read(manager, FOLDER, DataFolder.Naming.NAMESPACED, "company", modCheck, (file, name, json) -> {
            Company company = Company.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
            if (!tickers.add(company.ticker())) {
                Constants.LOG.error("Company file {} repeats the ticker {}", file, company.ticker());
                return false;
            }
            if (company.enabled()) {
                companies.add(company);
            }
            return true;
        });
        if (companies.size() > MAX_COMPANIES) {
            Constants.LOG.error("{} companies is more than the limit of {}, so some weren't listed", companies.size(), MAX_COMPANIES);
            companies.subList(MAX_COMPANIES, companies.size()).clear();
            complete = false;
        }
        List<MarketEvent> events = new ArrayList<>();
        Map<String, Identifier> eventIds = new HashMap<>();
        complete &= DataFolder.read(manager, EVENT_FOLDER, DataFolder.Naming.PATH_ONLY, "event", modCheck, (file, id, json) -> {
            MarketEvent event = MarketEvent.codec(id).parse(JsonOps.INSTANCE, json).getOrThrow();
            Identifier earlier = eventIds.putIfAbsent(id, file);
            if (earlier != null) {
                // Headlines are named by the event's ID alone, so two namespaces can't share one.
                Constants.LOG.error("Event file {} repeats the name of {}", file, earlier);
                return false;
            }
            events.add(event);
            return true;
        });
        List<Story> stories = new ArrayList<>();
        Map<String, Identifier> storyIds = new HashMap<>();
        complete &= DataFolder.read(manager, STORY_FOLDER, DataFolder.Naming.PATH_ONLY, "story", modCheck, (file, id, json) -> {
            Story story = Story.codec(id).parse(JsonOps.INSTANCE, json).getOrThrow();
            Identifier earlier = storyIds.putIfAbsent(id, file);
            if (earlier != null) {
                Constants.LOG.error("Story file {} repeats the name of {}", file, earlier);
                return false;
            }
            // Its headlines are named after it, so one mustn't share a headline's name with another story's ending.
            for (Story other : stories) {
                if (story.headlineIds().stream().anyMatch(other.headlineIds()::contains)) {
                    Constants.LOG.error("Story file {} has a headline named like one of {}'s", file, other.id());
                    return false;
                }
            }
            stories.add(story);
            return true;
        });
        if (!complete) {
            Constants.LOG.error("Not delisting anything, because a company might only be missing because of these errors");
        }
        // An empty exchange can only mean the mod's own data isn't loaded, such as in safe mode.
        return new Loaded(companies, events, stories, complete && !companies.isEmpty());
    }
}
