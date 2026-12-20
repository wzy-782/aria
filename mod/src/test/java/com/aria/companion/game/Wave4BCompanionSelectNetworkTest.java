package com.aria.companion.game;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.game.CompanionSelectNetwork.SelectCompanionPayload;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.ProtocolConstants;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import io.netty.handler.codec.EncoderException;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.network.VarInt;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.BusBuilder;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.IModBusEvent;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link CompanionSelectNetwork}: payload ID, bounded {@code StreamCodec}, strict
 * companion ID parsing, null/non-server-player handler guards, and common-side client isolation.
 */
final class Wave4BCompanionSelectNetworkTest {

    @BeforeAll
    static synchronized void bootstrap() {
        SharedConstants.tryDetectVersion();
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        Bootstrap.bootStrap();
    }

    @Test
    void payloadIdAndBoundedStreamCodecRoundTripAndRejections() {
        assertEquals("1", CompanionSelectNetwork.PROTOCOL_VERSION);
        assertEquals(16, CompanionSelectNetwork.MAX_COMPANION_ID_LENGTH);
        assertEquals(
                ResourceLocation.fromNamespaceAndPath(ProtocolConstants.MOD_ID, "select_companion"),
                SelectCompanionPayload.TYPE.id());
        assertEquals(1, SelectCompanionPayload.class.getRecordComponents().length);
        assertEquals(SelectCompanionPayload.TYPE, new SelectCompanionPayload("aria").type());

        for (String value : List.of("aria", "ember", "lyra", "", "a".repeat(16))) {
            ByteBuf buf = Unpooled.buffer();
            try {
                SelectCompanionPayload.STREAM_CODEC.encode(buf, new SelectCompanionPayload(value));
                SelectCompanionPayload decoded = SelectCompanionPayload.STREAM_CODEC.decode(buf);
                assertEquals(value, decoded.companionId());
                assertEquals(0, buf.readableBytes());
            } finally {
                buf.release();
            }
        }

        // Encode rejects > 16 UTF-16 chars (ASCII and CJK).
        for (String tooLong : List.of("a".repeat(17), "艾".repeat(17))) {
            ByteBuf buf = Unpooled.buffer();
            try {
                assertThrows(
                        EncoderException.class,
                        () -> SelectCompanionPayload.STREAM_CODEC.encode(buf, new SelectCompanionPayload(tooLong)));
            } finally {
                buf.release();
            }
        }

        // Decode rejects 17-char ASCII (<= 48 wire bytes, > 16 UTF-16 chars).
        ByteBuf seventeenAscii = Unpooled.buffer();
        try {
            byte[] raw = "a".repeat(17).getBytes(StandardCharsets.UTF_8);
            VarInt.write(seventeenAscii, raw.length);
            seventeenAscii.writeBytes(raw);
            assertThrows(DecoderException.class, () -> SelectCompanionPayload.STREAM_CODEC.decode(seventeenAscii));
        } finally {
            seventeenAscii.release();
        }

        // Decode rejects > 48 wire bytes (ByteBufUtil.utf8MaxBytes(16) == 48) and negative length.
        ByteBuf fortyNineBytes = Unpooled.buffer();
        try {
            VarInt.write(fortyNineBytes, 49);
            fortyNineBytes.writeBytes(new byte[49]);
            assertThrows(DecoderException.class, () -> SelectCompanionPayload.STREAM_CODEC.decode(fortyNineBytes));
        } finally {
            fortyNineBytes.release();
        }

        ByteBuf negativeLen = Unpooled.buffer();
        try {
            VarInt.write(negativeLen, -1);
            assertThrows(DecoderException.class, () -> SelectCompanionPayload.STREAM_CODEC.decode(negativeLen));
        } finally {
            negativeLen.release();
        }
    }

