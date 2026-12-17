# SMB/CIFS access to the same data

FileServ serves one data directory over WebDAV **and** SMB (CIFS) at the same time, from one JVM,
without native dependencies. Both protocols see the same files, the same permissions and the same locks.
Decision and alternatives: [ADR 0007](adr/0007-smb-on-the-same-data.md).
Requirements: [Requirements section 10](Requirements.md#10-simultaneous-webdav-and-smb-access).

## 1. Architecture

```mermaid
flowchart TB
    WC[WebDAV clients] -->|HTTPS 8443| DAV
    SC[SMB clients] -->|"SMB 2.1/3.x, host 445 -> container 4450"| SMB
    subgraph jvm["FileServ JVM (one process, uid 10001, unprivileged container)"]
        DAV[WebDavServlet]
        subgraph smb["fileserv-smb (pure Java)"]
            SMB[Transport + SMB2 codec<br/>sessions, signing, encryption]
            RPC[RPC: srvsvc, wkssvc]
            ADP[FileServNtFileStore adapter]
        end
        CORE["ReservedNameFilter, Authorizator (.davaccess),<br/>LockManager, NamePolicy, Storage,<br/>dead property store, change events"]
    end
    SMB --> RPC
    SMB --> ADP
    DAV --> CORE
    ADP --> CORE
    CORE --> DATA[("/data")]
    ETC[("/etc/fileserv<br/>users, groups, smbpasswd")] --> CORE
```

| Part | Origin | Job |
|:-----|:-------|:----|
| Transport | new | direct TCP (no NetBIOS), 4-byte length framing, one virtual thread per connection, limits (max message size, max connections, idle timeout) |
| SMB2 codec and server | port of SMBLibrary `SMB2` + `Server` (SMB2 parts) | negotiate, session setup, tree connect, create/close, read/write, query/set info, query directory, lock, ioctl, change notify, echo, cancel, logoff; compounding, credits, async responses |
| Security | port of SMBLibrary `Authentication` + new parts | SPNEGO + NTLMv2 against NT hashes, signing (HMAC-SHA256, AES-CMAC, AES-GMAC), encryption (AES-128/256-CCM/GCM), key derivation, pre-auth integrity (3.1.1) |
| RPC services | port of SMBLibrary `RPC` + `Services` | share enumeration over `IPC$` named pipes |
| `FileServNtFileStore` | new | implements the ported `NTFileStore` interface on top of FileServ's core |

Rules:

- **SMB code never touches the filesystem directly.** It only calls `FileServNtFileStore`, which uses the same
  `Storage`, `Authorizator`, `LockManager`, `NamePolicy` as the WebDAV servlet.
- Only JDK cryptography (plus Bouncy Castle, pure Java, if AES-CCM or AES-CMAC is missing from the JDK provider).
- SMB is off by default. `--smb-port=4450` (or `smb.port` in `fileserv.properties`) switches it on.

## 2. Starting point: SMBLibrary

[SMBLibrary](https://github.com/TalAloni/SMBLibrary) is a C# SMB client and server (LGPL-3.0, commercial licence
available). The assessment is in [ADR 0007](adr/0007-smb-on-the-same-data.md#assessment-of-smblibrary-httpsgithubcomtalalonismblibrary).

What is ported, what is not:

| SMBLibrary part | Port? | Notes |
|:----------------|:------|:------|
| `SMBLibrary/SMB2` (messages, enums, structures) | yes | |
| `SMBLibrary/Server` (SMB2 helpers, connection and session state, `SMBServer.SMB2`) | yes | SMB1 branches removed |
| `SMBLibrary/NTFileStore` (FSCC information classes, `INTFileStore`) | yes | |
| `SMBLibrary/Authentication` (GSSAPI/SPNEGO, NTLM) | yes | NT-hash lookup instead of plain-text passwords, NTLMv1/LM removed |
| `SMBLibrary/RPC`, `SMBLibrary/Services` | yes | `srvsvc`, `wkssvc` |
| `Utilities` | partly | replaced by `java.nio.ByteBuffer`, JDK crypto where possible |
| `SMBLibrary/SMB1`, `SMB1FileStore`, `Server/SMB1`, `NetBios`, `NameServer` | **no** | SMB1 and NetBIOS are not offered |
| `SMBLibrary/Client`, `SMBLibrary.Win32`, `SMBServer` (WinForms UI) | **no** | |

Porting rules:

- Package `de.sty.fileserv.smb.*`, one Java class per C# class where possible, the original file name in a header
  comment, so upstream changes can be followed.
- Port first, refactor later: the first goal is behaviour parity, proven by the tests in section 13.
- Keep a `PORTING.md` in the module with the upstream commit the port is based on and a list of deviations.
- Licence handling: see ADR 0007, "Open decision".

## 3. Protocol scope

| Feature | 1st release | Later | Never |
|:--------|:------------|:------|:------|
| Dialects | 2.1, 3.0, 3.0.2, 3.1.1 | | 1.0 (SMB1), 2.0.2 is optional |
| Transport | direct TCP | | NetBIOS (139), QUIC, RDMA |
| Authentication | NTLMv2 via SPNEGO | Kerberos | NTLMv1, LM, anonymous NTLM except for anonymous shares |
| Signing | required (HMAC-SHA256, AES-CMAC, AES-GMAC) | | unsigned sessions |
| Encryption | AES-128/256-GCM and -CCM, "desired" by default, "required" per share | | |
| Pre-auth integrity | SHA-512 (3.1.1) | | |
| Oplocks / leases | none granted | "performance profile" (`SMB-16`) | |
| Durable handles | | v1/v2 (reconnect after network blips) | persistent handles |
| Change notify | yes | | |
| Share enumeration | `srvsvc` NetShareEnumAll | | |
| macOS | `AAPL` create context, `AFP_AfpInfo` / `AFP_Resource` streams | | |
| Alternate data streams | yes, stored in the dead property store | | |
| Server-side copy (`FSCTL_SRV_COPYCHUNK`) | | yes | |
| DFS, multichannel, compression, witness | | | not planned |
| Windows ACL editing (Security tab) | read-only, generated from `.davaccess` | | writable NT ACLs |

## 4. Identity

- NTLMv2 needs the NT hash of the password, not bcrypt. `/etc/fileserv/smbpasswd` (standard Samba format,
  already parsed by module `fileserv-auth-file-smb`) holds the NT hashes of users who may use SMB.
- Admins add entries with the existing CLI: `fileserv-smbpasswd -c /etc/fileserv/smbpasswd -a alice`.
- A user without an entry cannot use SMB; WebDAV still works with the bcrypt `users` file.
- The NT hash is equivalent to the password: startup refuses a group- or world-readable `smbpasswd` on
  filesystems with permission bits.
- Reloaded on change by polling, like all identity files (REQ-FS-07).
- Groups come from `/etc/fileserv/groups` as for WebDAV; nothing SMB-specific.
- Anonymous shares (`allow-anonymous=true`) accept the anonymous NTLM login and map it to `unauthenticated`.

## 5. Shares

Shares come from the existing `--share` option (`FileServConfig.Share`), so one definition serves both protocols:

```text
--share name=Family,path=/Family,expose-as-webdav=true,expose-as-cifs=true
--share name=Public,path=/Public,expose-as-cifs=true,allow-anonymous=true,smb.encrypt=required
--expose-homes=true --homes-root=/home/{user}
```

- `[homes]`-like behaviour: with `--expose-homes`, each user sees a share named after themselves.
- `IPC$` exists implicitly for share enumeration.
- Share-specific SMB options use the `smb.` prefix (`smb.encrypt=desired|required`, `smb.browseable=true|false`).

## 6. Authorization and namespace

`FileServNtFileStore` applies the rules from [IAM.md](IAM.md):

| SMB operation (via `NTFileStore`) | FileServ check (same as WebDAV) | NTSTATUS on deny |
|:----------------------------------|:--------------------------------|:-----------------|
| `CreateFile` open existing for read | `read` | `STATUS_OBJECT_NAME_NOT_FOUND` if no `read` on the parent, else `STATUS_ACCESS_DENIED` |
| `CreateFile` open existing for write / overwrite | `write-content` | `STATUS_ACCESS_DENIED` |
| `CreateFile` create file or directory | `bind` on parent | `STATUS_ACCESS_DENIED` |
| `QueryDirectory` | `read`; children without `read` are left out | |
| `SetFileInformation` rename | `unbind` on source parent, `bind` on target parent | `STATUS_ACCESS_DENIED` |
| `SetFileInformation` delete disposition, delete-on-close | `unbind` on parent | `STATUS_ACCESS_DENIED` |
| `SetFileInformation` basic info (times, attributes), stream writes | `write-properties` | `STATUS_ACCESS_DENIED` |
| `GetSecurityInformation` | `read-acl` | `STATUS_ACCESS_DENIED` |
| `SetSecurityInformation` | always refused | `STATUS_ACCESS_DENIED` (edit `.davaccess` instead) |

Special names, as in [IAM.md section 5](IAM.md#5-changing-permissions-over-webdav):

- `.fileserv*`: never listed, `STATUS_OBJECT_NAME_NOT_FOUND`, for everybody.
- `.davaccess` and its temp/backup names: owners and admins only. Writes to `.davaccess` are buffered and
  **validated on close**. Invalid content: the close fails with `STATUS_INVALID_PARAMETER`, the old file stays
  active, the errors go to the audit log. Notepad and TextEdit show a save error.

### 6.1 Name policy when SMB is enabled

When any share has `expose-as-cifs=true`, `NamePolicy` enforces the "SMB-compatible" profile on **all** protocols:

| Rule | WebDAV result | SMB result |
|:-----|:--------------|:-----------|
| characters `\ : * ? " < > \|` and control characters | `400` | `STATUS_OBJECT_NAME_INVALID` |
| trailing dot or space | `400` | `STATUS_OBJECT_NAME_INVALID` |
| DOS device names (`CON`, `PRN`, `AUX`, `NUL`, `COM1`-`COM9`, `LPT1`-`LPT9`, also with extension) | `400` | `STATUS_OBJECT_NAME_INVALID` |
| name differs only in case (or NFC/NFD) from an existing sibling | `409` | `STATUS_OBJECT_NAME_COLLISION` |

SMB name lookups are case-insensitive. On case-sensitive filesystems `FileServNtFileStore` resolves names
case-insensitively; the policy above guarantees the result is unique. Existing files that break the rules
(e.g. created on the host) are listed by `fileserv check --smb-names` and reported at startup.

## 7. Consistency between the protocols

### 7.1 Locks

Everything runs in one process, so `LockManager` is simply the shared lock table:

| Lock kind | Source | Effect on the other protocol |
|:----------|:-------|:-----------------------------|
| WebDAV exclusive/shared `LOCK` | WebDAV | SMB `CreateFile` for write/delete by another user: `STATUS_SHARING_VIOLATION` |
| SMB open with write or delete access | SMB `CreateFile` | WebDAV `PUT`, `DELETE`, `MOVE`, `LOCK` by anybody else: `423 Locked`; released on close or disconnect |
| SMB share modes (deny read/write/delete) | SMB `CreateFile` | enforced against other SMB opens **and** WebDAV requests (`GET` blocked by deny-read: `423`) |
| SMB byte-range locks | SMB `Lock` | kept per open; a WebDAV `PUT` on a file with byte-range locks: `423` |

### 7.2 Caching and change visibility

- No oplocks or leases are granted, so SMB clients do not cache file data.
- Every write, from either protocol, increments the file's change counter (PLT-07): ETags and SMB
  `LastWriteTime`/`ChangeTime` stay in step.
- Change notify: FileServ publishes change events for all writes (WebDAV, SMB, and host edits found by polling);
  pending SMB `ChangeNotify` requests complete from these events, so Explorer and Finder refresh on WebDAV changes too.
- `.davaccess` cache: invalidated on every write, from either protocol.

### 7.3 Writes

- WebDAV `PUT` writes a temp file and renames it; it is refused (`423`) while an SMB client has the file open for writing.
- SMB writes go into the file in place (as with every SMB server). A WebDAV `GET` during an SMB write can see
  partly written content unless the SMB client opened with deny-read.

### 7.4 Metadata

DOS attributes, extra timestamps, alternate data streams and macOS `AFP_AfpInfo`/`AFP_Resource` streams are stored in
the dead property store (`.fileserv-props`, `WD-05`) under the namespace `smb:`. No filesystem xattrs are needed
(REQ-PLT-04), and WebDAV `PROPFIND` shows them as dead properties.

File IDs: SMB needs stable 64-bit file IDs. FileServ keeps a persistent ID map in `/var/lib/fileserv/fileids`
(path to ID, updated on rename/move from either protocol), independent of the filesystem.

## 8. Container and ports

The normal image serves SMB; no variant, no privileges:

```yaml
services:
  fileserv:
    # ... as in Deployment.md
    command: ["--smb-port=4450"]
    ports:
      - "${FILESERV_PORT:-8443}:8443"
      - "${FILESERV_SMB_BIND:-0.0.0.0}:${FILESERV_SMB_PORT:-445}:4450"
```

| Host | Situation | Recommendation |
|:-----|:----------|:---------------|
| Debian (reference) | 445 free unless Samba runs on the host | publish 445; with rootless Docker/Podman set `net.ipv4.ip_unprivileged_port_start=445` on the host |
| Debian with host Samba | 445 taken | publish on a second IP address (`FILESERV_SMB_BIND=192.168.1.11`) |
| macOS | macOS File Sharing uses 445 | turn off File Sharing, or publish another port (`FILESERV_SMB_PORT=1445`, connect with `smb://host:1445`) |
| Windows | Windows uses 445 itself | Tier 3; another port only works for recent Windows 11 clients (`net use ... /TCPPORT:`) |

Only one FileServ instance may serve a data directory (`/data/.fileserv-instance` lock, REQ-MP-11).

Discovery (WS-Discovery, mDNS `_smb._tcp`) is a later story (`SMB-15`); clients connect by name or IP.

## 9. Security

- SMB1 not implemented. NTLMv1/LM removed from the port. Signing required. Encryption desired by default,
  `required` per share.
- Pre-auth integrity (3.1.1) and `FSCTL_VALIDATE_NEGOTIATE_INFO` (3.0/3.0.2) protect against downgrade.
- Resource limits: max connections (default 64), max sessions per connection, max open files per session,
  max credits, max message size (8 MiB + header), idle timeout, negotiate/session-setup timeout.
- Failed logins go to the audit log and share the login rate limiting with WebDAV (`IAM-12`).
- The codec is fuzzed (section 13). Parsing errors close the connection; they never reach the file store.

## 10. Effort estimate

| Phase | Content | Estimate |
|:------|:--------|:---------|
| Spike | port negotiate (2.1/3.0), session setup (NTLMv2), tree connect, create/read/write/close, query directory; connect with `smbclient` and `mount.cifs` | 2-4 weeks |
| Port | the rest of the SMB2 server subset, RPC share enumeration, `FileServNtFileStore`, name policy, cross-protocol locks | 4-8 weeks |
| Extend | 3.0.2/3.1.1, encryption, validate-negotiate, required signing, NT-hash auth, `AAPL`/AFP streams, file ID map, change events | 6-10 weeks |
| Harden | fuzzing, limits, smbtorture subset, Windows/macOS/Linux/iOS client checks, performance | ongoing, first round 4 weeks |

## 11. Limitations

- SMB throughput lower than Samba (no client caching, Java I/O path). Measured by the performance scenarios.
- No durable handles in the first release: after a network interruption, clients must reopen files.
- Windows Security tab is read-only; permissions are changed by editing `.davaccess` (works over SMB too).
- Hard links and symlinks are not supported (REQ-PLT-04).

## 12. Fallback: Samba on a FUSE view

If the pure-Java server does not reach the required client compatibility, the fallback is (ADR 0007, option E):
FileServ mounts a FUSE filesystem (`/srv/smb-view`) backed by the same core code, and Samba shares that mount.
Costs: native dependencies (Samba, FUSE), a separate image variant with `/dev/fuse`, `CAP_SYS_ADMIN` and root `smbd`,
a uid map for Samba users, a FUSE binding (Java 22+ for `jfuse`). Authorization, name policy, locks and metadata
would work as described above, only reached through FUSE operations instead of `NTFileStore` calls.

## 13. Tests

See [Testing.md section 7c](Testing.md#7c-l5c---cross-protocol-tests-webdav-and-smb).
