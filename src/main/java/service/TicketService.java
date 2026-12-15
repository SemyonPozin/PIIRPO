package service;

import config.ApplicationConfig;
import domain.Customer;
import domain.Event;
import domain.Ticket;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import metrics.AppMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.List;

public class TicketService {
    private static final Logger LOGGER = LoggerFactory.getLogger(TicketService.class);
    private static final String EVENTS_FILE = "./src/main/java/Storage/events.ser";
    private static final String CUSTOMERS_FILE = "./src/main/java/Storage/customers.ser";

    private final Counter operations;
    private final Counter successes;
    private final Counter errors;
    private final Counter ticketsSold;
    private final Counter seatTaken;
    private final ApplicationConfig config;

    public TicketService(ApplicationConfig config) {
        this(config, AppMetrics.REGISTRY);
    }

    public TicketService(ApplicationConfig config, MeterRegistry registry) {
        this.config = config;
        operations = Counter.builder("application.operations")
                .description("Все операции с билетами: покупка и возврат")
                .register(registry);
        successes = Counter.builder("application.operations.success")
                .description("Операции с билетами, завершившиеся успешно")
                .register(registry);
        errors = Counter.builder("application.operations.error")
                .description("Операции с билетами, завершившиеся ошибкой или отказом")
                .register(registry);
        ticketsSold = Counter.builder("tickets.sold")
                .description("Проданные билеты")
                .register(registry);
        seatTaken = Counter.builder("tickets.seat.taken")
                .description("Попытки купить билет, когда свободных мест нет")
                .register(registry);
    }

    public boolean buy(int eventId, Customer customer) {
        return buy(eventId, customer, 1);
    }

    /**
     * Покупка заказа из quantity билетов. Размер заказа ограничен order.max.tickets из конфигурации.
     */
    public boolean buy(int eventId, Customer customer, int quantity) {
        operations.increment();
        LOGGER.info(
                "Запрос на покупку билетов: мероприятие id={}, покупатель id={}, количество={}",
                eventId,
                customer.getId(),
                quantity
        );
        if (quantity <= 0 || quantity > config.getOrderMaxTickets()) {
            LOGGER.warn(
                    "Покупка отклонена: в заказе {} билетов, допустимо от 1 до {} (order.max.tickets, окружение {})",
                    quantity,
                    config.getOrderMaxTickets(),
                    config.getEnvironment()
            );
            return fail();
        }
        List<Event> events;
        try (ObjectInputStream ois = new ObjectInputStream(
                new FileInputStream(EVENTS_FILE)
        )) {
            events = (List<Event>) ois.readObject();
        } catch (Exception ex) {
            LOGGER.error("Ошибка покупки билета: не удалось прочитать данные мероприятий", ex);
            return fail();
        }

        Event event = events.stream()
                .filter(e -> e.getId() != null && e.getId() == eventId)
                .findFirst()
                .orElse(null);
        if (event == null) {
            LOGGER.warn("Мероприятие не найдено: id={}", eventId);
            return fail();
        }

        List<Ticket> tickets = event.getTickets();
        if (tickets == null) {
            tickets = new ArrayList<>();
            event.setTickets(tickets);
        }

        long soldTickets = tickets.stream().filter(t -> !t.isAvailbale()).count();
        boolean hasTickets = soldTickets + quantity <= event.ticketsCount;
        double totalPrice = event.getTicketPrice() * quantity;
        boolean hasEnoughMoney = customer.getBalance() >= totalPrice;
        boolean alreadyHasTicket = tickets.stream()
                .anyMatch(t -> !t.isAvailbale()
                        && t.getCustomer() != null
                        && t.getCustomer().getId() != null
                        && customer.getId() != null
                        && t.getCustomer().getId().equals(customer.getId()));

        if (!hasTickets) {
            LOGGER.warn(
                    "Недостаточно свободных мест: мероприятие id={}, свободно={}, запрошено={}",
                    eventId,
                    event.ticketsCount - soldTickets,
                    quantity
            );
            seatTaken.increment();
        }
        if (!hasEnoughMoney) {
            LOGGER.warn(
                    "Недостаточно средств для покупки: мероприятие id={}, покупатель id={}, сумма={}",
                    eventId,
                    customer.getId(),
                    totalPrice
            );
        }
        if (alreadyHasTicket) {
            LOGGER.warn(
                    "У покупателя уже есть билет: мероприятие id={}, покупатель id={}",
                    eventId,
                    customer.getId()
            );
        }
        if (!hasTickets || !hasEnoughMoney || alreadyHasTicket) {
            return fail();
        }

        for (int i = 0; i < quantity; i++) {
            Ticket ticket = new Ticket((int) soldTickets + i, customer, event, event.getTicketPrice());
            ticket.setAvailbale(false);
            tickets.add(ticket);
        }
        customer.setBalance(customer.getBalance() - totalPrice);

        if (saveEvents(events) && saveCustomer(customer)) {
            LOGGER.info(
                    "Билеты успешно куплены: мероприятие id={}, покупатель id={}, количество={}, сумма={}",
                    eventId,
                    customer.getId(),
                    quantity,
                    totalPrice
            );
            ticketsSold.increment(quantity);
            return succeed();
        }
        LOGGER.error(
                "Ошибка покупки билета: не удалось сохранить данные, мероприятие id={}, покупатель id={}",
                eventId,
                customer.getId()
        );
        return fail();
    }

