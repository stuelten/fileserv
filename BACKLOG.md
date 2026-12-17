# Backlog

## Goal

**A simple WebDAV server in a container on a home server.**

The server should run on 
e.g. a Mac mini running macOS or a Raspi running Debian
and be independent of host OS and filesystem. 
Data stays outside the container.
Users, groups and permissions are managed with text files;
permissions live in `.davaccess` files
that owners and admins edit over WebDAV.

Specs: [docs/Requirements.md](docs/Requirements.md) (`REQ-*` IDs), [docs/IAM.md](docs/IAM.md), [docs/Deployment.md](docs/Deployment.md), [docs/Testing.md](docs/Testing.md), [ADRs](docs/adr/README.md)

**Status:** `DONE` done, `WIP` in progress, `TODO` to do, `LATER` blocked or later, `DECIDE` needs a decision
**Priority:** P0 = security fix or blocker, P1 = needed for release 1.0, P2 = nice to have

Rule: an item is DONE only when its tests (column *Tests*) exist and pass in CI.

## Milestones

| #  | Milestone                                      | Items                                  | Status |
|:---|:-----------------------------------------------|:---------------------------------------|:-------|
| M0 | Plan & docs                                    | DOC-01 ... DOC-06                        | DONE     |
| M1 | Close security holes in the current code       | SEC-01 ... SEC-07, WD-01                 | TODO     |
| M2 | Test infrastructure                            | TST-01 ... TST-06                        | TODO     |
| M3 | `.davaccess` IAM (read path, owners)           | IAM-01 ... IAM-08, IAM-16 ... IAM-17       | TODO     |
| M4 | WebDAV completeness for Finder/Explorer        | WD-01 ... WD-08                          | TODO     |
| M5 | Container image & deployment                   | CNT-01 ... CNT-11                        | TODO     |
| M5b| Host-OS & filesystem independence              | PLT-01 ... PLT-12                        | TODO     |
| M6 | Permission management over WebDAV (text editor + RFC 3744) | ACL-01 ... ACL-14            | TODO     |
| M7 | Release 1.0 (Debian reference host + macOS)    | REL-01 ... REL-06                        | TODO     |
| M8 | Later: more `.davaccess` directives (like `.htaccess`) | DIR-01 ... DIR-06                | LATER      |
| M9 | SMB/CIFS on the same data, pure Java (WebDAV + SMB at once) | SMB-01 ... SMB-20         | TODO     |

Suggested order: M1 -> M2 -> M3 -> M4 -> M5/M5b -> M6 -> M7. M4, M5 and M5b can run in parallel with M3.
PLT-01 (filesystem probe) should land before WD-01, because the path normalizer uses its results.

---

## M0 - Plan & docs

| ID     | Item                                                                     | Prio | Status | Tests | Notes |
|:-------|:-------------------------------------------------------------------------|:-----|:-------|:------|:------|
| DOC-01 | Choose docs tooling: Markdown in `./docs` + MkDocs (`mkdocs.yml`)         | P1   | DONE     | -     | ADR 0001 |
| DOC-02 | IAM spec: users, groups, sidecar format, evaluation, `ACL` mapping       | P1   | DONE     | -     | `docs/IAM.md`, ADR 0002 |
| DOC-03 | Deployment spec: container, volumes, Mac mini setup                      | P1   | DONE     | -     | `docs/Deployment.md`, ADR 0003 |
| DOC-04 | Test strategy                                                            | P1   | DONE     | -     | `docs/Testing.md`, ADR 0004 |
| DOC-05 | Requirements for container + external IAM                                | P1   | DONE     | -     | `docs/Requirements.md` sections 6-7 |
| DOC-06 | This backlog                                                             | P1   | DONE     | -     | |
| DOC-11 | Magic name `.davaccess`, owners, editing over WebDAV (REQ-IAM-02, -04, -08 to -13), ADR 0006 | P1 | DONE | - | `docs/IAM.md` sections 4-5, 8 |
| DOC-12 | SMB on the same data: ADR 0007 (pure Java, SMBLibrary port), `docs/CIFS.md`, REQ-MP-01..14, cross-protocol test plan | P1 | DONE | - | |
| DOC-10 | Requirements for host-OS and filesystem independence (REQ-PLT-*, REQ-FS-*), ADR 0005 supersedes 0003 | P1 | DONE | - | `docs/Requirements.md` sections 8-9 |
| DOC-07 | GitHub Pages workflow for the MkDocs site                                | P2   | TODO     | build in CI | |
| DOC-08 | Convert PlantUML diagrams in `Architecture.md` to Mermaid                | P2   | DONE     | rendered with mermaid-cli | 5 diagrams converted; all 10 Mermaid diagrams in docs render |
| DOC-09 | README: quick start with compose, link to docs                           | P1   | TODO     | -     | after CNT-05 |

