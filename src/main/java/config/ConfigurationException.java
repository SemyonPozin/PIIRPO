package config;

/**
 * Ошибка конфигурации: файл не найден, обязательный параметр отсутствует или имеет недопустимое значение.
 */
public class ConfigurationException extends RuntimeException {
    public ConfigurationException(String message) {
        super(message);
    }

    public ConfigurationException(String message, Throwable cause) {
        super(message, cause);
    }
}
