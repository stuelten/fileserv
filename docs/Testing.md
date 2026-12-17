# Testing FileServ

Part 1 is the **test strategy**: which tests exist, why, and where they live.
Part 2 is the **manual tools** for running tests against a live server.
Background: [ADR 0004](adr/0004-test-strategy.md).

# Part 1 - Test strategy

## 1. Principles

1. **Test behaviour at the cheapest layer that can show it.** Evaluation logic belongs in unit tests.
   HTTP semantics belong in in-process component tests. The container and real clients only get
   the things that need them.
2. **Security-relevant code is tested negatively first.** For every "user X can do Y" test,
   there is a "user Z cannot do Y" test. Default deny is asserted explicitly.
3. **One source of truth for end-to-end flows:** scenarios in `fileserv-test-webdav`
   run in CI (in-process) and against the deployed container (CLI).
4. **Tests are deterministic and hermetic:** `@TempDir`, port 0, no shared state,
   no sleeps (inject the clock and the cache TTL), seeded random data (`DeterministicInputStream`).
5. **Failing tests show *why*:** AssertJ with descriptive messages. Matrix tests print the matrix cell.

## 2. Layers

```mermaid
flowchart BT
    U["L1 Unit - ms, hundreds<br/>parser, evaluator, path normalizer, lock manager"]
    P["L1b Property-based - jqwik<br/>invariants of evaluator & path normalizer"]
    C["L2 Component - in-process Jetty, s<br/>every method, status codes, authz matrix over HTTP"]
    K["L3 Conformance - litmus in container<br/>RFC 4918 compliance"]
    S["L4 Scenarios - fileserv-test-webdav<br/>client flows (Finder, Explorer), multi-user ACL"]
    I["L5 Container IT - Testcontainers<br/>image, volumes, non-root, startup checks, reload"]
    FS["L5b Platform matrix - host OS x filesystem<br/>storage + IAM suite on ext4, XFS, Btrfs, casefold, APFS, NTFS, ..."]
    M["L6 Client compatibility - manual checklist + rclone/cadaver automated"]
    PF["L7 Performance - nightly, on the target host, non-gating"]
    U --> P --> C --> K --> S --> I --> FS --> M --> PF
```

| Layer | Runner / naming          | Module                        | When            | Gate          |
|:------|:-------------------------|:------------------------------|:----------------|:--------------|
| L1/L1b| Surefire, `*Test`        | each module                   | every build     | yes           |
| L2    | Surefire, `*Test`        | `fileserv-app`                | every build     | yes           |
| L3    | Failsafe, `*IT`, `-Pit`  | `fileserv-it` (new)           | PR + main       | yes           |
| L4    | Surefire (in-process) / CLI (live) | `fileserv-app`, `fileserv-test-webdav` | every build / after deploy | yes / smoke |
| L5    | Failsafe, `*IT`, `-Pit`  | `fileserv-it` (new)           | PR + main       | yes           |
| L5b   | `@Tag("platform")` suite, CI matrix | `fileserv-core`, `fileserv-app` | PR (Tier 1) / release (Tier 2) | Tier 1: yes |
| L6    | checklist + `*IT` for rclone/cadaver | `docs/`, `fileserv-it` | before release | manual sign-off |
| L7    | `fileserv-test-webdav` perf scenarios | CLI          | nightly / manual| no, trend only|

Coverage: JaCoCo, **>= 90 % branch coverage on the authz/IAM package**, >= 75 % line coverage overall.
PIT mutation testing on the evaluator and the path normalizer (optional, nightly).

## 3. L1 - Unit tests (what exactly)

### 3.1 ACL file parser (`AclFileParserTest`)

- every principal type, `grant`/`deny`, every privilege name, `on <glob>`, `this-only`, comments, blank lines,
  CRLF, BOM, trailing whitespace, tabs
- invalid input -> whole file invalid (unknown privilege, unknown principal type, missing field,
  `on` without a glob, duplicate keyword, non-UTF-8 bytes)
- round trip: `parse(write(parse(x))) == parse(x)`. Comments, `owner` lines and unrelated rules are kept by the writer.
- directives: `owner` with user and group, unknown directive makes the file invalid, `write-acl` in a rule makes it invalid
- validation errors carry line numbers and a readable message (used for the `422` body)

