package com.github.poitchin.emeraldstreet.content;

import com.github.poitchin.emeraldstreet.Constants;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

/**
 * The mod's own sound events. Most point at a vanilla sound in {@code assets/emeraldstreet/sounds.json}; the Terminal's start-up and shut-down are the
 * mod's own bundled audio. A resource pack can replace any of them alone. Each has a subtitle, {@code subtitles.emeraldstreet.<id>}. They're registered per loader,
 * like the blocks, and played on the client where the Terminal or a toast already reacts, so none needs a packet of its own. Those made
 * in the world (the bell, the paper stack, the Fizz) are played by the server, as vanilla's blocks are.
 */
public enum ModSounds {
    /** The server refused an order: a villager's "hrmm". */
    ORDER_REFUSED("order_refused"),
    /** An order was filled, once per answer or notice. */
    ORDER_FILLED("order_filled"),
    MARKET_OPENS("market_opens"),
    MARKET_CLOSES("market_closes"),
    /** A margin warning or call: a note block's bass. */
    MARGIN_CALL("margin_call"),
    /** Any other notice that wants an answer soon. */
    URGENT_NOTICE("urgent_notice"),
    /** A paper stack hands over the day's paper. */
    PAPER_TAKEN("paper_taken"),
    /** A paper's page turned: a book's page. */
    PAPER_TURNED("paper_turned"),
    /** A paper folded away: the cartography table's rustle of paper. */
    PAPER_FOLDED("paper_folded"),
    /** A bottle of Nether Fizz opened and sprayed: a firework's pop. Played in the world, by the server, like the bell. */
    FIZZ_POPPED("fizz_popped"),
    /** A Terminal switching on as the market opens, played at a Terminal near the player. By the client alone, under Blocks. */
    TERMINAL_STARTS_UP("terminal_starts_up"),
    /** A Terminal switching off as the market closes, played like {@link #TERMINAL_STARTS_UP}. */
    TERMINAL_SHUTS_DOWN("terminal_shuts_down"),
    /** The executive chair set down, sat in, got up from and broken: the cushion's sounds, played in the world by the server. */
    OFFICE_CHAIR_PLACE("office_chair_place"),
    OFFICE_CHAIR_SIT("office_chair_sit"),
    OFFICE_CHAIR_GET_UP("office_chair_get_up"),
    OFFICE_CHAIR_BREAK("office_chair_break");

    public final Identifier id;
    private SoundEvent event;

    ModSounds(String name) {
        this.id = Constants.id(name);
    }

    /** Created on first use, like the blocks, because NeoForge only allows that during its registry event. */
    public SoundEvent event() {
        if (event == null) {
            event = SoundEvent.createVariableRangeEvent(id);
        }
        return event;
    }
}