    /**
     * Отмена заказа: возвращает все билеты покупателя на мероприятие и деньги за них.
     * Требует ключ доступа (секрет order.cancel.key, вариант 9).
     */
    public boolean returnTicket(int eventId, Customer customer, String cancelKey) {
        operations.increment();
        LOGGER.info(
                "Запрос на возврат билетов: мероприятие id={}, покупатель id={}",
                eventId,
                customer.getId()
        );
        if (!config.hasOrderCancelKey()) {
            LOGGER.warn("Отмена заказа недоступна: ключ доступа не настроен в окружении {}", config.getEnvironment());
            return fail();
        }
        if (!config.isValidOrderCancelKey(cancelKey)) {
            // Введённое значение в лог не пишется.
            LOGGER.warn("Отмена заказа отклонена: неверный ключ доступа, мероприятие id={}, покупатель id={}",
                    eventId, customer.getId());
            return fail();
        }
        List<Event> events;
        try (ObjectInputStream ois = new ObjectInputStream(
                new FileInputStream(EVENTS_FILE)
        )) {
            events = (List<Event>) ois.readObject();
        } catch (Exception ex) {
            LOGGER.error("Ошибка возврата билета: не удалось прочитать данные мероприятий", ex);
            return fail();
        }

        Event event = events.stream()
                .filter(e -> e.getId() != null && e.getId() == eventId)
                .findFirst()
                .orElse(null);
        if (event == null) {
            LOGGER.warn("Мероприятие не найдено: id={}", eventId);
            return fail();
        }

        List<Ticket> tickets = event.getTickets() == null ? new ArrayList<>() : event.getTickets();
        List<Ticket> customerTickets = tickets.stream()
                .filter(t -> !t.isAvailbale()
                        && t.getCustomer() != null
                        && t.getCustomer().getId() != null
                        && t.getCustomer().getId().equals(customer.getId()))
                .toList();
        if (customerTickets.isEmpty()) {
            LOGGER.warn(
                    "Нет билета для возврата: мероприятие id={}, покупатель id={}",
                    eventId,
                    customer.getId()
            );
            return fail();
        }

        double refund = customerTickets.stream().mapToDouble(Ticket::getPrice).sum();
        tickets.removeAll(customerTickets);
        customer.setBalance(customer.getBalance() + refund);

        if (saveEvents(events) && saveCustomer(customer)) {
            LOGGER.info(
                    "Билеты успешно возвращены: мероприятие id={}, покупатель id={}, количество={}, сумма={}",
                    eventId,
                    customer.getId(),
                    customerTickets.size(),
                    refund
            );
            return succeed();
        }
        LOGGER.error(
                "Ошибка возврата билета: не удалось сохранить данные, мероприятие id={}, покупатель id={}",
                eventId,
                customer.getId()
        );
        return fail();
    }

    private boolean succeed() {
        successes.increment();
        return true;
    }

    private boolean fail() {
        errors.increment();
        return false;
    }

    private boolean saveEvents(List<Event> events) {
        try (ObjectOutputStream oos = new ObjectOutputStream(
                new FileOutputStream(EVENTS_FILE)
        )) {
            oos.writeObject(events);
            return true;
        } catch (IOException ex) {
            LOGGER.error("Не удалось сохранить мероприятия", ex);
            return false;
        }
    }

    private boolean saveCustomer(Customer customer) {
        List<Customer> customers;
        try (ObjectInputStream ois = new ObjectInputStream(
                new FileInputStream(CUSTOMERS_FILE)
        )) {
            customers = (List<Customer>) ois.readObject();
        } catch (Exception ex) {
            LOGGER.error("Не удалось прочитать список покупателей", ex);
            return false;
        }

        boolean updated = false;
        for (int i = 0; i < customers.size(); i++) {
            if (customer.getId() != null && customer.getId().equals(customers.get(i).getId())) {
                customers.set(i, customer);
                updated = true;
                break;
            }
        }
        if (!updated) {
            customers.add(customer);
        }

        try (ObjectOutputStream oos = new ObjectOutputStream(
                new FileOutputStream(CUSTOMERS_FILE)
        )) {
            oos.writeObject(customers);
            return true;
        } catch (IOException ex) {
            LOGGER.error("Не удалось сохранить покупателя id={}", customer.getId(), ex);
            return false;
        }
    }
}
