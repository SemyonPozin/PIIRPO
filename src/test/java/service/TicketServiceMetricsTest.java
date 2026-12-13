package service;

import domain.Customer;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

public class TicketServiceMetricsTest {

    @Test
    void failedPurchaseIncrementsOperationsAndErrors() {
        MeterRegistry registry = new SimpleMeterRegistry();
        TicketService ticketService = new TicketService(registry);
        Customer customer = new Customer(-1, "metrics-test", 100);

        assertFalse(ticketService.buy(-1, customer));

        assertEquals(1.0, registry.get("application.operations").counter().count());
        assertEquals(1.0, registry.get("application.operations.error").counter().count());
        assertEquals(0.0, registry.get("application.operations.success").counter().count());
        assertEquals(0.0, registry.get("tickets.sold").counter().count());
    }
}
