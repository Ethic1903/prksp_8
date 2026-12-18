package ru.mirea;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class TrackingTest {
    @Test void duplicateEventAndTransitions() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:orders;MODE=PostgreSQL;DB_CLOSE_DELAY=-1","sa","");
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(source);
        var t = new Tracking(new JdbcTemplate(source));
        assertTrue(t.accept(8,"Moscow"));
        assertFalse(t.accept(8,"Other"));
        assertEquals("Moscow",t.get(8).address());
        assertThrows(ResponseStatusException.class,()-> t.change(8,"DELIVERED"));
        t.change(8,"IN_TRANSIT");
        t.change(8,"DELIVERED");
        assertEquals(3,t.history(8,0).size());
        assertEquals(1,t.history(8,2).size());
    }
}
