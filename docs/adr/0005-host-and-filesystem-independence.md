# ADR 0005 - Host-OS and filesystem independence

Status: proposed, supersedes [0003](0003-container-runtime-on-mac-mini.md)

## Context

ADR 0003 assumed the Mac mini runs macOS and recommended an APFS (case-sensitive) data volume.
That is too narrow: the Mac mini may run **Debian** (e.g. Intel model -> `amd64`, or Apple Silicon
with Asahi -> `arm64`), and the data disk may be ext4, XFS, Btrfs, ZFS, NTFS, exFAT or APFS.
Requirements: [Requirements sections 8-9](../Requirements.md#8-host-operating-system-independence).

## Decision

1. **Reference host: Debian with Docker Engine or Podman** (Tier 1, tested in CI).
   macOS with Docker Desktop/OrbStack/Colima is Tier 2. Windows with Docker Desktop is Tier 3.
   On Linux the container runs natively (no VM), so bind mounts have no file-sharing layer in between.
2. **One image** for `linux/amd64` and `linux/arm64`, **one `compose.yaml`** with all host paths
   coming from variables (`FILESERV_DATA_DIR`, `FILESERV_ETC_DIR`).
3. **No filesystem is required.** The server probes the data filesystem at startup
   and adapts (case sensitivity, Unicode normalization, forbidden characters, limits, timestamp granularity).
   Security checks (reserved names) are always case-insensitive and NFC-normalized, whatever the filesystem.
4. **Only portable filesystem features** are used: directories, files, rename, `fsync`.
   No xattrs, POSIX ACLs, ownership, links or change notifications (Requirements REQ-PLT-04).
5. **Filesystem tiers are tested in CI with loop devices** on the Linux runner
   (ext4, XFS, Btrfs, ext4 `casefold` as the case-insensitive stand-in, plus exFAT/NTFS as non-gating jobs).
   APFS and ZFS are checked manually before a release.
6. The application JAR keeps running natively on Linux, macOS and Windows. Storage tests also run on
   `macos-latest` (APFS) and `windows-latest` (NTFS) CI runners, without containers.

## Consequences

- A storage-layer abstraction `FsCapabilities` is needed. It is filled by the probe and used by the
  path normalizer, `FileStorage` and the ETag calculation.
- ETags cannot rely on mtime alone (FAT has 2 s granularity). They use size + mtime + a per-file
  change counter kept in memory and reset on restart (a restart changes all ETags once, which is acceptable).
- CI gets a filesystem matrix job (`sudo` on GitHub-hosted Ubuntu runners is enough for loop devices).
- The macOS-specific parts of the setup (OrbStack, `/Volumes`, Time Machine) move to a host-specific
  appendix of Deployment.md.
