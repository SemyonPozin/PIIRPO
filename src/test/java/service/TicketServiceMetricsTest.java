package service;

import config.ApplicationConfig;
import domain.Customer;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

public class TicketServiceMetricsTest {

    @Test
    void failedPurchaseIncrementsOperationsAndErrors() {
        MeterRegistry registry = new SimpleMeterRegistry();
        ApplicationConfig config = ApplicationConfig.fromFile(Path.of("config/dev.properties"));
        TicketService ticketService = new TicketService(config, registry);
        Customer customer = new Customer(-1, "metrics-test", 100);

        assertFalse(ticketService.buy(-1, customer));

        assertEquals(1.0, registry.get("application.operations").tags("operation", "buy", "result", "error")
                .counter().count());
        assertEquals(0.0, registry.get("application.operations").tags("operation", "buy", "result", "success")
                .counter().count());
        assertEquals(1.0, registry.get("application.errors").tag("reason", "event_not_found").counter().count());
        assertEquals(0.0, registry.get("tickets.sold").counter().count());
    }
}
