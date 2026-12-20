package demo;

import config.ApplicationConfig;
import domain.Customer;
import domain.Event;
import repository.EventRepositoryImpl;
import repository.StoragePaths;
import service.EventService;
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
import java.util.jar.Attributes;
import java.util.jar.JarFile;

/**
 * Демонстрационный сценарий и smoke-тест развёрнутого приложения (ЛР №8, вариант 9).
 *
 * <p>Запуск: {@code java -Dapp.config=config/dev.properties -jar application.jar --demo}.
 * Работает на отдельном временном хранилище, чтобы не трогать реальные данные и давать
 * одинаковый результат при каждом запуске. Каждая операция сверяется с ожидаемым результатом,
 * который вычисляется из лимитов выбранной конфигурации. Код завершения: 0 - все проверки
 * прошли, 2 - хотя бы одна не прошла.
 */
public final class DemoScenario {
    public static final int EXIT_OK = 0;
    public static final int EXIT_CHECK_FAILED = 2;

    private static final double TICKET_PRICE = 10;
    private static final double BALANCE = 1_000_000;

    private final ApplicationConfig config;
    private final PrintStream out;
    private int failedChecks;

    public DemoScenario(ApplicationConfig config) {
        this(config, new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8));
    }

    DemoScenario(ApplicationConfig config, PrintStream out) {
        this.config = config;
        this.out = out;
    }

    public int run() throws IOException {
        String previousStorage = System.getProperty(StoragePaths.STORAGE_DIR_PROPERTY);
        Path storage = prepareStorage();
        try {
            return runChecks(storage);
        } finally {
            Files.deleteIfExists(Path.of(StoragePaths.eventsFile()));
            Files.deleteIfExists(Path.of(StoragePaths.customersFile()));
            Files.deleteIfExists(storage);
            if (previousStorage == null) {
                System.clearProperty(StoragePaths.STORAGE_DIR_PROPERTY);
            } else {
                System.setProperty(StoragePaths.STORAGE_DIR_PROPERTY, previousStorage);
            }
        }
    }

    private int runChecks(Path storage) throws IOException {
        out.println("=== DEMO SCENARIO ===");
        out.println("Сборка: " + buildInfo());
        out.println("Окружение: " + config.getEnvironment());
        out.println("Билетов на мероприятие (event.max.tickets): " + config.getEventMaxTickets());
        out.println("Билетов в заказе (order.max.tickets): " + config.getOrderMaxTickets());
        out.println("Временное хранилище: " + storage);

        EventService eventService = new EventService(new EventRepositoryImpl(), config);
        TicketService ticketService = new TicketService(config);
        int eventMax = config.getEventMaxTickets();
        int orderMax = config.getOrderMaxTickets();
        LocalDateTime date = LocalDateTime.now().plusDays(1);

        check("Создать мероприятие на " + eventMax + " билетов (лимит окружения)",
                eventService.addEvent("Smoke concert", date, eventMax, TICKET_PRICE), true);
        check("Создать мероприятие на " + (eventMax + 1) + " билетов (больше лимита)",
                eventService.addEvent("Too big", date, eventMax + 1, TICKET_PRICE), false);

        Customer first = new Customer(1, "demo-first", BALANCE);
        check("Купить " + orderMax + " билетов одним заказом (ровно лимит заказа)",
                ticketService.buy(1, first, orderMax), true);
        check("Продано билетов на мероприятие = " + orderMax, soldTickets(1) == orderMax, true);

        Customer second = new Customer(2, "demo-second", BALANCE);
        check("Купить " + (orderMax + 1) + " билетов одним заказом (больше лимита заказа)",
                ticketService.buy(1, second, orderMax + 1), false);
        check("Баланс покупателя после отказа не изменился", second.getBalance() == BALANCE, true);

        if (orderMax >= 2) {
            check("Создать мероприятие на 1 билет", eventService.addEvent("One seat", date, 1, TICKET_PRICE), true);
            Customer third = new Customer(3, "demo-third", BALANCE);
            check("Купить 2 билета, когда свободно 1 (не хватает мест)", ticketService.buy(2, third, 2), false);
        } else {
            out.println("[SKIP] Проверка нехватки мест: order.max.tickets=1");
        }

        if (failedChecks == 0) {
            out.println("SMOKE TEST PASSED (environment=" + config.getEnvironment() + ")");
            return EXIT_OK;
        }
        out.println("SMOKE TEST FAILED: " + failedChecks + " check(s) failed (environment="
                + config.getEnvironment() + ")");
        return EXIT_CHECK_FAILED;
    }

    private void check(String description, boolean actual, boolean expected) {
        boolean passed = actual == expected;
        if (!passed) {
            failedChecks++;
        }
        out.println((passed ? "[OK]   " : "[FAIL] ") + description
                + " -> ожидалось " + result(expected) + ", получено " + result(actual));
    }

    private static String result(boolean value) {
        return value ? "успех" : "отказ";
    }

    private static long soldTickets(int eventId) throws IOException {
        try {
            return new EventRepositoryImpl().getAll().stream()
                    .filter(e -> e.getId() != null && e.getId() == eventId)
                    .mapToLong(e -> e.getTickets() == null ? 0 : e.getTickets().stream()
                            .filter(t -> !t.isAvailbale()).count())
                    .sum();
        } catch (ClassNotFoundException ex) {
            throw new IOException(ex);
        }
    }

    private static Path prepareStorage() throws IOException {
        Path dir = Files.createTempDirectory("tickets-demo-");
        System.setProperty(StoragePaths.STORAGE_DIR_PROPERTY, dir.toString());
        writeEmptyList(Path.of(StoragePaths.eventsFile()), new ArrayList<Event>());
        writeEmptyList(Path.of(StoragePaths.customersFile()), new ArrayList<Customer>());
        return dir;
    }

    private static void writeEmptyList(Path file, ArrayList<?> list) throws IOException {
        try (ObjectOutputStream oos = new ObjectOutputStream(Files.newOutputStream(file))) {
            oos.writeObject(list);
        }
    }

    /** Версия, commit и время сборки из манифеста JAR: показывает, какой именно артефакт запущен. */
    static String buildInfo() {
        try {
            Path location = Path.of(DemoScenario.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            if (!Files.isRegularFile(location)) {
                return "запуск не из JAR (" + location + ")";
            }
            try (JarFile jar = new JarFile(location.toFile())) {
                Attributes attributes = jar.getManifest().getMainAttributes();
                return "version=" + attributes.getValue("Implementation-Version")
                        + ", commit=" + attributes.getValue("Build-Commit")
                        + ", built=" + attributes.getValue("Build-Time");
            }
        } catch (Exception ex) {
            return "неизвестно (" + ex.getMessage() + ")";
        }
    }
}
