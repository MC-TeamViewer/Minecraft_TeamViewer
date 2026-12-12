package fun.prof_chen.teamviewer.main_code.network.transport.quic;

import fun.prof_chen.teamviewer.main_code.network.abstraction.TransportOptions;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.socket.ChannelInputShutdownEvent;
import io.netty.handler.codec.ByteToMessageDecoder;
import io.netty.handler.codec.http3.DefaultHttp3HeadersFrame;
import io.netty.handler.codec.http3.DefaultHttp3SettingsFrame;
import io.netty.handler.codec.http3.Http3;
import io.netty.handler.codec.http3.Http3ClientConnectionHandler;
import io.netty.handler.codec.http3.Http3HeadersFrame;
import io.netty.handler.codec.http3.Http3Settings;
import io.netty.handler.codec.http3.Http3SettingsFrame;
import io.netty.handler.codec.quic.QuicChannel;
import io.netty.handler.codec.quic.QuicStreamChannel;
import io.netty.handler.codec.quic.QuicStreamType;

import java.net.URI;
import java.util.List;

/** One CONNECT per connection, using the WebTransport dialect of wtransport 0.7.2. */
final class WebTransportSession {
    private static final long ENABLE_WT = 0x2b603742L;
    private static final long MAX_SESSIONS = 0xc671706aL;
    private static final int WT_UNI = 0x54;
    private static final int WT_BIDI = 0x41;
    private final QuicTransportCore.QuicSession session;
    private final URI uri;
    final String suite;
    private boolean accepted;

    WebTransportSession(QuicTransportCore.QuicSession session, URI uri, TransportOptions options) {
        this.session = session;
        this.uri = withSuite(uri, options);
        this.suite = suite(this.uri.getRawQuery());
    }

    static URI withSuite(URI uri, TransportOptions options) {
        String query = uri.getRawQuery();
        if (query != null && suite(query) != null) return uri;
        String selected = options.enableCompression() ? TransportOptions.normalizeSuite(options.compressionSuite())
                : TransportOptions.SUITE_PLAIN;
        return URI.create(uri.toASCIIString() + (query == null ? "?" : "&") + "suite=" + selected);
    }

    private static String suite(String query) {
        for (String pair : query.split("&")) {
            if (pair.regionMatches(true, 0, "suite=", 0, 6)) {
                return TransportOptions.normalizeSuite(pair.substring(6));
            }
        }
        return null;
    }

    ChannelHandler handler() {
        Http3Settings.NonStandardHttp3SettingsValidator wt = (id, value) -> id == ENABLE_WT || id == MAX_SESSIONS;
        Http3Settings local = new Http3Settings(wt).enableConnectProtocol(true).enableH3Datagram(true);
        local.put(ENABLE_WT, 1L);
        local.put(MAX_SESSIONS, 1L);
        return new Http3ClientConnectionHandler(new SimpleChannelInboundHandler<Http3SettingsFrame>() {
            @Override
            protected void channelRead0(ChannelHandlerContext ctx, Http3SettingsFrame frame) {
                Http3Settings peer = frame.settings();
                if (!Boolean.TRUE.equals(peer.connectProtocolEnabled()) || !Boolean.TRUE.equals(peer.h3DatagramEnabled())
                        || !Long.valueOf(1).equals(peer.get(ENABLE_WT)) || peer.getOrDefault(MAX_SESSIONS, 0L) < 1) {
                    session.fail("HTTP/3 endpoint lacks required WebTransport SETTINGS; check UDP port", null);
                    return;
                }
                connect((QuicChannel) ctx.channel().parent());
            }
        }, null, type -> type == WT_UNI ? new IncomingStream() : new SimpleChannelInboundHandler<ByteBuf>() {
            @Override protected void channelRead0(ChannelHandlerContext ctx, ByteBuf msg) { /* unknown H3 stream */ }
        }, new DefaultHttp3SettingsFrame(local), true, wt);
    }

    private void connect(QuicChannel channel) {
        Http3.newRequestStream(channel, new SimpleChannelInboundHandler<Http3HeadersFrame>() {
            @Override
            protected void channelRead0(ChannelHandlerContext ctx, Http3HeadersFrame frame) {
                String status = String.valueOf(frame.headers().status());
                if (accepted || status.startsWith("1")) return;
                if (!status.matches("2[0-9]{2}")) {
                    session.fail("WebTransport CONNECT rejected: HTTP " + status
                            + ("404".equals(status) ? " (check server path)" : ""), null);
                    return;
                }
                accepted = true;
                session.openUplink();
            }

            @Override public void userEventTriggered(ChannelHandlerContext ctx, Object event) {
                if (event == ChannelInputShutdownEvent.INSTANCE) ctx.close();
                else ctx.fireUserEventTriggered(event);
            }

            @Override public void channelInactive(ChannelHandlerContext ctx) {
                session.fail("WebTransport CONNECT closed", null);
            }

            @Override public void exceptionCaught(ChannelHandlerContext ctx, Throwable error) {
                session.fail("WebTransport CONNECT failed", error);
            }
        }).addListener(result -> {
            if (!result.isSuccess()) {
                session.fail("Cannot open WebTransport CONNECT stream", result.cause());
                return;
            }
            QuicStreamChannel stream = (QuicStreamChannel) result.getNow();
            // The first client bidi stream is our sole session: ID and quarter ID are both zero.
            if (stream.streamId() != 0) {
                session.fail("Unexpected WebTransport session ID", null);
                return;
            }
            Http3HeadersFrame request = new DefaultHttp3HeadersFrame();
            request.headers().method("CONNECT").protocol("webtransport").scheme("https")
                    .authority(uri.getRawAuthority()).path(requestTarget(uri));
            stream.writeAndFlush(request).addListener(write -> {
                if (!write.isSuccess()) session.fail("Cannot send WebTransport CONNECT", write.cause());
            });
        });
    }

    static String requestTarget(URI uri) {
        String path = uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        return path + "?" + uri.getRawQuery();
    }

    static void prefix(QuicStreamChannel stream) {
        int type = stream.type() == QuicStreamType.BIDIRECTIONAL ? WT_BIDI : WT_UNI;
        stream.write(stream.alloc().buffer(3).writeShort(0x4000 | type).writeByte(0));
    }

    // QUIC varints may encode zero using more than one byte. Do not consume partial IDs.
    static boolean consumeSessionId(ByteBuf in) {
        if (!in.isReadable()) return false;
        int first = in.getUnsignedByte(in.readerIndex());
        int length = 1 << (first >>> 6);
        if (in.readableBytes() < length) return false;
        int id = in.readByte() & 63;
        for (int i = 1; i < length; i++) id |= in.readByte();
        return id == 0;
    }

    private final class IncomingStream extends ByteToMessageDecoder {
        @Override protected void decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
            int start = in.readerIndex();
            if (!accepted || !consumeSessionId(in)) {
                if (!accepted || start != in.readerIndex()) {
                    in.skipBytes(in.readableBytes());
                    ctx.close();
                }
                return;
            }
            session.dispatchAcceptedStream(ctx);
            ctx.pipeline().remove(this);
        }
    }
}
