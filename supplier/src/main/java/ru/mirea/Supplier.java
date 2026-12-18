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

@SpringBootApplication
@RestController
@RequestMapping("/api/suppliers/products")
public class Supplier {
    public static void main(String[] args) { SpringApplication.run(Supplier.class,args); }

    record Product(long id, String supplier, String name, BigDecimal price, int stock) {}
    private final JdbcTemplate db;

    public Supplier(JdbcTemplate db) {this.db = db;}

    @GetMapping
    List<Product> list(@RequestHeader("X-Request-ID") String trace) {
        LoggerFactory.getLogger(Supplier.class).info("rid={} list products",trace);
        return db.query("SELECT * FROM products ORDER BY id", Supplier::product);
    }

    @GetMapping("/{id}")
    Product find(@PathVariable long id, @RequestHeader("X-Request-ID") String trace) {
        LoggerFactory.getLogger(Supplier.class).info("rid={} check product={}",trace,id);
        return db.query("SELECT * FROM products WHERE id=?", Supplier::product, id)
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private static Product product(java.sql.ResultSet r,int row) throws java.sql.SQLException {
        return new Product(r.getLong("id"),r.getString("supplier"),r.getString("name"),
                r.getBigDecimal("price"),r.getInt("stock"));
    }
}
