package de.sty.fileserv.core;

import java.util.Map;

/**
 * Factory for creating Storage instances.
 */
public interface StorageFactory {
    /**
     * Unique name of the storage type (e.g., "file", "db").
     */
    String getType();

    /**
     * Creates a Storage with the given configuration.
     * @param config A map of configuration options.
     * @return A Storage instance.
     */
    Storage create(Map<String, String> config);
}
