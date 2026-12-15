package dev.minenorns.jev;

import com.google.gson.Gson;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public final class JevClient {
    private static final long CIRCUIT_OPEN_MS = 15_000L;
    private static final Gson GSON = new Gson();

    private record DecideRequest(String state, String question, List<String> options) {}
    private record DecideResponse(double[] probabilities, double ms) {}
    private record HealthResponse(boolean ok) {}

    private final JevConfig config;
    private final String baseUrl;
    private final HttpClient http;
    private final AtomicInteger inFlight = new AtomicInteger();
    private final AtomicLong decisions = new AtomicLong();
    private final AtomicLong failures = new AtomicLong();
    private final AtomicLong totalMs = new AtomicLong();
    private volatile long openUntilMs;

    public JevClient(JevConfig config) {
        this.config = config == null ? JevConfig.DEFAULT : config;
        String u = this.config.url().strip();
        this.baseUrl = u.endsWith("/") ? u.substring(0, u.length() - 1) : u;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(1))
                .build();
    }

    public JevConfig config() { return config; }
    public long decisions() { return decisions.get(); }
    public long failures() { return failures.get(); }

    public double avgMs() {
        long count = decisions.get();
        return count == 0 ? 0.0 : (double) totalMs.get() / count;
    }

    public boolean available() {
        return config.enabled() && System.currentTimeMillis() >= openUntilMs;
    }

    public String status() {
        if (!config.enabled()) return "disabled";
        String state = available() ? "online" : "circuit-open";
        return String.format("%s (%s, decisions=%d, failures=%d, avg=%.1fms)",
                state, baseUrl, decisions(), failures(), avgMs());
    }

    public CompletableFuture<double[]> decide(String state, String question, List<String> options) {
        if (!config.enabled()) {
            return CompletableFuture.failedFuture(new IllegalStateException("disabled"));
        }
        int current = inFlight.incrementAndGet();
        if (current > config.maxInFlight()) {
            inFlight.decrementAndGet();
            return CompletableFuture.failedFuture(new IllegalStateException("busy"));
        }
        long startNs = System.nanoTime();
        String body = GSON.toJson(new DecideRequest(state == null ? "" : state, question, options));
        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + "/v1/decide"))
                .timeout(Duration.ofMillis(config.timeoutMs()))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();

        return http.sendAsync(req, HttpResponse.BodyHandlers.ofString())
                .handle((resp, err) -> {
                    inFlight.decrementAndGet();
                    if (err != null) throw fail(err);
                    if (resp.statusCode() != 200) {
                        throw fail(new IllegalStateException("HTTP " + resp.statusCode()));
                    }
                    DecideResponse parsed;
                    try {
                        parsed = GSON.fromJson(resp.body(), DecideResponse.class);
                    } catch (RuntimeException ex) {
                        throw fail(ex);
                    }
                    if (parsed == null || parsed.probabilities() == null
                            || parsed.probabilities().length != options.size()) {
                        throw fail(new IllegalStateException("Invalid probabilities length"));
                    }
                    openUntilMs = 0L;
                    decisions.incrementAndGet();
                    long elapsed = parsed.ms() > 0
                            ? Math.round(parsed.ms())
                            : Math.max(0L, (System.nanoTime() - startNs) / 1_000_000L);
                    totalMs.addAndGet(elapsed);
                    return parsed.probabilities();
                });
    }

    public CompletableFuture<Boolean> ping() {
        if (!config.enabled()) return CompletableFuture.completedFuture(false);
        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + "/health"))
                .timeout(Duration.ofMillis(config.timeoutMs()))
                .GET()
                .build();
        return http.sendAsync(req, HttpResponse.BodyHandlers.ofString())
                .handle((resp, err) -> {
                    if (err != null || resp.statusCode() != 200) return false;
                    try {
                        HealthResponse health = GSON.fromJson(resp.body(), HealthResponse.class);
                        boolean ok = health != null && health.ok();
                        if (ok) openUntilMs = 0L;
                        return ok;
                    } catch (RuntimeException ex) {
                        return false;
                    }
                });
    }

    private RuntimeException fail(Throwable cause) {
        failures.incrementAndGet();
        openUntilMs = System.currentTimeMillis() + CIRCUIT_OPEN_MS;
        return cause instanceof RuntimeException rt ? rt : new RuntimeException(cause);
    }
}
