package com.github.poitchin.emeraldstreet.content;

import com.github.poitchin.emeraldstreet.Constants;
import com.github.poitchin.emeraldstreet.market.BusinessType;
import com.github.poitchin.emeraldstreet.market.Exchange;
import com.github.poitchin.emeraldstreet.market.Keepsake;
import com.github.poitchin.emeraldstreet.market.Ministry;
import com.github.poitchin.emeraldstreet.market.Staff;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import net.minecraft.SharedConstants;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringReader;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards translation and copy integrity across {@code en_us.json}, Java call sites, and datapack JSONs:
 * no duplicate keys, no broken placeholders or formatting glitches, no missing keys or mismatched argument counts,
 * datapack/lang sync, and no unreferenced orphan keys.
 */
class CopyConsistencyTest {
    private static final Pattern FORMAT_TOKEN = Pattern.compile("%(?:(\\d+)\\$)?([A-Za-z])");
    private static final Pattern STRAY_PERCENT = Pattern.compile("%(?!%)(?!(?:[1-9]\\$)?s)");
    private static final Pattern DOUBLE_DOT = Pattern.compile("(?<!\\.)\\.\\.(?!\\.)");
    private static final Pattern BROKEN_PUNCT = Pattern.compile("[?!]\\.|,\\.|\\.,");
    private static final Pattern SPACE_BEFORE_PUNCT = Pattern.compile(" [.,;:!?]");
    private static final Pattern REPEATED_WORD = Pattern.compile("\\b([A-Za-z]{2,})[ \\t]+\\1\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern SNAKE_CASE = Pattern.compile("\\b[a-z]+_[a-z]+\\b");
    private static final Pattern BARE_UNIT_E = Pattern.compile("%(?:[1-9]\\$)?s\\s+e\\b");

    private static final Pattern TRANSLATABLE_CALL = Pattern.compile("\\bComponent\\.translatable\\s*\\(");
    private static final Pattern NEW_NOTICE_CALL = Pattern.compile("\\bnew\\s+Notice\\s*\\(");
    private static final Pattern ADD_NOTICE_CALL = Pattern.compile("\\.(?:addNotice|notice)\\s*\\(");
    private static final Pattern OUTCOME_CALL = Pattern.compile("\\bOutcome\\.\\w+\\s*\\(");
    private static final Pattern STRING_LITERAL = Pattern.compile("\"([^\"\\\\\\n]*(?:\\\\.[^\"\\\\\\n]*)*)\"");

    /** Inline joiners that intentionally carry edge spaces when stitched into a sentence. */
    private static final Set<String> EDGE_SPACE_KEYS = Set.of(
            "emeraldstreet.about.comma",
            "emeraldstreet.about.and");

    /** Rule description that literally enumerates allowed punctuation characters separated by spaces. */
    private static final Set<String> LITERAL_PUNCT_LIST_KEYS = Set.of(
            "emeraldstreet.status.bad_name");

    private static final Set<String> MOD_KEY_PREFIXES = Set.of(
            "emeraldstreet.",
            "item.emeraldstreet.",
            "block.emeraldstreet.",
            "entity.emeraldstreet.",
            "advancements.emeraldstreet.",
            "jei.emeraldstreet.",
            "subtitles.emeraldstreet.",
            "key.emeraldstreet.");

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static Path repoRoot() {
        Path cwd = Path.of("").toAbsolutePath();
        if (Files.isDirectory(cwd.resolve("common/src/main/java"))) {
            return cwd;
        }
        Path parent = cwd.getParent();
        if (parent != null && Files.isDirectory(parent.resolve("common/src/main/java"))) {
            return parent;
        }
        throw new IllegalStateException("Cannot locate repository root from " + cwd);
    }

    private static Path langPath() {
        return repoRoot().resolve("common/src/main/resources/assets/emeraldstreet/lang/en_us.json");
    }

    private static Map<String, String> readLang() throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        try (JsonReader reader = new JsonReader(new StringReader(Files.readString(langPath())))) {
            reader.beginObject();
            while (reader.hasNext()) {
                entries.put(reader.nextName(), reader.nextString());
            }
            reader.endObject();
        }
        return entries;
    }

    private static List<Path> mainJavaFiles() throws IOException {
        Path root = repoRoot();
        List<Path> files = new ArrayList<>();
        for (String rel : List.of("common/src/main/java", "fabric/src/main/java", "neoforge/src/main/java")) {
            Path dir = root.resolve(rel);
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (Stream<Path> walk = Files.walk(dir)) {
                walk.filter(Files::isRegularFile)
                        .filter(p -> p.toString().endsWith(".java"))
                        .sorted()
                        .forEach(files::add);
            }
        }
        return files;
    }

    private static List<Path> resourceJsonFiles() throws IOException {
        Path dir = repoRoot().resolve("common/src/main/resources");
        try (Stream<Path> walk = Files.walk(dir)) {
            return walk.filter(Files::isRegularFile)
                    .filter(p -> p.toString().endsWith(".json"))
                    .filter(p -> !p.getFileName().toString().equals("en_us.json"))
                    .sorted()
                    .toList();
        }
    }