### 3.2 Evaluator (`AccessFileAuthorizatorTest`, table-driven `@ParameterizedTest` + `@CsvFileSource`)

Fixture tree, built in `@TempDir`:

```text
/.davaccess               grant group:family read ; grant authenticated read this-only
/Family/.davaccess        owner group:parents ; grant group:family write ; deny group:kids write on taxes*
/Family/taxes-2026.pdf
/Family/Photos/
/Family/bob/.davaccess    owner user:bob ; grant user:bob all
/Private/.davaccess       grant user:alice all ; deny group:family all
/Broken/.davaccess        <syntax error>
```

`src/test/resources/authz-matrix.csv` - columns `user, path, privilege, expected`. It must cover:

- default deny (user in no group, path with no rules)
- inheritance over 1, 2 and n levels
- deeper rule overrides higher rule, in **both** directions (deny->grant, grant->deny)
- deny beats grant at the same level (user both in an allowed and a denied group)
- `on` glob match and non-match, glob characters in real file names (`[`, `*`)
- `this-only`: applies to the collection itself, not to its children
- nested groups and the cycle rejection
- admin group bypass, including below `/Broken`
- invalid file -> deny all for its subtree, but siblings keep working
- `unauthenticated` only on anonymous shares
- owners: `parents` hold `read-acl`/`write-acl` on `/Family` **and** on `/Family/bob` (parent owner keeps control);
  `bob` holds them on `/Family/bob` only; a `deny ... all` does not remove them; owners get **no** data access by ownership alone
- `write-acl` in a rule makes the file invalid; `all` does not include `write-acl`
- privilege aggregation (`write` implies `bind`, `unbind`, `write-content`; `all` implies everything)

### 3.3 Other units

