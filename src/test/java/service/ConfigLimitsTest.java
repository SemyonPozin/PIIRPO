package service;

import config.ApplicationConfig;
import domain.Customer;
import domain.Event;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import repository.EventRepository;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Проверяет, что параметры из config/dev.properties и config/test.properties реально меняют поведение.
 * dev: event.max.tickets=5, order.max.tickets=2; test: event.max.tickets=100, order.max.tickets=5.
 */
public class ConfigLimitsTest {
    private static final String EVENTS_FILE = "./src/main/java/Storage/events.ser";
    private static final ApplicationConfig DEV = ApplicationConfig.fromFile(Path.of("config/dev.properties"));
    private static final ApplicationConfig TEST = ApplicationConfig.fromFile(Path.of("config/test.properties"));

    private Integer createdEventId;

    @Test
    void eventTicketsLimitDependsOnEnvironment() {
        List<Event> saved = new ArrayList<>();
        EventRepository repository = new EventRepository() {
            @Override
            public List<Event> getAll() {
                return saved;
            }

            @Override
            public boolean add(Event event) {
                return saved.add(event);
            }
        };
        LocalDateTime date = LocalDateTime.now();

        assertTrue(new EventService(repository, DEV).addEvent("dev-ok", date, 5, 10));
        assertFalse(new EventService(repository, DEV).addEvent("dev-too-many", date, 6, 10));
        assertTrue(new EventService(repository, TEST).addEvent("test-ok", date, 6, 10));
        assertFalse(new EventService(repository, TEST).addEvent("zero", date, 0, 10));

        assertEquals(List.of("dev-ok", "test-ok"), saved.stream().map(Event::getName).toList());
    }

    @Test
    void orderOverDevLimitIsRejectedButAllowedInTest() throws Exception {
        createdEventId = createEvent(10);
        MeterRegistry devRegistry = new SimpleMeterRegistry();
        MeterRegistry testRegistry = new SimpleMeterRegistry();

        Customer devCustomer = new Customer(-101, "config-dev", 1000);
        assertFalse(new TicketService(DEV, devRegistry).buy(createdEventId, devCustomer, 3));
        assertEquals(1000, devCustomer.getBalance());
        assertEquals(0.0, devRegistry.get("tickets.sold").counter().count());

        Customer testCustomer = new Customer(-102, "config-test", 1000);
        assertTrue(new TicketService(TEST, testRegistry).buy(createdEventId, testCustomer, 3));
        assertEquals(970, testCustomer.getBalance());
        assertEquals(3.0, testRegistry.get("tickets.sold").counter().count());
    }

    @Test
    void orderBiggerThanFreeSeatsIsRejected() throws Exception {
        createdEventId = createEvent(2);
        MeterRegistry registry = new SimpleMeterRegistry();
        Customer customer = new Customer(-103, "config-seats", 1000);

        assertFalse(new TicketService(TEST, registry).buy(createdEventId, customer, 3));
        assertEquals(1.0, registry.get("tickets.seat.taken").counter().count());
    }

    @Test
    void orderCancellationRequiresValidKey() throws Exception {
        createdEventId = createEvent(10);
        ApplicationConfig withKey = TEST.withOrderCancelKey("unit-test-cancel-key");
        Customer customer = new Customer(-104, "config-cancel", 1000);
        assertTrue(new TicketService(withKey, new SimpleMeterRegistry()).buy(createdEventId, customer, 2));

        assertFalse(new TicketService(TEST, new SimpleMeterRegistry())
                .returnTicket(createdEventId, customer, "unit-test-cancel-key"), "ключ не настроен");
        assertFalse(new TicketService(withKey, new SimpleMeterRegistry())
                .returnTicket(createdEventId, customer, "wrong-key"), "неверный ключ");
        assertEquals(980, customer.getBalance());

        assertTrue(new TicketService(withKey, new SimpleMeterRegistry())
                .returnTicket(createdEventId, customer, "unit-test-cancel-key"));
        assertEquals(1000, customer.getBalance());
    }

    @AfterEach
    void deleteCreatedEvent() throws Exception {
        if (createdEventId == null) {
            return;
        }
        List<Event> events = readEvents();
        events.removeIf(event -> createdEventId.equals(event.getId()));
        writeEvents(events);
    }

    private static int createEvent(int ticketsCount) throws Exception {
        List<Event> events = readEvents();
        int eventId = events.stream()
                .map(Event::getId)
                .filter(Objects::nonNull)
                .max(Integer::compareTo)
                .orElse(0) + 1;
        Event event = new Event(new ArrayList<>(), LocalDateTime.now(), "config-test-", ticketsCount, 10);
        event.setId(eventId);
        events.add(event);
        writeEvents(events);
        return eventId;
    }

    @SuppressWarnings("unchecked")
    private static List<Event> readEvents() throws Exception {
        try (ObjectInputStream in = new ObjectInputStream(new FileInputStream(EVENTS_FILE))) {
            return (List<Event>) in.readObject();
        }
    }

    private static void writeEvents(List<Event> events) throws Exception {
        try (ObjectOutputStream out = new ObjectOutputStream(new FileOutputStream(EVENTS_FILE))) {
            out.writeObject(events);
        }
    }
}
