package metrics;

import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;

/**
 * Общий registry метрик приложения.
 * Все метрики регистрируются здесь, а REGISTRY.scrape() отдаёт их в формате Prometheus.
 */
public final class AppMetrics {
    public static final PrometheusMeterRegistry REGISTRY =
            new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);

    private AppMetrics() {
    }
}