| Test                          | Focus                                                                             |
|:------------------------------|:----------------------------------------------------------------------------------|
| `GroupsFileTest`              | parse, nested groups, cycle -> error, reload keeps last good version              |
| `ReloadingFileTest`           | mtime+size change detection, injected clock, concurrent readers during reload    |
| `PathNormalizerTest`          | `%2e%2e`, `..%2f`, `%2f`, `//`, `\`, `;`, NUL, overlong UTF-8, NFC/NFD, `+` stays `+` (today `URLDecoder` turns it into a space: bug `WD-02`) |
| `ReservedNameFilterTest`      | access-file names (`.davaccess`, `.davaccess~`, `._.davaccess`, `.DAVACCESS`, NFD variants) and internal names (`.fileserv*`), in any segment, in `Destination` |
| `MethodPrivilegeMapperTest`   | every row of the table in IAM.md section 4.5, incl. new vs existing resource            |
| `AclXmlCodecTest`             | RFC 3744 XML <-> rules. Every precondition error from section 8.1.1                        |
| `AclWriterTest`               | atomic replace (crash simulation: temp file left, original intact), keeps foreign rules |
| `LockManagerTest` (exists)    | extend: expiry with injected clock, shared/exclusive, depth infinity              |
| `BasicAuthFilterTest` (exists)| extend: malformed Base64, no colon, empty user, UTF-8 password, `X-Forwarded-Proto` ignored when not behind a proxy |

### 3.4 L1b - Property-based (jqwik)

- **Path normalizer:** for every generated string, the result is either rejected or lies inside root,
  and `normalize(normalize(x)) == normalize(x)`.
- **Evaluator:** adding a `deny` rule never grants more. Adding a `grant` rule never denies more.
  An empty tree denies everything for non-admins. Admins are always allowed.
- **Reserved names:** no generated path that contains a reserved segment is ever allowed.

## 4. L2 - Component tests (in-process Jetty over HTTP)

They use the existing pattern (`WebDavServer.build(...)` on port 0, Sardine or `java.net.http.HttpClient`).
Shared test fixture `FileServTestServer` (JUnit 5 extension) to replace the duplicated setup code in
`WebDavIntegrationTest`, `WebDavScenariosTest`, `WebDavClientFlowsTest` and `HttpsSmokeTest`.

| Test class                     | Covers                                                                                   |
|:-------------------------------|:-----------------------------------------------------------------------------------------|
| `MethodsTest` (per method, `@Nested`) | OPTIONS headers (`DAV: 1, 2, access-control`, `Allow`), GET/HEAD (ETag, Last-Modified, Range later), PUT 201/204, MKCOL 201/405/409, DELETE 204/404, COPY/MOVE with `Overwrite: T/F`, `Depth`, 201/204/412, PROPFIND depth 0/1/infinity, allprop/propname/prop, PROPPATCH 207, LOCK/UNLOCK incl. `If` header |
| `AuthzOverHttpTest`            | **the same `authz-matrix.csv`**, turned into HTTP requests through the method mapping. Expected 2xx / 403 / 404 |
| `AclMethodTest`                | PROPFIND `DAV:acl`, `current-user-privilege-set`, `supported-privilege-set`, `acl-restrictions`. ACL method changes the `.davaccess`, and the effect shows on the next request. Every precondition -> 403 + `DAV:error`. `write-acl` missing -> 403 |
| `AccessFileHttpTest`           | every row of IAM.md table 5.2, for three users: admin, owner, ordinary user with `write` on the directory. Owner/admin: GET, PUT (valid: 201/204, invalid: 422 + old file kept), DELETE, MOVE onto `.davaccess` validated. Ordinary user: 404 on read, 403 on write, not listed. Ancestor owner can edit a sub-owner's file. `If-Match` stale: 412. Case variant: 409. Size > 64 KiB: 413. COPY of a directory skips access files, MOVE keeps them |
| `InternalFilesHttpTest`        | `.fileserv-volume`, `.fileserv-props`, `.fileserv-tmp-*`: 404/403 for every method and every user, **admins included** |
| `ListingFilterTest`            | PROPFIND depth 1 leaves out children without `read`                                      |
| `AuthenticationTest`           | 401 + `WWW-Authenticate` without credentials. Wrong password -> 401. HTTP without `--allow-http` -> 403. Spoofed `X-Forwarded-Proto` is ignored |
| `HotReloadTest`                | change `users`/`groups`/`.davaccess` on disk -> the effect shows without restart       |
| `HttpsSmokeTest` (exists)      | keep                                                                                     |
| `ConcurrencyTest`              | parallel PUT/MOVE/ACL on the same tree: no lost ACL updates, no partially written `.davaccess` |

## 5. L3 - Protocol conformance: litmus

[litmus](https://notroot.github.io/litmus/) is the standard WebDAV compliance suite
(`basic`, `copymove`, `props`, `locks`, `http`).

- Runs in a container through Testcontainers (`fileserv-it/src/test/docker/litmus/Dockerfile`)
  against the FileServ image, on a shared Docker network.
- Test user `litmus` with `all` on `/litmus/`.
- Start with an explicit list of **known failures** (`litmus-expected-failures.txt`).
  The build fails on any *new* failure and on any known failure that now passes (so the list shrinks).
- Goal: `basic`, `copymove`, `http` all pass. `props` after `WD-05` PROPPATCH. `locks` after `WD-07`.

## 6. L4 - Scenario tests (`fileserv-test-webdav`)

The existing scenarios (`ShallowCRUD`, `DeepCRUD`, `BigFileCRUD`, `MultiUserACL`, `TwoUsersPermissions`,
`MacOsFinderFlow`, `WindowsExplorerFlow`, `Perf*`) are the end-to-end source of truth.
New scenarios:

| Scenario                       | Flow                                                                              |
|:-------------------------------|:----------------------------------------------------------------------------------|
| `FamilyShareScenario`          | admin sets ACLs with the `ACL` method. Family members write, kids only read, a stranger sees 404 |
| `AclRoundTripScenario`         | PROPFIND `DAV:acl` -> modify -> ACL -> PROPFIND again equals what was set            |
| `AccessFileAttackScenario`     | a user with `write` on a directory tries to read, create, overwrite, move, copy, lock or delete its `.davaccess` (incl. temp/backup names, case/NFD variants, `Destination` tricks) and fails |
| `EditAccessFileScenario`       | owner edits `.davaccess` like real editors do: in-place PUT (TextEdit/Finder mount, Notepad/WebClient), backup + MOVE-overwrite (vim), delete + MOVE (safe-save). Effect visible on the next request; invalid edit refused with 422 |
| `FinderMetadataScenario`       | `._*` AppleDouble files, `.DS_Store`, PROPPATCH of Apple properties, LOCK before PUT |
| `UnicodeNamesScenario`         | NFC vs NFD names, emoji, `+`, `%`, `#`, spaces, case-only renames                 |

