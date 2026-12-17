package de.sty.fileserv.storage.db;

import de.sty.fileserv.core.Storage;
import de.sty.fileserv.core.StorageFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.sqlite.SQLiteDataSource;

import java.util.Map;

/**
 * Factory for creating DbStorage instances.
 */
public class DbStorageFactory implements StorageFactory {
    private static final Logger LOG = LoggerFactory.getLogger(DbStorageFactory.class);

    @Override
    public String getType() {
        return "db";
    }

    @Override
    public Storage create(Map<String, String> config) {
        String url = config.getOrDefault("url", "jdbc:sqlite:fileserv.db");
        LOG.info("Creating DbStorage with URL: {}", url);
        SQLiteDataSource ds = new SQLiteDataSource();
        ds.setUrl(url);
        return new DbStorage(ds);
    }

}
