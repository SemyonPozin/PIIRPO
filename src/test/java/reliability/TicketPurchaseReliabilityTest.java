package reliability;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import config.ApplicationConfig;
import config.ConfigurationException;
import domain.Customer;
import domain.Event;
import domain.Ticket;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import notification.FailingNotificationService;
import notification.NotificationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import repository.StoragePaths;
import service.OperationResult;
import service.TicketService;

import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Тесты надёжности (ЛР №9): негативные сценарии, граничные значения, сохранение состояния после отказа,
 * отказ зависимости, сбой хранилища и восстановление работы. Запускаются отдельным этапом
 * Reliability Testing: mvn test -Preliability.
 *
 * <p>Каждый тест работает на своём временном хранилище и своём MeterRegistry.
 * Лимиты: test.properties - order.max.tickets=5, dev.properties - order.max.tickets=2.
 */
@Tag("reliability")
class TicketPurchaseReliabilityTest {
    private static final ApplicationConfig TEST = ApplicationConfig.fromFile(Path.of("config/test.properties"));
    private static final ApplicationConfig DEV = ApplicationConfig.fromFile(Path.of("config/dev.properties"));
    private static final double PRICE = 10;
    private static final double BALANCE = 1000;
    private static final int BIG_EVENT = 1;
    private static final int ONE_SEAT_EVENT = 2;

    @TempDir
    Path storage;

    private MeterRegistry registry;
    private ListAppender<ILoggingEvent> logs;
    private Logger serviceLogger;

    @BeforeEach
    void setUp() throws Exception {
        System.setProperty(StoragePaths.STORAGE_DIR_PROPERTY, storage.toString());
        List<Event> events = new ArrayList<>();
        events.add(event(BIG_EVENT, "Big concert", 100));
        events.add(event(ONE_SEAT_EVENT, "One seat", 1));
        write(Path.of(StoragePaths.eventsFile()), events);
        write(Path.of(StoragePaths.customersFile()), new ArrayList<Customer>());

        registry = new SimpleMeterRegistry();
        serviceLogger = (Logger) LoggerFactory.getLogger(TicketService.class);
        logs = new ListAppender<>();
        logs.start();
        serviceLogger.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        serviceLogger.detachAppender(logs);
        System.clearProperty(StoragePaths.STORAGE_DIR_PROPERTY);
    }

    @ParameterizedTest(name = "заказ на {0} билетов -> {1}")
    @CsvSource({
        "-1, INVALID_QUANTITY",
        "0, INVALID_QUANTITY",
        "1, SUCCESS",
        "5, SUCCESS",
        "6, ORDER_LIMIT_EXCEEDED"
    })
    void orderLimitBoundaryValues(int quantity, OperationResult expected) throws Exception {
        Customer customer = new Customer(10, "boundary", BALANCE);

        OperationResult result = service(TEST).purchase(BIG_EVENT, customer, quantity);

        assertEquals(expected, result);
        int sold = expected.isSuccess() ? quantity : 0;
        assertEquals(sold, soldTickets(BIG_EVENT));
        assertEquals(BALANCE - sold * PRICE, customer.getBalance());
    }

    @Test
    void negativeQuantityIsRejectedLoggedCountedAndStateIsUnchanged() throws Exception {
        Customer customer = new Customer(11, "negative", BALANCE);
        long soldBefore = soldTickets(BIG_EVENT);

        OperationResult result = service(TEST).purchase(BIG_EVENT, customer, -3);

        assertEquals(OperationResult.INVALID_QUANTITY, result);
        assertEquals(soldBefore, soldTickets(BIG_EVENT));
        assertEquals(BALANCE, customer.getBalance());
        assertLogged(Level.WARN, "Некорректное количество билетов: -3");
        assertEquals(1.0, errors("invalid_quantity"));
        assertEquals(1.0, operations("error"));
    }

