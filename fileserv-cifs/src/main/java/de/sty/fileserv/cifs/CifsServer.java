package de.sty.fileserv.cifs;

import de.sty.fileserv.core.FileServConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * CIFS/SMB server bootstrap placeholder. 
 * 
 * This class will wrap the org.filesys (JLAN fork) server and bridge it to FileServ's
 * Storage/Authorizator/Authenticator abstractions. For now, it contains the structure
 * and lifecycle methods; the protocol wiring will be implemented once the exact
 * dependency coordinates are finalized in the build.
 */
public class CifsServer {
    private static final Logger LOG = LoggerFactory.getLogger(CifsServer.class);

    private final FileServConfig cfg;

    public CifsServer(FileServConfig cfg) {
        this.cfg = cfg;
    }

    public void start() throws Exception {
        if (cfg.protocols().cifsPort() < 0) {
            LOG.info("CIFS disabled (cifsPort < 0)");
            return;
        }
        // TODO: Implement JLAN server bootstrap with:
        // - FileservCifsAuthenticator (delegates to cfg.authenticator())
        // - StorageDiskInterface (bridges to cfg.storage())
        // - Share configuration from cfg.protocols().shares() and homes
        LOG.info("[CIFS] Starting CIFS server on tcp://0.0.0.0:{} as '{}' in workgroup '{}'", 
                cfg.protocols().cifsPort(), cfg.protocols().serverName(), cfg.protocols().workgroup());
        // placeholder only
    }

    public void stop() throws Exception {
        // TODO: stop underlying JLAN server
        LOG.info("[CIFS] Stopped");
    }
}
