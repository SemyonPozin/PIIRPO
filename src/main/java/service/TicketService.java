package service;

import config.ApplicationConfig;
import domain.Customer;
import domain.Event;
import domain.Ticket;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import metrics.AppMetrics;
import notification.ConsoleNotificationService;
import notification.NotificationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import repository.StoragePaths;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Покупка и отмена заказов на билеты.
 *
 * <p>Ожидаемые ошибки (неверное количество, лимит заказа, нет мест, нет денег) проверяются до изменения
 * данных и возвращаются как {@link OperationResult}. Технические ошибки хранилища перехватываются
 * конкретными исключениями (IOException, ClassNotFoundException), пишутся в лог с причиной и тоже
 * возвращаются как результат: данные при этом не меняются.
 */
public class TicketService {
    public static final String OPERATIONS_METRIC = "application.operations";
    public static final String ERRORS_METRIC = "application.errors";
    public static final String NOTIFICATION_FAILED_REASON = "notification_failed";

    private static final Logger LOGGER = LoggerFactory.getLogger(TicketService.class);

    private final ApplicationConfig config;
    private final MeterRegistry registry;
    private final NotificationService notifications;
    private final Counter ticketsSold;
    private final Counter seatTaken;

    public TicketService(ApplicationConfig config) {
        this(config, AppMetrics.REGISTRY);
    }

    public TicketService(ApplicationConfig config, MeterRegistry registry) {
        this(config, registry, new ConsoleNotificationService());
    }

    public TicketService(ApplicationConfig config, MeterRegistry registry, NotificationService notifications) {
        this.config = Objects.requireNonNull(config, "config");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        ticketsSold = Counter.builder("tickets.sold")
                .description("Проданные билеты")
                .register(registry);
        seatTaken = Counter.builder("tickets.seat.taken")
                .description("Попытки купить билет, когда свободных мест нет")
                .register(registry);
        // Все серии создаются сразу со значением 0: иначе первое событие каждой причины не видно
        // в increase() у Prometheus, потому что серия появляется уже с единицей.
        for (String operation : new String[] {"buy", "return"}) {
            operationsCounter(operation, "success");
            operationsCounter(operation, "error");
        }
        for (OperationResult result : OperationResult.values()) {
            if (!result.isSuccess()) {
                errorsCounter(result.getReason());
            }
        }
        errorsCounter(NOTIFICATION_FAILED_REASON);
    }

    public boolean buy(int eventId, Customer customer) {
        return buy(eventId, customer, 1);
    }

    public boolean buy(int eventId, Customer customer, int quantity) {
        return purchase(eventId, customer, quantity).isSuccess();
    }

    public boolean returnTicket(int eventId, Customer customer, String cancelKey) {
        return cancelOrder(eventId, customer, cancelKey).isSuccess();
    }

    /**
     * Покупка заказа из quantity билетов. Размер заказа ограничен order.max.tickets из конфигурации.
     */
    public OperationResult purchase(int eventId, Customer customer, int quantity) {
        Objects.requireNonNull(customer, "customer");
        LOGGER.info("Покупка билетов начата: мероприятие id={}, покупатель id={}, количество={}",
                eventId, customer.getId(), quantity);

        if (quantity <= 0) {
            LOGGER.warn("Некорректное количество билетов: {} (должно быть больше 0)", quantity);
            return finish("buy", OperationResult.INVALID_QUANTITY);
        }
        if (quantity > config.getOrderMaxTickets()) {
            LOGGER.warn("Превышен лимит заказа: запрошено {}, допустимо не больше {} (order.max.tickets, окружение {})",
                    quantity, config.getOrderMaxTickets(), config.getEnvironment());
            return finish("buy", OperationResult.ORDER_LIMIT_EXCEEDED);
        }

        Storage storage;
        try {
            storage = Storage.load();
        } catch (IOException | ClassNotFoundException ex) {
            LOGGER.error("Ошибка покупки: не удалось прочитать хранилище {}", StoragePaths.storageDir(), ex);
            return finish("buy", OperationResult.STORAGE_ERROR);
        }

        Event event = storage.findEvent(eventId);
        if (event == null) {
            LOGGER.warn("Мероприятие не найдено: id={}", eventId);
            return finish("buy", OperationResult.EVENT_NOT_FOUND);
        }
        List<Ticket> tickets = event.getTickets() == null ? new ArrayList<>() : event.getTickets();
        event.setTickets(tickets);
        long soldTickets = tickets.stream().filter(t -> !t.isAvailbale()).count();
        double totalPrice = event.getTicketPrice() * quantity;

        if (soldTickets + quantity > event.ticketsCount) {
            LOGGER.warn("Недостаточно свободных мест: мероприятие id={}, свободно={}, запрошено={}",
                    eventId, event.ticketsCount - soldTickets, quantity);
            seatTaken.increment();
            return finish("buy", OperationResult.NOT_ENOUGH_SEATS);
        }
        if (hasTicket(tickets, customer)) {
            LOGGER.warn("У покупателя уже есть билет: мероприятие id={}, покупатель id={}", eventId, customer.getId());
            return finish("buy", OperationResult.ALREADY_HAS_TICKET);
        }
        if (customer.getBalance() < totalPrice) {
            LOGGER.warn("Недостаточно средств: покупатель id={}, баланс={}, нужно={}",
                    customer.getId(), customer.getBalance(), totalPrice);
            return finish("buy", OperationResult.NOT_ENOUGH_MONEY);
        }

        for (int i = 0; i < quantity; i++) {
            Ticket ticket = new Ticket((int) soldTickets + i, customer, event, event.getTicketPrice());
            ticket.setAvailbale(false);
            tickets.add(ticket);
        }
        double newBalance = customer.getBalance() - totalPrice;
        try {
            storage.save(customer, newBalance);
        } catch (IOException ex) {
            LOGGER.error("Ошибка покупки: не удалось сохранить данные, мероприятие id={}, покупатель id={}",
                    eventId, customer.getId(), ex);
            return finish("buy", OperationResult.STORAGE_ERROR);
        }
        customer.setBalance(newBalance);
        ticketsSold.increment(quantity);
        LOGGER.info("Покупка билетов завершена успешно: мероприятие id={}, покупатель id={}, количество={}, сумма={}",
                eventId, customer.getId(), quantity, totalPrice);
        notifyCustomer("Куплено билетов: " + quantity + " на мероприятие " + event.getName());
        return finish("buy", OperationResult.SUCCESS);
    }

