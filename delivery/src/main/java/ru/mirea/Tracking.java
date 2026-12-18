package ru.mirea;

import java.util.*;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Service;

@Service
class Tracking {
    record Delivery(long orderId, String address, String status) {}
    record Event(long seq, String status) {}
    private final JdbcTemplate db;
    Tracking(JdbcTemplate db) {this.db = db;}

    @Transactional
    public boolean accept(long id, String address) {
        int created = db.update("""
            INSERT INTO deliveries(order_id,address,status) VALUES (?,?,'DELIVERY_CREATED')
            ON CONFLICT DO NOTHING
            """,id,address);
        if (created == 0) return false;
        db.update("INSERT INTO events(order_id,status) VALUES (?,'DELIVERY_CREATED')",id);
        return true;
    }

    Delivery get(long id) {
        return db.query("SELECT * FROM deliveries WHERE order_id=?", (r,i) ->
                new Delivery(id,r.getString("address"),r.getString("status")),id).stream()
            .findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @Transactional
    public Delivery change(long id, String status) {
        var prev = switch (status) {
            case "IN_TRANSIT" -> "DELIVERY_CREATED";
            case "DELIVERED" -> "IN_TRANSIT";
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        };
        if (db.update("UPDATE deliveries SET status=? WHERE order_id=? AND status=?",status,id,prev)!=1) {
            get(id);
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Invalid transition");
        }
        db.update("INSERT INTO events(order_id,status) VALUES (?,?)",id,status);
        return get(id);
    }

    List<Event> history(long id,long after) {
        return db.query("SELECT seq,status FROM events WHERE order_id=? AND seq>? ORDER BY seq",
            (r,i)->new Event(r.getLong(1),r.getString(2)),id,after);
    }
}
