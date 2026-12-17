package de.sty.fileserv.core;

import de.sty.fileserv.core.Authorizator;
import de.sty.fileserv.core.User;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.UserDefinedFileAttributeView;
import java.util.Properties;
import java.util.Set;
import java.util.HashSet;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * Implementation of Authorizator that uses base file system permissions,
 * side-car files, and extended attributes.
 */
public class FileAuthorizator implements Authorizator {
    private static final Logger LOG = LoggerFactory.getLogger(FileAuthorizator.class);

    private final Path root;

    public FileAuthorizator(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    @Override
    public boolean isAuthorized(User user, String path, Permission permission) {
        if (user == null) return false;
        Path p = root.resolve(path.startsWith("/") ? path.substring(1) : path).normalize();
        if (!p.startsWith(root)) {
            LOG.warn("Path outside root: {} for user {}", path, user.name());
            return false;
        }

        // 1. Check Extended Attributes (Mac/Linux)
        if (checkExtendedAttributes(p, user, permission)) {
            return true;
        }

        // 2. Check Side-car file (.acl)
        if (checkSidecar(p, user, permission)) {
            return true;
        }

        // 3. Fallback to OS-specific logic (Basic)
        if (permission == Permission.READ || permission == Permission.READ_CONTENT) {
            return Files.isReadable(p);
        } else if (permission == Permission.WRITE || permission == Permission.WRITE_CONTENT || permission == Permission.BIND || permission == Permission.UNBIND || permission == Permission.DELETE) {
            if (Files.exists(p)) {
                return Files.isWritable(p);
            } else {
                return Files.isWritable(p.getParent());
            }
        }

        return false;
    }

    private boolean checkExtendedAttributes(Path p, User user, Permission permission) {
        try {
            if (Files.getFileStore(p).supportsFileAttributeView(UserDefinedFileAttributeView.class)) {
                UserDefinedFileAttributeView view = Files.getFileAttributeView(p, UserDefinedFileAttributeView.class);
                String attrName = "user.fileserv.acl." + user.name();
                if (view.list().contains(attrName)) {
                    ByteBuffer buf = ByteBuffer.allocate(view.size(attrName));
                    view.read(attrName, buf);
                    buf.flip();
                    String val = StandardCharsets.UTF_8.decode(buf).toString();
                    return val.contains(permission.name());
                }
            }
        } catch (IOException e) {
            LOG.debug("Extended attributes not supported or error reading for {}", p, e);
        }
        return false;
    }

    private boolean checkSidecar(Path p, User user, Permission permission) {
        // Look for .acl in the directory of the file
        Path aclFile = p.getParent().resolve(".acl");
        if (Files.exists(aclFile)) {
            try {
                Properties props = new Properties();
                try (var reader = Files.newBufferedReader(aclFile)) {
                    props.load(reader);
                }
                // Format in .acl: 
                // /relative/path.user.alice=READ,WRITE
                // /relative/path.group.admins=READ,WRITE
                String relPath = root.relativize(p).toString();
                if (!relPath.startsWith("/")) relPath = "/" + relPath;
                
                String key = relPath + ".user." + user.name();
                String val = props.getProperty(key);
                if (val != null && val.contains(permission.name())) {
                    return true;
                }
                
                // Inherit from parent?
                // The requirements didn't explicitly ask for inheritance in side-car, 
                // but it's common. For now keep it simple.
            } catch (IOException e) {
                LOG.warn("Failed to read side-car ACL for {}", p, e);
            }
        }
        return false;
    }

    @Override
    public String toString() {
        return "FileAuthorizator(root=" + root + ")";
    }
}
