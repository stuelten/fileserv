# FileServ Requirements

The key words **must**, **must not**, **should** and **may** are used as defined in
[RFC 2119](https://www.rfc-editor.org/rfc/rfc2119).
Requirements with an ID (`REQ-...`) are referenced from [`BACKLOG.md`](https://github.com/stuelten/fileserv/blob/main/BACKLOG.md)
and from tests. An ID is never reused; a dropped requirement is struck through, not deleted.

## Functional Requirements

### 1. Pluggable Storage Backend
- The system **must** support multiple storage backends through a unified Service Provider Interface (SPI).
- It **must** provide a default implementation for local filesystem storage.
- It **must** provide a JDBC-backed implementation for storing file data and metadata in a relational database.
- The system **should** allow for a "Multi-Storage" configuration, enabling the composition of multiple storage backends under a single namespace.
- Storage backends **must** be discoverable at runtime using the Java `ServiceLoader` mechanism.

### 2. Fine-Grained Authorization (ACL)
- The system **must** enforce fine-grained access control for all WebDAV operations.
- Authorization levels **must** be aligned with RFC 3744 (WebDAV ACL), including but not limited to:
    - `READ` / `WRITE` (Generic)
    - `READ_CONTENT` / `WRITE_CONTENT` (Data specific)
    - `READ_ACL` / `WRITE_ACL` (Metadata/Permissions)
    - `BIND` / `UNBIND` (Collection membership)
    - `MKCOL`, `DELETE`, `UNLOCK`
- The system **must** support different authorization providers, including in-memory, file-based, and database-backed implementations.
- Every request **must** be associated with a `User` or `Group` context to be evaluated against the authorization rules.

### 3. WebDAV Protocol Integration
- The `WebDavServlet` **must** be decoupled from direct filesystem access and use the `Storage` API for all resource manipulations.
- Every HTTP/WebDAV method **must** be mapped to the required set of permissions (e.g., `PUT` requires `WRITE_CONTENT` and `BIND`).
- Authorization checks **must** be performed before any resource modification or retrieval.
- The existing `LockManager` **must** be integrated into the new workflow to ensure that authorization and locking are both respected.

## Technical & Architectural Requirements

### 4. Modular Project Structure
- Core abstractions and filesystem implementations **must** reside in the `fileserv-core` module.
- Database-specific implementations (Storage and Authorization) **must** be isolated in a dedicated `fileserv-storage-db` module to minimize dependencies in the core.
- The application **must** be configurable to wire the desired storage and authorization implementations at startup.

### 5. Verification and Quality Assurance
- All new storage and authorization components **must** have unit tests.
- Integration tests **must** verify the full request flow, ensuring that:
    - Authorized users can perform their allowed operations.
    - Unauthorized users are correctly blocked with appropriate HTTP status codes (e.g., `403 Forbidden`).
    - The database storage remains consistent after concurrent operations.
- The build process **must** remain stable across all modules using Maven.

## Deployment & Operations Requirements

### 6. Container Operation

- **REQ-CNT-01** The server **must** run as an OCI container. The same image **must** run on every host listed in section 8.
  See [Deployment](Deployment.md).
- **REQ-CNT-02** All file data **must** live outside the container, on a host directory mounted at `/data`.
- **REQ-CNT-03** Configuration and identities **must** live outside the container (`/etc/fileserv`, read-only by default).
- **REQ-CNT-04** The container **must** run as a non-root user with a configurable UID/GID (`PUID`/`PGID`),
  with a read-only root filesystem.
- **REQ-CNT-05** The image **must not** contain secrets or private keys.
- **REQ-CNT-06** The container **must** refuse to start if the data directory is not mounted
  (marker file `/data/.fileserv-volume`).
- **REQ-CNT-07** The container **must** provide an unauthenticated health endpoint that reveals no data.
- **REQ-CNT-08** The container **must** work with Docker Engine and Podman, rootful and rootless,
  and with Docker Desktop, OrbStack and Colima.

### 7. Externally Managed Identity and Access

- **REQ-IAM-01** Users, groups and permissions **must** be manageable with plain text files and no running admin UI.
  See [IAM](IAM.md).
- **REQ-IAM-02** Permissions **must** be stored in per-directory access files with the fixed name **`.davaccess`**,
  inherited down the tree. See [ADR 0006](adr/0006-davaccess-files.md).
- **REQ-IAM-03** Authorization **must** deny by default. A malformed ACL file **must** fail closed for its subtree.
- **REQ-IAM-04** Access files (`.davaccess`, and editor temp/backup names starting with `.davaccess` or `._.davaccess`)
  **must** be readable, listable and changeable through every client protocol **only** by the owners of the
  directory and by the admin group. For everyone else they **must** be invisible (`404`).
- **REQ-IAM-05** Changes to identity and permission files **must** take effect without a restart.
- **REQ-IAM-06** The RFC 3744 `ACL` method and the ACL properties (`DAV:acl`, `DAV:current-user-privilege-set`,
  `DAV:supported-privilege-set`, `DAV:acl-restrictions`) **must** be supported.
  Changes **must** be persisted to the `.davaccess` files.
- **REQ-IAM-07** Every permission change **must** be written to an audit log.
- **REQ-IAM-08** A directory's owners are declared with `owner` directives in `.davaccess`. Owners of a directory
  **must** also be owners of every directory below it. Owners and the admin group **must** always hold `read-acl`
  and `write-acl`; no rule can remove that. `write-acl` **must not** be grantable through a rule.
- **REQ-IAM-09** Owners and admins **must** be able to edit `.davaccess` with an ordinary text editor over WebDAV
  (PUT, and the MOVE/COPY sequences that editors use for safe saving).
- **REQ-IAM-10** Every write to `.davaccess` through a client protocol **must** be validated before it is stored.
  Invalid content **must** be rejected with `422` and a readable list of errors, and the previous file **must** stay active.
- **REQ-IAM-11** Concurrent changes to one access file **must not** be lost: strong ETags, `If-Match` honoured (`412`).
- **REQ-IAM-12** Server-internal files (prefix `.fileserv`) **must not** be readable, listable or changeable through any
  client protocol, by anybody, admins included.
- **REQ-IAM-13** The access file format **should** be extensible with further per-directory directives (like `.htaccess`),
  e.g. sharing links or file name rewrites. A directive unknown to the server **must** make the file invalid, never be ignored.

### 8. Host Operating System Independence

The "Mac mini" in these documents is only an example host. It may run macOS or Debian,
and the server must not depend on either.

- **REQ-PLT-01** The setup **must not** depend on a particular host operating system.
  Supported hosts:

  | Tier | Host OS                                                   | Container runtime                              | Verified by                         |
  |:-----|:----------------------------------------------------------|:-----------------------------------------------|:------------------------------------|
  | 1    | Linux: **Debian 12/13 (reference)**, Ubuntu LTS            | Docker Engine, Podman (rootful + rootless)     | CI on every PR                      |
  | 2    | macOS 14+ (Intel and Apple Silicon)                       | Docker Desktop, OrbStack, Colima               | release checklist (manual)          |
  | 3    | Windows 11                                                | Docker Desktop (WSL 2 backend)                 | best effort, community reports      |

- **REQ-PLT-02** The image **must** be published for `linux/amd64` and `linux/arm64`
  (covers e.g. an Intel Mac mini with Debian, Apple Silicon with Asahi Linux or macOS, Raspberry Pi 4/5).
- **REQ-PLT-03** The application **must** also run without a container, as a JAR or native binary on Java 21,
  on Linux, macOS and Windows.
- **REQ-PLT-04** The server **must not** use host-specific features for correctness or security:
  no extended attributes, no POSIX ACLs or mode bits for authorization, no file ownership checks,
  no symlinks or hard links, no OS file-change notifications (inotify, FSEvents, ReadDirectoryChangesW).
  Such features **may** be used as optional optimizations if the behaviour is the same without them.
- **REQ-PLT-05** Deployment files (`compose.yaml`, scripts) **must not** contain hard-coded host paths.
  Host paths **must** come from variables (`FILESERV_DATA_DIR`, `FILESERV_ETC_DIR`) with documented defaults.
- **REQ-PLT-06** Helper scripts shipped for operators **must** be POSIX `sh` and **must not** rely on GNU-only
  or BSD-only tool options. Anything more complex **must** be a subcommand of the Java application.
- **REQ-PLT-07** Autostart **must** rely on the container restart policy. Host-specific notes
  (systemd on Linux, login items/launchd on macOS) **may** be documented as extras.

### 9. Filesystem Independence

The data directory may be on any local or attached filesystem. APFS is one of them, not a precondition.

- **REQ-FS-01** Storage **must** work on every filesystem that offers: hierarchical directories,
  file names of at least 255 bytes, rename within one directory, and `fsync`.
  Supported filesystems:

  | Tier | Filesystem                                                         | Verified by                       |
  |:-----|:-------------------------------------------------------------------|:----------------------------------|
  | 1    | ext4, XFS, Btrfs, ext4 with `casefold` (case-insensitive), tmpfs     | CI on every PR (loop devices)     |
  | 2    | APFS (case-sensitive and -insensitive), ZFS, NTFS (`ntfs3`), exFAT, HFS+ | release checklist (manual)    |
  | 3    | FAT32, NFS, SMB/CIFS mounts, FUSE (sshfs, rclone mount)            | best effort, startup warning      |

- **REQ-FS-02** At startup the server **must** probe the data filesystem in a temporary directory
  (`/data/.fileserv-probe-*`, removed afterwards) and log the detected capabilities:
  case sensitivity, Unicode normalization, maximum name length, forbidden characters,
  timestamp granularity, maximum file size, atomic replace on rename.
- **REQ-FS-03** The server **must** behave correctly with each probed capability:

  | Capability found                          | Required behaviour                                                                 |
  |:------------------------------------------|:-----------------------------------------------------------------------------------|
  | case-insensitive (APFS default, NTFS, exFAT, ext4 casefold) | names that differ only in case are one resource. Creating a case-only duplicate **must** fail with `409 Conflict`, not overwrite |
  | normalization-insensitive or normalizing (APFS, HFS+) | names are compared after NFC normalization. NFC and NFD forms are one resource |
  | forbidden characters (`\ : * ? " < > \|` on NTFS/exFAT/FAT) | requests with such names **must** fail with `400 Bad Request` before touching the disk |
  | name length limit                         | longer names **must** fail with `400` (not a truncated name)                       |
  | maximum file size (FAT32: 4 GiB - 1)      | larger uploads **must** fail with `507 Insufficient Storage`, no partial file left |
  | coarse timestamps (FAT: 2 s, exFAT: 10 ms) | ETags **must** still change on every successful write                             |
  | no atomic replace on rename               | writes **must** still never expose a partially written file under its final name |

- **REQ-FS-04** The server **must not** rely on file ownership or permission bits. It **must** work when the
  filesystem has no POSIX ownership (exFAT, FAT, NTFS via mount options) or maps all files to one user (NFS squash).
- **REQ-FS-05** Every file the server creates itself (access files, temp files, probe files) **must** have a name
  that is valid on all Tier 1-2 filesystems (ASCII, no forbidden characters, <= 64 bytes).
  Leftover temp files **must** be cleaned up at startup.
- **REQ-FS-06** Reserved-name checks (REQ-IAM-04, REQ-IAM-12) **must** be case-insensitive and
  NFC-normalized on **every** filesystem, so the security outcome does not depend on the filesystem.
- **REQ-FS-07** Changes to externally edited files (`users`, `groups`, `.davaccess`) **must** be detected by
  polling, and **must** be detected even when two edits fall within the filesystem's timestamp granularity
  (compare size and a content hash, not only mtime).
- **REQ-FS-08** Text configuration files **must** be accepted with LF or CRLF line endings and with or without
  a UTF-8 BOM, so they can be edited on any OS.
- **REQ-FS-09** Path handling in code **must** use `java.nio.file.Path` APIs. Code **must not** build paths by
  string concatenation with `/` or `\`.

### 10. Simultaneous WebDAV and SMB access

See [CIFS.md](CIFS.md) and [ADR 0007](adr/0007-smb-on-the-same-data.md).

- **REQ-MP-01** The same data directory **must** be servable over WebDAV and SMB at the same time, by one FileServ instance.
- **REQ-MP-02** SMB access **must** be optional and off by default. Switching it on **must not** require extra
  container privileges, a second process or an image variant.
- **REQ-MP-03** Authorization over SMB **must** use the same `.davaccess` rules, owners and admin group as WebDAV,
  evaluated by the same code. For any user, path and operation, SMB **must not** allow more than WebDAV.
- **REQ-MP-04** Internal files (REQ-IAM-12) and access files (REQ-IAM-04) **must** behave the same over SMB as over WebDAV.
  Writes to `.davaccess` over SMB **must** be validated (REQ-IAM-10); invalid content **must** be refused at file close.
- **REQ-MP-05** A change made over one protocol **must** be visible over the other protocol on the next request
  (no client or server cache serving stale data). ETags **must** change when a file is changed over SMB.
- **REQ-MP-06** Locks **must** work across protocols: a WebDAV lock **must** block conflicting SMB opens, and an SMB
  handle open for writing **must** block conflicting WebDAV writes (`423 Locked`).
- **REQ-MP-07** While SMB is enabled, the server **must** refuse, over every protocol, names that SMB cannot represent
  and names that differ from a sibling only in case or Unicode normalization.
- **REQ-MP-08** SMB **must** use SMB 2.1 or newer, NTLMv2 only, with signing required. SMB1 and NTLMv1 **must** be disabled.
- **REQ-MP-09** SMB passwords (NT hashes) **must** be managed externally in an `smbpasswd` file, like the other
  identity files (section 7). A user without an SMB password **must** still be able to use WebDAV.
- **REQ-MP-10** SMB metadata (extended attributes, alternate data streams) **must** be stored without relying on
  filesystem xattrs (REQ-PLT-04).
- **REQ-MP-11** Only one FileServ instance **must** serve a data directory at a time.
- **REQ-MP-12** The SMB server **must** be implemented in Java and run inside the FileServ JVM, without native
  dependencies (no Samba, no FUSE, no JNI or native libraries). Pure-Java libraries are allowed.
- **REQ-MP-13** The SMB server **must** support the dialects 2.1, 3.0, 3.0.2 and 3.1.1 (with pre-auth integrity),
  signing (HMAC-SHA256, AES-CMAC, AES-GMAC) and encryption (AES-CCM, AES-GCM). SMB1 and NetBIOS **must not** be offered.
- **REQ-MP-14** The SMB parser **must** enforce resource limits (connections, sessions, open files, credits, message
  size, timeouts) and **must** be covered by fuzz tests.
