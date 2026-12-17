package de.sty.fileserv.core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Implementation of Storage that maps different Storage implementations via their prefix.
 */
public class MultiStorage implements Storage {
    private static final Logger LOG = LoggerFactory.getLogger(MultiStorage.class);

    private final Map<String, Storage> storages;
    private final Storage defaultStorage;

    /**
     * Creates a new MultiStorage.
     * @param storages Map of path prefixes to Storage implementations.
     * @param defaultStorage The storage to use if no prefix matches.
     */
    public MultiStorage(Map<String, Storage> storages, Storage defaultStorage) {
        // Use a reverse-sorted map to match the longest prefix first
        this.storages = new TreeMap<>(Collections.reverseOrder());
        this.storages.putAll(storages);
        this.defaultStorage = defaultStorage;
    }

    private Storage getStorage(String path) {
        for (Map.Entry<String, Storage> entry : storages.entrySet()) {
            if (path.startsWith(entry.getKey())) {
                return entry.getValue();
            }
        }
        return defaultStorage;
    }

    private String getRelativePath(String path, Storage storage) {
        for (Map.Entry<String, Storage> entry : storages.entrySet()) {
            if (entry.getValue() == storage) {
                String prefix = entry.getKey();
                String rel = path.substring(prefix.length());
                return rel.startsWith("/") ? rel : "/" + rel;
            }
        }
        return path;
    }

    @Override
    public StorageResource resolve(String path) {
        Storage storage = getStorage(path);
        return storage.resolve(getRelativePath(path, storage));
    }

    @Override
    public boolean put(String path, InputStream in) throws IOException {
        Storage storage = getStorage(path);
        String relPath = getRelativePath(path, storage);
        LOG.debug("PUT: path={} -> storage={} relPath={}", path, storage, relPath);
        return storage.put(relPath, in);
    }

    @Override
    public void delete(String path) throws IOException {
        Storage storage = getStorage(path);
        String relPath = getRelativePath(path, storage);
        LOG.debug("DELETE: path={} -> storage={} relPath={}", path, storage, relPath);
        storage.delete(relPath);
    }

    @Override
    public void mkcol(String path) throws IOException {
        Storage storage = getStorage(path);
        String relPath = getRelativePath(path, storage);
        LOG.debug("MKCOL: path={} -> storage={} relPath={}", path, storage, relPath);
        storage.mkcol(relPath);
    }

    @Override
    public void move(String src, String dst) throws IOException {
        Storage srcStorage = getStorage(src);
        Storage dstStorage = getStorage(dst);
        String srcRel = getRelativePath(src, srcStorage);
        String dstRel = getRelativePath(dst, dstStorage);
        LOG.debug("MOVE: src={} dst={} -> srcStorage={} dstStorage={} srcRel={} dstRel={}", 
                src, dst, srcStorage, dstStorage, srcRel, dstRel);
        if (srcStorage == dstStorage) {
            srcStorage.move(srcRel, dstRel);
        } else {
            LOG.info("Cross-storage MOVE: src={} dst={} (copy + delete)", src, dst);
            // Cross-storage move: copy + delete
            copy(src, dst);
            delete(src);
        }
    }

    @Override
    public void copy(String src, String dst) throws IOException {
        Storage srcStorage = getStorage(src);
        Storage dstStorage = getStorage(dst);
        String srcRel = getRelativePath(src, srcStorage);
        String dstRel = getRelativePath(dst, dstStorage);
        LOG.debug("COPY: src={} dst={} -> srcStorage={} dstStorage={} srcRel={} dstRel={}", 
                src, dst, srcStorage, dstStorage, srcRel, dstRel);
        if (srcStorage == dstStorage) {
            srcStorage.copy(srcRel, dstRel);
        } else {
            LOG.info("Cross-storage COPY: src={} dst={}", src, dst);
            // Cross-storage copy
            StorageResource srcRes = resolve(src);
            if (srcRes.isDirectory()) {
                mkcol(dst);
                for (StorageResource child : srcRes.list()) {
                    copy(src + (src.endsWith("/") ? "" : "/") + child.getPath().substring(child.getPath().lastIndexOf("/") + 1),
                         dst + (dst.endsWith("/") ? "" : "/") + child.getPath().substring(child.getPath().lastIndexOf("/") + 1));
                }
            } else {
                try (InputStream in = srcRes.inputStream()) {
                    dstStorage.put(getRelativePath(dst, dstStorage), in);
                }
            }
        }
    }

    @Override
    public String toString() {
        return "MultiStorage(storages=" + storages + ", defaultStorage=" + defaultStorage + ")";
    }
}
