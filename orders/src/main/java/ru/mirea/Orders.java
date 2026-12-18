package ru.mirea;

import java.util.*;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@RestController
@RequestMapping("/api/orders")
public class Orders {
    public static void main(String[] args) {SpringApplication.run(Orders.class,args);}

    record Request(long productId, int quantity, String address) {}
    record Order(long id, long productId, int quantity, BigDecimal total, String address) {}
    private final JdbcTemplate db;
    private final Catalog catalog;
    private final TransactionTemplate tx;

    public Orders(JdbcTemplate db, Catalog catalog, TransactionTemplate tx) {
        this.db = db;
        this.catalog = catalog;
        this.tx = tx;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Order create(@RequestBody Request input,@RequestHeader("X-Request-ID") String trace) {
        if (input.productId() < 1 || input.quantity() < 1 || input.address() == null
                || input.address().isBlank() || input.address().length() > 250)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid order");
        var item = catalog.lookup(input.productId(),trace);
        if (item.stock() < input.quantity()) throw new ResponseStatusException(HttpStatus.CONFLICT,"Insufficient stock");
        var total = item.price().multiply(BigDecimal.valueOf(input.quantity()));
        return tx.execute(status -> {
            Long id = db.queryForObject("""
                INSERT INTO orders(product_id,quantity,total,address) VALUES (?,?,?,?) RETURNING id
                """,Long.class,input.productId(),input.quantity(),total,input.address());
            db.update("INSERT INTO outbox(order_id,request_id) VALUES (?,?)",id,trace);
            LoggerFactory.getLogger(Orders.class).info("rid={} created order={}",trace,id);
            return new Order(id,input.productId(),input.quantity(),total,input.address());
        });
    }

    @GetMapping("/{id}")
    Order get(@PathVariable long id,@RequestHeader("X-Request-ID") String trace) {
        LoggerFactory.getLogger(Orders.class).info("rid={} get order={}",trace,id);
        return db.query("SELECT * FROM orders WHERE id=?", (r,i) -> new Order(id,
            r.getLong("product_id"),r.getInt("quantity"),r.getBigDecimal("total"),r.getString("address")),id)
            .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<?> rejected(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode()).body(Map.of("error",String.valueOf(e.getReason())));
    }
}
