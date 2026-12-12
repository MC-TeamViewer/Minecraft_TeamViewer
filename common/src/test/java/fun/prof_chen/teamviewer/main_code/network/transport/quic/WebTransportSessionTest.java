package fun.prof_chen.teamviewer.main_code.network.transport.quic;

import fun.prof_chen.teamviewer.main_code.network.abstraction.TransportOptions;
import fun.prof_chen.teamviewer.main_code.network.transport.SchemeRoutingTransportProcess;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Test;

import java.net.URI;

import static org.junit.jupiter.api.Assertions.*;

class WebTransportSessionTest {
    @Test void serverAddresses() {
        assertEquals("https://relay.test/", SchemeRoutingTransportProcess.normalizeInput("relay.test"));
        assertEquals("https://relay.test:8766/?suite=plain", SchemeRoutingTransportProcess.normalizeInput("relay.test:8766?suite=plain"));
        assertEquals("ws://[::1]:8765/", SchemeRoutingTransportProcess.normalizeInput("ws://[::1]:8765"));
        assertEquals("ws://127.0.0.1:8765/", SchemeRoutingTransportProcess.normalizeInput("ws://127.0.0.1:8765"));
        assertEquals("wss://relay.test/", SchemeRoutingTransportProcess.normalizeInput("wss://relay.test/"));
        assertEquals("wss://host/p?q=%2F", SchemeRoutingTransportProcess.normalizeInput("ws://host/p?q=%2F"));
        assertEquals("quic://host:8767", SchemeRoutingTransportProcess.normalizeInput("quic://host:8767"));
        for (String invalid : new String[]{"quic://host", "wss://host:65536", "https://user@host", "bad host", ""}) {
            assertEquals("", SchemeRoutingTransportProcess.normalizeInput(invalid));
        }
    }

    @Test void legacyPathAndExplicitSuiteArePreserved() {
        var off = new TransportOptions(false, false, false, "zstd", false, "");
        URI explicit = URI.create("https://host/web-map/wt?x=1&suite=zstd-dict");
        assertEquals(explicit, WebTransportSession.withSuite(explicit, off));
        assertEquals("/web-map/wt?x=1&suite=zstd-dict", WebTransportSession.requestTarget(explicit));
        assertEquals("/?suite=plain", WebTransportSession.requestTarget(WebTransportSession.withSuite(URI.create("https://host"), off)));
        assertEquals("/?suite=zstd", WebTransportSession.requestTarget(WebTransportSession.withSuite(URI.create("https://host?suite=zstd"), off)));
        assertEquals("x=1&suite=plain", WebTransportSession.withSuite(URI.create("https://host/path?x=1"), off).getRawQuery());
    }

    @Test void sessionIdHandlesFragmentationAndRejectsOtherSessions() {
        ByteBuf data = Unpooled.buffer();
        try {
            assertFalse(WebTransportSession.consumeSessionId(data.writeByte(0x40)));
            assertEquals(0, data.readerIndex());
            assertTrue(WebTransportSession.consumeSessionId(data.writeByte(0).writeByte(1)));
            assertFalse(WebTransportSession.consumeSessionId(data));
            assertTrue(WebTransportSession.consumeSessionId(data.writeByte(0)));
        } finally {
            data.release();
        }
    }
}
