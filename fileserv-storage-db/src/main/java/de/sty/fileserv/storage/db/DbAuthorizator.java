package de.sty.fileserv.storage.db;

import de.sty.fileserv.core.Authorizator;
import de.sty.fileserv.core.User;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Implementation of Authorizator that stores ACLs in a database.
 */
public class DbAuthorizator implements Authorizator {
    private static final Logger LOG = LoggerFactory.getLogger(DbAuthorizator.class);
    private final DataSource dataSource;

    public DbAuthorizator(DataSource dataSource) {
        this.dataSource = dataSource;
        initDb();
    }

    private void initDb() {
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement()) {
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS acls (
                    path TEXT,
                    identity TEXT,
                    is_group BOOLEAN,
                    permissions BLOB,
                    PRIMARY KEY (path, identity, is_group))""");
            
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS group_members (
                    group_name TEXT,
                    username TEXT,
                    PRIMARY KEY (group_name, username))""");
        } catch (SQLException e) {
            LOG.error("Failed to initialize ACL tables", e);
            throw new RuntimeException("Could not initialize ACL tables", e);
        }
    }

    public void grant(String username, String path, Permission permission) {
        grantIdentity(username, false, path, permission);
    }

    public void grantGroup(String groupName, String path, Permission permission) {
        grantIdentity(groupName, true, path, permission);
    }

    private void grantIdentity(String identity, boolean isGroup, String path, Permission permission) {
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            try {
                java.util.BitSet bits = new java.util.BitSet();
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT permissions FROM acls WHERE path = ? AND identity = ? AND is_group = ?")) {
                    ps.setString(1, path);
                    ps.setString(2, identity);
                    ps.setBoolean(3, isGroup);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            byte[] bytes = rs.getBytes(1);
                            if (bytes != null) bits = java.util.BitSet.valueOf(bytes);
                        }
                    }
                }

                bits.set(permission.ordinal());

                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO acls (path, identity, is_group, permissions) VALUES (?, ?, ?, ?) " +
                        "ON CONFLICT(path, identity, is_group) DO UPDATE SET permissions = excluded.permissions")) {
                    ps.setString(1, path);
                    ps.setString(2, identity);
                    ps.setBoolean(3, isGroup);
                    ps.setBytes(4, bits.toByteArray());
                    ps.executeUpdate();
                }
                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(true);
            }
        } catch (SQLException e) {
            LOG.error("Failed to grant permission in DB", e);
        }
    }

    public void addGroupMember(String groupName, String username) {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT OR IGNORE INTO group_members (group_name, username) VALUES (?, ?)")) {
            ps.setString(1, groupName);
            ps.setString(2, username);
            ps.executeUpdate();
        } catch (SQLException e) {
            LOG.error("Failed to add group member in DB", e);
        }
    }

    @Override
    public boolean isAuthorized(User user, String path, Permission permission) {
        if (user == null) return false;
        try (Connection conn = dataSource.getConnection()) {
            // Get user groups
            java.util.List<String> userGroups = new java.util.ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement("SELECT group_name FROM group_members WHERE username = ?")) {
                ps.setString(1, user.name());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) userGroups.add(rs.getString(1));
                }
            }

            // Check direct match or parent match (hierarchical)
            String currentPath = path;
            while (true) {
                // Check user perms
                if (checkPerm(conn, currentPath, user.name(), false, permission)) return true;
                
                // Check group perms
                for (String groupName : userGroups) {
                    if (checkPerm(conn, currentPath, groupName, true, permission)) return true;
                }
                
                if (currentPath.equals("/")) break;
                int idx = currentPath.lastIndexOf('/');
                if (idx <= 0) currentPath = "/";
                else currentPath = currentPath.substring(0, idx);
            }
        } catch (SQLException e) {
            LOG.error("DB error during authorization", e);
        }
        return false;
    }

    private boolean checkPerm(Connection conn, String path, String identity, boolean isGroup, Permission perm) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT permissions FROM acls WHERE path = ? AND identity = ? AND is_group = ?")) {
            ps.setString(1, path);
            ps.setString(2, identity);
            ps.setBoolean(3, isGroup);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    byte[] bytes = rs.getBytes(1);
                    if (bytes != null) {
                        java.util.BitSet bits = java.util.BitSet.valueOf(bytes);
                        return bits.get(perm.ordinal());
                    }
                }
            }
        }
        return false;
    }

    @Override
    public String toString() {
        return "DbAuthorizator(dataSource=" + dataSource + ")";
    }
}