    @Test
    void strictCompanionIdParserAcceptsOnlyCanonicalThree() {
        assertEquals(PlanningCompanionId.ARIA, CompanionSelectNetwork.parseCompanionId("aria"));
        assertEquals(PlanningCompanionId.EMBER, CompanionSelectNetwork.parseCompanionId("ember"));
        assertEquals(PlanningCompanionId.LYRA, CompanionSelectNetwork.parseCompanionId("lyra"));
        assertEquals(PlanningCompanionId.ARIA, CompanionSelectNetwork.parseCompanionId("  ARIA "));
        assertEquals(PlanningCompanionId.EMBER, CompanionSelectNetwork.parseCompanionId("\tEmber\n"));
        assertEquals(PlanningCompanionId.LYRA, CompanionSelectNetwork.parseCompanionId(" LyRa "));

        for (String invalid : new String[] {
            null, "", "   ", "lira", "amber", "unknown", "艾莉娅", "艾姆柏", "莉拉", "aria:companion", "aria2"
        }) {
            assertNull(CompanionSelectNetwork.parseCompanionId(invalid), "Must reject: " + invalid);
        }
    }

    @Test
    void handleSelectCompanionGuardsNullsInvalidIdsAndNonServerPlayers() throws Exception {
        assertDoesNotThrow(() -> CompanionSelectNetwork.handleSelectCompanion(null, null));
        assertDoesNotThrow(() -> CompanionSelectNetwork.handleSelectCompanion(new SelectCompanionPayload("ember"), null));

        AtomicInteger nullPayloadEnqueues = new AtomicInteger();
        IPayloadContext nullPayloadCtx = stubContext(null, nullPayloadEnqueues, new AtomicInteger(), new AtomicReference<>());
        assertDoesNotThrow(() -> CompanionSelectNetwork.handleSelectCompanion(null, nullPayloadCtx));
        assertEquals(0, nullPayloadEnqueues.get());

        // Invalid/blank IDs enqueue once and return without even reading context.player().
        for (String invalid : new String[] {null, "", "   ", "lira", "unknown", "艾莉娅"}) {
            AtomicInteger enqueues = new AtomicInteger();
            AtomicInteger playerCalls = new AtomicInteger();
            AtomicReference<Runnable> queued = new AtomicReference<>();
            IPayloadContext ctx = stubContext(null, enqueues, playerCalls, queued);
            CompanionSelectNetwork.handleSelectCompanion(new SelectCompanionPayload(invalid), ctx);
            assertEquals(1, enqueues.get());
            assertEquals(0, playerCalls.get());
            assertDoesNotThrow(() -> queued.get().run());
            assertEquals(0, playerCalls.get(), "Invalid ID must return before reading player(): " + invalid);
        }

        // Null player, non-ServerPlayer, and removed ServerPlayer are checked only inside enqueueWork.
        Player nonServerPlayer = allocate(DummyPlayer.class);
        ServerPlayer removedServerPlayer = allocate(ServerPlayer.class);
        Field removalField = Entity.class.getDeclaredField("removalReason");
        removalField.setAccessible(true);
        removalField.set(removedServerPlayer, Entity.RemovalReason.DISCARDED);

        for (Player candidate : new Player[] {null, nonServerPlayer, removedServerPlayer}) {
            AtomicInteger enqueues = new AtomicInteger();
            AtomicInteger playerCalls = new AtomicInteger();
            AtomicReference<Runnable> queued = new AtomicReference<>();
            IPayloadContext ctx = stubContext(candidate, enqueues, playerCalls, queued);
            CompanionSelectNetwork.handleSelectCompanion(new SelectCompanionPayload("ember"), ctx);
            assertEquals(1, enqueues.get(), "handleSelectCompanion must call enqueueWork once");
            assertEquals(0, playerCalls.get(), "player() must only be read inside enqueued work");
            assertNotNull(queued.get());
            assertDoesNotThrow(() -> queued.get().run());
            assertEquals(1, playerCalls.get());
        }

        // Mod-bus registration accepts IModBusEvent-typed bus cleanly.
        IEventBus modBus = BusBuilder.builder().markerType(IModBusEvent.class).build();
        assertDoesNotThrow(() -> CompanionSelectNetwork.register(modBus));
    }