    @Test
    void enUsJsonHasNoDuplicateKeys() throws IOException {
        Set<String> seen = new HashSet<>();
        List<String> duplicates = new ArrayList<>();
        try (JsonReader reader = new JsonReader(new StringReader(Files.readString(langPath())))) {
            reader.beginObject();
            while (reader.hasNext()) {
                String key = reader.nextName();
                reader.nextString();
                if (!seen.add(key)) {
                    duplicates.add(key);
                }
            }
            reader.endObject();
        }
        assertEquals(List.of(), duplicates, "Duplicate keys in en_us.json");
    }

    @Test
    void everyLangLinePassesFormattingAndPlaceholderHygiene() throws IOException {
        Map<String, String> lang = readLang();
        List<String> failures = new ArrayList<>();

        for (Map.Entry<String, String> entry : lang.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();

            if (value.isEmpty()) {
                failures.add(key + ": empty translation");
                continue;
            }
            if (!EDGE_SPACE_KEYS.contains(key) && !value.equals(value.trim())) {
                failures.add(key + ": leading or trailing whitespace: " + quote(value));
            }
            if (value.indexOf('\r') >= 0 || value.indexOf('\t') >= 0) {
                failures.add(key + ": unexpected control character (\\r or \\t): " + quote(value));
            }
            if (value.indexOf('\n') >= 0 && !key.startsWith("emeraldstreet.book.")) {
                failures.add(key + ": unexpected newline outside book pages: " + quote(value));
            }

            PlaceholderInfo ph = inspectPlaceholders(value);
            if (!ph.invalidSpecifiers().isEmpty()) {
                failures.add(key + ": invalid format specifier(s) " + ph.invalidSpecifiers() + " (use %s / %1$s / %%): " + quote(value));
            }
            if (!ph.indexProblems().isEmpty()) {
                failures.add(key + ": bad positional placeholder(s) " + ph.indexProblems() + ": " + quote(value));
            }
            boolean hasDoublePercent = value.contains("%%");
            boolean hasStrayPercent = STRAY_PERCENT.matcher(value.replace("%%", "")).find();
            if (hasDoublePercent && ph.count() == 0) {
                failures.add(key + ": escaped '%%' in line with no %s placeholders (use plain '%'): " + quote(value));
            }
            if (hasStrayPercent && ph.count() > 0) {
                failures.add(key + ": unescaped '%' alongside %s placeholders (escape as '%%'): " + quote(value));
            }

            if (DOUBLE_DOT.matcher(value).find()) {
                failures.add(key + ": double dot '..': " + quote(value));
            }
            if (BROKEN_PUNCT.matcher(value).find()) {
                failures.add(key + ": broken punctuation sequence: " + quote(value));
            }
            if (!LITERAL_PUNCT_LIST_KEYS.contains(key) && SPACE_BEFORE_PUNCT.matcher(value).find()) {
                failures.add(key + ": space before punctuation: " + quote(value));
            }
            if (countChar(value, '(') != countChar(value, ')')) {
                failures.add(key + ": unbalanced parentheses: " + quote(value));
            }
            if (REPEATED_WORD.matcher(value).find()) {
                failures.add(key + ": repeated adjacent word: " + quote(value));
            }
            if (SNAKE_CASE.matcher(value).find()) {
                failures.add(key + ": raw snake_case identifier in prose: " + quote(value));
            }
            if (value.contains("%company%")) {
                failures.add(key + ": raw %company% datapack token in en_us.json (use %s): " + quote(value));
            }
            if (BARE_UNIT_E.matcher(value).find()) {
                failures.add(key + ": bare 'e' unit after %s (Money.format already appends 'e'): " + quote(value));
            }
        }
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    @Test
    void everyTranslatableNoticeAndOutcomeCallMatchesLangKeysAndArgCounts() throws IOException {
        Map<String, String> lang = readLang();
        List<String> failures = new ArrayList<>();

        for (Exchange.Result result : Exchange.Result.values()) {
            if (result == Exchange.Result.OK) {
                continue;
            }
            String key = "emeraldstreet.status." + result.name().toLowerCase(Locale.ROOT);
            if (!lang.containsKey(key)) {
                failures.add("Exchange.Result." + result.name() + " has no lang key " + key);
            }
        }

        for (Path file : mainJavaFiles()) {
            String raw = Files.readString(file);
            String stripped = stripComments(raw);
            String fileName = file.getFileName().toString();

            // 1. Component.translatable(keyExpr, args...)
            Matcher m = TRANSLATABLE_CALL.matcher(stripped);
            while (m.find()) {
                List<String> args = splitCallArguments(stripped, m.end());
                if (args.isEmpty()) {
                    continue;
                }
                List<String> keys = extractStaticKeys(args.getFirst());
                if (keys.isEmpty()) {
                    continue;
                }
                // NewsText forwards an Object[] array as varargs, so skip its array-forwarding call site.
                boolean forwardsArray = fileName.equals("NewsText.java") && args.size() == 2 && args.get(1).trim().equals("filled");
                int passedArgs = args.size() - 1;
                for (String key : keys) {
                    if (!isModKey(key)) {
                        continue;
                    }
                    String template = lang.get(key);
                    if (template == null) {
                        failures.add(location(file, stripped, m.start()) + ": missing lang key '" + key + "'");
                        continue;
                    }
                    if (!forwardsArray) {
                        int expected = inspectPlaceholders(template).count();
                        if (expected != passedArgs) {
                            failures.add(location(file, stripped, m.start()) + ": '" + key + "' expects " + expected
                                    + " arg(s) but call passes " + passedArgs + " (" + quote(template) + ")");
                        }
                    }
                }
            }

            // 2. new Notice("key", List.of(...))
            Matcher nm = NEW_NOTICE_CALL.matcher(stripped);
            while (nm.find()) {
                List<String> args = splitCallArguments(stripped, nm.end());
                if (args.size() < 2) {
                    continue;
                }
                for (String shortKey : extractStaticKeys(args.getFirst())) {
                    if (!isSimpleId(shortKey)) {
                        continue;
                    }
                    String key = "emeraldstreet.notice." + shortKey;
                    String template = lang.get(key);
                    if (template == null) {
                        failures.add(location(file, stripped, nm.start()) + ": missing notice key '" + key + "'");
                        continue;
                    }
                    Integer listSize = staticListOfSize(args.get(1).trim());
                    if (listSize != null) {
                        int expected = inspectPlaceholders(template).count();
                        if (expected != listSize) {
                            failures.add(location(file, stripped, nm.start()) + ": notice '" + key + "' expects " + expected
                                    + " arg(s) but List.of passes " + listSize + " (" + quote(template) + ")");
                        }
                    }
                }
            }

            // 3. .notice("key", ...) / .addNotice("key", ...)
            Matcher am = ADD_NOTICE_CALL.matcher(stripped);
            while (am.find()) {
                List<String> args = splitCallArguments(stripped, am.end());
                if (args.isEmpty()) {
                    continue;
                }
                for (String shortKey : extractStaticKeys(args.getFirst())) {
                    if (!isSimpleId(shortKey)) {
                        continue;
                    }
                    String key = "emeraldstreet.notice." + shortKey;
                    String template = lang.get(key);
                    if (template == null) {
                        failures.add(location(file, stripped, am.start()) + ": missing notice key '" + key + "'");
                        continue;
                    }
                    // Skip NewsText.notice(key, List) forwarding
                    if (fileName.equals("NewsText.java")) {
                        continue;
                    }
                    // If second arg is a List (e.g. List.of(...)), check its size; otherwise varargs count.
                    int expected = inspectPlaceholders(template).count();
                    if (args.size() == 2 && args.get(1).trim().startsWith("List.")) {
                        Integer listSize = staticListOfSize(args.get(1).trim());
                        if (listSize != null && expected != listSize) {
                            failures.add(location(file, stripped, am.start()) + ": notice '" + key + "' expects " + expected
                                    + " arg(s) but List.of passes " + listSize + " (" + quote(template) + ")");
                        }
                    } else if (args.size() != 2 || !args.get(1).trim().equals("args")) {
                        int passed = args.size() - 1;
                        if (expected != passed) {
                            failures.add(location(file, stripped, am.start()) + ": notice '" + key + "' expects " + expected
                                    + " arg(s) but call passes " + passed + " (" + quote(template) + ")");
                        }
                    }
                }
            }

            // 4. Outcome.*("key", ...)
            Matcher om = OUTCOME_CALL.matcher(stripped);
            while (om.find()) {
                List<String> args = splitCallArguments(stripped, om.end());
                if (args.isEmpty()) {
                    continue;
                }
                for (String shortKey : extractStaticKeys(args.getFirst())) {
                    if (!isSimpleId(shortKey)) {
                        continue;
                    }
                    String key = "emeraldstreet.status." + shortKey;
                    String template = lang.get(key);
                    if (template == null) {
                        failures.add(location(file, stripped, om.start()) + ": missing status key '" + key + "'");
                        continue;
                    }
                    int expected = inspectPlaceholders(template).count();
                    if (args.size() == 1) {
                        if (expected != 0) {
                            failures.add(location(file, stripped, om.start()) + ": status '" + key + "' expects " + expected
                                    + " arg(s) but Outcome passes 0 (" + quote(template) + ")");
                        }
                    } else {
                        Integer listSize = staticListOfSize(args.get(1).trim());
                        if (listSize != null && expected != listSize) {
                            failures.add(location(file, stripped, om.start()) + ": status '" + key + "' expects " + expected
                                    + " arg(s) but List.of passes " + listSize + " (" + quote(template) + ")");
                        }
                    }
                }
            }
        }
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    @Test
    void datapackAndResourceTranslationKeysStayInSyncWithLang() throws IOException {
        Map<String, String> lang = readLang();
        List<String> failures = new ArrayList<>();
        Path resRoot = repoRoot().resolve("common/src/main/resources");

        // Every "translate" property in data/ JSONs referencing our mod exists in en_us.json.
        Path dataDir = resRoot.resolve("data/emeraldstreet");
        try (Stream<Path> walk = Files.walk(dataDir)) {
            for (Path file : walk.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".json")).sorted().toList()) {
                JsonElement root = JsonParser.parseString(Files.readString(file));
                List<String> translates = new ArrayList<>();
                collectStringProperty(root, "translate", translates);
                for (String key : translates) {
                    if (isModKey(key) && !lang.containsKey(key)) {
                        failures.add(resRoot.relativize(file) + ": missing translate key '" + key + "'");
                    }
                }
            }
        }

        // Companies: emeraldstreet.company.<ticker>
        for (Path file : listJsonFiles(dataDir.resolve("emeraldstreet/company"))) {
            JsonObject obj = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            String ticker = obj.get("ticker").getAsString().toLowerCase(Locale.ROOT);
            String key = "emeraldstreet.company." + ticker;
            if (!lang.containsKey(key)) {
                failures.add(file.getFileName() + ": missing company name key '" + key + "'");
            } else if (inspectPlaceholders(lang.get(key)).count() != 0) {
                failures.add(key + ": company name should have 0 placeholders");
            }
        }

        // Events: emeraldstreet.news.<id> (+ .1/.2 wordings) and template %company% <-> %s
        for (Path file : listJsonFiles(dataDir.resolve("emeraldstreet/event"))) {
            JsonObject obj = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            String id = stem(file);
            String baseKey = "emeraldstreet.news." + id;
            boolean template = obj.has("template") && obj.get("template").getAsBoolean();
            int expectedArgs = template ? 1 : 0;
            if (template && obj.has("headline")) {
                String headline = obj.get("headline").getAsString();
                if (!headline.contains("%company%")) {
                    failures.add(file.getFileName() + ": template event headline missing %company%");
                }
            }
            if (!lang.containsKey(baseKey)) {
                failures.add(file.getFileName() + ": missing event key '" + baseKey + "'");
            } else if (inspectPlaceholders(lang.get(baseKey)).count() != expectedArgs) {
                failures.add(baseKey + ": expected " + expectedArgs + " placeholder(s) but found "
                        + inspectPlaceholders(lang.get(baseKey)).count());
            }
            int wordings = obj.has("wordings") ? obj.get("wordings").getAsInt() : 1;
            for (int w = 1; w < wordings; w++) {
                String wk = baseKey + "." + w;
                if (!lang.containsKey(wk)) {
                    failures.add(file.getFileName() + ": declares " + wordings + " wordings but en_us.json is missing '" + wk + "'");
                } else if (inspectPlaceholders(lang.get(wk)).count() != expectedArgs) {
                    failures.add(wk + ": expected " + expectedArgs + " placeholder(s) but found "
                            + inspectPlaceholders(lang.get(wk)).count());
                }
            }
        }

        // Stories: emeraldstreet.news.story_<id> and emeraldstreet.news.story_<id>_<ending>
        for (Path file : listJsonFiles(dataDir.resolve("emeraldstreet/story"))) {
            JsonObject obj = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            String id = stem(file);
            String openKey = "emeraldstreet.news.story_" + id;
            if (!lang.containsKey(openKey)) {
                failures.add(file.getFileName() + ": missing story opening key '" + openKey + "'");
            } else if (inspectPlaceholders(lang.get(openKey)).count() != 0) {
                failures.add(openKey + ": story opening should have 0 placeholders");
            }
            for (JsonElement el : obj.getAsJsonArray("endings")) {
                String endId = el.getAsJsonObject().get("id").getAsString();
                String endKey = openKey + "_" + endId;
                if (!lang.containsKey(endKey)) {
                    failures.add(file.getFileName() + ": missing story ending key '" + endKey + "'");
                } else if (inspectPlaceholders(lang.get(endKey)).count() != 0) {
                    failures.add(endKey + ": story ending should have 0 placeholders");
                }
            }
        }

        // Luxuries: emeraldstreet.luxury.emeraldstreet.<id>(.blurb)? and optional christen
        for (Path file : listJsonFiles(dataDir.resolve("emeraldstreet/luxury"))) {
            JsonObject obj = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            String id = stem(file);
            for (String key : List.of("emeraldstreet.luxury.emeraldstreet." + id,
                    "emeraldstreet.luxury.emeraldstreet." + id + ".blurb")) {
                if (!lang.containsKey(key)) {
                    failures.add(file.getFileName() + ": missing luxury key '" + key + "'");
                }
            }
            if (obj.has("christen")) {
                String christenKey = obj.get("christen").getAsString();
                if (!lang.containsKey(christenKey)) {
                    failures.add(file.getFileName() + ": missing christen key '" + christenKey + "'");
                } else if (inspectPlaceholders(lang.get(christenKey)).count() != 1) {
                    failures.add(christenKey + ": christen key should take 1 placeholder (%s)");
                }
            }
        }

        // Advancements: both title and description keys exist with 0 placeholders
        for (Path file : listJsonFiles(dataDir.resolve("advancement"))) {
            String id = stem(file);
            for (String suffix : List.of("title", "description")) {
                String key = "advancements.emeraldstreet." + id + "." + suffix;
                if (!lang.containsKey(key)) {
                    failures.add(file.getFileName() + ": missing advancement key '" + key + "'");
                } else if (inspectPlaceholders(lang.get(key)).count() != 0) {
                    failures.add(key + ": advancement line should have 0 placeholders");
                }
            }
        }

        // Sounds: every subtitle exists with 0 placeholders
        JsonObject sounds = JsonParser.parseString(Files.readString(resRoot.resolve("assets/emeraldstreet/sounds.json"))).getAsJsonObject();
        for (Map.Entry<String, JsonElement> entry : sounds.entrySet()) {
            JsonObject sObj = entry.getValue().getAsJsonObject();
            if (sObj.has("subtitle")) {
                String subKey = sObj.get("subtitle").getAsString();
                if (!lang.containsKey(subKey)) {
                    failures.add("sounds.json '" + entry.getKey() + "': missing subtitle key '" + subKey + "'");
                } else if (inspectPlaceholders(lang.get(subKey)).count() != 0) {
                    failures.add(subKey + ": sound subtitle should have 0 placeholders");
                }
            }
        }

        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    @Test
    void everyLangKeyIsReferencedByCodeOrData() throws IOException, IllegalAccessException {
        Map<String, String> lang = readLang();
        Set<String> javaLiterals = new HashSet<>();
        for (Path file : mainJavaFiles()) {
            String stripped = stripComments(Files.readString(file));
            Matcher m = STRING_LITERAL.matcher(stripped);
            while (m.find()) {
                javaLiterals.add(m.group(1));
            }
        }

        Set<String> jsonStrings = new HashSet<>();
        for (Path file : resourceJsonFiles()) {
            collectAllStrings(JsonParser.parseString(Files.readString(file)), jsonStrings);
        }

        Set<String> knownDynamic = buildKnownDynamicKeys(javaLiterals);
        List<String> orphans = new ArrayList<>();
        for (String key : new TreeSet<>(lang.keySet())) {
            if (javaLiterals.contains(key) || jsonStrings.contains(key) || knownDynamic.contains(key) || matchesDynamicFamily(key)) {
                continue;
            }
            orphans.add(key);
        }
        assertTrue(orphans.isEmpty(),
                "Unreferenced lang key(s) in en_us.json (remove if dead, or wire into code/CopyConsistencyTest):\n"
                        + String.join("\n", orphans));
    }

    private static Set<String> buildKnownDynamicKeys(Set<String> javaLiterals) throws IOException, IllegalAccessException {
        Set<String> keys = new HashSet<>();
        Path dataDir = repoRoot().resolve("common/src/main/resources/data/emeraldstreet");

        // Exchange.Result -> emeraldstreet.status.<result>
        for (Exchange.Result result : Exchange.Result.values()) {
            keys.add("emeraldstreet.status." + result.name().toLowerCase(Locale.ROOT));
        }

        // NetherFizzItem.Round -> emeraldstreet.fizz.<round>
        for (NetherFizzItem.Round round : NetherFizzItem.Round.values()) {
            keys.add(round.key());
        }

        // BusinessType.ALL -> business, unsold, disaster, crew notes
        for (BusinessType type : BusinessType.ALL) {
            String id = type.id();
            keys.add("emeraldstreet.business." + id);
            keys.add("emeraldstreet.business." + id + ".blurb");
            keys.add("emeraldstreet.company.unsold." + id);
            keys.add("emeraldstreet.notice.company_disaster_" + id);
            keys.add("emeraldstreet.company.report_crew_note." + id);
            keys.add("emeraldstreet.company.report_crew_note." + id + "_dry");
            keys.add("emeraldstreet.company.report_crew_note." + id + "_paid");
        }

        // Staff.Role -> role names & role_transferred
        for (Staff.Role role : Staff.Role.values()) {
            keys.add("emeraldstreet.staff.role." + role.id());
            keys.add("emeraldstreet.status.role_transferred." + role.id());
        }

        // Ministry.Measure -> policy name, effect, and announced/starts/ends news
        for (Ministry.Measure measure : Ministry.Measure.values()) {
            String id = measure.id();
            keys.add("emeraldstreet.policy." + id);
            keys.add("emeraldstreet.policy." + id + ".effect");
            keys.add("emeraldstreet.news.policy_announced_" + id);
            keys.add("emeraldstreet.news.policy_starts_" + id);
            keys.add("emeraldstreet.news.policy_ends_" + id);
        }

        // Keepsake.Kind -> notice.keepsake_<kind>
        for (Keepsake.Kind kind : Keepsake.Kind.values()) {
            keys.add("emeraldstreet.notice.keepsake_" + kind.id());
        }

        // ModContent registered IDs -> block/item/entity/jei + luxury small_print
        Set<String> modIds = new HashSet<>();
        for (Field field : ModContent.class.getFields()) {
            if (field.getType() == Identifier.class && Modifier.isStatic(field.getModifiers())) {
                Identifier id = (Identifier) field.get(null);
                if (Constants.MOD_ID.equals(id.getNamespace())) {
                    modIds.add(id.getPath());
                }
            }
        }
        for (String id : modIds) {
            keys.add("block.emeraldstreet." + id);
            keys.add("block.emeraldstreet." + id + ".small_print");
            keys.add("item.emeraldstreet." + id);
            keys.add("item.emeraldstreet." + id + ".small_print");
            keys.add("entity.emeraldstreet." + id);
            keys.add("jei.emeraldstreet.info." + id);
        }

        // Companies -> company name + activity_<ticker>
        for (Path file : listJsonFiles(dataDir.resolve("emeraldstreet/company"))) {
            JsonObject obj = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            String ticker = obj.get("ticker").getAsString().toLowerCase(Locale.ROOT);
            keys.add("emeraldstreet.company." + ticker);
            keys.add("emeraldstreet.news.activity_" + ticker);
        }

        // Events -> emeraldstreet.news.<id>(.<n>)?
        for (Path file : listJsonFiles(dataDir.resolve("emeraldstreet/event"))) {
            String id = stem(file);
            keys.add("emeraldstreet.news." + id);
            for (int w = 1; w <= 5; w++) {
                keys.add("emeraldstreet.news." + id + "." + w);
            }
        }

        // Stories -> emeraldstreet.news.story_<id>(_<ending>)?
        for (Path file : listJsonFiles(dataDir.resolve("emeraldstreet/story"))) {
            JsonObject obj = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            String open = "emeraldstreet.news.story_" + stem(file);
            keys.add(open);
            for (JsonElement el : obj.getAsJsonArray("endings")) {
                keys.add(open + "_" + el.getAsJsonObject().get("id").getAsString());
            }
        }

        // Luxuries -> emeraldstreet.luxury.emeraldstreet.<id>(.blurb)?
        for (Path file : listJsonFiles(dataDir.resolve("emeraldstreet/luxury"))) {
            String id = stem(file);
            keys.add("emeraldstreet.luxury.emeraldstreet." + id);
            keys.add("emeraldstreet.luxury.emeraldstreet." + id + ".blurb");
            keys.add("item.emeraldstreet." + id);
            keys.add("item.emeraldstreet." + id + ".small_print");
        }

        // Advancements -> title + description
        for (Path file : listJsonFiles(dataDir.resolve("advancement"))) {
            String id = stem(file);
            keys.add("advancements.emeraldstreet." + id + ".title");
            keys.add("advancements.emeraldstreet." + id + ".description");
        }

        // Dynamic suffix lookup via NewsText / ModCommands / LuxuryBlockEntity / HoldingsView / RankingsApp / MarketApp
        for (String lit : javaLiterals) {
            if (isSimpleId(lit)) {
                keys.add("emeraldstreet.status." + lit);
                keys.add("emeraldstreet.notice." + lit);
                keys.add("emeraldstreet.news." + lit);
                keys.add("emeraldstreet.activity." + lit);
                keys.add("emeraldstreet.command." + lit);
                keys.add("emeraldstreet.command." + lit + "_on");
                keys.add("emeraldstreet.command." + lit + "_off");
                keys.add("emeraldstreet.command.traders_" + lit);
                keys.add("emeraldstreet.terminal.tab_" + lit);
                keys.add("emeraldstreet.terminal.sort." + lit);
                keys.add("emeraldstreet.terminal.sort." + lit + ".help");
                keys.add("emeraldstreet.terminal.filter." + lit);
                keys.add("emeraldstreet.terminal.filter." + lit + ".help");
                keys.add("emeraldstreet.rankings." + lit);
                keys.add("emeraldstreet.rankings." + lit + ".blurb");
                keys.add("emeraldstreet.portfolio." + lit);
                keys.add("emeraldstreet.statement." + lit);
                keys.add("emeraldstreet.about.stat." + lit);
                keys.add("emeraldstreet.bank.card.design." + lit);
                keys.add("emeraldstreet.company.swing." + lit);
                keys.add("emeraldstreet.company.beta." + lit);
                keys.add("emeraldstreet.shop.plan." + lit);
                keys.add("emeraldstreet.fizz." + lit);
                keys.add("emeraldstreet." + lit + ".of");
                keys.add("emeraldstreet." + lit + ".nobody");
            }
        }
        return keys;
    }

    /**
     * Indexed or prefix-assembled translation families whose completeness is verified by their own feature tests
     * (HandbookTest, EmployeeFeedbackTest, PaperTest, VoyageTest, HarvestTest, DigTest, ShelvesTest, VentureTest, ClientPrefsTest).
     */
    private static boolean matchesDynamicFamily(String key) {
        return key.startsWith("emeraldstreet.handbook.")
                || key.startsWith("emeraldstreet.help.")
                || key.startsWith("emeraldstreet.staff.")
                || key.startsWith("emeraldstreet.venture.")
                || key.startsWith("emeraldstreet.report.")
                || key.startsWith("emeraldstreet.paper.")
                || key.startsWith("emeraldstreet.disclaimer.")
                || key.startsWith("emeraldstreet.agreement.")
                || key.startsWith("emeraldstreet.prospectus.")
                || key.startsWith("emeraldstreet.settings.")
                || key.startsWith("emeraldstreet.crop.")
                || key.startsWith("emeraldstreet.dig.")
                || key.startsWith("emeraldstreet.shelves.")
                || key.startsWith("emeraldstreet.voyage.")
                || key.startsWith("emeraldstreet.scandal.")
                || key.startsWith("emeraldstreet.strike.")
                || key.startsWith("emeraldstreet.card.raise.")
                || key.startsWith("emeraldstreet.card.poach.")
                || key.startsWith("emeraldstreet.about.week.")
                || key.startsWith("emeraldstreet.ministry.reading_")
                || key.matches("emeraldstreet\\.news\\.(tax_scandal|cover_up_exposed|minister_[a-z]+|trader_[a-z]+)_\\d+")
                || key.matches("emeraldstreet\\.news\\.regime_(bull|bear|neutral)")
                || key.matches("emeraldstreet\\.notice\\.(company_staff_quit|dig_survey|venture_traction)_\\d+")
                || key.startsWith("emeraldstreet.notice.claim_excluded_")
                || key.matches("emeraldstreet\\.notice\\.(limit_buy|limit_sell|stop_sell|stop_cover)_filled")
                || key.matches("emeraldstreet\\.status\\.(destination_set|crop_planned|crop_planned_insured|dig_planned|dig_planned_uninspected|shelves_stocked)\\.[a-z_]+");
    }

    private record PlaceholderInfo(int count, List<String> invalidSpecifiers, List<String> indexProblems) {
    }

    private static PlaceholderInfo inspectPlaceholders(String template) {
        String cleaned = template.replace("%%", "");
        Matcher m = FORMAT_TOKEN.matcher(cleaned);
        List<String> invalid = new ArrayList<>();
        List<String> indexProblems = new ArrayList<>();
        Set<Integer> explicit = new HashSet<>();
        int implicit = 0;
        while (m.find()) {
            String indexStr = m.group(1);
            String type = m.group(2);
            if (!"s".equals(type)) {
                invalid.add(m.group());
                continue;
            }
            if (indexStr != null) {
                int idx = Integer.parseInt(indexStr);
                if (idx <= 0) {
                    indexProblems.add(m.group());
                } else {
                    explicit.add(idx);
                }
            } else {
                implicit++;
            }
        }
        int maxExplicit = explicit.stream().mapToInt(Integer::intValue).max().orElse(0);
        for (int i = 1; i <= maxExplicit; i++) {
            if (!explicit.contains(i) && i > implicit) {
                indexProblems.add("missing %" + i + "$s before %" + maxExplicit + "$s");
            }
        }
        int count = Math.max(implicit, maxExplicit);
        return new PlaceholderInfo(count, invalid, indexProblems);
    }

    /**
     * Extracts static string keys from a literal or a ternary chain ({@code cond ? "a" : "b"}).
     * Returns an empty list if any branch is dynamic (e.g. string concatenation or variable reference).
     */
    private static List<String> extractStaticKeys(String expr) {
        String trimmed = stripOuterParens(expr.trim());
        String literal = unquoteStringLiteral(trimmed);
        if (literal != null) {
            return List.of(literal);
        }
        int q = findTopLevel(trimmed, '?', 0);
        if (q < 0) {
            return List.of();
        }
        int colon = findMatchingColon(trimmed, q + 1);
        if (colon < 0) {
            return List.of();
        }
        List<String> left = extractStaticKeys(trimmed.substring(q + 1, colon));
        List<String> right = extractStaticKeys(trimmed.substring(colon + 1));
        if (left.isEmpty() && right.isEmpty()) {
            return List.of();
        }
        List<String> combined = new ArrayList<>(left.size() + right.size());
        combined.addAll(left);
        combined.addAll(right);
        return combined;
    }

    private static Integer staticListOfSize(String expr) {
        if (!expr.startsWith("List.of(") || !expr.endsWith(")")) {
            return null;
        }
        String inner = expr.substring("List.of(".length(), expr.length() - 1).trim();
        if (inner.isEmpty()) {
            return 0;
        }
        return splitTopLevel(inner).size();
    }

    private static List<String> splitCallArguments(String code, int start) {
        List<String> args = new ArrayList<>();
        int depth = 1;
        boolean inString = false;
        boolean inChar = false;
        boolean escaped = false;
        int argStart = start;
        for (int i = start; i < code.length() && depth > 0; i++) {
            char c = code.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
            } else if (inChar) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '\'') {
                    inChar = false;
                }
            } else if (c == '"') {
                inString = true;
            } else if (c == '\'') {
                inChar = true;
            } else if (c == '(' || c == '[' || c == '{') {
                depth++;
            } else if (c == ')' || c == ']' || c == '}') {
                depth--;
                if (depth == 0) {
                    String piece = code.substring(argStart, i).trim();
                    if (!piece.isEmpty() || !args.isEmpty()) {
                        args.add(piece);
                    }
                }
            } else if (c == ',' && depth == 1) {
                args.add(code.substring(argStart, i).trim());
                argStart = i + 1;
            }
        }
        return args;
    }

    private static List<String> splitTopLevel(String expr) {
        return splitCallArguments(expr + ")", 0);
    }

    private static String stripOuterParens(String s) {
        while (s.startsWith("(") && s.endsWith(")")) {
            int depth = 0;
            boolean inStr = false;
            boolean esc = false;
            boolean wrapsWhole = true;
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (inStr) {
                    if (esc) {
                        esc = false;
                    } else if (c == '\\') {
                        esc = true;
                    } else if (c == '"') {
                        inStr = false;
                    }
                } else if (c == '"') {
                    inStr = true;
                } else if (c == '(') {
                    depth++;
                } else if (c == ')') {
                    depth--;
                    if (depth == 0 && i < s.length() - 1) {
                        wrapsWhole = false;
                        break;
                    }
                }
            }
            if (!wrapsWhole) {
                break;
            }
            s = s.substring(1, s.length() - 1).trim();
        }
        return s;
    }

    private static int findTopLevel(String s, char target, int from) {
        int depth = 0;
        boolean inStr = false;
        boolean esc = false;
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inStr) {
                if (esc) {
                    esc = false;
                } else if (c == '\\') {
                    esc = true;
                } else if (c == '"') {
                    inStr = false;
                }
            } else if (c == '"') {
                inStr = true;
            } else if (c == '(' || c == '[' || c == '{') {
                depth++;
            } else if (c == ')' || c == ']' || c == '}') {
                depth--;
            } else if (depth == 0 && c == target) {
                return i;
            }
        }
        return -1;
    }

    private static int findMatchingColon(String s, int from) {
        int depth = 0;
        int nestedTernary = 0;
        boolean inStr = false;
        boolean esc = false;
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inStr) {
                if (esc) {
                    esc = false;
                } else if (c == '\\') {
                    esc = true;
                } else if (c == '"') {
                    inStr = false;
                }
            } else if (c == '"') {
                inStr = true;
            } else if (c == '(' || c == '[' || c == '{') {
                depth++;
            } else if (c == ')' || c == ']' || c == '}') {
                depth--;
            } else if (depth == 0) {
                if (c == '?') {
                    nestedTernary++;
                } else if (c == ':') {
                    if (nestedTernary == 0) {
                        return i;
                    }
                    nestedTernary--;
                }
            }
        }
        return -1;
    }

    private static String unquoteStringLiteral(String s) {
        if (s.length() < 2 || s.charAt(0) != '"' || s.charAt(s.length() - 1) != '"') {
            return null;
        }
        for (int i = 1; i < s.length() - 1; i++) {
            char c = s.charAt(i);
            if (c == '\\') {
                i++;
            } else if (c == '"') {
                return null;
            }
        }
        return s.substring(1, s.length() - 1);
    }

    /** Strips line and block comments while keeping string literals intact and preserving newlines. */
    private static String stripComments(String source) {
        StringBuilder out = new StringBuilder(source.length());
        int n = source.length();
        for (int i = 0; i < n; i++) {
            char c = source.charAt(i);
            char next = i + 1 < n ? source.charAt(i + 1) : 0;
            if (c == '/' && next == '/') {
                out.append("  ");
                i += 2;
                while (i < n && source.charAt(i) != '\n') {
                    out.append(' ');
                    i++;
                }
                if (i < n) {
                    out.append('\n');
                }
            } else if (c == '/' && next == '*') {
                out.append("  ");
                i += 2;
                while (i < n) {
                    if (source.charAt(i) == '*' && i + 1 < n && source.charAt(i + 1) == '/') {
                        out.append("  ");
                        i++;
                        break;
                    }
                    out.append(source.charAt(i) == '\n' ? '\n' : ' ');
                    i++;
                }
            } else if (c == '"' || c == '\'') {
                char quote = c;
                out.append(quote);
                i++;
                while (i < n) {
                    char ch = source.charAt(i);
                    out.append(ch);
                    if (ch == '\\' && i + 1 < n) {
                        i++;
                        out.append(source.charAt(i));
                    } else if (ch == quote) {
                        break;
                    }
                    i++;
                }
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private static boolean isModKey(String key) {
        if ("itemGroup.emeraldstreet".equals(key)) {
            return true;
        }
        for (String prefix : MOD_KEY_PREFIXES) {
            if (key.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isSimpleId(String s) {
        return !s.isEmpty() && s.matches("[a-z0-9_]+");
    }

    private static List<Path> listJsonFiles(Path dir) throws IOException {
        try (Stream<Path> listed = Files.list(dir)) {
            return listed.filter(Files::isRegularFile)
                    .filter(p -> p.toString().endsWith(".json"))
                    .sorted()
                    .toList();
        }
    }

    private static String stem(Path file) {
        String name = file.getFileName().toString();
        return name.substring(0, name.length() - ".json".length());
    }

    private static void collectStringProperty(JsonElement el, String property, List<String> out) {
        if (el.isJsonObject()) {
            for (Map.Entry<String, JsonElement> entry : el.getAsJsonObject().entrySet()) {
                if (property.equals(entry.getKey()) && entry.getValue().isJsonPrimitive()
                        && entry.getValue().getAsJsonPrimitive().isString()) {
                    out.add(entry.getValue().getAsString());
                } else {
                    collectStringProperty(entry.getValue(), property, out);
                }
            }
        } else if (el.isJsonArray()) {
            el.getAsJsonArray().forEach(child -> collectStringProperty(child, property, out));
        }
    }

    private static void collectAllStrings(JsonElement el, Set<String> out) {
        if (el.isJsonPrimitive() && el.getAsJsonPrimitive().isString()) {
            out.add(el.getAsString());
        } else if (el.isJsonObject()) {
            el.getAsJsonObject().entrySet().forEach(entry -> collectAllStrings(entry.getValue(), out));
        } else if (el.isJsonArray()) {
            el.getAsJsonArray().forEach(child -> collectAllStrings(child, out));
        }
    }

    private static int countChar(String s, char target) {
        int count = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == target) {
                count++;
            }
        }
        return count;
    }

    private static String location(Path file, String text, int offset) {
        int line = 1;
        for (int i = 0; i < offset; i++) {
            if (text.charAt(i) == '\n') {
                line++;
            }
        }
        return file.getFileName() + ":" + line;
    }

    private static String quote(String value) {
        return "\"" + value.replace("\n", "\\n") + "\"";
    }
}
