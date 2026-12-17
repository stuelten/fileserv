package de.sty.fileserv.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class AuthorizatorTest {

    @TempDir
    Path tempDir;

    @Test
    void testInMemoryAuthorizator() {
        InMemoryAuthorizator auth = new InMemoryAuthorizator();
        User alice = new User("alice");
        User bob = new User("bob");
        auth.grant("alice", "/data", Authorizator.Permission.READ);
        
        assertThat(auth.isAuthorized(alice, "/data", Authorizator.Permission.READ)).isTrue();
        assertThat(auth.isAuthorized(alice, "/data/file.txt", Authorizator.Permission.READ)).isTrue();
        assertThat(auth.isAuthorized(alice, "/data", Authorizator.Permission.WRITE)).isFalse();
        assertThat(auth.isAuthorized(bob, "/data", Authorizator.Permission.READ)).isFalse();

        // Group test
        Group admins = auth.getOrCreateGroup("admins");
        admins.addMember(bob);
        auth.grantGroup("admins", "/admin", Authorizator.Permission.WRITE);
        assertThat(auth.isAuthorized(bob, "/admin", Authorizator.Permission.WRITE)).isTrue();
    }

    @Test
    void testFileAuthorizator() throws Exception {
        Path file = tempDir.resolve("test.txt");
        Files.writeString(file, "hello");
        
        FileAuthorizator auth = new FileAuthorizator(tempDir);
        User any = new User("any");
        
        // Assuming current process can read/write its own temp dir
        assertThat(auth.isAuthorized(any, "/test.txt", Authorizator.Permission.READ)).isTrue();
        assertThat(auth.isAuthorized(any, "/test.txt", Authorizator.Permission.WRITE)).isTrue();
        
        // Non-existent file
        assertThat(auth.isAuthorized(any, "/no.txt", Authorizator.Permission.WRITE)).isTrue(); // can write to parent

        // Side-car test
        Files.writeString(tempDir.resolve(".acl"), "/test.txt.user.alice=READ_ACL\n");
        User alice = new User("alice");
        assertThat(auth.isAuthorized(alice, "/test.txt", Authorizator.Permission.READ_ACL)).isTrue();
        assertThat(auth.isAuthorized(alice, "/test.txt", Authorizator.Permission.WRITE_ACL)).isFalse();
    }
}
