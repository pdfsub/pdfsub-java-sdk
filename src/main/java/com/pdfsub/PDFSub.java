package com.pdfsub;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Official Java SDK for the PDFSub API.
 *
 * <h2>Quickstart</h2>
 * <pre>{@code
 * PDFSub client = PDFSub.builder()
 *     .apiKey(System.getenv("PDFSUB_API_KEY"))
 *     .build();
 *
 * byte[] pdf = client.convert.pdf(Map.of(
 *     "source", Map.of("url", "https://example.com"),
 *     "format", "A4"
 * ));
 *
 * Files.write(Path.of("out.pdf"), pdf);
 * }</pre>
 *
 * <p>Docs: <a href="https://pdfsub.com/api/docs">https://pdfsub.com/api/docs</a>
 */
public final class PDFSub {
    public static final String VERSION = "0.1.0";
    private static final String DEFAULT_BASE_URL = "https://pdfsub.com/api/v1";

    private final String apiKey;
    private final String baseUrl;
    private final HttpClient http;
    private final int maxRetries;
    private final String userAgent;
    private final ObjectMapper mapper;

    public final Convert convert;
    public final Templates templates;
    public final Jobs jobs;
    public final WebhookSecrets webhookSecrets;

    private PDFSub(Builder b) {
        if (b.apiKey == null || b.apiKey.isEmpty()) {
            throw new PDFSubException("apiKey is required");
        }
        this.apiKey = b.apiKey;
        this.baseUrl = b.baseUrl.replaceAll("/+$", "");
        this.http = b.httpClient != null
                ? b.httpClient
                : HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
        this.maxRetries = b.maxRetries;
        this.userAgent = b.userAgent != null ? b.userAgent : "pdfsub-java-sdk/" + VERSION;
        this.mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        this.convert = new Convert(this);
        this.templates = new Templates(this);
        this.jobs = new Jobs(this);
        this.webhookSecrets = new WebhookSecrets(this);
    }

    public static Builder builder() { return new Builder(); }

    public static final class Builder {
        private String apiKey;
        private String baseUrl = DEFAULT_BASE_URL;
        private int maxRetries = 3;
        private HttpClient httpClient;
        private String userAgent;

        public Builder apiKey(String v) { this.apiKey = v; return this; }
        public Builder baseUrl(String v) { this.baseUrl = v; return this; }
        public Builder maxRetries(int v) { this.maxRetries = v; return this; }
        public Builder httpClient(HttpClient v) { this.httpClient = v; return this; }
        public Builder userAgent(String v) { this.userAgent = v; return this; }
        public PDFSub build() { return new PDFSub(this); }
    }

