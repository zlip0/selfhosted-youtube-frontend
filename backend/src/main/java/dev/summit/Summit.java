package dev.summit;

import dev.summit.api.ApiRouter;
import dev.summit.cache.ResponseCache;
import dev.summit.config.Config;
import dev.summit.extractor.ExtractorService;
import dev.summit.extractor.MediaProxy;
import dev.summit.extractor.SummitDownloader;
import io.javalin.Javalin;

/**
 * Summit entry point. Builds one fat jar (backend + frontend assets) run as a single process
 * under systemd. Configured entirely via environment variables (AGENTS.md "Configuration").
 *
 *   java -Xms512m -Xmx512m -jar summit.jar
 */
public final class Summit {

    public static void main(String[] args) {
        Config config = new Config();

        // Initialise NewPipe Extractor exactly once: our JDK-HttpClient downloader + localization.
        ExtractorService.init(new SummitDownloader(config), config.localization, config.contentCountry);

        ResponseCache cache = new ResponseCache(config);
        ExtractorService service = new ExtractorService(cache);
        MediaProxy mediaProxy = new MediaProxy(config, cache.mediaPlaylist);

        Javalin app = Javalin.create(cfg -> ApiRouter.configure(cfg, config, service, mediaProxy));

        // Graceful shutdown on SIGTERM (systemd stop); Jetty's StatisticsHandler drains in-flight
        // requests. The in-memory cache needs no flush (AGENTS.md Q20).
        Runtime.getRuntime().addShutdownHook(new Thread(app::stop, "summit-shutdown"));

        app.start();
    }
}
