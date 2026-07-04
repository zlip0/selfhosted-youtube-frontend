package dev.summit.extractor;

import dev.summit.config.Config;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * NewPipe {@link Downloader} backed by the JDK's built-in {@link HttpClient} (zero extra deps —
 * see AGENTS.md Q8). The single most impactful anti-blocking lever is the User-Agent, which is
 * overridable via {@code SUMMIT_USER_AGENT}. A 429 from YouTube is surfaced as a
 * {@link ReCaptchaException} so the extractor's (and our) rate-limit path engages.
 *
 * This downloader does NOT proxy media: video/thumbnail bytes flow directly from YouTube's CDN
 * to the browser (AGENTS.md Q1/Q13). Only metadata HTML/JSON is fetched here.
 */
public final class SummitDownloader extends Downloader {

    private final HttpClient client;
    private final String userAgent;
    private final int timeoutMs;

    public SummitDownloader(Config config) {
        this.userAgent = config.userAgent;
        this.timeoutMs = config.requestTimeoutMs;
        this.client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    @Override
    public Response execute(Request request) throws IOException, ReCaptchaException {
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder()
                    .uri(URI.create(request.url()))
                    .timeout(Duration.ofMillis(timeoutMs));

            boolean hasUserAgent = false;
            for (var entry : request.headers().entrySet()) {
                String name = entry.getKey();
                if (name == null) continue;
                if (name.equalsIgnoreCase("User-Agent")) hasUserAgent = true;
                for (String value : entry.getValue()) {
                    if (value != null) b.header(name, value);
                }
            }
            if (!hasUserAgent) b.header("User-Agent", userAgent);

            String method = request.httpMethod() == null ? "GET" : request.httpMethod().toUpperCase();
            byte[] body = request.dataToSend();
            switch (method) {
                case "POST" ->
                        b.POST(HttpRequest.BodyPublishers.ofByteArray(body == null ? new byte[0] : body));
                case "HEAD" -> b.method("HEAD", HttpRequest.BodyPublishers.noBody());
                case "PUT", "PATCH", "DELETE" ->
                        b.method(method, HttpRequest.BodyPublishers.ofByteArray(body == null ? new byte[0] : body));
                default -> b.GET();
            }

            HttpResponse<String> resp = client.send(b.build(), HttpResponse.BodyHandlers.ofString());
            int code = resp.statusCode();

            if (code == 429) {
                throw new ReCaptchaException("YouTube returned 429 (rate limit / captcha required)", request.url());
            }

            Map<String, List<String>> headers = new LinkedHashMap<>();
            resp.headers().map().forEach(headers::put);
            return new Response(code, "", headers, resp.body(), resp.uri().toString());

        } catch (ReCaptchaException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("HTTP request interrupted", e);
        }
    }
}
