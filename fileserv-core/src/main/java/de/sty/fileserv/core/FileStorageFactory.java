package de.sty.fileserv.core;

import java.nio.file.Paths;
import java.util.Map;

/**
 * Factory for creating FileStorage instances.
 */
public class FileStorageFactory implements StorageFactory {
    @Override
    public String getType() {
        return "file";
    }

    @Override
    public Storage create(Map<String, String> config) {
        String dataDir = config.getOrDefault("data", "data");
        return new FileStorage(Paths.get(dataDir));
    }
}
