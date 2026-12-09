package com.github.poitchin.emeraldstreet.server;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import net.minecraft.SharedConstants;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Command tree structure, argument bounds, and safe deposit accumulation in {@link ModCommands}. */
class ModCommandsTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void registersExpectedSubcommandsAndSubtrees() {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        ModCommands.register(dispatcher);

        LiteralCommandNode<CommandSourceStack> root = (LiteralCommandNode<CommandSourceStack>) dispatcher.getRoot().getChild("emeraldstreet");
        assertNotNull(root);

        Set<String> children = root.getChildren().stream().map(CommandNode::getName).collect(Collectors.toSet());
        assertEquals(Set.of("prices", "ledger", "traders", "luxuries", "activity", "event", "story", "report",
                "companies", "tax", "loans", "policies", "deposit", "company", "scandal", "strike", "advance"), children);

        assertEquals(Set.of("on", "off", "show", "hide"),
                root.getChild("traders").getChildren().stream().map(CommandNode::getName).collect(Collectors.toSet()));
        assertEquals(Set.of("enable", "disable"),
                root.getChild("companies").getChildren().stream().map(CommandNode::getName).collect(Collectors.toSet()));
        assertEquals(Set.of("on", "off"),
                root.getChild("tax").getChildren().stream().map(CommandNode::getName).collect(Collectors.toSet()));
        assertEquals(Set.of("on", "off"),
                root.getChild("loans").getChildren().stream().map(CommandNode::getName).collect(Collectors.toSet()));
        assertEquals(Set.of("on", "off", "enact"),
                root.getChild("policies").getChildren().stream().map(CommandNode::getName).collect(Collectors.toSet()));
        assertEquals(Set.of("start", "end"),
                root.getChild("story").getChildren().stream().map(CommandNode::getName).collect(Collectors.toSet()));
        assertTrue(root.getChild("story").getChild("end").getChild("id").getChild("ending") != null);
        assertNotNull(root.getChild("event").getChild("id").getChild("ticker"));
    }

    @Test
    void advanceAndDepositArgumentsEnforcePositiveBounds() throws CommandSyntaxException {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        ModCommands.register(dispatcher);
        CommandNode<CommandSourceStack> root = dispatcher.getRoot().getChild("emeraldstreet");

        IntegerArgumentType hours = (IntegerArgumentType) ((ArgumentCommandNode<?, ?>) root.getChild("advance").getChild("hours")).getType();
        assertEquals(1, hours.parse(new StringReader("1")));
        assertEquals(2400, hours.parse(new StringReader("2400")));
        assertThrows(CommandSyntaxException.class, () -> hours.parse(new StringReader("0")));
        assertThrows(CommandSyntaxException.class, () -> hours.parse(new StringReader("2401")));

        IntegerArgumentType emeralds = (IntegerArgumentType) ((ArgumentCommandNode<?, ?>) root.getChild("deposit").getChild("emeralds")).getType();
        assertEquals(1, emeralds.parse(new StringReader("1")));
        assertThrows(CommandSyntaxException.class, () -> emeralds.parse(new StringReader("0")));
        assertThrows(CommandSyntaxException.class, () -> emeralds.parse(new StringReader("-5")));
    }

    @Test
    void clampTotalPreventsIntOverflowOnMultiPlayerDeposits() {
        assertEquals(0, ModCommands.clampTotal(-10L));
        assertEquals(0, ModCommands.clampTotal(0L));
        assertEquals(1_000, ModCommands.clampTotal(1_000L));
        assertEquals(Integer.MAX_VALUE, ModCommands.clampTotal((long) Integer.MAX_VALUE));
        assertEquals(Integer.MAX_VALUE, ModCommands.clampTotal((long) Integer.MAX_VALUE * 4));
        assertEquals(Integer.MAX_VALUE, ModCommands.clampTotal(Long.MAX_VALUE));
    }
}
