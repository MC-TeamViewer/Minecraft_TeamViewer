package fun.prof_chen.teamviewer.main_code.network.transport.quic;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Checks cache integrity and read-only reuse for shared game instances. */
class QuicTransportProcessMaterializeTest {
    private static final String JAR_NAME = "teamviewer-quic-core.jar";
    private static final String NETTY_JAR_NAME = "netty-common-4.2.17.Final.jar";

    private static byte[] resourceBytes() throws Exception {
        try (InputStream input = QuicTransportProcessMaterializeTest.class
                .getResourceAsStream("/META-INF/teamviewer/quic/" + JAR_NAME)) {
            if (input == null) {
                throw new AssertionError("test bundle resource missing");
            }
            return input.readAllBytes();
        }
    }

    @Test
    void 首次解包产出与内嵌资源一致(@TempDir Path bundleDirectory) throws Exception {
        Path target = QuicTransportProcess.materialize(JAR_NAME, bundleDirectory, false);
        assertArrayEquals(resourceBytes(), Files.readAllBytes(target));
        assertEquals(bundleDirectory.resolve(JAR_NAME), target);
    }

    @Test
    void 内容一致时复用且不重写(@TempDir Path bundleDirectory) throws Exception {
        Path target = QuicTransportProcess.materialize(JAR_NAME, bundleDirectory, false);
        FileTime stale = FileTime.from(Instant.parse("2020-01-01T00:00:00Z"));
        Files.setLastModifiedTime(target, stale);

        Path again = QuicTransportProcess.materialize(JAR_NAME, bundleDirectory, false);

        assertEquals(target, again);
        assertEquals(stale, Files.getLastModifiedTime(target),
                "内容一致时必须复用缓存文件,而不是覆盖重写(重写会让多实例互踩 Windows 文件锁)");
    }

    @Test
    void 无版本指纹的缓存损坏时重新解包防串版(@TempDir Path bundleDirectory) throws Exception {
        Path target = QuicTransportProcess.materialize(JAR_NAME, bundleDirectory, false);
        Files.write(target, new byte[]{1, 2, 3});

        Path again = QuicTransportProcess.materialize(JAR_NAME, bundleDirectory, false);

        assertArrayEquals(resourceBytes(), Files.readAllBytes(again));
    }

    @Test
    void 有效的Netty缓存只读复用(@TempDir Path bundleDirectory) throws Exception {
        Path target = QuicTransportProcess.materialize(NETTY_JAR_NAME, bundleDirectory, false);
        FileTime baseline = FileTime.from(Instant.parse("2020-01-01T00:00:00Z"));
        Files.setLastModifiedTime(target, baseline);

        assertEquals(target, QuicTransportProcess.materialize(NETTY_JAR_NAME, bundleDirectory, false));
        assertEquals(baseline, Files.getLastModifiedTime(target));
    }

    @Test
    void 内嵌版修复截断及同长度损坏(@TempDir Path bundleDirectory) throws Exception {
        Path target = QuicTransportProcess.materialize(NETTY_JAR_NAME, bundleDirectory, false);
        byte[] valid = Files.readAllBytes(target);

        Files.write(target, new byte[] {9, 9, 9});
        QuicTransportProcess.materialize(NETTY_JAR_NAME, bundleDirectory, false);
        assertArrayEquals(valid, Files.readAllBytes(target));

        byte[] corrupt = valid.clone();
        corrupt[corrupt.length / 2] ^= 1;
        Files.write(target, corrupt);
        QuicTransportProcess.materialize(NETTY_JAR_NAME, bundleDirectory, false);
        assertArrayEquals(valid, Files.readAllBytes(target));
    }
}
