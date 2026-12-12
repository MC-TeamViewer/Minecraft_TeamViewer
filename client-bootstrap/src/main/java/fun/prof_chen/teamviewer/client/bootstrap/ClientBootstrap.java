package fun.prof_chen.teamviewer.client.bootstrap;

import fun.prof_chen.teamviewer.main_code.client.ClientApplication;
import fun.prof_chen.teamviewer.main_code.client.sdk.AdapterTck;
import fun.prof_chen.teamviewer.main_code.client.sdk.AdapterTckReport;
import fun.prof_chen.teamviewer.main_code.client.sdk.ClientAdapterBundle;
import fun.prof_chen.teamviewer.main_code.client.sdk.ClientAdapterFactory;
import fun.prof_chen.teamviewer.main_code.config.ui.ConfigUiSessions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;

/** Loader-neutral Java 17 bootstrap shared by Fabric and NeoForge entrypoints. */
public final class ClientBootstrap {
    private static final Logger LOGGER = LoggerFactory.getLogger("team-view-relay");
    private static ClientApplication<?, ?> application;

    private ClientBootstrap() { }

    public static synchronized void start() {
        if (application != null) {
            throw new IllegalStateException("TeamViewRelay client bootstrap already started");
        }
        List<ClientAdapterFactory<?, ?>> factories = new ArrayList<>();
        ServiceLoader.load(ClientAdapterFactory.class)
                .forEach(factory -> factories.add((ClientAdapterFactory<?, ?>) factory));
        if (factories.size() != 1) {
            throw new IllegalStateException("Expected exactly one Minecraft adapter factory, found " + factories.size());
        }
        application = start(factories.get(0));
    }

    private static <W, H> ClientApplication<W, H> start(ClientAdapterFactory<W, H> factory) {
        ClientAdapterBundle<W, H> adapters = factory.create();
        ClientApplication<W, H> started = ClientApplication.start(adapters);
        LOGGER.info("TeamViewRelay adapter {} initialized", adapters.adapterVersion());
        AdapterTckReport report = AdapterTck.inspect(adapters, ConfigUiSessions.create());
        if (!report.passed()) {
            LOGGER.error("Adapter {} failed TCK: {}", adapters.adapterVersion(), report.issues());
            if (Boolean.getBoolean("teamviewer.adapterTck.strict")) {
                throw new IllegalStateException("Adapter TCK failed: " + report.issues());
            }
        } else {
            LOGGER.info("Adapter {} passed TCK", adapters.adapterVersion());
            // CI 真机冒烟(TEAMVIEWER_RUN_TCK=1):TCK 通过即自证完成,以退出码
            // 0 结束客户端发信号,不再落盘报告文件。
            if (System.getenv("TEAMVIEWER_RUN_TCK") != null) {
                LOGGER.info("TEAMVIEWER_RUN_TCK set: TCK passed, exiting client with code 0");
                System.exit(0);
            }
        }
        return started;
    }
}
