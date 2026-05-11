# PDFSub Java SDK

[![Maven Central](https://img.shields.io/maven-central/v/com.pdfsub/pdfsub-java.svg)](https://central.sonatype.com/artifact/com.pdfsub/pdfsub-java)
[![License: Apache-2.0](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)

Official Java SDK for the [PDFSub API](https://pdfsub.com/api). Built on `java.net.http.HttpClient` (no Apache HTTP / OkHttp dependency).

## Install

Maven:

```xml
<dependency>
  <groupId>com.pdfsub</groupId>
  <artifactId>pdfsub-java</artifactId>
  <version>0.1.0</version>
</dependency>
```

Gradle:

```kotlin
implementation("com.pdfsub:pdfsub-java:0.1.0")
```

Requires Java 17+.

## Quickstart

```java
import com.pdfsub.PDFSub;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

PDFSub client = PDFSub.builder()
    .apiKey(System.getenv("PDFSUB_API_KEY"))
    .build();

byte[] pdf = client.convert.pdf(Map.of(
    "source", Map.of("url", "https://example.com"),
    "format", "A4"
));

Files.write(Path.of("example.pdf"), pdf);
```

## Endpoints

```java
byte[] pdf  = client.convert.pdf(Map.of("source", Map.of("url", "...")));
byte[] png  = client.convert.image(Map.of("source", Map.of("url", "..."), "target_format", "png"));
String text = client.convert.text(Map.of("source", Map.of("url", "...")));
String md   = client.convert.markdown(Map.of("source", Map.of("url", "...")));

// Templates
JsonNode tpl = client.templates.create(Map.of(
    "name", "Invoice",
    "body", "<h1>Invoice for {{ customer.name }}</h1>..."
));

// Async jobs
JsonNode job = client.jobs.wait(jobId, Duration.ofSeconds(2), Duration.ofMinutes(10));
```

## Webhook signature verification

```java
if (!PDFSub.verifyWebhook(rawBody, request.getHeader("X-PDFSub-Signature"), secret)) {
    response.setStatus(401);
    return;
}
// ... handle verified payload
```

## Configuration

```java
PDFSub client = PDFSub.builder()
    .apiKey("...")
    .baseUrl("https://pdfsub.com/api/v1")
    .maxRetries(3)
    .httpClient(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build())
    .build();
```

## Errors

```java
try {
    client.convert.pdf(Map.of("source", Map.of("url", "...")));
} catch (PDFSubHttpException e) {
    System.err.println(e.code() + " " + e.status() + " " + e.requestId() + " " + e.getMessage());
}
```

## Docs

- API reference: <https://pdfsub.com/api/docs>
- This SDK's reference page: <https://pdfsub.com/api/docs/sdks/java>
- Pricing: <https://pdfsub.com/pricing#api>

## License

Apache-2.0
