package de.sty.fileserv.storage.db;

import de.sty.fileserv.core.Authorizator;
import de.sty.fileserv.core.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sqlite.SQLiteDataSource;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class DbAuthorizatorTest {

    private DataSource dataSource;
    private DbAuthorizator authorizator;

    @BeforeEach
    void setUp() throws IOException {
        Path tempDb = Files.createTempFile("test-acl-", ".db");
        tempDb.toFile().deleteOnExit();
        SQLiteDataSource ds = new SQLiteDataSource();
        ds.setUrl("jdbc:sqlite:" + tempDb.toAbsolutePath());
        this.dataSource = ds;
        this.authorizator = new DbAuthorizator(dataSource);
    }

    @Test
    void testGrantAndAuthorize() {
        User alice = new User("alice");
        authorizator.grant("alice", "/data", Authorizator.Permission.READ);
        authorizator.grant("alice", "/data", Authorizator.Permission.WRITE);

        assertThat(authorizator.isAuthorized(alice, "/data", Authorizator.Permission.READ)).isTrue();
        assertThat(authorizator.isAuthorized(alice, "/data", Authorizator.Permission.WRITE)).isTrue();
        assertThat(authorizator.isAuthorized(alice, "/data", Authorizator.Permission.DELETE)).isFalse();
    }

    @Test
    void testHierarchicalAuthorization() {
        User alice = new User("alice");
        authorizator.grant("alice", "/data", Authorizator.Permission.READ);

        assertThat(authorizator.isAuthorized(alice, "/data/sub/file.txt", Authorizator.Permission.READ)).isTrue();
    }

    @Test
    void testGroupAuthorization() {
        User bob = new User("bob");
        authorizator.addGroupMember("admins", "bob");
        authorizator.grantGroup("admins", "/admin", Authorizator.Permission.DELETE);

        assertThat(authorizator.isAuthorized(bob, "/admin", Authorizator.Permission.DELETE)).isTrue();
        assertThat(authorizator.isAuthorized(bob, "/admin/logs", Authorizator.Permission.DELETE)).isTrue();
    }

    @Test
    void testBitSetUpdates() {
        User charlie = new User("charlie");
        authorizator.grant("charlie", "/", Authorizator.Permission.READ);
        assertThat(authorizator.isAuthorized(charlie, "/any", Authorizator.Permission.READ)).isTrue();
        assertThat(authorizator.isAuthorized(charlie, "/any", Authorizator.Permission.WRITE)).isFalse();

        authorizator.grant("charlie", "/", Authorizator.Permission.WRITE);
        assertThat(authorizator.isAuthorized(charlie, "/any", Authorizator.Permission.READ)).isTrue();
        assertThat(authorizator.isAuthorized(charlie, "/any", Authorizator.Permission.WRITE)).isTrue();
    }
}
