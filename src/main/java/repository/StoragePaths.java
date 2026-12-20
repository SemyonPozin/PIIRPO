package repository;

import java.nio.file.Path;

/**
 * Пути к файловому хранилищу (*.ser).
 * По умолчанию это ./src/main/java/Storage, как и раньше; другой каталог задаётся -Dapp.storage.dir=...
 * Нужно, чтобы развёрнутый JAR работал вне исходного проекта.
 */
public final class StoragePaths {
    public static final String STORAGE_DIR_PROPERTY = "app.storage.dir";
    public static final String DEFAULT_STORAGE_DIR = "./src/main/java/Storage";

    private StoragePaths() {
    }

    public static Path storageDir() {
        return Path.of(System.getProperty(STORAGE_DIR_PROPERTY, DEFAULT_STORAGE_DIR));
    }

    public static String eventsFile() {
        return storageDir().resolve("events.ser").toString();
    }

    public static String customersFile() {
        return storageDir().resolve("customers.ser").toString();
    }
}
