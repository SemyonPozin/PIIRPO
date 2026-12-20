package demo;

import config.ApplicationConfig;
import org.junit.jupiter.api.Test;
import repository.StoragePaths;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class DemoScenarioTest {

    @Test
    void devScenarioPassesWithDevLimits() throws Exception {
        String output = runScenario("config/dev.properties");

        assertTrue(output.contains("SMOKE TEST PASSED (environment=dev)"), output);
        assertTrue(output.contains("Купить 3 билетов одним заказом (больше лимита заказа)"), output);
        assertFalse(output.contains("[FAIL]"), output);
    }

    @Test
    void testScenarioUsesTestLimits() throws Exception {
        String output = runScenario("config/test.properties");

        assertTrue(output.contains("SMOKE TEST PASSED (environment=test)"), output);
        assertTrue(output.contains("Купить 6 билетов одним заказом (больше лимита заказа)"), output);
    }

    @Test
    void scenarioDoesNotChangeStorageForOtherCode() throws Exception {
        runScenario("config/dev.properties");

        assertNull(System.getProperty(StoragePaths.STORAGE_DIR_PROPERTY));
    }

    private static String runScenario(String configPath) throws Exception {
        ApplicationConfig config = ApplicationConfig.fromFile(Path.of(configPath));
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        int exitCode = new DemoScenario(config, new PrintStream(buffer, true, StandardCharsets.UTF_8)).run();
        String output = buffer.toString(StandardCharsets.UTF_8);
        assertEquals(DemoScenario.EXIT_OK, exitCode, output);
        return output;
    }
}
