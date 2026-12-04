package com.github.poitchin.emeraldstreet.network;

/** The longest strings, in characters, that the packets carry for each kind of text. Plain constants, so no codec is read across classes. */
final class TextLimits {
    /** A ticker, or one word that names a choice, a stage or a tier, such as a role or a destination. */
    static final int WORD = 16;
    /** A translation key, a person's name or a short argument. */
    static final int LINE = 64;
    /** A namespaced ID such as a luxury or item ID. */
    static final int ID = 128;
    /** A datapack headline or a longer argument carried in a notice, headline or status answer. */
    static final int MESSAGE = 256;
    /** A UUID written out. */
    static final int UUID = 36;

    private TextLimits() {
    }
}
