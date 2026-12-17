package de.sty.fileserv.storage.db;

import de.sty.fileserv.core.StorageResource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DbStorageTest {

    @TempDir
    Path tempDir;

    private DbStorage storage;
    private String dbUrl;

    @BeforeEach
    void setUp() {
        dbUrl = "jdbc:sqlite:" + tempDir.resolve("test.db").toString();
        SQLiteDataSource ds = new SQLiteDataSource();
        ds.setUrl(dbUrl);
        storage = new DbStorage(ds);
    }

    @Test
    void testPutAndGet() throws Exception {
        String content = "hello db";
        storage.put("/test.txt", new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)));

        StorageResource res = storage.resolve("/test.txt");
        assertThat(res.exists()).isTrue();
        assertThat(res.isDirectory()).isFalse();
        assertThat(res.size()).isEqualTo(content.length());

        try (InputStream in = res.inputStream()) {
            assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo(content);
        }
    }

    @Test
    void testMkcolAndList() throws Exception {
        storage.mkcol("/dir1");
        storage.mkcol("/dir1/subdir");
        storage.put("/dir1/file1.txt", new ByteArrayInputStream("f1".getBytes()));

        StorageResource dir1 = storage.resolve("/dir1");
        assertThat(dir1.exists()).isTrue();
        assertThat(dir1.isDirectory()).isTrue();

        List<StorageResource> children = dir1.list();
        assertThat(children).hasSize(2);
        assertThat(children).extracting(StorageResource::getPath)
                .containsExactlyInAnyOrder("/dir1/subdir", "/dir1/file1.txt");
    }

    @Test
    void testDelete() throws Exception {
        storage.put("/todelete.txt", new ByteArrayInputStream("bye".getBytes()));
        assertThat(storage.resolve("/todelete.txt").exists()).isTrue();

        storage.delete("/todelete.txt");
        assertThat(storage.resolve("/todelete.txt").exists()).isFalse();
    }

    @Test
    void testRecursiveDelete() throws Exception {
        storage.mkcol("/dir");
        storage.put("/dir/file.txt", new ByteArrayInputStream("data".getBytes()));
        
        storage.delete("/dir");
        assertThat(storage.resolve("/dir").exists()).isFalse();
        assertThat(storage.resolve("/dir/file.txt").exists()).isFalse();
    }

}