    /**
     * Constant-time verify a {@code X-PDFSub-Signature} header value against
     * the HMAC-SHA256 of body computed with secret.
     */
    public static boolean verifyWebhook(byte[] body, String signature, String secret) {
        try {
            String presented = signature.startsWith("sha256=") ? signature.substring(7) : signature;
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] computedBytes = mac.doFinal(body);
            String computed = HexFormat.of().formatHex(computedBytes);
            if (presented.length() != computed.length()) return false;
            int diff = 0;
            for (int i = 0; i < presented.length(); i++) {
                diff |= presented.charAt(i) ^ computed.charAt(i);
            }
            return diff == 0;
        } catch (Exception e) {
            return false;
        }
    }

    // -----------------------------------------------------------------------
    // Internal HTTP plumbing
    // -----------------------------------------------------------------------

    record Response(byte[] body, String requestId) {}

    Response request(String method, String path, Object body, boolean binary) {
        URI uri = URI.create(baseUrl + path);
        int attempt = 0;
        while (true) {
            attempt++;
            try {
                HttpRequest.Builder b = HttpRequest.newBuilder(uri)
                        .header("Authorization", "Bearer " + apiKey)
                        .header("User-Agent", userAgent)
                        .header("Accept", binary ? "*/*" : "application/json")
                        .timeout(Duration.ofSeconds(60));
                if ("POST".equals(method)) {
                    b.header("Idempotency-Key", UUID.randomUUID().toString());
                }
                HttpRequest.BodyPublisher publisher;
                if (body != null) {
                    String json = mapper.writeValueAsString(body);
                    publisher = HttpRequest.BodyPublishers.ofString(json);
                    b.header("Content-Type", "application/json");
                } else {
                    publisher = HttpRequest.BodyPublishers.noBody();
                }
                b.method(method, publisher);

                HttpResponse<byte[]> resp = http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
                String requestId = resp.headers().firstValue("x-request-id").orElse(null);

                if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                    return new Response(resp.body(), requestId);
                }

                boolean transientError = resp.statusCode() >= 500 || resp.statusCode() == 429;
                if (transientError && attempt <= maxRetries) {
                    Long retryAfter = resp.headers().firstValueAsLong("retry-after").orElse(0L);
                    Thread.sleep(backoffMillis(attempt, retryAfter));
                    continue;
                }

                JsonNode parsed = null;
                try {
                    parsed = mapper.readTree(resp.body());
                } catch (Exception ignored) {}
                String code = parsed != null && parsed.path("error").path("code").isTextual()
                        ? parsed.path("error").path("code").asText()
                        : "http_" + resp.statusCode();
                String message = parsed != null && parsed.path("error").path("message").isTextual()
                        ? parsed.path("error").path("message").asText()
                        : "PDFSub API returned " + resp.statusCode();
                Integer retryAfter = resp.headers().firstValueAsLong("retry-after").map(Math::toIntExact).orElse(null);
                throw new PDFSubHttpException(message, resp.statusCode(), code, requestId, retryAfter, parsed);
            } catch (PDFSubHttpException e) {
                throw e;
            } catch (IOException | InterruptedException e) {
                if (attempt > maxRetries) {
                    throw new PDFSubException("request failed after " + attempt + " attempts", e);
                }
                try {
                    Thread.sleep(backoffMillis(attempt, 0));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new PDFSubException("interrupted", ie);
                }
            } catch (Exception e) {
                throw new PDFSubException("request failed", e);
            }
        }
    }

    private static long backoffMillis(int attempt, long retryAfterSeconds) {
        if (retryAfterSeconds > 0) return Math.min(retryAfterSeconds * 1000, 30_000);
        long base = Math.min(250L * (1L << (attempt - 1)), 30_000);
        double jitter = (ThreadLocalRandom.current().nextDouble() * 0.5 - 0.25) * base;
        return Math.max(0, (long) (base + jitter));
    }

    JsonNode readJson(byte[] data) {
        try {
            return mapper.readTree(data);
        } catch (IOException e) {
            throw new PDFSubException("failed to parse response", e);
        }
    }

    // -----------------------------------------------------------------------
    // Resources
    // -----------------------------------------------------------------------

    public static final class Convert {
        private final PDFSub c;
        Convert(PDFSub c) { this.c = c; }

        public byte[] pdf(Map<String, Object> params) {
            return c.request("POST", "/convert/pdf", params, true).body();
        }
        public byte[] image(Map<String, Object> params) {
            return c.request("POST", "/convert/image", params, true).body();
        }
        public String text(Map<String, Object> params) {
            return c.readJson(c.request("POST", "/convert/text", params, false).body()).path("text").asText();
        }
        public String markdown(Map<String, Object> params) {
            return c.readJson(c.request("POST", "/convert/markdown", params, false).body()).path("markdown").asText();
        }
    }

    public static final class Templates {
        private final PDFSub c;
        Templates(PDFSub c) { this.c = c; }

        public JsonNode list() {
            return c.readJson(c.request("GET", "/templates", null, false).body()).path("templates");
        }
        public JsonNode create(Map<String, Object> params) {
            return c.readJson(c.request("POST", "/templates", params, false).body());
        }
        public JsonNode get(String id) {
            return c.readJson(c.request("GET", "/templates/" + id, null, false).body());
        }
        public JsonNode update(String id, Map<String, Object> params) {
            return c.readJson(c.request("PUT", "/templates/" + id, params, false).body());
        }
        public void delete(String id) {
            c.request("DELETE", "/templates/" + id, null, false);
        }
    }

    public static final class Jobs {
        private final PDFSub c;
        Jobs(PDFSub c) { this.c = c; }

        public JsonNode get(String id) {
            return c.readJson(c.request("GET", "/jobs/" + id, null, false).body());
        }
        public JsonNode wait(String id, Duration interval, Duration timeout) throws InterruptedException {
            long deadline = System.currentTimeMillis() + timeout.toMillis();
            while (true) {
                JsonNode job = get(id);
                String status = job.path("status").asText("");
                if ("succeeded".equals(status) || "failed".equals(status)) return job;
                if (System.currentTimeMillis() > deadline) {
                    throw new PDFSubException("job " + id + " did not finish before timeout");
                }
                Thread.sleep(interval.toMillis());
            }
        }
    }

    public static final class WebhookSecrets {
        private final PDFSub c;
        WebhookSecrets(PDFSub c) { this.c = c; }

        public JsonNode list() {
            return c.readJson(c.request("GET", "/webhooks/secrets", null, false).body()).path("secrets");
        }
        public JsonNode create(Map<String, Object> params) {
            return c.readJson(c.request("POST", "/webhooks/secrets", params, false).body());
        }
        public void delete(String id) {
            c.request("DELETE", "/webhooks/secrets/" + id, null, false);
        }
    }
}
