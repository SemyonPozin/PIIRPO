package config;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Проверка конфигурации без запуска интерактивного меню (этап Config Check в Jenkins).
 *
 * <p>Загружает файл из -Dapp.config / APP_CONFIG тем же {@link ApplicationConfig}, что и приложение,
 * и печатает итоговые значения. При ошибке конфигурации завершается с кодом 1, и этап Pipeline падает.
 *
 * <pre>
 * java -Dapp.config=config/dev.properties -cp "target/laba2-1.0-SNAPSHOT.jar;target/dependency/*" config.ConfigCheck
 * </pre>
 */
public final class ConfigCheck {
    private ConfigCheck() {
    }

    public static void main(String[] args) {
        // UTF-8, как у Logback: иначе русский текст ошибки в консоли Windows/Jenkins искажается.
        PrintStream out = new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8);
        PrintStream err = new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8);
        boolean requireCancelKey = Arrays.asList(args).contains("--require-cancel-key");
        ApplicationConfig config;
        try {
            config = ApplicationConfig.load();
        } catch (ConfigurationException ex) {
            err.println("CONFIG CHECK FAILED: " + ex.getMessage());
            System.exit(1);
            return;
        }
        if (requireCancelKey && !config.hasOrderCancelKey()) {
            err.println("CONFIG CHECK FAILED: секрет " + ApplicationConfig.ORDER_CANCEL_KEY + " не передан (ожидается "
                    + ApplicationConfig.ORDER_CANCEL_KEY_ENV_VARIABLE + " из Jenkins Credentials)");
            System.exit(1);
            return;
        }
        out.println("CONFIG CHECK OK");
        out.println("  " + ApplicationConfig.ENVIRONMENT_KEY + " = " + config.getEnvironment());
        out.println("  " + ApplicationConfig.EVENT_MAX_TICKETS_KEY + " = " + config.getEventMaxTickets());
        out.println("  " + ApplicationConfig.ORDER_MAX_TICKETS_KEY + " = " + config.getOrderMaxTickets());
        // Значение секрета не печатается: только факт, что он задан.
        out.println("  " + ApplicationConfig.ORDER_CANCEL_KEY + " = "
                + (config.hasOrderCancelKey() ? "****** (задан)" : "не задан"));
    }
}