    @Test
    void zeroQuantityIsRejected() throws Exception {
        Customer customer = new Customer(12, "zero", BALANCE);

        assertEquals(OperationResult.INVALID_QUANTITY, service(TEST).purchase(BIG_EVENT, customer, 0));
        assertEquals(0, soldTickets(BIG_EVENT));
        assertEquals(1.0, errors("invalid_quantity"));
    }

    @Test
    void orderLimitFromConfigurationIsEnforced() throws Exception {
        Customer customer = new Customer(13, "limit", BALANCE);

        assertEquals(OperationResult.ORDER_LIMIT_EXCEEDED, service(DEV).purchase(BIG_EVENT, customer, 3));
        assertEquals(0, soldTickets(BIG_EVENT));
        assertEquals(BALANCE, customer.getBalance());
        assertLogged(Level.WARN, "Превышен лимит заказа");
        assertEquals(1.0, errors("order_limit_exceeded"));
    }

    @Test
    void purchaseWithoutFreeSeatsIsRejectedAndSoldTicketsStayTheSame() throws Exception {
        TicketService service = service(TEST);
        Customer first = new Customer(14, "first", BALANCE);
        assertEquals(OperationResult.SUCCESS, service.purchase(ONE_SEAT_EVENT, first, 1));
        Customer late = new Customer(15, "late", BALANCE);

        OperationResult result = service.purchase(ONE_SEAT_EVENT, late, 1);

        assertEquals(OperationResult.NOT_ENOUGH_SEATS, result);
        assertEquals(1, soldTickets(ONE_SEAT_EVENT));
        assertEquals(BALANCE, late.getBalance());
        assertLogged(Level.WARN, "Недостаточно свободных мест");
        assertEquals(1.0, errors("not_enough_seats"));
        assertEquals(1.0, registry.get("tickets.seat.taken").counter().count());
    }

    @Test
    void purchaseForNonexistentEventIsRejected() throws Exception {
        Customer customer = new Customer(16, "ghost", BALANCE);

        assertEquals(OperationResult.EVENT_NOT_FOUND, service(TEST).purchase(999, customer, 1));
        assertEquals(BALANCE, customer.getBalance());
        assertEquals(1.0, errors("event_not_found"));
    }

    @Test
    void repeatedPurchaseAndMissingMoneyAreRejected() throws Exception {
        TicketService service = service(TEST);
        Customer customer = new Customer(17, "repeat", BALANCE);
        assertEquals(OperationResult.SUCCESS, service.purchase(BIG_EVENT, customer, 2));

        assertEquals(OperationResult.ALREADY_HAS_TICKET, service.purchase(BIG_EVENT, customer, 1));
        Customer poor = new Customer(18, "poor", 5);
        assertEquals(OperationResult.NOT_ENOUGH_MONEY, service.purchase(BIG_EVENT, poor, 1));

        assertEquals(2, soldTickets(BIG_EVENT));
        assertEquals(BALANCE - 2 * PRICE, customer.getBalance());
        assertEquals(5, poor.getBalance());
    }

    @Test
    void notificationFailureDoesNotCancelThePurchase() throws Exception {
        Customer customer = new Customer(19, "notify", BALANCE);
        TicketService service = service(TEST, new FailingNotificationService());

        OperationResult result = service.purchase(BIG_EVENT, customer, 2);

        assertEquals(OperationResult.SUCCESS, result);
        assertEquals(2, soldTickets(BIG_EVENT));
        assertEquals(BALANCE - 2 * PRICE, customer.getBalance());
        assertLogged(Level.WARN, "Не удалось отправить уведомление");
        assertEquals(1.0, errors(TicketService.NOTIFICATION_FAILED_REASON));
        assertEquals(1.0, operations("success"));
    }

