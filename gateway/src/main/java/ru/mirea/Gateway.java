package ru.mirea;

import java.util.*;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.server.reactive.*;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@SpringBootApplication
@RestController
public class Gateway {
    public static void main(String[] args) {SpringApplication.run(Gateway.class,args);}
    private final Map<String,WebClient> targets;

    Gateway(@Value("${SUPPLIER_URL}") String supplier, @Value("${ORDERS_URL}") String orders,
            @Value("${DELIVERY_URL}") String delivery) {
        targets=Map.of("suppliers",WebClient.create(supplier),"orders",WebClient.create(orders),
                       "deliveries",WebClient.create(delivery));
    }

    @RequestMapping("/api/{service}/**")
    Mono<Void> route(@PathVariable String service, ServerHttpRequest in, ServerHttpResponse out) {
        String id = in.getHeaders().getFirst("X-Request-ID");
        final String trace = id!=null && id.matches("[a-zA-Z0-9_-]{1,64}") ? id : UUID.randomUUID().toString();
        out.getHeaders().set("X-Request-ID",trace);
        WebClient dest=targets.get(service);
        if(dest==null) {
            out.setStatusCode(HttpStatus.NOT_FOUND);
            return out.setComplete();
        }
        String path=in.getURI().getRawPath();
        LoggerFactory.getLogger(Gateway.class).info("rid={} {} {}",trace,in.getMethod(),path);
        var request=dest.method(in.getMethod()).uri(b->b.path(in.getURI().getPath())
                        .queryParams(in.getQueryParams()).build())
                .header("X-Request-ID",trace);
        for(String h: List.of("Content-Type","Accept","Last-Event-ID")){
            String value=in.getHeaders().getFirst(h);
            if(value!=null) request.header(h,value);
        }
        boolean stream=path.endsWith("/events");
        return request.body(BodyInserters.fromDataBuffers(in.getBody()))
                .exchangeToMono(response->{
                    out.setStatusCode(response.statusCode());
                    response.headers().contentType().ifPresent(out.getHeaders()::setContentType);
                    var buffers=response.bodyToFlux(org.springframework.core.io.buffer.DataBuffer.class);
                    return stream ? out.writeAndFlushWith(buffers.map(Mono::just)) : out.writeWith(buffers);
                }).timeout(Duration.ofSeconds(stream?130:8))
                .onErrorResume(e->{
                    if(out.isCommitted()) return Mono.error(e);
                    out.setStatusCode(HttpStatus.SERVICE_UNAVAILABLE);
                    out.getHeaders().setContentType(MediaType.APPLICATION_JSON);
                    return out.writeWith(Mono.just(out.bufferFactory().wrap(
                        "{\"error\":\"Service unavailable\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8))));
                });
    }
}
