package de.sty.fileserv.core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.BitSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory implementation of Authorizator.
 */
public class InMemoryAuthorizator implements Authorizator {
    private static final Logger LOG = LoggerFactory.getLogger(InMemoryAuthorizator.class);

    private final Map<String, Map<String, BitSet>> userPermissions = new ConcurrentHashMap<>();
    private final Map<String, Map<String, BitSet>> groupPermissions = new ConcurrentHashMap<>();
    private final Map<String, Group> groups = new ConcurrentHashMap<>();
    
    /**
     * Grants a permission to a user for a specific path.
     * @param username The username.
     * @param path The resource path.
     * @param permission The permission to grant.
     */
    public void grant(String username, String path, Permission permission) {
        LOG.debug("Granting {} on {} to user {}", permission, path, username);
        userPermissions.computeIfAbsent(path, k -> new ConcurrentHashMap<>())
                .computeIfAbsent(username, k -> new BitSet())
                .set(permission.ordinal());
    }

    /**
     * Grants a permission to a group for a specific path.
     * @param groupName The group name.
     * @param path The resource path.
     * @param permission The permission to grant.
     */
    public void grantGroup(String groupName, String path, Permission permission) {
        LOG.debug("Granting {} on {} to group {}", permission, path, groupName);
        groupPermissions.computeIfAbsent(path, k -> new ConcurrentHashMap<>())
                .computeIfAbsent(groupName, k -> new BitSet())
                .set(permission.ordinal());
    }

    public void addGroup(Group group) {
        groups.put(group.name(), group);
    }

    public Group getOrCreateGroup(String name) {
        return groups.computeIfAbsent(name, Group::new);
    }

    @Override
    public boolean isAuthorized(User user, String path, Permission permission) {
        if (user == null) return false;

        // Check user direct permissions
        if (checkMap(userPermissions, user.name(), path, permission)) {
            LOG.debug("Authorized {} on {} for user {}", permission, path, user.name());
            return true;
        }

        // Check group permissions
        for (Group group : groups.values()) {
            if (group.isMember(user)) {
                if (checkMap(groupPermissions, group.name(), path, permission)) {
                    LOG.debug("Authorized {} on {} for user {} via group {}", permission, path, user.name(), group.name());
                    return true;
                }
            }
        }

        LOG.debug("Denied {} on {} for user {}", permission, path, user.name());
        return false;
    }

    private boolean checkMap(Map<String, Map<String, BitSet>> permsMap, String identity, String path, Permission permission) {
        // Direct match
        Map<String, BitSet> pathPerms = permsMap.get(path);
        if (pathPerms != null) {
            BitSet perms = pathPerms.get(identity);
            if (perms != null && perms.get(permission.ordinal())) {
                return true;
            }
        }

        // Hierarchical check
        for (Map.Entry<String, Map<String, BitSet>> entry : permsMap.entrySet()) {
            String entryPath = entry.getKey();
            if (path.startsWith(entryPath)) {
                if (entryPath.equals("/") || path.length() == entryPath.length() || path.charAt(entryPath.length()) == '/') {
                    BitSet perms = entry.getValue().get(identity);
                    if (perms != null && perms.get(permission.ordinal())) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    @Override
    public String toString() {
        return "InMemoryAuthorizator(paths=" + userPermissions.size() + ")";
    }
}