Each scenario declares which users and ACLs it needs. The in-process runner (`WebDavScenariosTest`)
and the live CLI set them up the same way.

## 7. L5 - Container integration tests (`fileserv-it`, Testcontainers)

| Test                       | Asserts                                                                              |
|:---------------------------|:-------------------------------------------------------------------------------------|
| `ImageStartsIT`            | image starts, health endpoint is OK within 20 s, runs as uid 10001, rootfs read-only |
| `StartupGuardsIT`          | missing volume marker / empty `users` / no root ACL and no admin / unwritable `/data` -> exits != 0 with a clear log line |
| `PersistenceIT`            | write data, stop and remove the container, start a new one: data and ACLs are still there |
| `ExternalIamIT`            | edit `users`, `groups`, `.davaccess` on the host bind mount -> the effect shows without restart |
| `TlsIT`                    | own cert from `/etc/fileserv/tls` is used. Without one, a self-signed cert is generated into state, not into the image |
| `GracefulShutdownIT`       | `docker stop` during a large PUT: no partial file visible under the final name       |
| `LitmusIT`                 | see L3                                                                               |
| `RcloneIT`, `CadaverIT`    | real CLI clients in containers: copy a tree up and down, compare checksums           |
| `ScenariosAgainstImageIT`  | all L4 scenarios against the built image                                             |

Multi-arch: CI builds `linux/amd64` and runs L5 on it. `linux/arm64` runs on a GitHub-hosted arm64 Linux runner
(or as a smoke run on an arm64 home server with `test/run-full-test.sh`) before a release.

Rootless: `ImageStartsIT` and `PersistenceIT` also run under rootless Podman in a separate CI job (REQ-CNT-08).

## 7b. L5b - Platform matrix: host OS x filesystem

Proves REQ-PLT-* and REQ-FS-*. A **portable test suite**, tagged `@Tag("platform")`, runs against
a data directory given by the system property `fileserv.test.dataDir` (default: `@TempDir`).
CI runs it once per cell of the matrix below.

**Suite content:**

| Test                         | Asserts                                                                                   |
|:-----------------------------|:------------------------------------------------------------------------------------------|
| `FsProbeTest`                | the probe reports the capabilities expected for that filesystem (expected values per cell in `fs-expectations.yaml`) |
| `CaseCollisionTest`          | case-insensitive FS: `PUT /a.txt` then `PUT /A.txt` -> `409`. Case-sensitive FS: two files |
| `UnicodeNormalizationTest`   | NFC and NFD names: one resource on normalizing FS, NFC-compared everywhere, no duplicates in PROPFIND |
| `ForbiddenNameTest`          | `a:b.txt`, `a?.txt`, trailing dot/space on NTFS/exFAT -> `400`, nothing written            |
| `NameLengthTest`             | 255-byte name works, 256 -> `400`. Multi-byte UTF-8 names counted in bytes                 |
| `MaxFileSizeTest`            | FAT32 cell only: 4 GiB upload -> `507`, no partial file (sparse stream, no real 4 GiB in RAM) |
| `ETagGranularityTest`        | two PUTs within 1 ms (and within 2 s on FAT) -> different ETags                            |
| `AtomicWriteTest`            | concurrent GET during PUT never sees a partial file under the final name                  |
| `ReservedNameOnFsTest`       | `.DAVACCESS`, `.FILESERV-PROPS`, NFD variants get the same treatment on **every** cell (REQ-FS-06) |
| `HotReloadOnFsTest`          | two ACL edits within the timestamp granularity are both picked up (REQ-FS-07)             |
| `CrlfBomConfigTest`          | `users`, `groups`, `.davaccess` with CRLF + BOM parse the same as LF (REQ-FS-08)       |
| `NoOwnershipTest`            | data dir with all files owned by another uid but writable (exFAT/NTFS `uid=` mount) works |
| `AuthzMatrixOnFsTest`        | the full `authz-matrix.csv` (section 3.2) passes on this filesystem                              |