    /**
     * Отмена заказа: возвращает все билеты покупателя на мероприятие и деньги за них.
     * Требует ключ доступа (секрет order.cancel.key, вариант 9).
     */
    public OperationResult cancelOrder(int eventId, Customer customer, String cancelKey) {
        Objects.requireNonNull(customer, "customer");
        LOGGER.info("Отмена заказа начата: мероприятие id={}, покупатель id={}", eventId, customer.getId());
        if (!config.hasOrderCancelKey()) {
            LOGGER.warn("Отмена заказа недоступна: ключ доступа не настроен в окружении {}", config.getEnvironment());
            return finish("return", OperationResult.CANCEL_NOT_CONFIGURED);
        }
        if (!config.isValidOrderCancelKey(cancelKey)) {
            LOGGER.warn("Отмена заказа отклонена: неверный ключ доступа, мероприятие id={}, покупатель id={}",
                    eventId, customer.getId());
            return finish("return", OperationResult.INVALID_CANCEL_KEY);
        }

        Storage storage;
        try {
            storage = Storage.load();
        } catch (IOException | ClassNotFoundException ex) {
            LOGGER.error("Ошибка отмены заказа: не удалось прочитать хранилище {}", StoragePaths.storageDir(), ex);
            return finish("return", OperationResult.STORAGE_ERROR);
        }
        Event event = storage.findEvent(eventId);
        if (event == null) {
            LOGGER.warn("Мероприятие не найдено: id={}", eventId);
            return finish("return", OperationResult.EVENT_NOT_FOUND);
        }
        List<Ticket> tickets = event.getTickets() == null ? new ArrayList<>() : event.getTickets();
        List<Ticket> customerTickets = tickets.stream().filter(t -> isOwnedBy(t, customer)).toList();
        if (customerTickets.isEmpty()) {
            LOGGER.warn("Нет билета для возврата: мероприятие id={}, покупатель id={}", eventId, customer.getId());
            return finish("return", OperationResult.NO_TICKET);
        }

        double refund = customerTickets.stream().mapToDouble(Ticket::getPrice).sum();
        tickets.removeAll(customerTickets);
        double newBalance = customer.getBalance() + refund;
        try {
            storage.save(customer, newBalance);
        } catch (IOException ex) {
            LOGGER.error("Ошибка отмены заказа: не удалось сохранить данные, мероприятие id={}, покупатель id={}",
                    eventId, customer.getId(), ex);
            return finish("return", OperationResult.STORAGE_ERROR);
        }
        customer.setBalance(newBalance);
        LOGGER.info("Отмена заказа завершена успешно: мероприятие id={}, покупатель id={}, билетов={}, сумма={}",
                eventId, customer.getId(), customerTickets.size(), refund);
        notifyCustomer("Заказ на мероприятие " + event.getName() + " отменён, возвращено " + refund);
        return finish("return", OperationResult.SUCCESS);
    }

