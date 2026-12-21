package notification;

/**
 * Внешняя зависимость: уведомление покупателя. Для приложения это дополнительная операция:
 * её отказ не отменяет уже выполненную покупку.
 */
public interface NotificationService {
    void sendNotification(String message);
}
