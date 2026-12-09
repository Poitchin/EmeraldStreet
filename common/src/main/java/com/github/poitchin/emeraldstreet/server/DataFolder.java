package com.github.poitchin.emeraldstreet.server;

import com.github.poitchin.emeraldstreet.Constants;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Reads every JSON file in one of our data folders, such as {@code data/<namespace>/emeraldstreet/company/}, in ID order. A file that
 * can't be read or parsed is logged and skipped; what that means (an incomplete load, or just one thing left out) is the caller's to
 * decide from what {@link #read} returns.
 *
 * <p>Any file may carry a {@code "requires_mod"} field (a single mod ID string or a non-empty array of mod IDs). When any required mod is
 * absent, the file is skipped cleanly before parsing, without marking the load incomplete.
 */
public final class DataFolder {
    private static final String SUFFIX = ".json";
    private static final Pattern MOD_ID = Pattern.compile("[a-z][a-z0-9_-]{1,63}");

    /** Supplied by each loader at mod initialization so common code can check whether a mod is installed. */
    public static Predicate<String> modLoaded = id -> id.equals("minecraft") || id.equals(Constants.MOD_ID);

    /** What a file is called: its ID without the folder, with or without the namespace. */
    enum Naming {
        /** {@code emeraldstreet:barnaby_thorpe}. */
        NAMESPACED,
        /**
         * {@code rail_strike}, for events, whose headlines are named by this alone. Two namespaces can then share a name, which the
         * caller must refuse.
         */
        PATH_ONLY
    }

    /**
     * One file's contents. Throwing, such as from a codec's {@code getOrThrow}, counts the file as unreadable and logs why.
     *
     * @return false if the file was refused for a reason the reader has logged itself, such as repeating another's name
     */
    @FunctionalInterface
    interface FileReader {
        boolean read(Identifier file, String name, JsonElement json);
    }

    private DataFolder() {
    }

    /**
     * Hands each file in {@code folder} to {@code reader}, in ID order.
     *
     * @param kind what the files hold, for the log, such as {@code "company"}
     * @return whether every file was read and accepted
     */
    static boolean read(ResourceManager manager, String folder, Naming naming, String kind, FileReader reader) {
        return read(manager, folder, naming, kind, modLoaded, reader);
    }

    /** Same as {@link #read(ResourceManager, String, Naming, String, FileReader)} with an explicit mod-presence predicate. */
    static boolean read(ResourceManager manager, String folder, Naming naming, String kind, Predicate<String> modCheck, FileReader reader) {
        boolean complete = true;
        Map<Identifier, Resource> files = new TreeMap<>(manager.listResources(folder, id -> id.getPath().endsWith(SUFFIX)));
        for (Map.Entry<Identifier, Resource> file : files.entrySet()) {
            String path = file.getKey().getPath();
            String name = path.substring(folder.length() + 1, path.length() - SUFFIX.length());
            if (naming == Naming.NAMESPACED) {
                name = file.getKey().getNamespace() + ":" + name;
            }
            try (Reader text = file.getValue().openAsReader()) {
                JsonElement json = JsonParser.parseReader(text);
                List<String> required = requiredMods(json);
                if (!required.stream().allMatch(modCheck)) {
                    Constants.LOG.debug("Skipping {} file {}: requires mod {}", kind, file.getKey(), required);
                    continue;
                }
                if (!reader.read(file.getKey(), name, json)) {
                    complete = false;
                }
            } catch (IOException | RuntimeException e) {
                Constants.LOG.error("Couldn't read {} file {}: {}", kind, file.getKey(), e.getMessage());
                complete = false;
            }
        }
        return complete;
    }

    /**
     * Extracts and validates the optional {@code "requires_mod"} field from a JSON object.
     *
     * @return empty if absent, otherwise the list of required mod IDs
     * @throws IllegalArgumentException if {@code "requires_mod"} is present but malformed
     */
    public static List<String> requiredMods(JsonElement json) {
        if (!json.isJsonObject()) {
            return List.of();
        }
        JsonObject object = json.getAsJsonObject();
        if (!object.has("requires_mod")) {
            return List.of();
        }
        JsonElement raw = object.get("requires_mod");
        if (raw instanceof JsonPrimitive primitive && primitive.isString()) {
            return List.of(validateModId(primitive.getAsString()));
        }
        if (raw instanceof JsonArray array) {
            if (array.isEmpty()) {
                throw new IllegalArgumentException("requires_mod must not be empty");
            }
            List<String> ids = new ArrayList<>(array.size());
            for (JsonElement entry : array) {
                if (!(entry instanceof JsonPrimitive primitive && primitive.isString())) {
                    throw new IllegalArgumentException("requires_mod entries must be mod ID strings");
                }
                ids.add(validateModId(primitive.getAsString()));
            }
            return List.copyOf(ids);
        }
        throw new IllegalArgumentException("requires_mod must be a mod ID string or an array of mod ID strings");
    }

    private static String validateModId(String id) {
        if (!MOD_ID.matcher(id).matches()) {
            throw new IllegalArgumentException("invalid requires_mod id: " + id);
        }
        return id;
    }
}
