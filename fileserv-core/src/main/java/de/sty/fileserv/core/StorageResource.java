package de.sty.fileserv.core;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Metadata and data access for a resource in storage.
 */
public interface StorageResource {
    String getPath();
    boolean exists();
    boolean isDirectory();
    long size() throws IOException;
    Instant lastModified() throws IOException;
    String etag() throws IOException;
    InputStream inputStream() throws IOException;
    List<StorageResource> list() throws IOException;
}
