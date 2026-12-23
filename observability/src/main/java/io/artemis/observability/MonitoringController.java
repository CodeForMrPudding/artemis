package io.artemis.observability;

import java.nio.charset.StandardCharsets;

import io.micronaut.context.annotation.Requires;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;

/**
 * The three paths of the monitoring port (UX-002). Each answers on the server's own thread from what is
 * already there. {@code HEAD} gets 405 like every method but {@code GET}.
 */
@Controller
@Requires(beans = Readiness.class)
final class MonitoringController {

    private static final byte[] LIVE = "{\"status\":\"live\"}".getBytes(StandardCharsets.UTF_8);
    private static final MediaType METRICS = MediaType.of("text/plain; version=0.0.4; charset=utf-8");

    private final Readiness readiness;
    private final MetricsPage metrics;

    MonitoringController(Readiness readiness, MetricsPage metrics) {
        this.readiness = readiness;
        this.metrics = metrics;
    }

    @Get(uri = "/health/live", headRoute = false)
    HttpResponse<byte[]> live() {
        return HttpResponse.ok(LIVE).contentType(MediaType.APPLICATION_JSON_TYPE);
    }

    @Get(uri = "/health/ready", headRoute = false)
    HttpResponse<byte[]> ready() {
        Readiness.Answer answer = readiness.answer();
        StringBuilder body = new StringBuilder("{\"status\":");
        if (answer.isReady()) {
            body.append("\"ready\",\"offline_shards\":[");
            String separator = "";
            for (long shard : answer.offlineShards()) {
                body.append(separator).append(shard);
                separator = ",";
            }
            body.append("]}");
        } else {
            body.append("\"not ready\",\"reason\":");
            LogLine.quote(body, answer.reason());
            body.append('}');
        }
        return HttpResponse.<byte[]>status(answer.isReady() ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE)
                .contentType(MediaType.APPLICATION_JSON_TYPE)
                .body(body.toString().getBytes(StandardCharsets.UTF_8));
    }

    @Get(uri = "/metrics", headRoute = false)
    HttpResponse<byte[]> metrics() {
        return HttpResponse.ok(metrics.text()).contentType(METRICS);
    }
}
