package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.market.Money;
import com.github.poitchin.emeraldstreet.network.TerminalAction;
import com.github.poitchin.emeraldstreet.network.TerminalRankings;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import static com.github.poitchin.emeraldstreet.client.TerminalStyle.*;

/** The Rankings app: one board at a time as a table, with where this player stands and the last week's winner. */
final class RankingsApp extends TerminalApp {
    private static final int RANKING_ROW_HEIGHT = 12;
    private static final int CLUB_MARK = 8;
    private static final ItemStack CLUB_EMERALD = new ItemStack(Items.EMERALD);
    private static final String[] BOARDS = {"richest", "week", "companies", "conspicuous", "margin_calls", "fees", "worst_trade"};
    private static final int ARROW_WIDTH = 14;
    private int boardIndex;
    private Button prevButton;
    private Button boardButton;
    private Button nextButton;
    private Button claimTrophyButton;

    RankingsApp(TerminalScreen screen) {
        super(screen);
    }

    @Override
    void init(int x, int y) {
        Component[] labels = new Component[BOARDS.length];
        for (int i = 0; i < BOARDS.length; i++) {
            labels[i] = Component.translatable("emeraldstreet.rankings." + BOARDS[i]);
        }
        int boardWidth = Math.min(fit(76, labels), pageWidth() / 2 - 2 * (ARROW_WIDTH + 2));
        prevButton = add(button(Component.literal("<"), b -> {
            boardIndex--;
            refreshWidgets();
            narratePage();
        }).bounds(x, y, ARROW_WIDTH, KEY_HEIGHT).help(Component.translatable("emeraldstreet.rankings.prev.help")).build());
        boardButton = add(button(Component.empty(), b -> {
            boardIndex++;
            refreshWidgets();
            narratePage();
        }).bounds(x + ARROW_WIDTH + 2, y, boardWidth, KEY_HEIGHT).help(Component.translatable("emeraldstreet.rankings.board.help")).build());
        nextButton = add(button(Component.literal(">"), b -> {
            boardIndex++;
            refreshWidgets();
            narratePage();
        }).bounds(boardButton.getX() + boardWidth + 2, y, ARROW_WIDTH, KEY_HEIGHT).help(Component.translatable("emeraldstreet.rankings.next.help")).build());
        Component claimLabel = Component.translatable("emeraldstreet.rankings.claim_trophy");
        claimTrophyButton = add(button(claimLabel, b -> send(new TerminalAction.ClaimTrophy()))
                .bounds(x, y + 120, Math.min(fit(76, claimLabel), pageWidth()), KEY_HEIGHT)
                .help(Component.translatable("emeraldstreet.rankings.claim_trophy.help")).build());
    }

    @Override
    void refresh(boolean shown) {
        TerminalRankings.Board board = selectedBoard();
        boolean hasBoard = shown && board != null;
        prevButton.visible = hasBoard;
        boardButton.visible = hasBoard;
        nextButton.visible = hasBoard;
        claimTrophyButton.visible = hasBoard && rankings() != null && rankings().claimableTrophyWeek() > 0;
        if (board != null) {
            boardButton.setMessage(Component.translatable("emeraldstreet.rankings." + board.id()));
        }
    }

    @Override
    void extract(GuiGraphicsExtractor graphics, int left, int top, int mouseX, int mouseY) {
        extractRankings(graphics, left, top);
    }

    /** The rankings are a packet of their own, since they value every account, sent only to players on this app. */
    @Override
    void ask() {
        send(new TerminalAction.AskRankings());
    }

    private int selectedIndex() {
        return rankings() == null || rankings().boards().isEmpty() ? -1 : Math.floorMod(boardIndex, rankings().boards().size());
    }

    private TerminalRankings.Board selectedBoard() {
        int index = selectedIndex();
        return index < 0 ? null : rankings().boards().get(index);
    }

