package de.sty.fileserv.core;

import java.io.IOException;
import java.io.InputStream;

/**
 * Interface for managing data as files.
 */
public interface Storage {
    /**
     * Resolves a path to a StorageResource.
     * @param path The path to resolve.
     * @return The resource at the given path.
     */
    StorageResource resolve(String path);

    /**
     * Writes data from an InputStream to a path.
     * @param path The destination path.
     * @param in The data stream.
     * @return true if a new resource was created, false if an existing one was updated.
     * @throws IOException If writing fails.
     */
    boolean put(String path, InputStream in) throws IOException;

    /**
     * Deletes a resource. If it's a directory, it should be deleted recursively.
     * @param path The path to delete.
     * @throws IOException If deletion fails.
     */
    void delete(String path) throws IOException;

    /**
     * Creates a directory (and parents if necessary).
     * @param path The directory path.
     * @throws IOException If creation fails.
     */
    void mkcol(String path) throws IOException;

    /**
     * Moves a resource.
     * @param src The source path.
     * @param dst The destination path.
     * @throws IOException If moving fails.
     */
    void move(String src, String dst) throws IOException;

    /**
     * Copies a resource.
     * @param src The source path.
     * @param dst The destination path.
     * @throws IOException If copying fails.
     */
    void copy(String src, String dst) throws IOException;
}
