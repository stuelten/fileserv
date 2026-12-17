package de.sty.fileserv.cifs;

import de.sty.fileserv.core.Authenticator;

/**
 * Placeholder authenticator for CIFS. The real implementation will extend the
 * org.filesys JLAN authenticator types once the dependency is finalized and available.
 * For now, this class exists to keep the module compiling and to document intent.
 */
public class FileservCifsAuthenticator {

    private final Authenticator authenticator;

    public FileservCifsAuthenticator(Authenticator authenticator) {
        this.authenticator = authenticator;
    }

    public boolean authenticate(String user, String password) {
        return authenticator.authenticate(user, password);
    }
}