    @Test
    void storageFailureIsHandledWithoutChangingTheCustomer() {
        System.setProperty(StoragePaths.STORAGE_DIR_PROPERTY, storage.resolve("missing").toString());
        Customer customer = new Customer(20, "storage", BALANCE);

        OperationResult result = service(TEST).purchase(BIG_EVENT, customer, 1);

        assertEquals(OperationResult.STORAGE_ERROR, result);
        assertEquals(BALANCE, customer.getBalance());
        assertLogged(Level.ERROR, "не удалось прочитать хранилище");
        assertEquals(1.0, errors("storage_error"));
    }

    @Test
    void applicationKeepsWorkingAfterHandledErrors() throws Exception {
        TicketService service = service(TEST, new FailingNotificationService());
        assertEquals(OperationResult.SUCCESS, service.purchase(BIG_EVENT, new Customer(21, "a", BALANCE), 1));

        assertEquals(OperationResult.INVALID_QUANTITY, service.purchase(BIG_EVENT, new Customer(22, "b", BALANCE), -2));
        assertEquals(OperationResult.ORDER_LIMIT_EXCEEDED,
                service.purchase(BIG_EVENT, new Customer(22, "b", BALANCE), 6));

        assertEquals(OperationResult.SUCCESS, service.purchase(BIG_EVENT, new Customer(23, "c", BALANCE), 3));
        assertEquals(4, soldTickets(BIG_EVENT));
        assertEquals(2.0, operations("success"));
        assertEquals(2.0, operations("error"));
    }

    @Test
    void configurationWithoutRequiredParameterIsRejected(@TempDir Path dir) throws Exception {
        Path broken = dir.resolve("test-broken.properties");
        List<String> lines = Files.readAllLines(Path.of("config/test.properties")).stream()
                .filter(line -> !line.startsWith(ApplicationConfig.ORDER_MAX_TICKETS_KEY))
                .toList();
        Files.write(broken, lines);

        ConfigurationException ex = assertThrows(ConfigurationException.class,
                () -> ApplicationConfig.fromFile(broken));

        assertTrue(ex.getMessage().contains(ApplicationConfig.ORDER_MAX_TICKETS_KEY), ex.getMessage());
    }

    private TicketService service(ApplicationConfig config) {
        return new TicketService(config, registry);
    }

    private TicketService service(ApplicationConfig config, NotificationService notifications) {
        return new TicketService(config, registry, notifications);
    }

    private double errors(String reason) {
        Counter counter = registry.find(TicketService.ERRORS_METRIC).tag("reason", reason).counter();
        return counter == null ? 0 : counter.count();
    }

    private double operations(String result) {
        return registry.find(TicketService.OPERATIONS_METRIC).tag("result", result).counters().stream()
                .mapToDouble(Counter::count)
                .sum();
    }

    private void assertLogged(Level level, String text) {
        assertTrue(logs.list.stream().anyMatch(e -> e.getLevel() == level && e.getFormattedMessage().contains(text)),
                () -> "в логе нет " + level + " '" + text + "': " + logs.list);
    }

    @SuppressWarnings("unchecked")
    private static long soldTickets(int eventId) throws Exception {
        try (ObjectInputStream in = new ObjectInputStream(Files.newInputStream(Path.of(StoragePaths.eventsFile())))) {
            List<Event> events = (List<Event>) in.readObject();
            return events.stream()
                    .filter(e -> e.getId() == eventId)
                    .flatMap(e -> e.getTickets() == null ? Stream.<Ticket>empty() : e.getTickets().stream())
                    .filter(t -> !t.isAvailbale())
                    .count();
        }
    }

    private static Event event(int id, String name, int seats) {
        Event event = new Event(new ArrayList<>(), LocalDateTime.now().plusDays(1), name, seats, PRICE);
        event.setId(id);
        return event;
    }

    private static void write(Path file, Object value) throws Exception {
        try (ObjectOutputStream out = new ObjectOutputStream(Files.newOutputStream(file))) {
            out.writeObject(value);
        }
    }
}
