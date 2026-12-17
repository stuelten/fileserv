package de.sty.fileserv.core;

import java.util.Objects;
import java.util.Set;
import java.util.Collections;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Represents a group of users.
 */
public record Group(String name, Set<User> members) {
    public Group(String name) {
        this(name, Collections.newSetFromMap(new ConcurrentHashMap<>()));
    }

    public Group {
        Objects.requireNonNull(name, "Group name cannot be null");
        Objects.requireNonNull(members, "Members set cannot be null");
    }

    public void addMember(User user) {
        members.add(user);
    }

    public void removeMember(User user) {
        members.remove(user);
    }

    public boolean isMember(User user) {
        return members.contains(user);
    }

    @Override
    public String toString() {
        return "Group[" + name + ", members=" + members.size() + "]";
    }
}
