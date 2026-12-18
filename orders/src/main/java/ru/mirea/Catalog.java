package ru.mirea;

import java.util.*;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.*;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.*;

@Component
class Catalog {
    record Item(long id, BigDecimal price, int stock) {}
    private final RestClient http;
    private final Clock clock;
    private int failures;
    private long retryAt;
    private boolean probing;

    @org.springframework.beans.factory.annotation.Autowired
    Catalog(@Value("${SUPPLIER_URL}") String url) {
        this(RestClient.builder().baseUrl(url).requestFactory(factory()).build(),Clock.systemUTC());
    }

    Catalog(RestClient client, Clock clock) {
        this.http = client;
        this.clock = clock;
    }

    private static JdkClientHttpRequestFactory factory() {
        var f = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(650)).build());
        f.setReadTimeout(Duration.ofMillis(1200));
        return f;
    }

    // After three failures only one probe is allowed when the cooldown expires.
    private synchronized void acquire() {
        if (failures < 3) return;
        if (clock.millis() < retryAt || probing) throw unavailable("Supplier circuit open");
        probing = true;
    }

    private synchronized void complete(boolean ok) {
        probing = false;
        if (ok) failures = 0;
        else if (++failures >= 3) retryAt = clock.millis() + 8000;
    }

    Item lookup(long id,String trace) {
        acquire();
        boolean ok = false;
        try {
            for (int attempt = 1; attempt <= 2; attempt++) {
                try {
                    Item item = http.get().uri("/api/suppliers/products/{id}", id)
                            .header("X-Request-ID",trace).retrieve().body(Item.class);
                    if (item == null || item.price() == null || item.id() != id)
                        throw unavailable("Invalid supplier response");
                    ok = true;
                    return item;
                } catch (HttpClientErrorException e) {
                    ok = true;
                    throw new ResponseStatusException(e.getStatusCode(),"Product unavailable");
                } catch (ResourceAccessException | HttpServerErrorException e) {
                    LoggerFactory.getLogger(Catalog.class).warn("rid={} supplier attempt={} failed",trace,attempt);
                    if (attempt == 1) {
                        try { Thread.sleep(150); }
                        catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                } catch (RestClientException e) {
                    throw unavailable("Invalid supplier response");
                }
            }
            throw unavailable("Supplier unreachable");
        } finally { complete(ok); }
    }

    private ResponseStatusException unavailable(String reason) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,reason);
    }
}
