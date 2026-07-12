package dev.summit.api;

import dev.summit.config.Config;
import dev.summit.dto.ApiError;
import dev.summit.extractor.ExtractorService;
import dev.summit.extractor.MediaProxy;
import io.javalin.config.JavalinConfig;
import io.javalin.http.staticfiles.Location;

/**
 * Wires the Javalin server: virtual threads, same-origin static files + SPA catch-all,
 * the six REST endpoints, and uniform JSON error mapping. See AGENTS.md "API contract"
 * and "Server configuration".
 *
 * In Javalin 7 routes must be declared inside {@code config.routes} during creation.
 */
public final class ApiRouter {

    private ApiRouter() {}

    public static void configure(JavalinConfig cfg, Config appConfig, ExtractorService service, MediaProxy mediaProxy) {
        // --- server / runtime ---
        cfg.startup.showJavalinBanner = false;
        cfg.concurrency.useVirtualThreads = true;   // JDK 21; blocking extractor calls park cheaply
        cfg.jetty.host = System.getenv().getOrDefault("SUMMIT_BIND", "0.0.0.0");
        cfg.jetty.port = appConfig.port;

        // --- JSON: omit null fields so discriminated ResultItem stays compact ---
        cfg.jsonMapper(new io.javalin.json.JavalinJackson().updateMapper(m ->
                m.setSerializationInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)));

        // --- same-origin: serve the bundled SPA + its assets from the classpath ---
        cfg.staticFiles.add(sf -> {
            sf.hostedPath = "/";
            sf.directory = "/web";
            sf.location = Location.CLASSPATH;
        });
        // SPA catch-all: any non-/api, non-static path serves index.html so history-API
        // routes like /watch/<id> work on refresh (AGENTS.md Q6/Q11).
        cfg.spaRoot.addFile("/", "/web/index.html", Location.CLASSPATH);

        // --- REST endpoints (versioned) ---
        cfg.routes.get("/api/v1/search", ctx -> {
            String q = ctx.queryParam("q");
            if (q == null || q.isBlank()) throw new ApiException.BadRequest("Missing query parameter 'q'.");
            ctx.json(service.search(q, ctx.queryParam("page")));
        });
        cfg.routes.get("/api/v1/video/{id}", ctx -> ctx.json(service.video(ctx.pathParam("id"))));
        cfg.routes.get("/api/v1/channel/{id}", ctx -> ctx.json(service.channel(ctx.pathParam("id"))));
        cfg.routes.get("/api/v1/channel/{id}/videos", ctx ->
                ctx.json(service.channelVideos(ctx.pathParam("id"), ctx.queryParam("page"))));
        cfg.routes.get("/api/v1/playlist/{id}", ctx -> ctx.json(service.playlist(ctx.pathParam("id"))));
        cfg.routes.get("/api/v1/playlist/{id}/items", ctx ->
                ctx.json(service.playlistItems(ctx.pathParam("id"), ctx.queryParam("page"))));

        // --- media proxy (Q23): one content-aware endpoint relaying YouTube's HLS manifests +
        // segments so hls.js can play 1080p+ without CORS. Gated by SUMMIT_PROXY_ENABLED inside
        // MediaProxy (503 when disabled → frontend falls back to progressive). ---
        cfg.routes.get("/api/v1/proxy/media", ctx -> mediaProxy.handleMedia(ctx));

        // --- uniform JSON error responses ---
        cfg.routes.exception(ApiException.class, (e, ctx) ->
                ctx.status(e.status()).json(e.toBody()));
        cfg.routes.exception(Exception.class, (e, ctx) ->
                ctx.status(500).json(new ApiError("internal", "Internal server error.")));
    }
}
