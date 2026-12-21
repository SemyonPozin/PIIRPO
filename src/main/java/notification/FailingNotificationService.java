package notification;

/**
 * Имитация недоступной службы уведомлений (Failure Simulation): всегда выбрасывает исключение.
 * Используется в тестах надёжности и в сценарии --simulate.
 */
public class FailingNotificationService implements NotificationService {

    @Override
    public void sendNotification(String message) {
        throw new IllegalStateException("Notification service is unavailable");
    }
}
