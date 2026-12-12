package fun.prof_chen.teamviewer.main_code.network.transport.quic;

import fun.prof_chen.teamviewer.main_code.network.abstraction.SocketProcess;
import fun.prof_chen.teamviewer.main_code.network.abstraction.TransportListener;
import fun.prof_chen.teamviewer.main_code.network.abstraction.TransportOptions;
import fun.prof_chen.teamviewer.main_code.network.abstraction.TransportTrafficEvent;
import fun.prof_chen.teamviewer.main_code.network.proto.WireEnvelope;
import fun.prof_chen.teamviewer.main_code.network.protocol.ProtobufMessageCodec;
import fun.prof_chen.teamviewer.main_code.network.protocol.ProtocolPackets;
import fun.prof_chen.teamviewer.main_code.network.protocol.UuidBinaryCodec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Local Rust backend with a disposable certificate and both UDP listeners enabled. */
@EnabledIfEnvironmentVariable(named = "TVR_WT_PORT", matches = "[0-9]+")
class WebTransportInteropTest {
    @Test void switchTransports(@TempDir Path cache) throws Exception {
        QuicTransportProcess transport = new QuicTransportProcess(cache);
        String quic = "quic://127.0.0.1:" + System.getenv().getOrDefault("TVR_QUIC_PORT", "8767");
        String wt = "https://127.0.0.1:" + System.getenv("TVR_WT_PORT");
        String legacyWt = wt + "/web-map/wt?suite=zstd";
        String version = QuicTransportProcess.NETTY_VERSION;
        Path http3 = cache.resolve("netty-" + version).resolve("netty-codec-http3-" + version + ".jar");
        boolean wtLoaded = false;
        for (String uri : new String[]{quic, wt + "?suite=plain", wt + "/?suite=zstd", wt, legacyWt, quic}) {
            String playerId = uri.equals(quic) ? "quic-player" : "wt-player";
            CompletableFuture<String> open = new CompletableFuture<>();
            CompletableFuture<byte[]> first = new CompletableFuture<>();
            CompletableFuture<Double> movement = new CompletableFuture<>();
            SocketProcess socket = transport.connect(uri, new TransportOptions(false, true, true, "zstd-dict", false, ""),
                    new TransportListener() {
                        public void onOpen(String negotiated) { open.complete(negotiated); }
                        public void onBinaryMessage(byte[] payload) { first.complete(payload); }
                        public void onMovementDatagram(byte[] payload) {
                            try {
                                for (var player : WireEnvelope.parseFrom(payload).getPatch().getPlayers().getUpsertList()) {
                                    if (player.getId().equals(playerId) && player.getData().getX() > 1.5) {
                                        movement.complete(player.getData().getX());
                                    }
                                }
                            } catch (Exception invalid) { movement.completeExceptionally(invalid); }
                        }
                        public void onTextMessage(String text) { fail(text); }
                        public void onTrafficEvent(TransportTrafficEvent event) { }
                        public void onClosed(int code, String reason) { onFailure(new AssertionError(reason)); }
                        public void onFailure(Throwable error) {
                            open.completeExceptionally(error);
                            first.completeExceptionally(error);
                        }
                    });
            try {
                assertFalse(open.get(12, TimeUnit.SECONDS).isEmpty());
                wtLoaded |= uri.startsWith(wt);
                assertEquals(wtLoaded, Files.isRegularFile(http3));
                assertTrue(socket.supportsDatagram(), uri);
                assertFalse(socket.sendDatagram(new byte[65536]));
                var hello = new ProtocolPackets.HandshakePacket();
                hello.networkProtocolVersion = "0.9.2";
                hello.minimumCompatibleNetworkProtocolVersion = "0.6.1";
                hello.submitPlayerId = UuidBinaryCodec.toBytes(UUID.randomUUID());
                hello.roomCode = "wt-interop";
                hello.declaresDownlinkMovementDatagram = hello.declaresUplinkMovementDatagram = true;
                socket.send(new ProtobufMessageCodec().encode(hello));
                var ack = WireEnvelope.parseFrom(first.get(10, TimeUnit.SECONDS)).getHandshakeAck();
                assertTrue(ack.getReady(), ack.toString());
                assertEquals(1, ack.getDownlinkChannelsAcceptedCount());
                assertEquals(1, ack.getUnreliableChannelsAcceptedCount());
                var patch = new ProtocolPackets.PlayersPatchPacket();
                patch.submitPlayerId = hello.submitPlayerId;
                for (int i = 1; i <= 30 && !movement.isDone(); i++) {
                    patch.playersSequence = i;
                    patch.upsert = Map.of(playerId, Map.of("x", i + 0.5, "y", 64, "z", -2,
                            "dimension", "minecraft:overworld", "playerName", playerId));
                    byte[] data = new ProtobufMessageCodec().encode(patch);
                    if (i == 1) socket.send(data);
                    else assertTrue(socket.sendDatagram(data));
                    Thread.sleep(80);
                }
                assertTrue(movement.get(3, TimeUnit.SECONDS) > 1.5);
            } finally {
                socket.close(0, "done");
            }
        }
    }
}
