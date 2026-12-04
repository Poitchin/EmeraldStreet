package com.github.poitchin.emeraldstreet;

import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class Constants {
    public static final String MOD_ID = "emeraldstreet";
    public static final Logger LOG = LoggerFactory.getLogger("Emerald Street");

    private Constants() {
    }

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(MOD_ID, path);
    }
}
