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
import java.util.function.Function;
import java.util.function.Predicate;

public final class JevClient {
    private static final long CIRCUIT_OPEN_MS = 15_000L;
    private static final Gson GSON = new Gson();

    private record DecideRequest(String state, String question, List<String> options) {}
    private record DecideResponse(double[] probabilities, double ms) {}
    private record SpeakRequest(String state, String speaker, String message) {}
    private record IntentionRequest(String persona, String state) {}
    private record SpeakResponse(String text) {}
    private record HealthResponse(boolean ok, boolean roleplay) {}
    public record Tool(String name, String description) {}
    public record RoleRequest(String persona, String guidance, String state, String speaker,
                              String message, List<Tool> tools) {
        public RoleRequest { tools = List.copyOf(tools); }
    }
    public record PeerRequest(String persona, String state, String peer, String message, List<Tool> choices) {
        public PeerRequest { choices = List.copyOf(choices); }
    }
    public record RoleResponse(String tool, String text) {}

    private final JevConfig config;
    private final String baseUrl;
    private final HttpClient http;
    private final AtomicInteger inFlight = new AtomicInteger();
    private final AtomicLong decisions = new AtomicLong();
    private final AtomicLong failures = new AtomicLong();
    private final AtomicLong totalMs = new AtomicLong();
    private volatile long openUntilMs;
    private volatile boolean supportsRoleplay;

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
    public boolean roleplay() { return config.enabled() && config.improvise(); }
    public boolean supportsRoleplay() { return supportsRoleplay; }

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
        return post("/v1/decide", new DecideRequest(state == null ? "" : state, question, options), raw -> {
            var result = GSON.fromJson(raw, DecideResponse.class);
            if (result == null || result.probabilities() == null || result.probabilities().length != options.size())
                throw new IllegalStateException("Invalid probability count");
            double total = 0;
            for (double p : result.probabilities()) {
                if (!Double.isFinite(p) || p < 0 || p > 1) throw new IllegalStateException("Invalid probability");
                total += p;
            }
            if (Math.abs(total - 1) > 0.001) throw new IllegalStateException("Invalid distribution");
            return result.probabilities();
        });
    }

    public CompletableFuture<String> speak(String state, String speaker, String message) {
        return post("/v1/speak", new SpeakRequest(state, speaker, message), raw -> {
            var response = GSON.fromJson(raw, SpeakResponse.class);
            return spoken(response.text());
        });
    }

    private static String spoken(String text) {
        if (text == null || text.isBlank() || text.codePointCount(0, text.length()) > 160
                || text.codePoints().anyMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.FORMAT
                || Character.getType(c) == Character.SURROGATE || "<>＜＞{}[]*`§/:：\u2028\u2029".indexOf(c) >= 0))
            throw new IllegalStateException("Expected a single plain line");
        return text.strip();
    }

    /** A tool is a reference to this turn's offers. There is no free-form command or argument channel. */
    public CompletableFuture<RoleResponse> roleplay(RoleRequest request) {
        return post("/v1/roleplay", request, raw -> {
            var response = parseTurn(raw, request.tools(), tool -> request.speaker().isEmpty() && !tool.equals("greet"));
            supportsRoleplay = true;
            return response;
        });
    }

    public CompletableFuture<RoleResponse> peer(PeerRequest request) {
        return post("/v1/peer", request, raw -> parseTurn(raw, request.choices(), "pass"::equals));
    }

    /** A short private wish, never an instruction to run an action. */
    public CompletableFuture<String> intention(String persona, String state) {
        return post("/v1/intention", new IntentionRequest(persona, state), raw -> {
            var json = com.google.gson.JsonParser.parseString(raw).getAsJsonObject();
            if (json.size() != (json.has("ms") ? 2 : 1) || !json.getAsJsonPrimitive("text").isString())
                throw new IllegalStateException("Invalid intention response");
            String line = spoken(json.get("text").getAsString());
            if (!line.matches("(?:I (?:want|need|hope|plan) to |I['’]d like to |我(?:想|希望|打算|需要)).+"))
                throw new IllegalStateException("Expected a first-person intention");
            return line;
        });
    }

    private static RoleResponse parseTurn(String raw, List<Tool> offered, Predicate<String> silent) {
        var json = com.google.gson.JsonParser.parseString(raw).getAsJsonObject();
        if (json.size() != (json.has("ms") ? 3 : 2)
                || !json.getAsJsonPrimitive("tool").isString() || !json.getAsJsonPrimitive("text").isString())
            throw new IllegalStateException("Invalid roleplay response");
        String tool = json.get("tool").getAsString(), line = json.get("text").getAsString();
        if (offered.stream().noneMatch(t -> t.name().equals(tool)))
            throw new IllegalStateException("Unavailable action");
        if (!silent.test(tool)) return new RoleResponse(tool, spoken(line));
        if (!line.isEmpty()) throw new IllegalStateException("Unexpected speech");
        return new RoleResponse(tool, "");
    }

    private <T> CompletableFuture<T> post(String path, Object payload, Function<String, T> parse) {
        if (!available()) return CompletableFuture.failedFuture(new IllegalStateException("offline"));
        int current = inFlight.incrementAndGet();
        if (current > config.maxInFlight()) {
            inFlight.decrementAndGet();
            return CompletableFuture.failedFuture(new IllegalStateException("busy"));
        }
        long startNs = System.nanoTime();
        CompletableFuture<HttpResponse<String>> request;
        try {
            boolean turn = path.equals("/v1/roleplay") || path.equals("/v1/peer") || path.equals("/v1/intention");
            HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofMillis(turn ? 2L * config.timeoutMs() : config.timeoutMs()))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(payload)))
                .build();
            request = http.sendAsync(req, HttpResponse.BodyHandlers.ofString());
        } catch (RuntimeException badConfig) {
            inFlight.decrementAndGet();
            return CompletableFuture.failedFuture(fail(badConfig));
        }
        // HttpClient propagates cancellation through dependent stages before their
        // error handlers run. Detach first so barge-in never trips the town's breaker.
        CompletableFuture<T> result = new CompletableFuture<>();
        request.whenComplete((resp, err) -> {
            inFlight.decrementAndGet();
            if (result.isCancelled()) return;
            if (err != null) {
                result.completeExceptionally(fail(err));
                return;
            }
            try {
                if (resp.statusCode() != 200 || resp.body().length() > 8192)
                    throw new IllegalStateException("Bad response, HTTP " + resp.statusCode());
                T value = parse.apply(resp.body());
                openUntilMs = 0L;
                decisions.incrementAndGet();
                totalMs.addAndGet((System.nanoTime() - startNs) / 1_000_000L);
                result.complete(value);
            } catch (RuntimeException invalid) {
                // A rejected line or a busy slot shouldn't disable decision nodes across the town.
                if (path.equals("/v1/speak") || path.equals("/v1/peer") || path.equals("/v1/intention")
                        || resp.statusCode() == 503
                        || path.equals("/v1/roleplay") && resp.statusCode() != 404) {
                    failures.incrementAndGet();
                    result.completeExceptionally(invalid);
                } else result.completeExceptionally(fail(invalid));
            }
        });
        result.whenComplete((value, error) -> {
            if (result.isCancelled()) request.cancel(true);
        });
        return result;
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
                        supportsRoleplay = ok && health.roleplay();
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
