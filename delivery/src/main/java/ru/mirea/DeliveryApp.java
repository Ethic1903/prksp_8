package ru.mirea;

import java.util.*;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.annotation.Queue;
import org.springframework.amqp.core.Message;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.*;
import reactor.core.scheduler.Schedulers;

@SpringBootApplication
@RestController
@RequestMapping("/api/deliveries")
public class DeliveryApp {
    public static void main(String[] args) { SpringApplication.run(DeliveryApp.class,args); }

    private final Tracking tracking;
    private final ObjectMapper mapper;
    record Created(long orderId, String address) {}

    DeliveryApp(Tracking tracking, ObjectMapper mapper) {
        this.tracking=tracking;
        this.mapper=mapper;
    }

    @RabbitListener(queuesToDeclare=@Queue(value="order.created",durable="true"))
    public void receive(Message msg) throws java.io.IOException {
        Created order = mapper.readValue(msg.getBody(),Created.class);
        String trace = msg.getMessageProperties().getHeader("X-Request-ID");
        boolean fresh = tracking.accept(order.orderId(),order.address());
        LoggerFactory.getLogger(DeliveryApp.class).info("rid={} RabbitMQ consumed OrderCreated order={} created={}",
            trace,order.orderId(),fresh);
    }

    @GetMapping("/{id}")
    Mono<Tracking.Delivery> get(@PathVariable long id,@RequestHeader("X-Request-ID") String trace) {
        LoggerFactory.getLogger(DeliveryApp.class).info("rid={} delivery for order={}",trace,id);
        return Mono.fromCallable(()->tracking.get(id)).subscribeOn(Schedulers.boundedElastic());
    }

    @PutMapping("/{id}/status/{status}")
    Mono<Tracking.Delivery> update(@PathVariable long id,@PathVariable String status,
                                  @RequestHeader("X-Request-ID") String trace) {
        LoggerFactory.getLogger(DeliveryApp.class).info("rid={} order={} next={}",trace,id,status);
        return Mono.fromCallable(()->tracking.change(id,status)).subscribeOn(Schedulers.boundedElastic());
    }

    @GetMapping(value="/{id}/events",produces=MediaType.TEXT_EVENT_STREAM_VALUE)
    Flux<ServerSentEvent<String>> stream(@PathVariable long id,
            @RequestHeader(name="Last-Event-ID",defaultValue="0") long last) {
        return Flux.defer(() -> {
            var cursor = new AtomicLong(last);
            return Mono.fromCallable(() -> tracking.history(id,cursor.get()))
                    .subscribeOn(Schedulers.boundedElastic())
                    .flatMapMany(Flux::fromIterable)
                    .doOnNext(event->cursor.set(event.seq()))
                    .repeatWhen(done->done.delayElements(Duration.ofMillis(350)))
                    .take(Duration.ofMinutes(2))
                    .takeUntil(event->event.status().equals("DELIVERED"))
                    .map(event->ServerSentEvent.builder(event.status()).id(""+event.seq()).event("status").build());
        });
    }
}
