package ru.mirea;

import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.http.MediaType;
import org.springframework.web.server.ResponseStatusException;
import java.time.Clock;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import static org.springframework.test.web.client.ExpectedCount.times;

class CatalogTest {
    @Test void twoAttemptsPerCallThenCircuitOpens() {
        var builder=RestClient.builder().baseUrl("http://supplier");
        var server=MockRestServiceServer.bindTo(builder).build();
        server.expect(times(6),requestTo("http://supplier/api/suppliers/products/1"))
              .andExpect(header("X-Request-ID","rid")).andRespond(withServerError());
        Catalog c=new Catalog(builder.build(),Clock.systemUTC());
        for(int i=0;i<3;i++) assertThrows(ResponseStatusException.class,()->c.lookup(1,"rid"));
        assertEquals("Supplier circuit open",assertThrows(ResponseStatusException.class,()->c.lookup(1,"rid")).getReason());
        server.verify();
    }
}
