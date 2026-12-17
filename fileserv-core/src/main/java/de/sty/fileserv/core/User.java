package de.sty.fileserv.core;

import java.util.Objects;

/**
 * Represents a user in the system.
 */
public record User(String name) {
    public User {
        Objects.requireNonNull(name, "User name cannot be null");
    }

    @Override
    public String toString() {
        return name;
    }
}