    @Test
    void zeroClientImportsOrBytecodeLeaksAndNoFromIdCall() throws Exception {
        Path srcRoot = resolveRoot("src/main/java/com/aria/companion");
        Path clsRoot = resolveRoot("build/classes/java/main/com/aria/companion");

        String ariaModSrc = Files.readString(srcRoot.resolve("AriaMod.java"), StandardCharsets.UTF_8);
        assertTrue(ariaModSrc.contains("CompanionSelectNetwork.register(modEventBus);"));

        List<String> forbiddenTokens = List.of(
                "net.minecraft.client.",
                "net/minecraft/client/",
                "net.neoforged.neoforge.client.",
                "net/neoforged/neoforge/client/",
                "com.aria.companion.client.",
                "com/aria/companion/client/",
                "PacketDistributor");

        for (String rel : List.of("AriaMod", "game/CompanionSelectNetwork")) {
            String src = Files.readString(srcRoot.resolve(rel + ".java"), StandardCharsets.UTF_8);
            for (String token : forbiddenTokens) {
                assertFalse(src.contains(token), rel + ".java must not reference " + token);
            }
            Path dir = clsRoot.resolve(rel).getParent();
            String base = clsRoot.resolve(rel).getFileName().toString();
            try (Stream<Path> stream = Files.list(dir)) {
                List<Path> classes = stream.filter(p -> {
                            String fn = p.getFileName().toString();
                            return fn.equals(base + ".class") || (fn.startsWith(base + "$") && fn.endsWith(".class"));
                        })
                        .toList();
                assertFalse(classes.isEmpty(), "Missing compiled class for " + rel);
                for (Path cls : classes) {
                    List<String> utf8s = extractUtf8(Files.readAllBytes(cls));
                    for (String utf8 : utf8s) {
                        for (String token : forbiddenTokens) {
                            assertFalse(utf8.contains(token), cls.getFileName() + " bytecode references " + token);
                        }
                    }
                    if (rel.equals("game/CompanionSelectNetwork")) {
                        assertFalse(utf8s.contains("fromId"),
                                cls.getFileName() + " must never call PlanningCompanionId.fromId");
                    }
                }
            }
        }
    }

    private static IPayloadContext stubContext(
            Player player,
            AtomicInteger enqueueCalls,
            AtomicInteger playerCalls,
            AtomicReference<Runnable> queued) {
        return (IPayloadContext) Proxy.newProxyInstance(
                IPayloadContext.class.getClassLoader(),
                new Class<?>[] {IPayloadContext.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "enqueueWork" -> {
                        enqueueCalls.incrementAndGet();
                        queued.set((Runnable) args[0]);
                        yield CompletableFuture.completedFuture(null);
                    }
                    case "player" -> {
                        playerCalls.incrementAndGet();
                        yield player;
                    }
                    default -> throw new AssertionError("Unexpected IPayloadContext call: " + method.getName());
                });
    }

    @SuppressWarnings("unchecked")
    private static <T> T allocate(Class<T> type) throws Exception {
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
        Field theUnsafe = unsafeClass.getDeclaredField("theUnsafe");
        theUnsafe.setAccessible(true);
        Object unsafe = theUnsafe.get(null);
        return (T) unsafeClass.getMethod("allocateInstance", Class.class).invoke(unsafe, type);
    }

    private static final class DummyPlayer extends Player {
        private DummyPlayer() {
            super(null, null, 0.0F, null);
        }

        @Override
        public boolean isSpectator() {
            return false;
        }

        @Override
        public boolean isCreative() {
            return false;
        }
    }

    private static Path resolveRoot(String rel) {
        Path fromMod = Path.of(rel).normalize();
        return Files.isDirectory(fromMod) ? fromMod : Path.of("mod").resolve(rel).normalize();
    }

    private static List<String> extractUtf8(byte[] classBytes) throws IOException {
        List<String> out = new ArrayList<>();
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(classBytes))) {
            assertEquals(0xCAFEBABE, in.readInt());
            in.readUnsignedShort();
            in.readUnsignedShort();
            int cpCount = in.readUnsignedShort();
            for (int i = 1; i < cpCount; i++) {
                int tag = in.readUnsignedByte();
                switch (tag) {
                    case 1 -> out.add(in.readUTF());
                    case 3, 4, 9, 10, 11, 12, 17, 18 -> in.skipBytes(4);
                    case 5, 6 -> {
                        in.skipBytes(8);
                        i++;
                    }
                    case 7, 8, 16, 19, 20 -> in.skipBytes(2);
                    case 15 -> in.skipBytes(3);
                    default -> throw new IOException("Unexpected constant pool tag: " + tag);
                }
            }
        }
        return out;
    }
}