**CI matrix (`.github/workflows/platform-matrix.yml`):**

| Runner            | Filesystem(s)                                                   | How                                                         | Gate |
|:------------------|:----------------------------------------------------------------|:------------------------------------------------------------|:-----|
| `ubuntu-latest`   | ext4, XFS, Btrfs, ext4 `casefold`, tmpfs                         | loop device images: `truncate -s 2G img && mkfs.<fs> img && sudo mount -o loop` (`mkfs.ext4 -O casefold` + `chattr +F dir`) | yes  |
| `ubuntu-latest`   | exFAT, NTFS (`ntfs3`), FAT32                                    | loop devices, mounted with `uid=`/`gid=`                    | no (report only) |
| `ubuntu-24.04-arm`| ext4                                                            | native arm64                                                 | yes  |
| `macos-latest`    | APFS case-insensitive (default), APFS case-sensitive            | `hdiutil create -fs "Case-sensitive APFS"` disk image; suite runs natively on Java 21 (no container) | release |
| `windows-latest`  | NTFS                                                            | suite runs natively on Java 21 (REQ-PLT-03)                 | release |

ZFS, HFS+, NFS, SMB and FUSE mounts are on the manual release checklist (section 8).

**Host-OS checks** (container on a real host, before a release, recorded in `docs/ClientChecklist.md`):
Debian 12/13 with Docker Engine and with rootless Podman (Tier 1), macOS with one of OrbStack/Docker Desktop/Colima (Tier 2).
Each runs `test/run-full-test.sh`, which starts the compose setup and runs all L4 scenarios against it.
`run-full-test.sh` itself must stay POSIX-portable (REQ-PLT-06), checked with `shellcheck --shell=sh`.

## 7c. L5c - Cross-protocol tests (WebDAV and SMB)

Proves REQ-MP-*. The SMB server runs in the FileServ JVM (ADR 0007), so most tests run **in-process**
(no container, no root, no FUSE) and are part of the normal `mvn verify`. Test SMB clients: `smbj` (pure Java,
in-process) and, in containers, `smbclient`, `mount.cifs` and `smbtorture` (native test tools are fine; only the
server must be pure Java).

**Unit level (module `fileserv-smb`):**

| Test | Asserts |
|:-----|:--------|
| `Smb2CodecTest` | decode/encode of every supported command and structure; golden byte arrays from captures (Wireshark) and from upstream SMBLibrary tests; malformed input is rejected with a clean error |
| `NegotiateTest` | dialect selection (2.1 to 3.1.1), SMB1 negotiate refused, negotiate contexts, pre-auth integrity hash chain (MS-SMB2 test vectors) |
| `NtlmV2Test` | MS-NLMP test vectors; login with NT hash from `smbpasswd`; NTLMv1/LM refused; wrong password, unknown user |
| `SigningTest`, `EncryptionTest`, `KeyDerivationTest` | HMAC-SHA256, AES-CMAC, AES-GMAC, AES-CCM/GCM against MS-SMB2 test vectors and smbj interop; unsigned request on a signed session refused |
| `CompoundAndCreditTest` | related/unrelated compound chains, credit charge/grant, async interim responses, cancel |
| `LimitsTest` | max message size, max connections/sessions/open files, idle and setup timeouts |
| `SmbCodecFuzzTest` | jqwik property tests: any byte sequence either parses or is rejected, never throws unexpected exceptions or allocates unbounded memory. Optional deeper fuzzing with Jazzer in a nightly job |
| `FileServNtFileStoreTest` | every row of CIFS.md section 6 with a temp `Storage`; NTSTATUS mapping; hidden and access-file names; `.davaccess` validated on close |
| `SmbNamePolicyTest` | forbidden characters, trailing dot/space, DOS device names (with extensions, any case), case/NFC collisions, case-insensitive lookup on case-sensitive filesystems |
| `CrossProtocolLockTest` | WebDAV lock vs SMB open, SMB write handle vs WebDAV PUT, share modes, byte-range locks, release on close and on disconnect |
| `StreamsAndXattrsTest` | ADS, DOS attributes and AFP streams round trip through the dead property store |
| `FileIdMapTest` | stable IDs across restarts and renames, IDs never reused |

