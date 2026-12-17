package de.sty.fileserv.core;

import java.util.List;
import java.util.Map;

public record FileServConfig(
        Storage storage,
        Authorizator authorizator,
        boolean behindProxy,
        boolean allowHttp,
        int httpPort,
        int httpsPort,
        String keyStorePath,
        String keyStorePassword,
        String keyPassword,
        Authenticator authenticator,
        ProtocolsConfig protocols
) {
    /**
     * Samba/WebDAV like share configuration shared across protocols
     */
    public record Share(
            String name,
            String path,
            boolean exposeAsWebDav,
            boolean exposeAsCifs,
            boolean allowAnonymous,
            Map<String, String> options
    ) {}

    /**
     * Protocol specific global options
     */
    public record ProtocolsConfig(
            boolean exposeHomes,
            String homesRoot, // e.g. /home/{user}
            String workgroup,
            String serverName,
            int cifsPort,
            boolean cifsNtlmV2Only,
            List<Share> shares
    ) {}
}
