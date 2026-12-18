package ru.mirea;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class Publisher {
    private static final String QUEUE = "order.created";
    private final JdbcTemplate db;
    private final RabbitTemplate rabbit;
    private final ObjectMapper json;

    @Bean static Queue queue() { return new Queue(QUEUE,true); }

    Publisher(JdbcTemplate db, RabbitTemplate rabbit, ObjectMapper json) {
        this.db = db;
        this.rabbit = rabbit;
        this.json = json;
    }

    @Scheduled(fixedDelay = 800)
    void send() {
        var batch = db.queryForList("""
            SELECT o.id,o.address,b.request_id FROM outbox b JOIN orders o ON b.order_id=o.id
            WHERE b.sent=false ORDER BY o.id LIMIT 20
            """);
        for (var row: batch) {
            Object id = row.get("id"), trace = row.get("request_id");
            try {
                var confirm = new CorrelationData();
                String payload = json.writeValueAsString(Map.of("orderId",id,"address",row.get("address")));
                rabbit.convertAndSend("", QUEUE, payload, message -> {
                    message.getMessageProperties().setHeader("X-Request-ID",trace);
                    message.getMessageProperties().setMessageId("order-"+id);
                    return message;
                },confirm);
                if (!confirm.getFuture().get(4,TimeUnit.SECONDS).isAck() || confirm.getReturned()!=null)
                    throw new IllegalStateException("No routing confirmation");
                db.update("UPDATE outbox SET sent=true WHERE order_id=?",id);
                LoggerFactory.getLogger(Publisher.class).info("rid={} RabbitMQ published OrderCreated order={}",trace,id);
            } catch (Exception e) {
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                LoggerFactory.getLogger(Publisher.class).warn("rid={} pending order={} reason={}",trace,id,e.getClass().getSimpleName());
                return;
            }
        }
    }
}
