package service;

import config.ApplicationConfig;
import domain.Event;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import domain.Ticket;
import repository.EventRepository;

import java.io.IOException;
import java.text.MessageFormat;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.InputMismatchException;
import java.util.List;
import java.util.Scanner;

public class EventService {
    private static final Logger LOGGER = LoggerFactory.getLogger(EventService.class);

    private final EventRepository eventRepository;
    private final ApplicationConfig config;

    public EventService(EventRepository eventRepository, ApplicationConfig config) {
        this.eventRepository = eventRepository;
        this.config = config;
    }

    public boolean addEvent() {
        try {
            Scanner scanner = new Scanner(System.in);
            System.out.println("Введите имя");
            String name = scanner.nextLine();
            DateTimeFormatter formatter = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm");

            System.out.println("Введите дату и время в формате ДД-ММ-ГГГГ ЧЧ:ММ");
            String dateInput = scanner.nextLine();
            LocalDateTime dateTime = LocalDateTime.parse(dateInput, formatter);

            System.out.println("Введите количество билетов (максимум " + config.getEventMaxTickets() + ")");
            int count = scanner.nextInt();

            System.out.println("Введите цену билета");
            double ticketPrice = scanner.nextDouble();

            return addEvent(name, dateTime, count, ticketPrice);
        } catch (DateTimeParseException e) {
            LOGGER.warn("Мероприятие не создано: некорректная дата '{}'", e.getParsedString());
            System.out.println("Некорректная дата, нужен формат ДД-ММ-ГГГГ ЧЧ:ММ");
        } catch (InputMismatchException e) {
            LOGGER.warn("Мероприятие не создано: количество или цена введены не числом");
            System.out.println("Количество и цена должны быть числами");
        }

        return false;
    }

    /**
     * Создаёт мероприятие, если количество билетов укладывается в лимит event.max.tickets из конфигурации.
     */
    public boolean addEvent(String name, LocalDateTime dateTime, int count, double ticketPrice) {
        if (count <= 0 || count > config.getEventMaxTickets()) {
            LOGGER.warn(
                    "Мероприятие не создано: билетов {}, допустимо от 1 до {} (event.max.tickets, окружение {})",
                    count,
                    config.getEventMaxTickets(),
                    config.getEnvironment()
            );
            System.out.println("Количество билетов должно быть от 1 до " + config.getEventMaxTickets());
            return false;
        }
        Event event = new Event(
                new ArrayList<Ticket>(count),
                dateTime,
                name,
                count,
                ticketPrice
        );
        return eventRepository.add(event);
    }

    public void getEvents() {
        List<Event> events = new ArrayList<>();
        try {
            events = eventRepository.getAll();
        } catch (IOException | ClassNotFoundException e) {
            LOGGER.error("Не удалось прочитать список мероприятий", e);
            System.out.println("Не удалось прочитать список мероприятий");
        }
        if (events.isEmpty()) {
            System.out.println("Пока не событий");
            return;
        }
        for (var event : events) {
            String template = "событие {0}\n{1}\nСостоится {2}\nСвободных мест{3}\n";
            long soldTickets = 0;
            if (event.tickets != null) {
                soldTickets = event.tickets.stream()
                        .filter(ticket -> !ticket.isAvailbale())
                        .count();
            }
            long availableTickets = event.ticketsCount - soldTickets;
            System.out.println(MessageFormat.format(
                    template,
                    event.getId(),
                    event.getName(),
                    event.getDate(),
                    availableTickets
            ));
        }
    }
}
