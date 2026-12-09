package com.github.poitchin.emeraldstreet.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.poitchin.emeraldstreet.market.Staff;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.codec.ByteBufCodecs;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class TerminalActionTest {
    /** Every record in the sealed interface has an ID and a codec, and no two share an ID. */
    @Test
    void everyActionHasAKind() {
        Set<Class<?>> records = Set.of(TerminalAction.class.getPermittedSubclasses());
        assertEquals(records, TerminalAction.BY_TYPE.keySet());
        assertEquals(records.size(), TerminalAction.KINDS.size());
        assertEquals(records.size(), TerminalAction.BY_ID.size());
    }

    /** Each action comes back exactly as it went, and uses all of its bytes, with fields set one way and then the other. */
    @Test
    void everyActionRoundTrips() throws Exception {
        for (TerminalAction.Kind<?> kind : TerminalAction.KINDS) {
            for (boolean first : List.of(true, false)) {
                TerminalAction action = sample(kind.type(), first);
                assertEquals(kind.id(), action.id());
                ByteBuf buffer = Unpooled.buffer();
                TerminalAction.STREAM_CODEC.encode(buffer, action);
                TerminalAction decoded = TerminalAction.STREAM_CODEC.decode(buffer);
                assertEquals(action, decoded, kind.id());
                assertEquals(0, buffer.readableBytes(), kind.id() + " left bytes unread");
            }
        }
    }

    @Test
    void anUnknownActionIsRefused() {
        ByteBuf buffer = Unpooled.buffer();
        ByteBufCodecs.stringUtf8(TerminalAction.MAX_ID).encode(buffer, "print_money");
        assertThrows(DecoderException.class, () -> TerminalAction.STREAM_CODEC.decode(buffer));
    }

    /** A role is sent by number, and a number with no role is refused before any handler sees it. */
    @Test
    void aRoleThatDoesntExistIsRefused() {
        ByteBuf buffer = Unpooled.buffer();
        TerminalAction.STREAM_CODEC.encode(buffer, new TerminalAction.Hire(new UUID(1, 2), Staff.Role.WORKER));
        // The role is the last byte written.
        buffer.setByte(buffer.writerIndex() - 1, Staff.Role.values().length);
        assertThrows(DecoderException.class, () -> TerminalAction.STREAM_CODEC.decode(buffer));
    }

    /**
     * A server loads {@link TerminalAction} when the payload is registered, and a client may load a record first when it builds one, so
     * neither order may leave a codec null. Other tests in the same JVM may already have loaded these classes, so this loads them fresh.
     */
    @Test
    void thePacketEncodesWhicheverClassIsLoadedFirst() throws Exception {
        assertEncodesInFreshLoader(TerminalAction.class.getName());
        assertEncodesInFreshLoader(TerminalAction.Hire.class.getName());
        assertEncodesInFreshLoader(TerminalAction.Close.class.getName());
    }

    private static void assertEncodesInFreshLoader(String loadFirst) throws Exception {
        List<URL> urls = new ArrayList<>();
        for (String path : System.getProperty("java.class.path").split(File.pathSeparator)) {
            urls.add(new File(path).toURI().toURL());
        }
        try (URLClassLoader loader = new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader())) {
            Class.forName(loadFirst, true, loader);
            Class<?> packet = Class.forName(TerminalAction.class.getName(), true, loader);
            Object codec = packet.getField("STREAM_CODEC").get(null);
            Method encode = Class.forName("net.minecraft.network.codec.StreamEncoder", true, loader).getMethod("encode", Object.class, Object.class);
            for (Class<?> type : packet.getPermittedSubclasses()) {
                Object action = sample(type, true);
                Object buffer = Class.forName("io.netty.buffer.Unpooled", true, loader).getMethod("buffer").invoke(null);
                encode.invoke(codec, buffer, action);
                int written = (int) buffer.getClass().getMethod("readableBytes").invoke(buffer);
                assertTrue(written > 0, type.getSimpleName() + " after loading " + loadFirst);
            }
        }
    }

    /** An instance of the record with every field set, all to one extreme or the other. */
    private static <T> T sample(Class<T> type, boolean first) throws Exception {
        RecordComponent[] components = type.getRecordComponents();
        Object[] values = new Object[components.length];
        for (int i = 0; i < components.length; i++) {
            values[i] = value(components[i].getType(), first);
        }
        Constructor<T> constructor = type.getDeclaredConstructor(
                Arrays.stream(components).map(RecordComponent::getType).toArray(Class<?>[]::new));
        return constructor.newInstance(values);
    }

    private static Object value(Class<?> type, boolean first) {
        if (type == String.class) {
            return first ? "IRON" : "x".repeat(TerminalAction.MAX_TEXT);
        } else if (type == long.class) {
            return first ? Long.MAX_VALUE : -64L;
        } else if (type == int.class) {
            return first ? 30 : -1;
        } else if (type == boolean.class) {
            return first;
        } else if (type == UUID.class) {
            return first ? new UUID(0x1234_5678_9abc_def0L, 0x0fed_cba9_8765_4321L) : new UUID(-1, -1);
        } else if (type == java.util.List.class) {
            // Only lists of text so far: a notice's arguments.
            return first ? java.util.List.of() : java.util.List.of("IRON", "12.50");
        } else if (type.isEnum()) {
            Object[] constants = type.getEnumConstants();
            return first ? constants[0] : constants[constants.length - 1];
        }
        throw new IllegalArgumentException("No sample for a " + type + "; add one, since a new action uses it");
    }
}