**Component level, in-process (module `fileserv-app`, smbj against FileServ on random ports):**

| Test | Asserts |
|:-----|:--------|
| `WriteHereReadThereTest` | create, overwrite, append, rename, move, delete, mkdir, rmdir over one protocol, immediately checked over the other (both directions), content by SHA-256 |
| `AuthzMatrixOverSmbTest` | the **same** `authz-matrix.csv` as L1/L2 over SMB. Allow = success, 403 = `STATUS_ACCESS_DENIED`, 404 = `STATUS_OBJECT_NAME_NOT_FOUND`. Cross-check: SMB never allows what WebDAV denies |
| `SpecialNamesOverSmbTest` | `.fileserv*` invisible for everybody incl. admins; `.davaccess` for owners/admins only; invalid `.davaccess` refused at close, old rules stay active |
| `CrossProtocolLockOverWireTest` | WebDAV `LOCK` then SMB open for write: `STATUS_SHARING_VIOLATION`; SMB open for write then WebDAV `PUT`: `423`; after SMB close: `PUT` succeeds; disconnect releases |
| `ChangeNotifyTest` | pending SMB change notify completes after a WebDAV write and after a host edit found by polling |
| `ETagAfterSmbWriteTest` | ETag changes after every SMB write, also for two writes within 1 ms |
| `NamePolicyAcrossProtocolsTest` | with SMB on: WebDAV `PUT /a:b` = 400, `/CON.txt` = 400, `/A.txt` next to `a.txt` = 409; with SMB off the same names work on case-sensitive filesystems |
| `ConcurrentMixedTest` | WebDAV and SMB clients write in the same directories in parallel for 60 s: no lost files, no corrupted content, consistent listings |

**Container level (`fileserv-it`, `-Pit`):**

| Test | Asserts |
|:-----|:--------|
| `SmbInImageIT` | the normal image with `--smb-port=4450` serves SMB as uid 10001, without extra capabilities; port mapping 445 to 4450 works |
| `SmbclientIT`, `MountCifsIT` | Samba's `smbclient` and the Linux kernel client (`mount.cifs` in a privileged **test** container) list, copy trees up and down, compare checksums; dialects 2.1, 3.0, 3.1.1 forced one by one; encryption on/off |
| `SmbSecurityIT` | SMB1 negotiate refused, NTLMv1 refused, unsigned session refused, user without `smbpasswd` entry refused, guest only on anonymous shares |
| `SmbtortureSubsetIT` | selected `smbtorture` SMB2 tests (connect, read/write, rename, delete-on-close, lock, streams, notify) with a known-failures list, like litmus in L3 |
| `SingleInstanceIT` | a second instance on the same data directory refuses to start |

**Scenarios (L4):** `MixedFamilyScenario`: a parent edits `.davaccess` over SMB in Notepad, a kid reads over WebDAV
and is denied according to the new rules; a Finder copy over SMB while another client lists over WebDAV.

**Manual (L6):** Windows 11 Explorer, macOS Finder (`smb://`), Linux `mount.cifs`, iOS Files over SMB in the
client checklist, including "edit `.davaccess` in Notepad/TextEdit over SMB".

**Performance (L7):** SMB variants of the `Perf*` scenarios, compared with WebDAV on the same host and filesystem.

## 8. L6 - Client compatibility checklist (manual, before release)

Kept as a checklist in `docs/ClientChecklist.md` (`TST-CLI-01`). For each client: connect, list,
upload, download, rename, move, delete, open a file in place, drag a folder of 1000 files, lock behaviour.

| Client                                     | Version tested | Result |
|:-------------------------------------------|:---------------|:-------|
| GNOME Files / davfs2 (Linux)               |                |        |
| Windows 11 Explorer over SMB               |                |        |
| macOS Finder over SMB                      |                |        |
| Linux `mount.cifs`                         |                |        |
| iOS / iPadOS Files over SMB                |                |        |
| macOS Finder                               |                |        |
| Windows 11 Explorer (WebClient)            |                |        |
| iOS / iPadOS Files                         |                |        |
| rclone (automated in L5)                   |                |        |
| cadaver (automated in L5)                  |                |        |
| Cyberduck                                  |                |        |