## M1 - Security fixes in the current code (found during planning)

| ID     | Item                                                                                                  | Prio | Status | Tests | Notes |
|:-------|:------------------------------------------------------------------------------------------------------|:-----|:-------|:------|:------|
| SEC-01 | `FileAuthorizator` falls back to OS file permissions -> every authenticated user gets full access when the process can write the data. Remove the fallback, deny by default | P0 | TODO | `FileAuthorizatorTest`: user without rules -> denied | `FileAuthorizator.java` (OS fallback) |
| SEC-02 | `.acl` sidecar can be read and overwritten through WebDAV (`PUT /dir/.acl`) by any user with write access -> privilege escalation. Until IAM-16 lands: block it in all methods incl. `Destination` | P0 | TODO | `SidecarProtectionTest` | IAM.md section 6 |
| SEC-03 | Authorization checks one permission per method. PUT-new/MKCOL do not check `bind` on the parent, DELETE/MOVE do not check `unbind` on the parent | P0 | TODO | `MethodPrivilegeMapperTest`, `AuthzOverHttpTest` | IAM.md section 4.5 |
| SEC-04 | `--behind-proxy` defaults to `true` -> a spoofed `X-Forwarded-Proto: https` makes Basic Auth over HTTP pass. Default `false` | P0 | TODO | `AuthenticationTest` | `FileServApp` option |
| SEC-05 | TLS key is generated at image build time with password `changeit` -> every image has the same private key | P0 | TODO | `TlsIT` | CNT-04 |
| SEC-06 | Entrypoint always passes `--allow-http` | P1 | TODO | `ImageStartsIT` | |
| SEC-07 | `DbStorage` is read through reflection to get its `DataSource` | P2 | TODO | - | refactor: `Storage` exposes its `Authorizator` or a factory pairs them |

## M2 - Test infrastructure

| ID     | Item                                                                                           | Prio | Status | Tests | Notes |
|:-------|:-----------------------------------------------------------------------------------------------|:-----|:-------|:------|:------|
| TST-01 | `FileServTestServer` JUnit 5 extension. Replace the duplicated Jetty setup in `fileserv-app` tests | P1 | TODO | - | |
| TST-02 | Surefire `*Test` / Failsafe `*IT`, profile `-Pit`                                              | P1   | TODO     | - | parent POM |
| TST-03 | JaCoCo with gates (IAM package >= 90 % branch, overall >= 75 % line)                             | P1   | TODO     | - | |
| TST-04 | Add jqwik for property-based tests                                                             | P1   | TODO     | - | |
| TST-05 | New module `fileserv-it` with Testcontainers, builds the image from the Dockerfile             | P1   | TODO     | `ImageStartsIT` | |
| TST-06 | litmus container + known-failures list, `LitmusIT`                                            | P1   | TODO     | `LitmusIT` | Testing.md section 5 |
| TST-07 | CI: run `mvn verify -Pit` on PRs, upload reports                                               | P1   | TODO     | - | `.github/workflows/` |
| TST-08 | PIT mutation testing, nightly                                                                  | P2   | TODO     | - | |
| TST-09 | rclone + cadaver client ITs                                                                    | P2   | TODO     | `RcloneIT`, `CadaverIT` | |
| TST-10 | `docs/ClientChecklist.md` for manual client checks                                             | P1   | TODO     | - | Testing.md section 8 |

## M3 - `.davaccess` IAM (read path, owners)

