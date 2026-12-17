package de.sty.fileserv.core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Implementation of Storage that uses the local file system.
 */
public class FileStorage implements Storage {

    private static final Logger LOG = LoggerFactory.getLogger(FileStorage.class);

    private final Path root;

    /**
     * Creates a new FileStorage rooted at the given path.
     *
     * @param root The root directory.
     */
    public FileStorage(Path root) {
        LOG.debug("Creating FileStorage with root: {}", root);
        this.root = root.toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.root);
        } catch (IOException e) {
            throw new RuntimeException("Could not create root directory: " + root, e);
        }
    }

    @Override
    public StorageResource resolve(String path) {
        Path p = root.resolve(path.startsWith("/") ? path.substring(1) : path).normalize();
        if (!p.startsWith(root)) {
            throw new IllegalArgumentException("Path outside root: " + path);
        }
        return new FileStorageResource(p, root.relativize(p).toString());
    }

    @Override
    public boolean put(String path, InputStream in) throws IOException {
        LOG.debug("PUT: path={}", path);
        StorageResource res = resolve(path);
        Path p = ((FileStorageResource) res).path;
        Files.createDirectories(p.getParent());
        boolean existed = Files.exists(p);
        Files.copy(in, p, StandardCopyOption.REPLACE_EXISTING);
        LOG.debug("PUT finished: path={} existed={}", path, existed);
        return !existed;
    }

    @Override
    public void delete(String path) throws IOException {
        LOG.debug("DELETE: path={}", path);
        StorageResource res = resolve(path);
        Path p = ((FileStorageResource) res).path;
        if (!Files.exists(p)) {
            LOG.debug("DELETE: path={} does not exist", path);
            return;
        }
        if (Files.isDirectory(p)) {
            LOG.debug("DELETE recursive: path={}", path);
            Files.walkFileTree(p, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Files.deleteIfExists(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                    Files.deleteIfExists(dir);
                    return FileVisitResult.CONTINUE;
                }
            });
        } else {
            Files.deleteIfExists(p);
        }
    }

    @Override
    public void mkcol(String path) throws IOException {
        LOG.debug("MKCOL: path={}", path);
        StorageResource res = resolve(path);
        Path p = ((FileStorageResource) res).path;
        Files.createDirectories(p);
    }

    @Override
    public void move(String src, String dst) throws IOException {
        LOG.debug("MOVE: src={} dst={}", src, dst);
        Path s = ((FileStorageResource) resolve(src)).path;
        Path d = ((FileStorageResource) resolve(dst)).path;
        Files.createDirectories(d.getParent());
        Files.move(s, d, StandardCopyOption.REPLACE_EXISTING);
    }

    @Override
    public void copy(String src, String dst) throws IOException {
        LOG.debug("COPY: src={} dst={}", src, dst);
        Path s = ((FileStorageResource) resolve(src)).path;
        Path d = ((FileStorageResource) resolve(dst)).path;
        if (Files.isDirectory(s)) {
            Files.walkFileTree(s, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                    Path rel = s.relativize(dir);
                    Files.createDirectories(d.resolve(rel));
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Path rel = s.relativize(file);
                    Files.copy(file, d.resolve(rel), StandardCopyOption.REPLACE_EXISTING);
                    return FileVisitResult.CONTINUE;
                }
            });
        } else {
            Files.createDirectories(d.getParent());
            Files.copy(s, d, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    @Override
    public String toString() {
        return "FileStorage(root=" + root + ")";
    }

    /**
     * Resource implementation for the local file system.
     */
    private record FileStorageResource(Path path, String relativePath) implements StorageResource {
        private FileStorageResource(Path path, String relativePath) {
            this.path = path;
            this.relativePath = relativePath.startsWith("/") ? relativePath : "/" + relativePath;
        }

        @Override
        public String getPath() {
            return relativePath;
        }

        @Override
        public boolean exists() {
            return Files.exists(path);
        }

        @Override
        public boolean isDirectory() {
            return Files.isDirectory(path);
        }

        @Override
        public long size() throws IOException {
            return Files.size(path);
        }

        @Override
        public Instant lastModified() throws IOException {
            return Files.getLastModifiedTime(path).toInstant();
        }

        @Override
        public String etag() throws IOException {
            BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class);
            return "W/\"" + attrs.size() + "-" + attrs.lastModifiedTime().toMillis() + "\"";
        }

        @Override
        public InputStream inputStream() throws IOException {
            return Files.newInputStream(path);
        }

        @Override
        public List<StorageResource> list() throws IOException {
            try (Stream<Path> stream = Files.list(path)) {
                return stream.map(
                                p -> (StorageResource) new FileStorageResource(p,
                                        relativePath + (relativePath.endsWith("/") ? "" : "/")
                                                + p.getFileName().toString()))
                        .collect(Collectors.toList());
            }
        }

        @Override
        public String toString() {
            return "FileStorageResource(path=" + path + ", relativePath=" + relativePath + ")";
        }
    }
}
