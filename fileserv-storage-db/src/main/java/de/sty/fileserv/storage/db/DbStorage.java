package de.sty.fileserv.storage.db;

import de.sty.fileserv.core.Storage;
import de.sty.fileserv.core.StorageResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.sql.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Implementation of Storage that uses a database (SQLite) for storing metadata and file contents.
 */
public class DbStorage implements Storage {
    private static final Logger LOG = LoggerFactory.getLogger(DbStorage.class);
    private final DataSource dataSource;

    /**
     * Creates a new DbStorage with the given DataSource.
     * @param dataSource The DataSource to use.
     */
    public DbStorage(DataSource dataSource) {
        LOG.info("Creating DbStorage with DataSource: {}", dataSource);
        this.dataSource = dataSource;
        initDb();
    }

    private void initDb() {
        LOG.debug("Initializing database");
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement()) {
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS files (
                    path TEXT PRIMARY KEY,
                    content BLOB,
                    is_directory BOOLEAN,
                    last_modified TIMESTAMP)""");
            
            // Ensure root exists
            stmt.execute("INSERT OR IGNORE INTO files (path, is_directory, last_modified) VALUES ('/', true, CURRENT_TIMESTAMP)");
        } catch (SQLException e) {
            LOG.error("Failed to initialize database for datasource {}", dataSource, e);
            throw new RuntimeException("Could not initialize database for datasource " + dataSource, e);
        }
    }

    @Override
    public StorageResource resolve(String path) {
        String normalizedPath = normalizePath(path);
        return new DbStorageResource(normalizedPath);
    }

    private String normalizePath(String path) {
        if (path == null || path.isEmpty() || path.equals("/")) return "/";
        if (!path.startsWith("/")) path = "/" + path;
        if (path.endsWith("/") && path.length() > 1) path = path.substring(0, path.length() - 1);
        return path;
    }

    @Override
    public boolean put(String path, InputStream in) throws IOException {
        String normalizedPath = normalizePath(path);
        LOG.debug("PUT: path={} (normalized={})", path, normalizedPath);
        byte[] data = in.readAllBytes();
        Instant now = Instant.now();

        // Ensure parents exist
        mkParents(normalizedPath);

        try (Connection conn = dataSource.getConnection()) {
            boolean existed;
            try (PreparedStatement check = conn.prepareStatement("SELECT 1 FROM files WHERE path = ?")) {
                check.setString(1, normalizedPath);
                try (ResultSet rs = check.executeQuery()) {
                    existed = rs.next();
                }
            }

            if (existed) {
                LOG.debug("Updating existing resource: {}", normalizedPath);
                try (PreparedStatement update = conn.prepareStatement(
                        "UPDATE files SET content = ?, is_directory = false, last_modified = ? WHERE path = ?")) {
                    update.setBytes(1, data);
                    update.setTimestamp(2, Timestamp.from(now));
                    update.setString(3, normalizedPath);
                    update.executeUpdate();
                }
            } else {
                LOG.debug("Creating new resource: {}", normalizedPath);
                try (PreparedStatement insert = conn.prepareStatement(
                        "INSERT INTO files (path, content, is_directory, last_modified) VALUES (?, ?, false, ?)")) {
                    insert.setString(1, normalizedPath);
                    insert.setBytes(2, data);
                    insert.setTimestamp(3, Timestamp.from(now));
                    insert.executeUpdate();
                }
            }
            LOG.debug("PUT finished: path={} existed={}", normalizedPath, existed);
            return !existed;
        } catch (SQLException e) {
            LOG.error("DB error during PUT: path={}", normalizedPath, e);
            throw new IOException("DB error", e);
        }
    }

    protected void mkParents(String path) throws IOException {
        int idx = path.lastIndexOf('/');
        if (idx > 0) {
            String parent = path.substring(0, idx);
            mkcol(parent);
        }
    }

    @Override
    public void delete(String path) throws IOException {
        String normalizedPath = normalizePath(path);
        LOG.debug("DELETE: path={} (normalized={})", path, normalizedPath);
        try (Connection conn = dataSource.getConnection()) {
            // Recursive delete
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM files WHERE path = ? OR path LIKE ?")) {
                ps.setString(1, normalizedPath);
                ps.setString(2, normalizedPath + "/%");
                int deleted = ps.executeUpdate();
                LOG.debug("DELETE finished: path={} deleted_rows={}", normalizedPath, deleted);
            }
        } catch (SQLException e) {
            LOG.error("DB error during DELETE: path={}", normalizedPath, e);
            throw new IOException("DB error", e);
        }
    }

    @Override
    public void mkcol(String path) throws IOException {
        String normalizedPath = normalizePath(path);
        LOG.debug("MKCOL: path={} (normalized={})", path, normalizedPath);
        if (normalizedPath.equals("/")) return;
        mkParents(normalizedPath);
        try (Connection conn = dataSource.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT OR IGNORE INTO files (path, is_directory, last_modified) VALUES (?, true, ?)")) {
                ps.setString(1, normalizedPath);
                ps.setTimestamp(2, Timestamp.from(Instant.now()));
                ps.executeUpdate();
                LOG.debug("MKCOL finished: path={}", normalizedPath);
            }
        } catch (SQLException e) {
            LOG.error("DB error during MKCOL: path={}", normalizedPath, e);
            throw new IOException("DB error", e);
        }
    }

    @Override
    public void move(String src, String dst) throws IOException {
        String nSrc = normalizePath(src);
        String nDst = normalizePath(dst);
        LOG.debug("MOVE: src={} dst={} (normalized src={} dst={})", src, dst, nSrc, nDst);
        
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            try {
                // Check if src is a directory
                boolean isDir = false;
                try (PreparedStatement ps = conn.prepareStatement("SELECT is_directory FROM files WHERE path = ?")) {
                    ps.setString(1, nSrc);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) isDir = rs.getBoolean(1);
                    }
                }

                if (isDir) {
                    LOG.debug("Moving directory: {} to {}", nSrc, nDst);
                    // Move directory and all children
                    try (PreparedStatement ps = conn.prepareStatement("SELECT path FROM files WHERE path = ? OR path LIKE ?")) {
                        ps.setString(1, nSrc);
                        ps.setString(2, nSrc + "/%");
                        List<String> paths = new ArrayList<>();
                        try (ResultSet rs = ps.executeQuery()) {
                            while (rs.next()) paths.add(rs.getString(1));
                        }
                        
                        for (String oldPath : paths) {
                            String newPath = nDst + oldPath.substring(nSrc.length());
                            try (PreparedStatement upd = conn.prepareStatement("UPDATE files SET path = ? WHERE path = ?")) {
                                upd.setString(1, newPath);
                                upd.setString(2, oldPath);
                                upd.executeUpdate();
                            }
                        }
                    }
                } else {
                    LOG.debug("Moving file: {} to {}", nSrc, nDst);
                    try (PreparedStatement ps = conn.prepareStatement("UPDATE files SET path = ? WHERE path = ?")) {
                        ps.setString(1, nDst);
                        ps.setString(2, nSrc);
                        ps.executeUpdate();
                    }
                }
                conn.commit();
                LOG.debug("MOVE finished: src={} dst={}", nSrc, nDst);
            } catch (SQLException e) {
                conn.rollback();
                LOG.error("DB error during MOVE: src={} dst={}", nSrc, nDst, e);
                throw e;
            } finally {
                conn.setAutoCommit(true);
            }
        } catch (SQLException e) {
            throw new IOException("DB error", e);
        }
    }

    @Override
    public void copy(String src, String dst) throws IOException {
        String nSrc = normalizePath(src);
        String nDst = normalizePath(dst);
        LOG.debug("COPY: src={} dst={} (normalized src={} dst={})", src, dst, nSrc, nDst);

        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            try {
                boolean isDir = false;
                try (PreparedStatement ps = conn.prepareStatement("SELECT is_directory FROM files WHERE path = ?")) {
                    ps.setString(1, nSrc);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) isDir = rs.getBoolean(1);
                    }
                }

                if (isDir) {
                    LOG.debug("Copying directory: {} to {}", nSrc, nDst);
                    try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM files WHERE path = ? OR path LIKE ?")) {
                        ps.setString(1, nSrc);
                        ps.setString(2, nSrc + "/%");
                        try (ResultSet rs = ps.executeQuery()) {
                            while (rs.next()) {
                                String oldPath = rs.getString("path");
                                String newPath = nDst + oldPath.substring(nSrc.length());
                                try (PreparedStatement ins = conn.prepareStatement(
                                        "INSERT OR REPLACE INTO files (path, content, is_directory, last_modified) VALUES (?, ?, ?, ?)")) {
                                    ins.setString(1, newPath);
                                    ins.setBytes(2, rs.getBytes("content"));
                                    ins.setBoolean(3, rs.getBoolean("is_directory"));
                                    ins.setTimestamp(4, rs.getTimestamp("last_modified"));
                                    ins.executeUpdate();
                                }
                            }
                        }
                    }
                } else {
                    LOG.debug("Copying file: {} to {}", nSrc, nDst);
                    try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM files WHERE path = ?")) {
                        ps.setString(1, nSrc);
                        try (ResultSet rs = ps.executeQuery()) {
                            if (rs.next()) {
                                try (PreparedStatement ins = conn.prepareStatement(
                                        "INSERT OR REPLACE INTO files (path, content, is_directory, last_modified) VALUES (?, ?, false, ?)")) {
                                    ins.setString(1, nDst);
                                    ins.setBytes(2, rs.getBytes("content"));
                                    ins.setTimestamp(3, rs.getTimestamp("last_modified"));
                                    ins.executeUpdate();
                                }
                            }
                        }
                    }
                }
                conn.commit();
                LOG.debug("COPY finished: src={} dst={}", nSrc, nDst);
            } catch (SQLException e) {
                conn.rollback();
                LOG.error("DB error during COPY: src={} dst={}", nSrc, nDst, e);
                throw e;
            } finally {
                conn.setAutoCommit(true);
            }
        } catch (SQLException e) {
            throw new IOException("DB error", e);
        }
    }

    @Override
    public String toString() {
        return "DbStorage(dataSource=" + dataSource + ")";
    }

    /**
     * Resource implementation for the database storage.
     */
    private class DbStorageResource implements StorageResource {
        private final String path;

        DbStorageResource(String path) {
            this.path = path;
        }

        @Override
        public String getPath() {
            return path;
        }

        @Override
        public boolean exists() {
            try (Connection conn = dataSource.getConnection();
                 PreparedStatement ps = conn.prepareStatement("SELECT 1 FROM files WHERE path = ?")) {
                ps.setString(1, path);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next();
                }
            } catch (SQLException e) {
                return false;
            }
        }

        @Override
        public boolean isDirectory() {
            try (Connection conn = dataSource.getConnection();
                 PreparedStatement ps = conn.prepareStatement("SELECT is_directory FROM files WHERE path = ?")) {
                ps.setString(1, path);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) return rs.getBoolean(1);
                }
            } catch (SQLException e) {
                // ignore
            }
            return false;
        }

        @Override
        public long size() throws IOException {
            try (Connection conn = dataSource.getConnection();
                 PreparedStatement ps = conn.prepareStatement("SELECT LENGTH(content) FROM files WHERE path = ?")) {
                ps.setString(1, path);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) return rs.getLong(1);
                }
            } catch (SQLException e) {
                throw new IOException(e);
            }
            return 0;
        }

        @Override
        public Instant lastModified() throws IOException {
            try (Connection conn = dataSource.getConnection();
                 PreparedStatement ps = conn.prepareStatement("SELECT last_modified FROM files WHERE path = ?")) {
                ps.setString(1, path);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) return rs.getTimestamp(1).toInstant();
                }
            } catch (SQLException e) {
                throw new IOException(e);
            }
            return Instant.EPOCH;
        }

        @Override
        public String etag() throws IOException {
            return "\"" + size() + "-" + lastModified().toEpochMilli() + "\"";
        }

        @Override
        public InputStream inputStream() throws IOException {
            try (Connection conn = dataSource.getConnection();
                 PreparedStatement ps = conn.prepareStatement("SELECT content FROM files WHERE path = ?")) {
                ps.setString(1, path);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        byte[] data = rs.getBytes(1);
                        return new ByteArrayInputStream(data != null ? data : new byte[0]);
                    }
                }
            } catch (SQLException e) {
                throw new IOException(e);
            }
            throw new IOException("Not found: " + path);
        }

        @Override
        public List<StorageResource> list() throws IOException {
            List<StorageResource> result = new ArrayList<>();
            try (Connection conn = dataSource.getConnection();
                 PreparedStatement ps = conn.prepareStatement("SELECT path FROM files WHERE path LIKE ? AND path != ?")) {
                ps.setString(1, (path.equals("/") ? "" : path) + "/%");
                ps.setString(2, path);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String childPath = rs.getString(1);
                        // Only direct children
                        String relative = childPath.substring(path.equals("/") ? 1 : path.length() + 1);
                        if (!relative.contains("/")) {
                            result.add(new DbStorageResource(childPath));
                        }
                    }
                }
            } catch (SQLException e) {
                throw new IOException(e);
            }
            return result;
        }

        @Override
        public String toString() {
            return "DbStorageResource(path=" + path + ")";
        }
    }
}