    /**
     * Уведомление - дополнительная операция: если служба недоступна, ошибка пишется в лог и метрику,
     * а уже выполненная покупка не отменяется. RuntimeException перехватывается здесь намеренно:
     * это граница с внешней зависимостью, и её сбой любого вида не должен ломать основную операцию.
     */
    private void notifyCustomer(String message) {
        try {
            notifications.sendNotification(message);
        } catch (RuntimeException ex) {
            LOGGER.warn("Не удалось отправить уведомление покупателю: {}. Основная операция не отменяется",
                    ex.getMessage(), ex);
            countError(NOTIFICATION_FAILED_REASON);
        }
    }

    private OperationResult finish(String operation, OperationResult result) {
        operationsCounter(operation, result.isSuccess() ? "success" : "error").increment();
        if (!result.isSuccess()) {
            countError(result.getReason());
        }
        return result;
    }

    private void countError(String reason) {
        errorsCounter(reason).increment();
    }

    private Counter operationsCounter(String operation, String result) {
        return Counter.builder(OPERATIONS_METRIC)
                .description("Операции с билетами по типу и результату")
                .tag("operation", operation)
                .tag("result", result)
                .register(registry);
    }

    private Counter errorsCounter(String reason) {
        return Counter.builder(ERRORS_METRIC)
                .description("Ошибки и отказы, обнаруженные приложением, по причинам")
                .tag("reason", reason)
                .register(registry);
    }

    private static boolean hasTicket(List<Ticket> tickets, Customer customer) {
        return tickets.stream().anyMatch(t -> isOwnedBy(t, customer));
    }

    private static boolean isOwnedBy(Ticket ticket, Customer customer) {
        return !ticket.isAvailbale()
                && ticket.getCustomer() != null
                && ticket.getCustomer().getId() != null
                && ticket.getCustomer().getId().equals(customer.getId());
    }

    /**
     * Снимок хранилища: события и покупатели читаются целиком до изменений и записываются атомарно
     * (во временный файл, затем замена). Если второй файл записать не удалось, первый возвращается
     * к исходному содержимому, чтобы мероприятия и балансы не разошлись.
     */
    private static final class Storage {
        private final Path eventsFile;
        private final Path customersFile;
        private final byte[] originalEvents;
        private final List<Event> events;
        private final List<Customer> customers;

        private Storage(Path eventsFile, Path customersFile, byte[] originalEvents,
                        List<Event> events, List<Customer> customers) {
            this.eventsFile = eventsFile;
            this.customersFile = customersFile;
            this.originalEvents = originalEvents;
            this.events = events;
            this.customers = customers;
        }

        @SuppressWarnings("unchecked")
        static Storage load() throws IOException, ClassNotFoundException {
            Path eventsFile = Path.of(StoragePaths.eventsFile());
            Path customersFile = Path.of(StoragePaths.customersFile());
            byte[] originalEvents = Files.readAllBytes(eventsFile);
            List<Event> events;
            try (ObjectInputStream in = new ObjectInputStream(Files.newInputStream(eventsFile))) {
                events = (List<Event>) in.readObject();
            }
            List<Customer> customers;
            try (ObjectInputStream in = new ObjectInputStream(Files.newInputStream(customersFile))) {
                customers = (List<Customer>) in.readObject();
            }
            return new Storage(eventsFile, customersFile, originalEvents, events, customers);
        }

        Event findEvent(int eventId) {
            return events.stream()
                    .filter(e -> e.getId() != null && e.getId() == eventId)
                    .findFirst()
                    .orElse(null);
        }

        void save(Customer customer, double newBalance) throws IOException {
            Customer updated = new Customer(customer.getId(), customer.getName(), newBalance);
            List<Customer> newCustomers = new ArrayList<>(customers);
            int index = -1;
            for (int i = 0; i < newCustomers.size(); i++) {
                if (customer.getId() != null && customer.getId().equals(newCustomers.get(i).getId())) {
                    index = i;
                }
            }
            if (index >= 0) {
                newCustomers.set(index, updated);
            } else {
                newCustomers.add(updated);
            }

            writeAtomically(eventsFile, events);
            try {
                writeAtomically(customersFile, newCustomers);
            } catch (IOException ex) {
                Files.write(eventsFile, originalEvents);
                throw ex;
            }
        }

        private static void writeAtomically(Path file, Object value) throws IOException {
            Path dir = file.toAbsolutePath().getParent();
            Path temp = Files.createTempFile(dir, file.getFileName().toString(), ".tmp");
            try {
                try (OutputStream out = Files.newOutputStream(temp);
                     ObjectOutputStream oos = new ObjectOutputStream(out)) {
                    oos.writeObject(value);
                }
                try {
                    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException ex) {
                    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temp);
            }
        }
    }
}
