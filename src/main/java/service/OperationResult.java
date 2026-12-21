package service;

import java.util.Locale;

/**
 * Результат операции с билетами: успех или конкретная причина отказа.
 * Ожидаемые ошибки бизнес-логики возвращаются как результат, а не исключение:
 * вызывающий код показывает пользователю message, а reason попадает в метрику application_errors_total.
 */
public enum OperationResult {
    SUCCESS("Операция выполнена успешно"),
    INVALID_QUANTITY("Количество билетов должно быть больше 0"),
    ORDER_LIMIT_EXCEEDED("Превышен лимит билетов в одном заказе (order.max.tickets)"),
    EVENT_NOT_FOUND("Мероприятие не найдено"),
    NOT_ENOUGH_SEATS("Недостаточно свободных мест на мероприятии"),
    NOT_ENOUGH_MONEY("Недостаточно средств на балансе"),
    ALREADY_HAS_TICKET("У покупателя уже есть билет на это мероприятие"),
    NO_TICKET("Нет билетов для возврата"),
    CANCEL_NOT_CONFIGURED("Отмена заказов недоступна: ключ доступа не настроен"),
    INVALID_CANCEL_KEY("Неверный ключ доступа к отмене заказа"),
    STORAGE_ERROR("Техническая ошибка хранилища, операция не выполнена");

    private final String message;

    OperationResult(String message) {
        this.message = message;
    }

    public boolean isSuccess() {
        return this == SUCCESS;
    }

    public String getMessage() {
        return message;
    }

    /** Значение метки reason в метриках, например not_enough_seats. */
    public String getReason() {
        return name().toLowerCase(Locale.ROOT);
    }
}
