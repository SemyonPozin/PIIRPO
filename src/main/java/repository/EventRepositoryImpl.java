package repository;

import domain.Event;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.List;

public class EventRepositoryImpl implements EventRepository {
    private static final Logger LOGGER = LoggerFactory.getLogger(EventRepositoryImpl.class);

    @Override
    public List<Event> getAll() throws IOException, ClassNotFoundException {
        try (ObjectInputStream ois = new ObjectInputStream(
                new FileInputStream(StoragePaths.eventsFile())
        )) {
            return (List<Event>) ois.readObject();
        }
    }

    @Override
    public boolean add(Event event) {
        List<Event> events;
        try {
            events = new ArrayList<>(this.getAll());
        } catch (IOException | ClassNotFoundException e) {
            LOGGER.error("Не удалось прочитать мероприятия из {}", StoragePaths.eventsFile(), e);
            return false;
        }

        try (ObjectOutputStream ois = new ObjectOutputStream(
                new FileOutputStream(StoragePaths.eventsFile())
        )) {
            event.setId(events.size() + 1);
            events.add(event);
            ois.writeObject(events);
            return true;
        } catch (IOException e) {
            LOGGER.error("Не удалось сохранить мероприятие в {}", StoragePaths.eventsFile(), e);
            return false;
        }
    }
}
