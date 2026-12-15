package config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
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

    /** Секрет: ключ доступа к отмене заказа. Передаётся только переменной окружения или локальным файлом. */
    public static final String ORDER_CANCEL_KEY_ENV_VARIABLE = "APP_CANCEL_KEY";
    public static final String ORDER_CANCEL_KEY = "order.cancel.key";
    /** Локальный файл с секретами: в .gitignore, в Git не попадает. */
    public static final Path LOCAL_SECRETS_FILE = Path.of("config", "secrets.local.properties");

    private static final Set<String> SUPPORTED_ENVIRONMENTS = Set.of("dev", "test");
    private static final List<String> REQUIRED_KEYS =
            List.of(ENVIRONMENT_KEY, EVENT_MAX_TICKETS_KEY, ORDER_MAX_TICKETS_KEY);
    private static final Logger LOGGER = LoggerFactory.getLogger(ApplicationConfig.class);

    private final String environment;
    private final int eventMaxTickets;
    private final int orderMaxTickets;
    // Значение секрета не логируется и не отдаётся наружу геттером: его можно только сравнить.
    private final String orderCancelKey;

    private ApplicationConfig(String environment, int eventMaxTickets, int orderMaxTickets, String orderCancelKey) {
        this.environment = environment;
        this.eventMaxTickets = eventMaxTickets;
        this.orderMaxTickets = orderMaxTickets;
        this.orderCancelKey = orderCancelKey;
    }

    /**
     * Загружает конфигурацию по пути из -Dapp.config или, если оно не задано, из APP_CONFIG,
     * и ключ отмены заказа из APP_CANCEL_KEY или config/secrets.local.properties.
     */
    public static ApplicationConfig load() {
        ApplicationConfig config = load(System.getProperty(CONFIG_PROPERTY), System.getenv(CONFIG_ENV_VARIABLE));
        return config.withOrderCancelKey(
                resolveOrderCancelKey(System.getenv(ORDER_CANCEL_KEY_ENV_VARIABLE), LOCAL_SECRETS_FILE)
        );
    }

    /**
     * Ищет ключ отмены заказа: сначала переменная окружения (так его передаёт Jenkins Credentials),
     * затем локальный файл секретов. Если ключа нет, возвращает null: отмена заказов будет недоступна,
     * фиктивное значение не подставляется.
     */
    static String resolveOrderCancelKey(String envValue, Path localSecretsFile) {
        if (!isBlank(envValue)) {
            LOGGER.info("Ключ отмены заказа: задан (источник: переменная окружения {})",
                    ORDER_CANCEL_KEY_ENV_VARIABLE);
            return envValue.trim();
        }
        if (Files.isRegularFile(localSecretsFile)) {
            Properties secrets = new Properties();
            try (Reader reader = Files.newBufferedReader(localSecretsFile, StandardCharsets.UTF_8)) {
                secrets.load(reader);
            } catch (IOException ex) {
                throw reject("не удалось прочитать файл секретов " + localSecretsFile.toAbsolutePath());
            }
            String value = secrets.getProperty(ORDER_CANCEL_KEY);
            if (!isBlank(value)) {
                LOGGER.info("Ключ отмены заказа: задан (источник: локальный файл {})", localSecretsFile);
                return value.trim();
            }
        }
        LOGGER.warn("Ключ отмены заказа не задан ({} или {}): отмена заказов недоступна",
                ORDER_CANCEL_KEY_ENV_VARIABLE, localSecretsFile);
        return null;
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
        if (properties.containsKey(ORDER_CANCEL_KEY)) {
            throw reject("секрет " + ORDER_CANCEL_KEY + " нельзя хранить в общем файле конфигурации: "
                    + "передайте его через " + ORDER_CANCEL_KEY_ENV_VARIABLE + " или " + LOCAL_SECRETS_FILE);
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
        return new ApplicationConfig(environment, eventMaxTickets, orderMaxTickets, null);
    }

    /**
     * Копия конфигурации с ключом отмены заказа (null или пустая строка - ключа нет).
     */
    public ApplicationConfig withOrderCancelKey(String key) {
        return new ApplicationConfig(environment, eventMaxTickets, orderMaxTickets, isBlank(key) ? null : key);
    }

    /** Задан ли ключ отмены заказа. Само значение наружу не отдаётся. */
    public boolean hasOrderCancelKey() {
        return orderCancelKey != null;
    }

    /**
     * Сравнивает введённый ключ с настроенным. Сравнение за постоянное время, чтобы не подсказывать
     * по времени ответа, сколько символов совпало.
     */
    public boolean isValidOrderCancelKey(String providedKey) {
        if (orderCancelKey == null || providedKey == null) {
            return false;
        }
        return MessageDigest.isEqual(
                orderCancelKey.getBytes(StandardCharsets.UTF_8),
                providedKey.trim().getBytes(StandardCharsets.UTF_8)
        );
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
