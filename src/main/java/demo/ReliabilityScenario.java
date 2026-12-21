package demo;

import config.ApplicationConfig;
import domain.Customer;
import domain.Event;
import metrics.AppMetrics;
import metrics.MetricsServer;
import notification.FailingNotificationService;
import repository.StoragePaths;
import service.OperationResult;
import service.TicketService;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Моделирование сбоев с живыми метриками (ЛР №9, Part 5).
 *
 * <p>{@code java -Dapp.config=config/test.properties -jar application.jar --simulate}
 * поднимает /metrics, выполняет успешные операции, пять некорректных, отказ службы уведомлений
 * и снова успешную операцию, а затем держит процесс открытым (simulate.hold.seconds, по умолчанию 60),
 * чтобы Prometheus успел забрать значения. Работает на временном хранилище.
 */
public final class ReliabilityScenario {
    private static final double PRICE = 10;
    private static final double BALANCE = 1_000;

    private final ApplicationConfig config;
    private final PrintStream out;
    private final long pauseMillis;
    private final long holdSeconds;

    public ReliabilityScenario(ApplicationConfig config) {
        this.config = config;
        this.out = new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8);
        this.pauseMillis = Long.getLong("simulate.pause.millis", 3000);
        this.holdSeconds = Long.getLong("simulate.hold.seconds", 60);
    }

    public int run() throws IOException, InterruptedException {
        int port = Integer.getInteger("metrics.port", MetricsServer.DEFAULT_PORT);
        MetricsServer server = MetricsServer.start(port, AppMetrics.REGISTRY);
        Path storage = prepareStorage();
        try {
            out.println("=== FAILURE SIMULATION (environment=" + config.getEnvironment() + ") ===");
            out.println("Метрики: http://localhost:" + server.getPort() + "/metrics");
            TicketService service = new TicketService(config);
            TicketService failingNotifications =
                    new TicketService(config, AppMetrics.REGISTRY, new FailingNotificationService());
            int orderMax = config.getOrderMaxTickets();
            out.println("Ждём первый опрос Prometheus, чтобы счётчики попали в него с нулевым значением...");
            Thread.sleep(pauseMillis);

            step("1. Успешная покупка 1 билета", service.purchase(1, customer(1), 1));
            step("2. Отрицательное количество (-1)", service.purchase(1, customer(2), -1));
            step("3. Нулевое количество (0)", service.purchase(1, customer(3), 0));
            step("4. Превышен лимит заказа (" + (orderMax + 1) + ")", service.purchase(1, customer(4), orderMax + 1));
            service.purchase(2, customer(5), 1);
            step("5. Нет свободных мест (мероприятие на 1 место уже продано)", service.purchase(2, customer(6), 1));
            step("6. Несуществующее мероприятие (id=999)", service.purchase(999, customer(7), 1));
            step("7. Отказ службы уведомлений: покупка проходит, ошибка считается отдельно",
                    failingNotifications.purchase(1, customer(8), 1));
            step("8. Восстановление: снова успешная покупка", service.purchase(1, customer(9), 2));

            out.println("Сценарий выполнен. Процесс ждёт " + holdSeconds
                    + " с, чтобы Prometheus забрал метрики (Ctrl+C - завершить раньше)");
            Thread.sleep(holdSeconds * 1000);
            return 0;
        } finally {
            server.stop();
            Files.deleteIfExists(Path.of(StoragePaths.eventsFile()));
            Files.deleteIfExists(Path.of(StoragePaths.customersFile()));
            Files.deleteIfExists(storage);
        }
    }

    private void step(String description, OperationResult result) throws InterruptedException {
        out.println((result.isSuccess() ? "[SUCCESS] " : "[REJECTED] ") + description + " -> " + result.getMessage());
        Thread.sleep(pauseMillis);
    }

    private static Customer customer(int id) {
        return new Customer(id, "sim-" + id, BALANCE);
    }

    private static Path prepareStorage() throws IOException {
        Path dir = Files.createTempDirectory("tickets-simulation-");
        System.setProperty(StoragePaths.STORAGE_DIR_PROPERTY, dir.toString());
        List<Event> events = new ArrayList<>();
        events.add(event(1, "Simulation concert", 100));
        events.add(event(2, "One seat show", 1));
        write(Path.of(StoragePaths.eventsFile()), events);
        write(Path.of(StoragePaths.customersFile()), new ArrayList<Customer>());
        return dir;
    }

    private static Event event(int id, String name, int seats) {
        Event event = new Event(new ArrayList<>(), LocalDateTime.now().plusDays(1), name, seats, PRICE);
        event.setId(id);
        return event;
    }

    private static void write(Path file, Object value) throws IOException {
        try (ObjectOutputStream oos = new ObjectOutputStream(Files.newOutputStream(file))) {
            oos.writeObject(value);
        }
    }
}
