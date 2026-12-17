package de.sty.fileserv.core;

/**
 * Interface for authorization logic.
 */
public interface Authorizator {
    /**
     * Enumeration of possible permissions.
     * Based on RFC 3744 (WebDAV ACL) and common filesystem permissions.
     */
    enum Permission {
        READ,           // Generic read access
        WRITE,          // Generic write access
        READ_ACL,       // Read ACL properties
        WRITE_ACL,      // Write ACL properties
        READ_CONTENT,   // Read resource content
        WRITE_CONTENT,  // Write/Update resource content
        UNLOCK,         // Ability to unlock resources (even if not owner)
        EXECUTE,        // Execute permission (common in OS)
        DELETE,         // Delete resource
        MKCOL,          // Create collection
        BIND,           // Add a child resource (MKCOL, PUT)
        UNBIND          // Remove a child resource (DELETE, MOVE)
    }

    /**
     * Checks if a user has a certain permission on a resource.
     * @param user The user object.
     * @param path The resource path.
     * @param permission The required permission.
     * @return true if authorized, false otherwise.
     */
    boolean isAuthorized(User user, String path, Permission permission);

}
