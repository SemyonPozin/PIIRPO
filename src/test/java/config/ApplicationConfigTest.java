package config;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class ApplicationConfigTest {

    @Test
    void loadsDevConfigFromExternalFile() {
        ApplicationConfig config = ApplicationConfig.fromFile(Path.of("config/dev.properties"));

        assertEquals("dev", config.getEnvironment());
        assertEquals(5, config.getEventMaxTickets());
        assertEquals(2, config.getOrderMaxTickets());
    }

    @Test
    void loadsTestConfigWithDifferentLimits() {
        ApplicationConfig config = ApplicationConfig.fromFile(Path.of("config/test.properties"));

        assertEquals("test", config.getEnvironment());
        assertEquals(100, config.getEventMaxTickets());
        assertEquals(5, config.getOrderMaxTickets());
    }

    @Test
    void systemPropertyHasPriorityOverEnvironmentVariable() {
        ApplicationConfig config = ApplicationConfig.load("config/test.properties", "config/dev.properties");

        assertEquals("test", config.getEnvironment());
    }

    @Test
    void environmentVariableIsUsedWhenSystemPropertyIsMissing() {
        ApplicationConfig config = ApplicationConfig.load(null, "config/dev.properties");

        assertEquals("dev", config.getEnvironment());
    }

    @Test
    void failsWhenPathIsNotSet() {
        ConfigurationException ex = assertThrows(ConfigurationException.class,
                () -> ApplicationConfig.load(null, " "));

        assertTrue(ex.getMessage().contains("не задан путь"), ex.getMessage());
    }

    @Test
    void failsWhenFileDoesNotExist() {
        ConfigurationException ex = assertThrows(ConfigurationException.class,
                () -> ApplicationConfig.fromFile(Path.of("config/missing.properties")));

        assertTrue(ex.getMessage().contains("не найден"), ex.getMessage());
    }

    @Test
    void failsWhenRequiredParameterIsMissing() {
        Properties properties = validProperties();
        properties.remove(ApplicationConfig.ORDER_MAX_TICKETS_KEY);

        ConfigurationException ex = assertThrows(ConfigurationException.class,
                () -> ApplicationConfig.fromProperties(properties));

        assertTrue(ex.getMessage().contains("order.max.tickets"), ex.getMessage());
    }

    @Test
    void failsWhenNumberContainsText() {
        Properties properties = validProperties();
        properties.setProperty(ApplicationConfig.EVENT_MAX_TICKETS_KEY, "abc");

        ConfigurationException ex = assertThrows(ConfigurationException.class,
                () -> ApplicationConfig.fromProperties(properties));

        assertTrue(ex.getMessage().contains("целым числом"), ex.getMessage());
    }

    @Test
    void failsWhenEventTicketsAreNegative() {
        Properties properties = validProperties();
        properties.setProperty(ApplicationConfig.EVENT_MAX_TICKETS_KEY, "-3");

        ConfigurationException ex = assertThrows(ConfigurationException.class,
                () -> ApplicationConfig.fromProperties(properties));

        assertTrue(ex.getMessage().contains("больше 0"), ex.getMessage());
    }

    @Test
    void failsWhenOrderLimitIsZero() {
        Properties properties = validProperties();
        properties.setProperty(ApplicationConfig.ORDER_MAX_TICKETS_KEY, "0");

        ConfigurationException ex = assertThrows(ConfigurationException.class,
                () -> ApplicationConfig.fromProperties(properties));

        assertTrue(ex.getMessage().contains("больше 0"), ex.getMessage());
    }

    @Test
    void failsWhenOrderLimitExceedsEventTickets() {
        Properties properties = validProperties();
        properties.setProperty(ApplicationConfig.ORDER_MAX_TICKETS_KEY, "10");

        assertThrows(ConfigurationException.class, () -> ApplicationConfig.fromProperties(properties));
    }

    @Test
    void failsWhenEnvironmentIsUnsupported() {
        Properties properties = validProperties();
        properties.setProperty(ApplicationConfig.ENVIRONMENT_KEY, "prod");

        ConfigurationException ex = assertThrows(ConfigurationException.class,
                () -> ApplicationConfig.fromProperties(properties));

        assertTrue(ex.getMessage().contains("неподдерживаемое окружение"), ex.getMessage());
    }

    private static Properties validProperties() {
        Properties properties = new Properties();
        properties.setProperty(ApplicationConfig.ENVIRONMENT_KEY, "dev");
        properties.setProperty(ApplicationConfig.EVENT_MAX_TICKETS_KEY, "5");
        properties.setProperty(ApplicationConfig.ORDER_MAX_TICKETS_KEY, "2");
        return properties;
    }
}