| ID     | Item                                                                                     | Prio | Status | Tests | Notes |
|:-------|:-----------------------------------------------------------------------------------------|:-----|:-------|:------|:------|
| IAM-01 | `Principal` (user + resolved groups) instead of `User` in `Authorizator`                  | P1   | TODO     | unit | `Group` record exists |
| IAM-02 | `GroupsFile` loader: `/etc/fileserv/groups`, nested groups, cycle detection               | P1   | TODO     | `GroupsFileTest` | IAM.md section 3 |
| IAM-03 | `ReloadingFile<T>` helper: mtime+size, keep last good version on error                   | P1   | TODO     | `ReloadingFileTest` | used by users, groups, ACLs |
| IAM-04 | `.davaccess` parser + writer: directives `owner`/`grant`/`deny`, unknown directive = invalid, errors with line numbers, round trip keeps comments | P1 | TODO | `AclFileParserTest` | IAM.md section 4.2 |
| IAM-05 | `AccessFileAuthorizator`: level walk, deny-wins, `on`, `this-only`, admin group, fail closed, cache | P1 | TODO | `AccessFileAuthorizatorTest` + `authz-matrix.csv` + jqwik | IAM.md section 4.4, replaces `FileAuthorizator` |
| IAM-06 | Privilege model: add `WRITE_PROPERTIES`, `READ_CURRENT_USER_PRIVILEGE_SET`, aggregation; drop `EXECUTE` | P1 | TODO | unit | IAM.md section 4.3 |
| IAM-07 | Servlet: per-method multi-check from IAM.md section 4.5, 404-instead-of-403, PROPFIND child filtering | P1 | TODO | `AuthzOverHttpTest`, `ListingFilterTest` | fixes SEC-03 |
| IAM-08 | `ReservedNameFilter` in servlet + CIFS frontend: access-file names (owner/admin only, 404 for others) and internal `.fileserv*` names (nobody) | P1 | TODO | `ReservedNameFilterTest`, `AccessFileHttpTest`, `InternalFilesHttpTest` | fixes SEC-02, REQ-IAM-04/12 |
| IAM-09 | `fileserv-acl` CLI: `show`, `grant`, `deny`, `revoke`, `check <user> <path>`, `migrate`   | P1   | TODO     | CLI unit tests | like `fileserv-smbpasswd` |
| IAM-10 | Users file hot reload (bcrypt authenticator)                                             | P1   | TODO     | `HotReloadTest` | |
| IAM-11 | Audit logger (`AUDIT` marker): login failures, 403s, ACL changes                         | P1   | TODO     | log capture test | |
| IAM-12 | Login rate limiting per user+IP (exponential backoff)                                    | P2   | TODO     | unit | |
| IAM-13 | -> replaced by IAM-16 (`owner` directive)                                                | -    | -      | - | |
| IAM-14 | Groups from LDAP                                                                         | P2   | LATER      | `LdapAuthenticatorTest` | |
| IAM-15 | `REPORT`s: `acl-principal-prop-set`, `principal-match`, `principal-property-search`      | P2   | LATER      | - | only if a client needs them |
| IAM-16 | `owner` directive: owners = union along the path, implicit `read-acl`/`write-acl` that no deny removes, `write-acl` not grantable, `DAV:owner` | P1 | TODO | `AccessFileAuthorizatorTest` (owner rows in `authz-matrix.csv`) | REQ-IAM-08 |
| IAM-17 | `fileserv init` writes `owner user:<name>` into home directories                        | P1   | TODO     | unit + IT | |

## M4 - WebDAV completeness (Finder / Explorer)

