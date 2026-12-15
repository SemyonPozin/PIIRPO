package config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.Set;

/**
 * Настройки приложения, загруженные из внешнего файла config/*.properties.
 *
 * <p>Путь к файлу выбирается при запуске:
 * <ol>
 *     <li>системное свойство {@code -Dapp.config=config/dev.properties} (приоритет выше);</li>
 *     <li>переменная окружения {@code APP_CONFIG=config/dev.properties}.</li>
 * </ol>
 *
 * <p>Все параметры обязательные: значений по умолчанию нет, потому что лимиты влияют на продажу билетов
 * и подставлять вместо них произвольные числа небезопасно. При любой ошибке выбрасывается
 * {@link ConfigurationException} с понятным сообщением.
 */
public final class ApplicationConfig {
    public static final String CONFIG_PROPERTY = "app.config";
    public static final String CONFIG_ENV_VARIABLE = "APP_CONFIG";

    public static final String ENVIRONMENT_KEY = "app.environment";
    public static final String EVENT_MAX_TICKETS_KEY = "event.max.tickets";
    public static final String ORDER_MAX_TICKETS_KEY = "order.max.tickets";

    private static final Set<String> SUPPORTED_ENVIRONMENTS = Set.of("dev", "test");
    private static final List<String> REQUIRED_KEYS =
            List.of(ENVIRONMENT_KEY, EVENT_MAX_TICKETS_KEY, ORDER_MAX_TICKETS_KEY);
    private static final Logger LOGGER = LoggerFactory.getLogger(ApplicationConfig.class);

    private final String environment;
    private final int eventMaxTickets;
    private final int orderMaxTickets;

    private ApplicationConfig(String environment, int eventMaxTickets, int orderMaxTickets) {
        this.environment = environment;
        this.eventMaxTickets = eventMaxTickets;
        this.orderMaxTickets = orderMaxTickets;
    }

    /**
     * Загружает конфигурацию по пути из -Dapp.config или, если оно не задано, из APP_CONFIG.
     */
    public static ApplicationConfig load() {
        return load(System.getProperty(CONFIG_PROPERTY), System.getenv(CONFIG_ENV_VARIABLE));
    }

    static ApplicationConfig load(String propertyPath, String envPath) {
        String path;
        String source;
        if (!isBlank(propertyPath)) {
            path = propertyPath.trim();
            source = "системное свойство -D" + CONFIG_PROPERTY;
        } else if (!isBlank(envPath)) {
            path = envPath.trim();
            source = "переменная окружения " + CONFIG_ENV_VARIABLE;
        } else {
            throw reject("не задан путь к файлу конфигурации: укажите -D" + CONFIG_PROPERTY
                    + "=config/dev.properties или переменную окружения " + CONFIG_ENV_VARIABLE);
        }
        LOGGER.info("Файл конфигурации: {} (источник: {})", path, source);
        return fromFile(Path.of(path));
    }

    /**
     * Читает и проверяет конфигурацию из указанного файла.
     */
    public static ApplicationConfig fromFile(Path file) {
        if (!Files.isRegularFile(file)) {
            throw reject("файл конфигурации не найден: " + file.toAbsolutePath());
        }
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (IOException ex) {
            LOGGER.error("Конфигурация отклонена: не удалось прочитать файл {}", file.toAbsolutePath(), ex);
            throw new ConfigurationException("Не удалось прочитать файл конфигурации: " + file.toAbsolutePath(), ex);
        }
        ApplicationConfig config = fromProperties(properties);
        LOGGER.info(
                "Конфигурация загружена: окружение={}, {}={}, {}={}",
                config.environment,
                EVENT_MAX_TICKETS_KEY,
                config.eventMaxTickets,
                ORDER_MAX_TICKETS_KEY,
                config.orderMaxTickets
        );
        return config;
    }

    /**
     * Проверяет набор параметров и преобразует их в типизированные значения.
     */
    public static ApplicationConfig fromProperties(Properties properties) {
        List<String> missing = REQUIRED_KEYS.stream()
                .filter(key -> isBlank(properties.getProperty(key)))
                .toList();
        if (!missing.isEmpty()) {
            throw reject("отсутствуют обязательные параметры: " + String.join(", ", missing));
        }

        String environment = properties.getProperty(ENVIRONMENT_KEY).trim();
        if (!SUPPORTED_ENVIRONMENTS.contains(environment)) {
            throw reject("неподдерживаемое окружение " + ENVIRONMENT_KEY + "=" + environment
                    + ", допустимые значения: dev, test");
        }
        LOGGER.info("Выбрано окружение: {}", environment);

        int eventMaxTickets = readPositiveInt(properties, EVENT_MAX_TICKETS_KEY);
        int orderMaxTickets = readPositiveInt(properties, ORDER_MAX_TICKETS_KEY);
        if (orderMaxTickets > eventMaxTickets) {
            throw reject(ORDER_MAX_TICKETS_KEY + "=" + orderMaxTickets + " не может быть больше "
                    + EVENT_MAX_TICKETS_KEY + "=" + eventMaxTickets);
        }
        return new ApplicationConfig(environment, eventMaxTickets, orderMaxTickets);
    }

    private static int readPositiveInt(Properties properties, String key) {
        String raw = properties.getProperty(key).trim();
        int value;
        try {
            value = Integer.parseInt(raw);
        } catch (NumberFormatException ex) {
            throw reject(key + " должен быть целым числом, получено: '" + raw + "'");
        }
        if (value <= 0) {
            throw reject(key + " должен быть больше 0, получено: " + value);
        }
        return value;
    }

    private static ConfigurationException reject(String reason) {
        LOGGER.error("Конфигурация отклонена: {}", reason);
        return new ConfigurationException("Ошибка конфигурации: " + reason);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /** Название окружения: dev или test. */
    public String getEnvironment() {
        return environment;
    }

    /** Максимальное количество билетов, которое можно выставить на одно мероприятие. */
    public int getEventMaxTickets() {
        return eventMaxTickets;
    }

    /** Максимальное количество билетов в одном заказе. */
    public int getOrderMaxTickets() {
        return orderMaxTickets;
    }
}
