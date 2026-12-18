package ru.mirea;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.reactive.server.WebTestClient;
import static org.springframework.http.MediaType.*;

class GatewayTest {
    @Test void orderAndEvents() throws Exception {
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        var base="http://127.0.0.1:"+server.getAddress().getPort();
        server.createContext("/api/orders",ex->{
            var data=ex.getRequestBody().readAllBytes();
            ex.getResponseHeaders().set("Content-Type","application/json");
            ex.sendResponseHeaders("test-1".equals(ex.getRequestHeaders().getFirst("X-Request-ID"))?201:400,data.length);
            ex.getResponseBody().write(data);
            ex.close();
        });
        server.createContext("/api/deliveries/1/events",ex->{
            byte[] data="data:DELIVERY_CREATED\n\ndata:DELIVERED\n\n".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type","text/event-stream");
            ex.sendResponseHeaders(200,0);
            ex.getResponseBody().write(data);
            ex.close();
        });
        server.start();
        var client=WebTestClient.bindToController(new Gateway(base,base,base)).build();
        try {
            client.post().uri("/api/orders").header("X-Request-ID","test-1").contentType(APPLICATION_JSON)
                    .bodyValue("{\"quantity\":2}").exchange().expectStatus().isCreated()
                    .expectHeader().valueEquals("X-Request-ID","test-1")
                    .expectBody().jsonPath("$.quantity").isEqualTo(2);
            client.get().uri("/api/deliveries/1/events").accept(TEXT_EVENT_STREAM).exchange()
                    .expectStatus().isOk().expectHeader().exists("X-Request-ID")
                    .expectBodyList(String.class).contains("DELIVERY_CREATED","DELIVERED");
            client.get().uri("/api/other").exchange().expectStatus().isNotFound();
        } finally {server.stop(0);}
        client.get().uri("/api/suppliers/products/1").exchange().expectStatus().isEqualTo(503);
    }
}
