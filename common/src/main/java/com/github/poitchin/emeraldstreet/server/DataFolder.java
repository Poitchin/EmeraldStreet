package com.github.poitchin.emeraldstreet.server;

import com.github.poitchin.emeraldstreet.Constants;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

import java.io.IOException;
import java.io.Reader;
import java.util.Map;
import java.util.TreeMap;

/**
 * Reads every JSON file in one of our data folders, such as {@code data/<namespace>/emeraldstreet/company/}, in ID order. A file that
 * can't be read or parsed is logged and skipped; what that means (an incomplete load, or just one thing left out) is the caller's to
 * decide from what {@link #read} returns.
 */
final class DataFolder {
    private static final String SUFFIX = ".json";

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
        boolean complete = true;
        Map<Identifier, Resource> files = new TreeMap<>(manager.listResources(folder, id -> id.getPath().endsWith(SUFFIX)));
        for (Map.Entry<Identifier, Resource> file : files.entrySet()) {
            String path = file.getKey().getPath();
            String name = path.substring(folder.length() + 1, path.length() - SUFFIX.length());
            if (naming == Naming.NAMESPACED) {
                name = file.getKey().getNamespace() + ":" + name;
            }
            try (Reader text = file.getValue().openAsReader()) {
                if (!reader.read(file.getKey(), name, JsonParser.parseReader(text))) {
                    complete = false;
                }
            } catch (IOException | RuntimeException e) {
                Constants.LOG.error("Couldn't read {} file {}: {}", kind, file.getKey(), e.getMessage());
                complete = false;
            }
        }
        return complete;
    }
}
