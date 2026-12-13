package service;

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

    public TicketService() {
        this(AppMetrics.REGISTRY);
    }

    public TicketService(MeterRegistry registry) {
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
        operations.increment();
        LOGGER.info(
                "Запрос на покупку билета: мероприятие id={}, покупатель id={}",
                eventId,
                customer.getId()
        );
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

        boolean hasTickets =
                tickets
                        .stream()
                        .filter(e -> !e.isAvailbale())
                        .count() < event.ticketsCount;
        boolean hasEnoughMoney = customer.getBalance() >= event.getTicketPrice();
        boolean alreadyHasTicket = tickets.stream()
                .anyMatch(t -> !t.isAvailbale()
                        && t.getCustomer() != null
                        && t.getCustomer().getId() != null
                        && customer.getId() != null
                        && t.getCustomer().getId().equals(customer.getId()));

        if (!hasTickets) {
            LOGGER.warn(
                    "Попытка покупки при отсутствии свободных мест: мероприятие id={}, покупатель id={}",
                    eventId,
                    customer.getId()
            );
        }
        if (!hasEnoughMoney) {
            LOGGER.warn(
                    "Недостаточно средств для покупки билета: мероприятие id={}, покупатель id={}",
                    eventId,
                    customer.getId()
            );
        }
        if (alreadyHasTicket) {
            LOGGER.warn(
                    "У покупателя уже есть билет: мероприятие id={}, покупатель id={}",
                    eventId,
                    customer.getId()
            );
        }
        if (!hasTickets) {
            seatTaken.increment();
        }
        if (!hasTickets || !hasEnoughMoney || alreadyHasTicket) {
            return fail();
        }

        Ticket ticket = new Ticket(
                (int) tickets.stream().filter(t -> !t.isAvailbale()).count(),
                customer,
                event,
                event.getTicketPrice()
        );
        ticket.setAvailbale(false);
        tickets.add(ticket);
        customer.setBalance(customer.getBalance() - event.getTicketPrice());

        if (saveEvents(events) && saveCustomer(customer)) {
            LOGGER.info(
                    "Билет успешно куплен: мероприятие id={}, покупатель id={}, цена={}",
                    eventId,
                    customer.getId(),
                    event.getTicketPrice()
            );
            ticketsSold.increment();
            return succeed();
        }
        LOGGER.error(
                "Ошибка покупки билета: не удалось сохранить данные, мероприятие id={}, покупатель id={}",
                eventId,
                customer.getId()
        );
        return fail();
    }

    public boolean returnTicket(int eventId, Customer customer) {
        operations.increment();
        LOGGER.info(
                "Запрос на возврат билета: мероприятие id={}, покупатель id={}",
                eventId,
                customer.getId()
        );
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

        List<Ticket> tickets = event.getTickets();
        if (tickets == null || tickets.isEmpty()) {
            LOGGER.warn(
                    "Нет билета для возврата: мероприятие id={}, покупатель id={}",
                    eventId,
                    customer.getId()
            );
            return fail();
        }

        Ticket ticket = tickets.stream()
                .filter(t -> !t.isAvailbale()
                        && t.getCustomer() != null
                        && t.getCustomer().getId() != null
                        && t.getCustomer().getId().equals(customer.getId()))
                .findFirst()
                .orElse(null);
        if (ticket == null) {
            LOGGER.warn(
                    "Нет билета для возврата: мероприятие id={}, покупатель id={}",
                    eventId,
                    customer.getId()
            );
            return fail();
        }

        tickets.remove(ticket);
        customer.setBalance(customer.getBalance() + ticket.getPrice());

        if (saveEvents(events) && saveCustomer(customer)) {
            LOGGER.info(
                    "Билет успешно возвращён: мероприятие id={}, покупатель id={}, сумма={}",
                    eventId,
                    customer.getId(),
                    ticket.getPrice()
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
