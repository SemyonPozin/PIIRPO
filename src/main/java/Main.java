import config.ApplicationConfig;
import config.ConfigurationException;
import demo.DemoScenario;
import domain.Customer;
import metrics.AppMetrics;
import metrics.MetricsServer;
import repository.EventRepositoryImpl;
import service.CustomerService;
import service.EventService;
import service.TicketService;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Scanner;

//TIP To <b>Run</b> code, press <shortcut actionId="Run"/> or
// click the <icon src="AllIcons.Actions.Execute"/> icon in the gutter.
public class Main {
    public static void main(String[] args) throws IOException {
        // Конфигурация: -Dapp.config=config/dev.properties или переменная окружения APP_CONFIG.
        // Проверяется до запуска основной логики; при ошибке приложение не стартует.
        ApplicationConfig config;
        try {
            config = ApplicationConfig.load();
        } catch (ConfigurationException ex) {
            new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8)
                    .println(ex.getMessage());
            System.exit(1);
            return;
        }
        // Режим smoke-теста для Jenkins (ЛР №8): сценарий без меню, код завершения = результат проверки.
        if (Arrays.asList(args).contains("--demo")) {
            System.exit(new DemoScenario(config).run());
            return;
        }
        System.out.println("Окружение: " + config.getEnvironment()
                + ", билетов на мероприятие не больше " + config.getEventMaxTickets()
                + ", билетов в заказе не больше " + config.getOrderMaxTickets()
                + ", отмена заказов " + (config.hasOrderCancelKey() ? "доступна" : "недоступна (ключ не задан)"));

        // Порт можно поменять: -Dmetrics.port=9091 (по умолчанию 8081)
        int port = Integer.getInteger("metrics.port", MetricsServer.DEFAULT_PORT);
        MetricsServer metricsServer = MetricsServer.start(port, AppMetrics.REGISTRY);
        System.out.println("Метрики: http://localhost:" + metricsServer.getPort() + "/metrics");
        try {
            runMenu(config);
        } finally {
            metricsServer.stop();
        }
    }

    private static void runMenu(ApplicationConfig config) {
        EventService eventService = new EventService(new EventRepositoryImpl(), config);
        TicketService ticketService = new TicketService(config);

        Scanner scanner = new Scanner(System.in);
        System.out.println("Добро пожаловать");
        System.out.println("Введите логин");
        String login = scanner.nextLine();
        CustomerService customerService = new CustomerService();
        Customer customer = customerService.login(login);

        int option = -1;
        while (option != 0) {
            System.out.println("1 чтобы посмотреть доступные мероприятия и их места");
            System.out.println("2 чтобы купить билет");
            System.out.println("3 чтобы отменить билет");
            System.out.println("4 чтобы добавить мероприятие");
            System.out.println("5 чтобы пополнить баланс");
            System.out.println("0 чтобы выйти");
            option = scanner.nextInt();
            if (option == 1) {
                eventService.getEvents();
            } else if (option == 2) {
                System.out.println("Введите нзвание мероприятия");
                int eventId = scanner.nextInt();
                System.out.println("Сколько билетов купить (максимум " + config.getOrderMaxTickets() + ")");
                int quantity = scanner.nextInt();
                if (ticketService.buy(eventId, customer, quantity)) {
                    System.out.println("Билеты куплены");
                } else {
                    System.out.println("Покупка не выполнена, подробности в логе");
                }
            } else if (option == 3) {
                System.out.println("Введите нзвание мероприятия");
                int eventId = scanner.nextInt();
                System.out.println("Введите ключ доступа к отмене заказа");
                String cancelKey = scanner.next();
                if (ticketService.returnTicket(eventId, customer, cancelKey)) {
                    System.out.println("Заказ отменён, деньги возвращены");
                } else {
                    System.out.println("Отмена не выполнена, подробности в логе");
                }
            } else if (option == 4) {
                if (eventService.addEvent()) {
                    System.out.println("Успешно добавлено");
                } else {
                    System.out.println("Ошибка добавления");
                }
            } else if (option == 5) {
                customerService.topUp(customer);
            }
        }
    }

}