| ID     | Item                                                                                       | Prio | Status | Tests | Notes |
|:-------|:-------------------------------------------------------------------------------------------|:-----|:-------|:------|:------|
| WD-01  | Path normalizer: `..`, `%2e`, `%2f`, `\`, NUL, NFC. One place, used by every method and `Destination` | P0 | TODO | `PathNormalizerTest` + jqwik | |
| WD-02  | `URLDecoder` decodes `+` as space -> files with `+` in the name break. Use RFC 3986 percent-decoding | P1 | TODO | `PathNormalizerTest`, `UnicodeNamesScenario` | `WebDavServlet.getPath` |
| WD-03  | `Destination` must point to the same host and servlet context, else 502                    | P1   | TODO     | `MethodsTest` | RFC 4918 section 9.9.4 |
| WD-04  | MOVE/COPY: `Overwrite`, `Depth`, 201/204/412 per RFC 4918                                  | P1   | TODO     | `MethodsTest`, litmus `copymove` | |
| WD-05  | PROPPATCH: dead properties in a `.fileserv.props` sidecar (same protection as ACL files)    | P1   | TODO     | litmus `props`, `FinderMetadataScenario` | Finder/Explorer send it; today -> 501 |
| WD-06  | PROPFIND: `allprop`, `propname`, `Depth: infinity` -> 403 `propfind-finite-depth`, quota props | P1 | TODO | litmus `props` | |
| WD-07  | Locks: depth-infinity locks, lock-null resources, timeouts, `If` header with ETags         | P1   | TODO     | litmus `locks` | |
| WD-08  | Atomic PUT: write to temp file in the same dir, then rename (no partial files)             | P1   | TODO     | `GracefulShutdownIT` | |
| WD-09  | GET `Range`, `If-None-Match`/`If-Modified-Since`                                           | P2   | TODO     | `MethodsTest` | |
| WD-10  | -> moved to PLT-04                                                                           | -    | -      | - | |

## M5 - Container image & deployment

| ID     | Item                                                                                        | Prio | Status | Tests | Notes |
|:-------|:--------------------------------------------------------------------------------------------|:-----|:-------|:------|:------|
| CNT-01 | Multi-stage Dockerfile (Maven build stage -> JRE runtime)                                    | P1   | TODO     | `ImageStartsIT` | |
| CNT-02 | Non-root user 10001, `PUID`/`PGID`, read-only rootfs, `cap_drop: ALL`                        | P1   | TODO     | `ImageStartsIT` | |
| CNT-03 | New paths: `/data`, `/etc/fileserv` (ro), `/var/lib/fileserv` (state)                       | P1   | TODO     | `PersistenceIT` | |
| CNT-04 | TLS from `/etc/fileserv/tls`, else self-signed into state on first start                    | P0   | TODO     | `TlsIT` | fixes SEC-05 |
| CNT-05 | `compose.yaml` per Deployment.md section 4, replaces `docker-compose.yml`                           | P1   | TODO     | `docker compose config` in CI | |
| CNT-06 | Startup guards (marker file, users, root ACL/admin, writability)                            | P1   | TODO     | `StartupGuardsIT` | Deployment.md section 5 |
| CNT-07 | Health endpoint `/.well-known/fileserv/health` + `HEALTHCHECK`                               | P1   | TODO     | `ImageStartsIT` | |
| CNT-08 | Multi-arch build (`buildx` arm64+amd64), push to GHCR in the release workflow               | P1   | TODO     | CI | `.github/workflows/release.yml` |
| CNT-09 | `fileserv init` subcommand: marker, root ACL, example groups                                | P1   | TODO     | unit + IT | |
| CNT-10 | Host runbooks: Debian (reference) and macOS appendices, backup, autostart                  | P1   | TODO     | manual | Deployment.md appendices A/B |
| CNT-11 | Extend `test/run-full-test.sh` to deploy on any host via compose and run all scenarios     | P1   | TODO     | - | must be POSIX `sh` (PLT-10) |
| CNT-12 | Optional Caddy reverse proxy for a trusted cert on `macmini.local`                          | P2   | TODO     | - | |
| CNT-13 | Bonjour/mDNS advertisement (`_webdavs._tcp`)                                                | P2   | LATER      | - | needs host networking; VM-based runtimes make it tricky |
| CNT-14 | Decide: CIFS in the container? -> yes, in the same image and JVM (pure-Java SMB server), see M9 | P2   | DONE     | - | ADR 0007, CIFS.md |
| CNT-15 | Paths from variables (`FILESERV_DATA_DIR`, `FILESERV_ETC_DIR`, `PUID`/`PGID`), `.env.example` | P1 | TODO | `docker compose config` in CI | REQ-PLT-05 |
| CNT-16 | Rootless Podman support (`keep-id`, SELinux `:Z`) + CI job                                  | P1   | TODO     | `ImageStartsIT`, `PersistenceIT` under Podman | REQ-CNT-08 |

## M5b - Host-OS & filesystem independence

| ID     | Item                                                                                       | Prio | Status | Tests | Req |
|:-------|:-------------------------------------------------------------------------------------------|:-----|:-------|:------|:----|
| PLT-01 | `FsCapabilities` + startup probe (case, normalization, name length, forbidden chars, mtime granularity, max size, atomic replace); log it; Tier 3 warning | P1 | TODO | `FsProbeTest` | REQ-FS-02 |
| PLT-02 | Startup guard: refuse to start below the FS minimum                                        | P1   | TODO     | `StartupGuardsIT` | REQ-FS-01 |
| PLT-03 | NFC normalization of all incoming names; lookups NFC-compared                              | P1   | TODO     | `UnicodeNormalizationTest` | REQ-FS-03 |
| PLT-04 | Case-insensitive FS: case-only collisions -> `409`                                          | P1   | TODO     | `CaseCollisionTest` | REQ-FS-03 |
| PLT-05 | Forbidden characters and name length -> `400` before touching the disk                      | P1   | TODO     | `ForbiddenNameTest`, `NameLengthTest` | REQ-FS-03 |
| PLT-06 | Max file size -> `507`, no partial file                                                     | P2   | TODO     | `MaxFileSizeTest` | REQ-FS-03 |
| PLT-07 | ETag independent of mtime granularity (size + mtime + change counter)                      | P1   | TODO     | `ETagGranularityTest` | REQ-FS-03 |
| PLT-08 | Remove all reliance on xattrs, ownership, mode bits, links, OS change notifications; temp-file cleanup at start | P1 | TODO | `NoOwnershipTest`, code review | REQ-PLT-04, REQ-FS-04/05 |
| PLT-09 | Config parsing: CRLF + BOM; polling reload with content hash                               | P1   | TODO     | `CrlfBomConfigTest`, `HotReloadOnFsTest` | REQ-FS-07/08 |
| PLT-10 | Entrypoint and operator scripts POSIX `sh`, `shellcheck --shell=sh` in CI                  | P1   | TODO     | CI | REQ-PLT-06 |
| PLT-11 | `@Tag("platform")` suite + CI matrix: Tier 1 FS via loop devices (gating), exFAT/NTFS/FAT32 (report), arm64 runner | P1 | TODO | Testing.md section 7b | REQ-PLT-01/02, REQ-FS-01 |
| PLT-12 | Native (no container) runs of the platform suite on `macos-latest` (APFS both modes) and `windows-latest` (NTFS) | P1 | TODO | Testing.md section 7b | REQ-PLT-03 |

## M6 - Permission management over WebDAV (RFC 3744)

| ID     | Item                                                                                       | Prio | Status | Tests | Notes |
|:-------|:-------------------------------------------------------------------------------------------|:-----|:-------|:------|:------|
| ACL-01 | `DAV: 1, 2, access-control` header and `ACL` in `Allow`                                    | P1   | TODO     | `MethodsTest` | |
| ACL-02 | PROPFIND `DAV:current-user-privilege-set`                                                  | P1   | TODO     | `AclMethodTest` | |
| ACL-03 | PROPFIND `DAV:supported-privilege-set`, `DAV:acl-restrictions`                             | P1   | TODO     | `AclMethodTest` | |
| ACL-04 | PROPFIND `DAV:acl` incl. `DAV:inherited` ACEs (needs `read-acl`)                            | P1   | TODO     | `AclMethodTest` | |
| ACL-05 | Principal collection `/.principals/users/*`, `/.principals/groups/*` (read-only)           | P1   | TODO     | `AclMethodTest` | |
| ACL-06 | `ACL` method: XML -> rules, precondition errors (section 8.1.1)                                     | P1   | TODO     | `AclXmlCodecTest`, `AclMethodTest` | |
| ACL-07 | Atomic `.davaccess` write (temp + fsync + rename), per-path lock, cache invalidation, audit log entry | P1 | TODO | `AclWriterTest`, `ConcurrencyTest` | |
| ACL-08 | MOVE of a directory keeps its access files, COPY does not                                   | P1   | TODO     | `AccessFileHttpTest` | |
| ACL-09 | Scenarios `FamilyShareScenario`, `AclRoundTripScenario`, `AccessFileAttackScenario`         | P1   | TODO     | scenarios | |
| ACL-10 | GET/PROPFIND of `.davaccess` for owners and admins; listed only for users with `read-acl`   | P1   | TODO     | `AccessFileHttpTest` | REQ-IAM-04 |
| ACL-11 | PUT `.davaccess` with validation: `422` + error lines, old file kept, 64 KiB limit (`413`)  | P1   | TODO     | `AccessFileHttpTest` | REQ-IAM-10 |
| ACL-12 | Editor save sequences: MOVE/COPY onto `.davaccess` validated, temp/backup names (`.davaccess*`, `._.davaccess*`) protected but inactive, case variants `409` | P1 | TODO | `AccessFileHttpTest`, `EditAccessFileScenario` | REQ-IAM-09 |
| ACL-13 | Strong ETags + `If-Match` (`412`) on access files, shared with the `ACL` method               | P1   | TODO     | `AccessFileHttpTest`, `ConcurrencyTest` | REQ-IAM-11 |
| ACL-14 | Manual check: edit `.davaccess` with TextEdit (Finder mount), Notepad (Explorer), vim (davfs2) | P1 | TODO | `docs/ClientChecklist.md` | |

## M7 - Release 1.0

| ID     | Item                                                               | Prio | Status | Tests | Notes |
|:-------|:-------------------------------------------------------------------|:-----|:-------|:------|:------|
| REL-01 | litmus: `basic`, `copymove`, `http`, `props`, `locks` all green    | P1   | TODO     | `LitmusIT` | |
| REL-02 | Client checklist signed off (Finder, Explorer, iOS Files)          | P1   | TODO     | manual | TST-10 |
| REL-03 | Security review of IAM + container (`/security-review`)            | P1   | TODO     | - | |
| REL-04 | Deploy on the reference host (Debian) and on macOS, restore test from backup | P1 | TODO | manual | Deployment.md appendices |
| REL-06 | Tier 2 filesystem checks: APFS, ZFS, NTFS, exFAT, HFS+ (manual list in ClientChecklist) | P1 | TODO | L5b suite | REQ-FS-01 |
| REL-05 | `CHANGELOG.md` + tag `1.0.0`                                       | P1   | TODO     | - | `bin/release.sh` |

## M8 - Later: more `.davaccess` directives (like `.htaccess`)

Not part of 1.0. Each story needs a requirement ID and an ADR before work starts (IAM.md section 8).

| ID     | Item                                                                                        | Prio | Status | Tests | Notes |
|:-------|:--------------------------------------------------------------------------------------------|:-----|:-------|:------|:------|
| DIR-01 | Directive framework: registry of directive parsers, shared validation, owner/admin only, audit | P2 | LATER | unit | prerequisite for DIR-02..06 |
| DIR-02 | `share`: one-click sharing links (secret token URL, expiry, optional password, read-only)     | P2   | LATER      | - | needs anonymous access path + rate limiting |
| DIR-03 | `rewrite`: file name rewrite / aliases                                                       | P2   | LATER      | - | |
| DIR-04 | `index`: default file for GET on a directory                                                 | P2   | LATER      | - | |
| DIR-05 | `upload-limit` / `allow-types`: drop-box folders                                             | P2   | LATER      | - | |
| DIR-06 | `quota`, `expire`: subtree size limit, automatic cleanup                                     | P2   | LATER      | - | |

## M9 - SMB/CIFS on the same data (pure Java)

WebDAV and SMB serve the same data at the same time, with the same permissions and locks, from one JVM,
without native dependencies. Design: [docs/CIFS.md](docs/CIFS.md), [ADR 0007](docs/adr/0007-smb-on-the-same-data.md).
Starting point: a Java port of the SMB2 server part of [SMBLibrary](https://github.com/TalAloni/SMBLibrary) (C#, LGPL-3.0).
Depends on M3 (IAM), WD-05 (dead property store), PLT-01..07 (name policy, change counter).
Release target: 1.1, unless pulled into 1.0.

| ID     | Item | Prio | Status | Tests | Req |
|:-------|:-----|:-----|:-------|:------|:----|
| SMB-01 | Spike (2-4 weeks): port negotiate 2.1/3.0, NTLMv2 session setup, tree connect, create/read/write/close, query directory; connect with `smbclient`, `mount.cifs`, Windows 11, macOS; write a spike report and confirm or revise ADR 0007 | P1 | TODO | spike report | REQ-MP-12 |
| SMB-02 | Licence decision for the port: separate LGPL-3.0 module, commercial licence from the author, or own implementation (option D) | P1 | DECIDE | - | - |
| SMB-03 | New module `fileserv-smb`: port SMBLibrary `SMB2`, `Server` (SMB2 parts), `NTFileStore`, `Authentication`, `RPC`, `Services`; `PORTING.md` with upstream commit and deviations; no SMB1, NetBIOS, client | P1 | TODO | `Smb2CodecTest`, `CompoundAndCreditTest` | REQ-MP-12 |
| SMB-04 | Transport: direct TCP, virtual threads, resource limits and timeouts | P1 | TODO | `LimitsTest` | REQ-MP-14 |
| SMB-05 | Security: NTLMv2 against NT hashes (`smbpasswd`), NTLMv1/LM removed, signing required (HMAC-SHA256, AES-CMAC, AES-GMAC) | P1 | TODO | `NtlmV2Test`, `SigningTest`, `SmbSecurityIT` | REQ-MP-08, -09, -13 |
| SMB-06 | Dialects 3.0.2 and 3.1.1: negotiate contexts, pre-auth integrity, `FSCTL_VALIDATE_NEGOTIATE_INFO` in the server | P1 | TODO | `NegotiateTest` | REQ-MP-13 |
| SMB-07 | Encryption: transform header, AES-128/256-CCM/GCM, per-share `smb.encrypt` | P1 | TODO | `EncryptionTest`, `SmbclientIT` | REQ-MP-13 |
| SMB-08 | `FileServNtFileStore` adapter: authorization (CIFS.md section 6), NTSTATUS mapping, special names, `.davaccess` validated on close, case-insensitive lookup | P1 | TODO | `FileServNtFileStoreTest`, `AuthzMatrixOverSmbTest`, `SpecialNamesOverSmbTest` | REQ-MP-03, -04 |
| SMB-09 | `NamePolicy` SMB-compatible profile on all protocols; `fileserv check --smb-names` | P1 | TODO | `SmbNamePolicyTest`, `NamePolicyAcrossProtocolsTest` | REQ-MP-07 |
| SMB-10 | Shared `LockManager`: WebDAV locks, SMB opens, share modes, byte-range locks, release on disconnect | P1 | TODO | `CrossProtocolLockTest`, `CrossProtocolLockOverWireTest` | REQ-MP-06 |
| SMB-11 | Change events from all writers; SMB change notify completes from them; ETag/LastWriteTime in step | P1 | TODO | `ChangeNotifyTest`, `ETagAfterSmbWriteTest` | REQ-MP-05 |
| SMB-12 | Streams, DOS attributes, AFP streams in the dead property store; macOS `AAPL` create context | P1 | TODO | `StreamsAndXattrsTest`, Finder checklist | REQ-MP-10 |
| SMB-13 | Persistent file ID map                                                                     | P1   | TODO   | `FileIdMapTest` | - |
| SMB-14 | Share config from `--share` (+ homes, `IPC$`, `smb.*` options), `--smb-port`; remove placeholder classes in `fileserv-cifs` | P1 | TODO | `SmbInImageIT` | REQ-MP-01, -02 |
| SMB-15 | Discovery: WS-Discovery and mDNS `_smb._tcp`                                               | P2   | LATER  | - | - |
| SMB-16 | Option: "performance profile" with leases and durable handles                              | P2   | LATER  | - | - |
| SMB-17 | Single-instance guard (`/data/.fileserv-instance`)                                         | P1   | TODO   | `SingleInstanceIT` | REQ-MP-11 |
| SMB-18 | Audit log and shared login rate limiting for SMB                                          | P1   | TODO   | `SmbSecurityIT` | - |
| SMB-19 | Cross-protocol test suite (Testing.md section 7c), fuzzing, smbtorture subset              | P1   | TODO   | Testing.md section 7c | REQ-MP-*, -14 |
| SMB-20 | Client checklist over SMB (Windows Explorer, Finder, `mount.cifs`, iOS Files) + SMB perf scenarios | P1 | TODO | manual, L7 | - |
| SMB-F1 | Fallback only if SMB-01 fails: Samba on a FUSE view (CIFS.md section 12)                   | P2   | LATER  | - | - |
