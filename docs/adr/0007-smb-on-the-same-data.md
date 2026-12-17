# ADR 0007 - Serving the same data over WebDAV and SMB with a pure-Java SMB server

Status: proposed (one open point: licensing of the SMBLibrary port, see "Open decision")

## Context

The same files must be reachable over WebDAV and SMB/CIFS **at the same time**, and the SMB part must have
**no native dependencies** (no Samba, no FUSE, no JNI, no extra container privileges).
Requirements: [Requirements section 10](../Requirements.md#10-simultaneous-webdav-and-smb-access).
Design details: [CIFS.md](../CIFS.md).

What "the same data" must mean in practice:

1. **One authorization model.** `.davaccess` rules, owners and the admin group apply to SMB exactly as to WebDAV.
2. **One view of the namespace.** Internal `.fileserv*` files hidden, `.davaccess` for owners/admins only,
   no names that only one protocol can represent.
3. **No lost updates between protocols.** WebDAV locks and SMB open handles know about each other;
   ETags change when SMB changes a file.
4. **Modern SMB only.** SMB 2.1 and 3.x, NTLMv2, signing required. No SMB1.
5. Host and filesystem independence (ADR 0005) still applies.

## Options

| Option | Pure Java | SMB 2/3 | Shared auth/locks | Effort | Notes |
|:-------|:----------|:--------|:------------------|:-------|:------|
| A. JFileServer (ex-Alfresco JLAN), open-source edition | yes | **no** (SMB1 only) | yes | low | fails requirement 4 |
| B. JFileServer Enterprise add-on | yes | yes | yes | low | commercial, closed-source licence key |
| C. **Port the SMB2 server part of SMBLibrary (C#) to Java** | yes | 2.0.2, 2.1, 3.0 today; 3.0.2/3.1.1 and encryption to add | yes, by construction | medium: about 3-5 months to solid | LGPL-3.0 (commercial licence available from the author), actively maintained |
| D. Own SMB2/3 server written from the Microsoft specs | yes | yes | yes | high: about 6-12 months to solid | no third-party licence |
| E. Samba on a FUSE view served by FileServ | **no** (Samba, FUSE) | yes | yes | medium | needs `/dev/fuse`, `CAP_SYS_ADMIN`, root `smbd`; previous version of this ADR |
| F. Samba directly on `/data` | no | yes | no | low | cannot enforce `.davaccess`, no shared locks |

### Assessment of SMBLibrary (https://github.com/TalAloni/SMBLibrary)

Checked on 2026-12-16 (master, last commit 2026-12-02):

| Aspect | Finding | Meaning for FileServ |
|:-------|:--------|:---------------------|
| Language, size | C#, about 650 files / 2.1 MiB source. The parts needed for an SMB2-only server (SMB2 messages, server, NT file store structures, NTLM/GSS, RPC services, utilities) are about 0.8 MiB, roughly 20,000-25,000 lines | a mechanical but sizable port; C# maps closely to Java (classes, enums, byte buffers) |
| Licence | LGPL-3.0; commercial licence offered by the author; contributions require copyright assignment | see "Open decision" |
| Maintenance | single maintainer, about 900 stars, regular releases (1.5.8.1 in 2026-09) | good reference; upstream fixes can be followed |
| Server dialects | negotiates SMB 2.0.2, 2.1 and 3.0. 3.0.2 and 3.1.1 exist as enum values only | 3.1.1 (pre-auth integrity, negotiate contexts) must be added |
| Signing | yes (HMAC-SHA256, AES-CMAC for 3.0); server only advertises "signing enabled" | switch to "signing required" |
| Encryption | no server-side transform header found (AES-CCM exists in the code base) | must be added |
| Authentication | NTLM via SPNEGO, pure C#; the provider asks for the **plain-text password** and also accepts NTLMv1/LM | change to NT hash lookup (smbpasswd file), allow NTLMv2 only |
| Oplocks / leases / durable handles | none granted | matches our consistency profile; durable handles later |
| Change notify | yes, async, delegated to the file store | wire to FileServ's change events |
| IOCTL | DFS referrals refused, others delegated to the file store; `FSCTL_VALIDATE_NEGOTIATE_INFO` must be answered by the server | implement validate-negotiate in the server |
| RPC | `srvsvc`/`wkssvc` over named pipes (share enumeration for Explorer/Finder) | big saving, port as is |
| macOS (`AAPL` create context, AFP streams) | not found | must be added for good Finder behaviour |
| Storage abstraction | `INTFileStore` (CreateFile, ReadFile, WriteFile, QueryDirectory, Get/SetFileInformation, LockFile, NotifyChange, DeviceIOControl, ...) with an `IFileSystem` adapter | one Java adapter maps it onto `Storage`, `Authorizator`, `LockManager` |
| SMB1, NetBIOS, client | present | **not ported** |

## Decision

1. **SMB is served in-process by a pure-Java SMB2/3 server**, module `fileserv-smb`, inside the normal FileServ
   JVM and the normal, unprivileged container image.
2. **Starting point: a Java port of SMBLibrary's SMB2 server subset (option C)**, extended with SMB 3.0.2/3.1.1,
   encryption, validate-negotiate, NT-hash NTLMv2, required signing and the macOS `AAPL` extension.
   SMB1, NetBIOS and the client are not ported.
3. The port talks to FileServ only through one adapter (`FileServNtFileStore`) that implements the ported
   `NTFileStore` interface on top of `Storage`, `Authorizator`, `LockManager`, `NamePolicy` and the dead property store.
   There is one enforcement point for both protocols.
4. **Consistency over speed:** no oplocks, no leases, so SMB clients do not cache data that WebDAV could change.
5. **Fallbacks, in this order:** option D (own implementation from the specs, using the port's design as a guide but
   not its code) if the licence question is answered against LGPL; option E (Samba on a FUSE view, documented in
   [CIFS.md section 12](../CIFS.md#12-fallback-samba-on-a-fuse-view)) if a pure-Java server does not reach the
   required client compatibility.

### Open decision: licence of the port

A Java port of SMBLibrary is a derivative work and must stay **LGPL-3.0**. FileServ is Apache-2.0.

| Way | Consequence |
|:----|:------------|
| a) `fileserv-smb` as a separate LGPL-3.0 module | allowed; the rest stays Apache-2.0. The LGPL requires that users can replace the module: ship it as its own jar and document how to swap it. Shaded uber-jar and GraalVM native binary need extra care (provide the module and a relink/rebuild path) |
| b) Buy the commercial licence from the author | no LGPL obligations; terms to be negotiated |
| c) Option D instead | no third-party licence, but about twice the effort |

Backlog item `SMB-02` holds this decision.

## Consequences

- No native dependencies: no Samba, no FUSE, no root process, no `/dev/fuse`, no AppArmor profile,
  no forced Java upgrade. One image serves both protocols; SMB is switched on by configuration.
- The JVM listens on a high port inside the container (default `4450`); compose publishes it as `445` on the host.
- SMB passwords: NTLMv2 needs the NT hash. Users get an `smbpasswd` entry (existing module
  `fileserv-auth-file-smb`, CLI `fileserv-smbpasswd`); FileServ reads it directly.
- FileServ now owns a network-facing binary protocol parser: fuzzing, resource limits and timeouts are mandatory.
- Upstream SMBLibrary fixes have to be followed and ported by hand.
- The placeholder classes in `fileserv-cifs` (`CifsServer`, `FileservCifsAuthenticator`) are replaced by `fileserv-smb`.
