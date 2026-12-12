package fun.prof_chen.teamviewer.main_code.network.transport;

import fun.prof_chen.teamviewer.main_code.network.abstraction.SocketProcess;
import fun.prof_chen.teamviewer.main_code.network.abstraction.TransportListener;
import fun.prof_chen.teamviewer.main_code.network.abstraction.TransportOptions;
import fun.prof_chen.teamviewer.main_code.network.abstraction.TransportProcess;

import java.net.URI;
import java.util.Locale;

/**
 * {@code quic://} 和 {@code https://} 分别走裸 QUIC 和 WT,ws/wss 走 WebSocket。每次连接尝试
 * 重新判定,配置改 URL 后无需重启即生效;不自动回退——所选门启动失败就是
 * 失败(由 NetworkManager 记录并重连)。
 */
public final class SchemeRoutingTransportProcess implements TransportProcess {
    private static final String QUIC_SCHEME = "quic://";

    private final TransportProcess webSocketProcess;
    private final TransportProcess quicProcess;

    public SchemeRoutingTransportProcess(TransportProcess webSocketProcess, TransportProcess quicProcess) {
        this.webSocketProcess = webSocketProcess;
        this.quicProcess = quicProcess;
    }

    @Override
    public SocketProcess connect(String uri, TransportOptions options, TransportListener listener) {
        if (!valid(uri)) throw new IllegalArgumentException("Invalid TeamViewRelay server URL");
        return process(uri).connect(uri, options, listener);
    }

    @Override
    public long pendingDownloadBytes(String uri) {
        return valid(uri) ? process(uri).pendingDownloadBytes(uri) : 0;
    }

    private TransportProcess process(String uri) {
        return usesQuic(uri) ? quicProcess : webSocketProcess;
    }

    public static boolean usesQuic(String uri) {
        return usesWebTransport(uri) || uri != null && uri.regionMatches(true, 0, QUIC_SCHEME, 0, QUIC_SCHEME.length());
    }

    public static boolean usesWebTransport(String uri) {
        return uri != null && uri.regionMatches(true, 0, "https://", 0, 8);
    }

    public static boolean valid(String value) {
        if (value == null) return false;
        try {
            URI uri = URI.create(value);
            return uri.getHost() != null && uri.getRawUserInfo() == null && uri.getRawFragment() == null
                    && uri.getPort() != 0 && uri.getPort() <= 65535 && !uri.getRawAuthority().endsWith(":")
                    && switch (uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT)) {
                        case "ws", "wss", "https" -> true;
                        case "quic" -> uri.getPort() > 0;
                        default -> false;
                    };
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    /** Apply web defaults only to new input; do not reinterpret saved plaintext WS endpoints. */
    public static String normalizeInput(String input) {
        String value = input.trim();
        if (!value.contains("://")) value = "https://" + value;
        value = value.replaceFirst("(?i)^http://", "https://");
        if (!valid(value)) return "";
        URI uri = URI.create(value);
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        if (scheme.equals("quic")) return value;
        String host = uri.getHost();
        if (scheme.equals("ws") && !host.equalsIgnoreCase("localhost") && !host.equals("127.0.0.1")
                && !host.equals("[::1]")) scheme = "wss";
        String path = uri.getRawPath();
        // Legacy /mc-client and /web-map/* are used only when explicitly configured.
        if (path.isEmpty()) path = "/";
        return scheme + "://" + uri.getRawAuthority() + path + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
    }
}
