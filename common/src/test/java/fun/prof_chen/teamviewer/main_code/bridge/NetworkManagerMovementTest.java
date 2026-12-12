package fun.prof_chen.teamviewer.main_code.bridge;

import fun.prof_chen.teamviewer.main_code.config.Config;
import fun.prof_chen.teamviewer.main_code.model.RemotePlayerInfo;
import fun.prof_chen.teamviewer.main_code.model.SharedWaypointInfo;
import fun.prof_chen.teamviewer.main_code.network.abstraction.RuntimeGateway;
import fun.prof_chen.teamviewer.main_code.network.abstraction.SocketProcess;
import fun.prof_chen.teamviewer.main_code.network.abstraction.TransportListener;
import fun.prof_chen.teamviewer.main_code.network.proto.HandshakeAck;
import fun.prof_chen.teamviewer.main_code.network.proto.Patch;
import fun.prof_chen.teamviewer.main_code.network.proto.PlayerDelta;
import fun.prof_chen.teamviewer.main_code.network.proto.PlayerPatchScope;
import fun.prof_chen.teamviewer.main_code.network.proto.PlayerReportBundle;
import fun.prof_chen.teamviewer.main_code.network.proto.PlayerUpsert;
import fun.prof_chen.teamviewer.main_code.network.proto.SnapshotFull;
import fun.prof_chen.teamviewer.main_code.network.proto.UnreliableChannel;
import fun.prof_chen.teamviewer.main_code.network.proto.WaypointData;
import fun.prof_chen.teamviewer.main_code.network.proto.WireChannel;
import fun.prof_chen.teamviewer.main_code.network.proto.WireEnvelope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NetworkManagerMovementTest {
    private static final RuntimeGateway RUNTIME = new RuntimeGateway() {
        public String getCurrentDimensionId() { return "minecraft:overworld"; }
        public UUID getLocalPlayerId() { return null; }
        public String getClientProgramVersion() { return "test"; }
        public Path getLogsDirectory() { return Path.of("."); }
    };
    private final Config config = new Config();
    private final Map<UUID, RemotePlayerInfo> players = new HashMap<>();
    private final List<TestSocket> sockets = new ArrayList<>();
    private final NetworkManager network = new NetworkManager(players, RUNTIME, (uri, options, listener) -> {
        TestSocket socket = new TestSocket(listener);
        sockets.add(socket);
        return socket;
    });

    NetworkManagerMovementTest() {
        NetworkManager.setConfigGateway(config);
    }

    @AfterEach
    void disconnect() {
        network.disconnect();
        NetworkManager.setConfigGateway(null);
    }

    @Test
    void lateDatagramsCannotRewindOrRecreatePlayers() {
        network.connect();
        TestSocket socket = sockets.get(0);
        open(network, socket);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();

        movement(socket, first, 20, 20);
        assertFalse(players.containsKey(first));
        reliable(socket, 1, position(first, 1).addUpsert(position(second, 1).getUpsert(0)));
        movement(socket, first, 20, 20);
        movement(socket, second, 20, 30);
        movement(socket, first, 10, 10);
        movement(socket, first, 20, 99);
        reliable(socket, 15, position(first, 15));
        assertEquals(20, players.get(first).position().x());
        assertEquals(30, players.get(second).position().x());

        // A later round can overtake a queued delete. The reliable roster still wins.
        movement(socket, first, 40, 40);
        reliable(socket, 25, PlayerPatchScope.newBuilder().addDelete(first.toString()));
        movement(socket, first, 21, 21);
        assertFalse(players.containsKey(first));
        reliable(socket, 30, position(first, 30));
        movement(socket, first, 21, 21);
        assertEquals(30, players.get(first).position().x());
        movement(socket, first, 40, 40);
        assertEquals(40, players.get(first).position().x());
    }

    @Test
    void uplinkSharesSequenceAcrossDatagramAndReliableRoster() {
        network.connect();
        TestSocket socket = sockets.get(0);
        open(network, socket);
        UUID player = UUID.randomUUID();
        network.sendPlayersUpdate(player, Map.of(player, Map.of("x", 1.0, "y", 64.0,
                "z", 3.0, "dimension", "minecraft:overworld")));
        network.sendPlayersUpdate(player, Map.of(player, Map.of("x", 2.0, "y", 64.0,
                "z", 3.0, "dimension", "minecraft:overworld")));
        network.sendPlayersUpdate(player, Map.of());

        assertEquals(List.of(1L, 3L), socket.reliableReports.stream()
                .map(PlayerReportBundle::getPlayersSequence).toList());
        assertEquals(List.of(2L), socket.datagramReports.stream()
                .map(PlayerReportBundle::getPlayersSequence).toList());
        assertEquals(List.of(player.toString()), socket.reliableReports.get(1).getPlayersPatch().getDeleteList());
    }

    @Test
    void manualConnectCancelsRetryAlreadyQueuedForMainThread() throws Exception {
        network.connectWithReconnectLimit(1, 1_000);
        sockets.get(0).listener.onFailure(new IOException("test"));
        network.pumpMainThreadTasks();

        Thread.sleep(1_100);
        network.connect();
        TestSocket manual = sockets.get(1);
        open(network, manual);
        assertEquals(2, sockets.size());
        assertNull(manual.closeReason);
    }

    @Test
    void fullSnapshotsRemoveOnlyMissingRemoteWaypoints() {
        Map<String, SharedWaypointInfo> visible = new HashMap<>();
        List<String> deleted = new ArrayList<>();
        network.addWaypointUpdateListener(new NetworkManager.WaypointUpdateListener() {
            @Override
            public void onWaypointsReceived(Map<String, SharedWaypointInfo> waypoints) {
                visible.putAll(waypoints);
            }

            @Override
            public void onWaypointsDeleted(List<String> waypointIds) {
                deleted.addAll(waypointIds);
                waypointIds.forEach(visible::remove);
            }
        });
        network.connect();
        TestSocket socket = sockets.get(0);
        open(network, socket);
        WaypointData waypoint = WaypointData.newBuilder().setX(1).setY(64).setZ(3)
                .setDimension("minecraft:overworld").setName("Shared marker").build();
        snapshot(socket, SnapshotFull.newBuilder().putWaypoints("A", waypoint).putWaypoints("B", waypoint));
        assertEquals(Set.of("A", "B"), visible.keySet());
        visible.put("local", visible.get("A"));

        snapshot(socket, SnapshotFull.newBuilder().putWaypoints("A", waypoint.toBuilder().setX(2).build()));
        assertEquals(Set.of("A", "local"), visible.keySet());
        assertEquals(2, visible.get("A").x());
        assertEquals(List.of("B"), deleted);

        snapshot(socket, SnapshotFull.newBuilder());
        assertEquals(Set.of("local"), visible.keySet());
        assertEquals(List.of("B", "A"), deleted);
    }

    @Test
    void manualReconnectCancelsQuicInitializationAndClosesLateSocket() throws Exception {
        CountDownLatch oldStarted = new CountDownLatch(1);
        CountDownLatch oldInterrupted = new CountDownLatch(1);
        CompletableFuture<Void> releaseOld = new CompletableFuture<>();
        CompletableFuture<TestSocket> oldSocket = new CompletableFuture<>();
        CompletableFuture<TestSocket> newSocket = new CompletableFuture<>();
        NetworkManager quic = new NetworkManager(new HashMap<>(), RUNTIME, (uri, options, listener) -> {
            TestSocket socket = new TestSocket(listener);
            if (uri.equals("quic://old.example:443")) {
                oldSocket.complete(socket);
                oldStarted.countDown();
                try {
                    releaseOld.get();
                } catch (InterruptedException cancelled) {
                    oldInterrupted.countDown();
                    // Model a transport call which still takes time to unwind after cancellation.
                    releaseOld.join();
                } catch (java.util.concurrent.ExecutionException error) {
                    throw new AssertionError(error);
                }
            } else {
                newSocket.complete(socket);
            }
            return socket;
        });
        try {
            config.setServerURL("quic://old.example:443");
            quic.connect();
            assertTrue(oldStarted.await(5, TimeUnit.SECONDS));
            quic.disconnect();
            assertTrue(oldInterrupted.await(5, TimeUnit.SECONDS));

            config.setServerURL("quic://new.example:443");
            quic.connect();
            TestSocket replacement = newSocket.get(5, TimeUnit.SECONDS);
            TestSocket superseded = oldSocket.get(5, TimeUnit.SECONDS);
            releaseOld.complete(null);
            assertTrue(superseded.closed.await(5, TimeUnit.SECONDS));
            assertEquals("superseded", superseded.closeReason);

            open(quic, replacement);
            superseded.listener.onFailure(new IOException("stale failure"));
            quic.pumpMainThreadTasks();
            assertTrue(quic.isConnected());
            assertNull(replacement.closeReason);
        } finally {
            releaseOld.complete(null);
            quic.disconnect();
        }
    }

    private void snapshot(TestSocket socket, SnapshotFull.Builder snapshot) {
        socket.listener.onBinaryMessage(WireEnvelope.newBuilder().setChannel(WireChannel.WIRE_CHANNEL_WEB_MAP)
                .setSnapshotFull(snapshot).build().toByteArray());
        network.pumpMainThreadTasks();
    }

    private static void open(NetworkManager network, TestSocket socket) {
        socket.listener.onOpen("");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        do {
            network.pumpMainThreadTasks();
            if (network.getConnectionStage() == NetworkManager.ConnectionStage.CONNECTED_HANDSHAKING) {
                break;
            }
            java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
        } while (System.nanoTime() < deadline);
        assertEquals(NetworkManager.ConnectionStage.CONNECTED_HANDSHAKING, network.getConnectionStage());
        socket.listener.onBinaryMessage(WireEnvelope.newBuilder().setHandshakeAck(
                HandshakeAck.newBuilder().setReady(true).setNetworkProtocolVersion("0.9.0")
                        .addUnreliableChannelsAccepted(UnreliableChannel.UNRELIABLE_CHANNEL_MOVEMENT)
                        .addDownlinkChannelsAccepted(UnreliableChannel.UNRELIABLE_CHANNEL_MOVEMENT))
                .build().toByteArray());
        network.pumpMainThreadTasks();
        assertTrue(network.isConnected());
    }

    private void movement(TestSocket socket, UUID id, double time, double x) {
        socket.listener.onMovementDatagram(patch(time, position(id, x)));
        network.pumpMainThreadTasks();
    }

    private void reliable(TestSocket socket, double time, PlayerPatchScope.Builder scope) {
        socket.listener.onBinaryMessage(patch(time, scope));
        network.pumpMainThreadTasks();
    }

    private static PlayerPatchScope.Builder position(UUID id, double x) {
        return PlayerPatchScope.newBuilder().addUpsert(PlayerUpsert.newBuilder().setId(id.toString())
                .setData(PlayerDelta.newBuilder().setX(x).setY(64).setZ(3).setDimension("minecraft:overworld")));
    }

    private static byte[] patch(double time, PlayerPatchScope.Builder scope) {
        return WireEnvelope.newBuilder().setChannel(WireChannel.WIRE_CHANNEL_WEB_MAP)
                .setPatch(Patch.newBuilder().setPlayers(scope).setServerTime(time)).build().toByteArray();
    }

    private static final class TestSocket implements SocketProcess {
        private final TransportListener listener;
        private final List<PlayerReportBundle> reliableReports = new ArrayList<>();
        private final List<PlayerReportBundle> datagramReports = new ArrayList<>();
        private final CountDownLatch closed = new CountDownLatch(1);
        private String closeReason;

        private TestSocket(TransportListener listener) {
            this.listener = listener;
        }

        public void send(byte[] payload) { recordReport(payload, reliableReports); }
        public boolean sendDatagram(byte[] payload) {
            recordReport(payload, datagramReports);
            return true;
        }
        public boolean supportsDatagram() { return true; }
        public void close(int statusCode, String reason) {
            closeReason = reason;
            closed.countDown();
        }

        private static void recordReport(byte[] payload, List<PlayerReportBundle> reports) {
            try {
                WireEnvelope frame = WireEnvelope.parseFrom(payload);
                if (frame.hasPlayerReportBundle() && frame.getPlayerReportBundle().hasPlayersPatch()) {
                    reports.add(frame.getPlayerReportBundle());
                }
            } catch (com.google.protobuf.InvalidProtocolBufferException error) {
                throw new AssertionError(error);
            }
        }
    }
}