    private void extractRankings(GuiGraphicsExtractor graphics, int left, int top) {
        int x = left + PADDING;
        int y = top + CONTENT_TOP;
        if (rankings() == null) {
            new Column(graphics, font(), x, y + 2, pageWidth()).text(Component.translatable("emeraldstreet.rankings.loading"), mutedColor());
            return;
        }
        TerminalRankings.Board board = selectedBoard();
        if (board == null) {
            new Column(graphics, font(), x, y + 2, pageWidth()).text(Component.translatable("emeraldstreet.rankings.unavailable"), mutedColor());
            return;
        }
        extractHeading(graphics, left, top, Component.translatable("emeraldstreet.rankings.page", selectedIndex() + 1, rankings().boards().size()), mutedColor());
        // The board's blurb sits beside its switcher keys, wrapped to whatever room they leave.
        int blurbX = nextButton.getX() + nextButton.getWidth() + 6;
        Column blurb = new Column(graphics, font(), blurbX, y + 3, left + panelWidth() - PADDING - blurbX)
                .text(Component.translatable("emeraldstreet.rankings." + board.id() + ".blurb"), mutedColor());
        int rowY = Math.max(y + 18, blurb.y() + 2);
        // Indented inside the row's highlight, so the rank keeps clear of its lit bar.
        Table table = new Table(x + 3, pageWidth() - 3, Cell.left(20), Cell.left(0), Cell.right(70));
        if (board.rows().isEmpty()) {
            new Column(graphics, font(), x, rowY, pageWidth()).text(Component.translatable("emeraldstreet.rankings.empty"), mutedColor());
        }
        int rowsTop = rowY;
        for (int i = 0; i < board.rows().size(); i++) {
            TerminalRankings.Row row = board.rows().get(i);
            boolean yours = i + 1 == board.yourRank();
            int color = yours ? costColor() : textColor();
            if (yours) {
                // Your own row is marked across its width, not by its colour alone.
                blit(graphics, "row_on", x - 2, rowY - 2, pageWidth() + 4, RANKING_ROW_HEIGHT);
            }
            table.cell(graphics, font(), 0, rowY, "#" + (i + 1), yours ? textColor() : mutedColor());
            Component name = playerName(row.name());
            if (row.club()) {
                int nameRoom = Math.max(1, table.right(1) - table.left(1) - CLUB_MARK - 2);
                ThemedButton.slide(graphics, font(), name, table.left(1), rowY, nameRoom, yours ? textColor() : color);
                speak(name);
                clubMark(graphics, Math.min(table.left(1) + font().width(name) + 2, table.right(1) - CLUB_MARK), rowY);
            } else {
                table.cell(graphics, font(), 1, rowY, name, yours ? textColor() : color);
            }
            int amountColor = yours ? textColor() : board.id().equals("week") ? changeColor(row.amount()) : color;
            table.cell(graphics, font(), 2, rowY, rankingAmount(board, row.amount()), amountColor);
            rowY += RANKING_ROW_HEIGHT;
        }
        int summaryY = Math.max(rowY, rowsTop + 5 * RANKING_ROW_HEIGHT) + 2;
        graphics.horizontalLine(x, left + panelWidth() - PADDING - 1, summaryY - 2, gridColor());
        Component you = board.yourRank() > 0
                ? Component.translatable("emeraldstreet.rankings.you", board.yourRank(), rankingAmount(board, board.yourAmount()))
                : Component.translatable("emeraldstreet.rankings.you_absent");
        Component winner = rankings().winnerProfit() > 0
                ? Component.translatable("emeraldstreet.rankings.winner", playerName(rankings().winner()), Money.format(rankings().winnerProfit()))
                : Component.translatable("emeraldstreet.rankings.no_winner");
        Column summary = new Column(graphics, font(), x, summaryY + 1, pageWidth()).line(you, costColor()).gap(2).text(winner, mutedColor());
        if (claimTrophyButton.visible) {
            claimTrophyButton.setY(Math.min(summary.y() + 4, top + panelHeight() - STATUS_HEIGHT - KEY_HEIGHT - 2));
        }
    }

    /** The Emerald Club's mark: an emerald at half size, the height of a line of text, after a paid-up member's name. */
    private void clubMark(GuiGraphicsExtractor graphics, int x, int y) {
        graphics.pose().pushMatrix();
        graphics.pose().translate(x, y - 0.5f);
        graphics.pose().scale(0.5f, 0.5f);
        graphics.item(CLUB_EMERALD, 0, 0);
        graphics.pose().popMatrix();
        speak(Component.translatable("emeraldstreet.rankings.club"));
    }

    private static Component playerName(String name) {
        return name.isEmpty() ? Component.translatable("emeraldstreet.rankings.anonymous") : Component.literal(name);
    }

    private static String rankingAmount(TerminalRankings.Board board, long amount) {
        return board.id().equals("week") ? signedArrow(amount) : Money.format(amount);
    }
}
