package fun.prof_chen.teamviewer.main_code.network.transport.quic;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** QUIC bundle 解包的"磁盘读写最小化"语义:
 *  - 文件名钉了 netty 版本的 jar:目标存在即复用(零盘读,换版本必换文件名);
 *  - 唯一无版本指纹的 teamviewer-quic-core.jar:哈希一致才复用,防 mod
 *    升级后 child 拿旧适配核字节码;
 *  - 下载平台:落到目标的必然是校验通过的字节,存在即复用;
 *  - 并发首包竞争:改名失败且目标已存在 = 另一实例刚写完同一份内容,复用。
 *  双实例同版本共享 config 目录时,后启动的实例零写入,不互踩 Windows 文件锁。 */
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
    void 版本钉名的jar存在即复用零盘读(@TempDir Path bundleDirectory) throws Exception {
        // 文件名钉了 netty 版本:换版本必然换文件名,存在即视为正确内容
        // (写入走原子改名,目标永不半截)。这条固化"零盘读"的权衡。
        byte[] garbage = {9, 9, 9};
        Path target = bundleDirectory.resolve(NETTY_JAR_NAME);
        Files.write(target, garbage);

        Path reused = QuicTransportProcess.materialize(NETTY_JAR_NAME, bundleDirectory, false);

        assertEquals(target, reused);
        assertArrayEquals(garbage, Files.readAllBytes(reused));
    }

    @Test
    void 下载平台存在即复用不触发网络(@TempDir Path bundleDirectory) throws Exception {
        // 落到目标的必然是校验通过的字节:存在即复用,不重校验也不下载
        byte[] existing = {7, 7, 7};
        Path target = bundleDirectory.resolve("netty-codec-native-quic-4.2.17.Final-linux-x86_64.jar");
        Files.write(target, existing);

        Path reused = QuicTransportProcess.materialize(
                "netty-codec-native-quic-4.2.17.Final-linux-x86_64.jar", bundleDirectory, true);

        assertEquals(target, reused);
        assertArrayEquals(existing, Files.readAllBytes(reused));
    }
}