## 9. L7 - Performance

Existing `Perf*` scenarios, run with the CLI against the container on the target host.
Results are recorded per host OS and filesystem, because the numbers differ a lot
(e.g. macOS bind mounts go through a VM file-sharing layer, Linux bind mounts do not).
Results go to `test-results/` as CSV. Track p50/p95 latency and throughput over time.
Never a CI gate. Investigate regressions > 20 %.

## 10. CI stages

```mermaid
flowchart LR
    A[push / PR] --> B["mvn verify<br/>L1, L1b, L2, L4 in-process<br/>JaCoCo gate"]
    B --> C["mvn verify -Pit<br/>build image, L3 litmus, L5"]
    C --> FS2["platform matrix L5b<br/>Tier 1 FS gating, others report"]
    FS2 --> D[merge to main]
    D --> E["release workflow<br/>buildx arm64+amd64, push to GHCR"]
    N[nightly] --> P["PIT mutation, L7 perf on the home server (self-hosted runner, optional)"]
    R[release] --> T2["L5b Tier 2 cells (macOS, Windows), host-OS checks"]
```

---

# Part 2 - Manual test tools

## WebDAV Test Tool

The WebDAV test tool runs scenarios against a running WebDAV server.

### Basic Usage

```bash
java -jar fileserv-test-webdav/target/fileserv-test-webdav-*.jar [OPTIONS] <URL>
```

### Options

- `-u, --user=<user>`: Username (default: demo)
- `-p, --password=<pass>`: Password (default: demo)
- `-s, --scenario=<name>`: Scenario to run (e.g., `BasicFlow`, `PerfMultiUserBigConcurrency`)

### Example

```bash
java -jar fileserv-test-webdav/target/fileserv-test-webdav-0.7.0-SNAPSHOT.jar -u admin -p secret http://localhost:8080/
```

## Checking ACLs with curl

```bash
# Read the ACL of /Family/
curl -k -u alice -X PROPFIND -H 'Depth: 0' https://macmini.local:8443/Family/ \
  --data '<?xml version="1.0"?><D:propfind xmlns:D="DAV:"><D:prop><D:acl/><D:current-user-privilege-set/></D:prop></D:propfind>'

# Grant read+write to group family on /Family/
curl -k -u alice -X ACL https://macmini.local:8443/Family/ -H 'Content-Type: application/xml' --data '
<D:acl xmlns:D="DAV:">
  <D:ace>
    <D:principal><D:href>/.principals/groups/family</D:href></D:principal>
    <D:grant><D:privilege><D:read/></D:privilege><D:privilege><D:write/></D:privilege></D:grant>
  </D:ace>
</D:acl>'
```

## CIFS Test Tool

The CIFS test tool runs a basic set of operations (connect, list, write, read, delete) to check the SMB/CIFS implementation.

### Basic Usage

```bash
java -jar fileserv-test-cifs/target/fileserv-test-cifs-*.jar [OPTIONS] [HOST]
```

### Options

- `-p, --port=<port>`: CIFS port (default: 445)
- `-u, --user=<user>`: Username (default: demo)
- `-pw, --password=<pass>`: Password (default: demo)
- `-d, --domain=<domain>`: Domain/Workgroup (default: WORKGROUP)
- `-s, --share=<share>`: Share name (default: PUBLIC)

### Example

```bash
java -jar fileserv-test-cifs/target/fileserv-test-cifs-0.7.0-SNAPSHOT.jar -u admin -pw secret -s DATA localhost
```

## Running Both

1. Start FileServ with both protocols:
   ```bash
   ./fs-fileserv-app --http-port 8080 --cifs-port 445 --share name=PUBLIC,path=/data
   ```

2. Run WebDAV tests:
   ```bash
   java -jar fileserv-test-webdav/target/fileserv-test-webdav-*.jar http://localhost:8080/
   ```

3. Run CIFS tests:
   ```bash
   java -jar fileserv-test-cifs/target/fileserv-test-cifs-*.jar localhost
   ```
