# Deployment: Container on a home server

Target: FileServ runs as a container on a small always-on machine in the home network,
for example a Mac mini running **Debian** or **macOS**. Data and configuration live on the host,
outside the container. Neither the host OS nor the filesystem is fixed.
Requirements: [Requirements sections 6, 8 and 9](Requirements.md#6-container-operation).
Background: [ADR 0005](adr/0005-host-and-filesystem-independence.md).

## 1. Topology

```mermaid
flowchart LR
    subgraph LAN
        Mac[macOS Finder]
        Win[Windows Explorer]
        Lin[Linux: GNOME Files / davfs2 / rclone]
        Phone[iOS / Android file apps]
    end
    subgraph "Host: Debian (reference), macOS, Windows"
        subgraph "Container runtime: Docker / Podman<br/>(on macOS/Windows inside a VM)"
            C["fileserv container<br/>uid PUID, read-only rootfs<br/>:8443 HTTPS"]
        end
        D[("${FILESERV_DATA_DIR}<br/>any supported filesystem<br/>files + .davaccess")]
        E[("${FILESERV_ETC_DIR}<br/>users, groups, fileserv.properties,<br/>tls/")]
    end
    Mac & Win & Lin & Phone -->|"https://fileserv.local:8443"| C
    C -->|"bind mount rw -> /data"| D
    C -->|"bind mount ro -> /etc/fileserv"| E
```

## 2. Supported hosts and filesystems

These are the tiers from [Requirements sections 8-9](Requirements.md#8-host-operating-system-independence):

| Tier | Host OS / runtime                                             | Data filesystems                                                  |
|:-----|:--------------------------------------------------------------|:------------------------------------------------------------------|
| 1    | Debian 12/13, Ubuntu LTS, Docker Engine, Podman (rootless ok) | ext4, XFS, Btrfs, ext4 `casefold`, tmpfs                          |
| 2    | macOS 14+, Docker Desktop, OrbStack, Colima                   | APFS (both case modes), ZFS, NTFS (`ntfs3`), exFAT, HFS+          |
| 3    | Windows 11, Docker Desktop (WSL 2)                            | FAT32, NFS, SMB mounts, FUSE (sshfs, rclone mount)                |

Recommendation for a new setup: **Debian + Docker Engine, data disk formatted ext4 or XFS**.
These have the fewest special cases: case-sensitive, no name normalization, no forbidden characters except `/` and NUL.

The server probes the filesystem at startup and logs what it found, for example:

```text
INFO  data filesystem: case-insensitive=true, normalizes-unicode=false, max-name=255 B,
      forbidden-chars="\:*?\"<>|", mtime-granularity=10ms, max-file-size=16 EiB, atomic-replace=true
WARN  data filesystem is Tier 3 (nfs): locking and atomic renames depend on the server
```

## 3. Container image

Changes to the current `Dockerfile` (backlog `CNT-*`):

| Topic           | Today                                     | Target                                                                          |
|:----------------|:------------------------------------------|:--------------------------------------------------------------------------------|
| Build           | copies a jar built on the host            | multi-stage: `maven:3-eclipse-temurin-21` build -> `eclipse-temurin:21-jre` runtime (or distroless/jlink) |
| Architectures   | host arch only                            | `docker buildx --platform linux/amd64,linux/arm64`                              |
| User            | root                                      | `fileserv` uid/gid `10001`, overridable with `PUID`/`PGID` to match the owner of the host directory |
| TLS key         | generated **at image build**, `changeit`  | never in the image. Read from `/etc/fileserv/tls/`. If missing, a self-signed cert is generated into a writable `/var/lib/fileserv/tls` on first start |
| Paths           | `/app/data`, `/app/etc`                   | `/data` (rw), `/etc/fileserv` (ro), `/var/lib/fileserv` (rw state: generated cert, lock DB later) |
| Health          | none                                      | `GET /.well-known/fileserv/health` without auth (returns only `ok`) + `HEALTHCHECK` |
| Signals         | `exec java`                               | keep. Plus graceful Jetty stop timeout 10 s                                      |
| `--behind-proxy`| default `true` in the app                 | default **`false`**. Only enable with a trusted reverse proxy in front           |
| `--allow-http`  | always set by entrypoint                  | **removed** from the entrypoint. HTTP port disabled by default                    |
| Entrypoint      | `sh` script                               | POSIX `sh` only, no GNU/BSD-specific options (REQ-PLT-06)                        |
| Labels          | none                                      | OCI labels (`org.opencontainers.image.*`), version from `VERSION`                |

## 4. Host preparation (once, any OS)

1. **Data directory.** Pick a directory on any supported filesystem, e.g. on an external disk.
   Make it owned by the user/group the container runs as (`PUID`/`PGID`), or, on filesystems
   without ownership (exFAT, NTFS, FAT), mount it with `uid=`/`gid=` options that match.
2. **Directory layout:**

   ```text
   ${FILESERV_DATA_DIR}/
   |-- .fileserv-volume        # marker file, see section 6
   |-- .davaccess              # root access file (owner, grant, deny)
   |-- Family/
   |   `-- .davaccess
   `-- home/alice/ ...
   ${FILESERV_HOME}/
   |-- compose.yaml
   |-- .env                    # FILESERV_DATA_DIR, FILESERV_ETC_DIR, PUID, PGID
   `-- etc/
       |-- fileserv.properties
       |-- users                   # bcrypt
       |-- groups
       `-- tls/ (optional: fullchain.pem, privkey.pem)
   ```

   `docker compose run --rm fileserv init` creates the marker, a root ACL and an example `groups` file (`CNT-09`).
3. **Container runtime with autostart.** The container's `restart: unless-stopped` policy does the rest
   (REQ-PLT-07). Host-specific steps: see appendix A (Debian) and appendix B (macOS).
4. **Backup.** Back up `${FILESERV_DATA_DIR}` and `${FILESERV_ETC_DIR}` with any file-level tool
   (restic, borg, rsync, Time Machine). ACLs are plain files in the data tree, so they are backed up with the data.
   No xattrs or special permissions need to be preserved.

## 5. `compose.yaml` (target)

```yaml
services:
  fileserv:
    image: ghcr.io/stuelten/fileserv:${FILESERV_VERSION:-latest}
    container_name: fileserv
    restart: unless-stopped
    user: "${PUID:-10001}:${PGID:-10001}"
    read_only: true
    security_opt: ["no-new-privileges:true"]
    cap_drop: ["ALL"]
    tmpfs: ["/tmp"]
    ports:
      - "${FILESERV_PORT:-8443}:8443"
    volumes:
      - ${FILESERV_DATA_DIR:?set FILESERV_DATA_DIR in .env}:/data
      - ${FILESERV_ETC_DIR:-./etc}:/etc/fileserv:ro
      - state:/var/lib/fileserv
    environment:
      JAVA_TOOL_OPTIONS: "-XX:MaxRAMPercentage=75"
    healthcheck:
      test: ["CMD", "curl", "-kfsS", "https://localhost:8443/.well-known/fileserv/health"]
      interval: 30s
      timeout: 5s
      retries: 3
volumes:
  state:
```

Example `.env` for each host:

```sh
# Debian
FILESERV_DATA_DIR=/srv/fileserv/data
PUID=1000
PGID=1000

# macOS
FILESERV_DATA_DIR=/Volumes/FileServData/data
```

Notes:

- The health check needs `curl` in the image (the Ubuntu-based Temurin image has it).
  If the runtime image changes to distroless, replace it with a `fileserv health` subcommand.
- With **rootless Podman**, use `userns_mode: keep-id` (or `--userns=keep-id`) so files on the host
  are owned by the invoking user, and set the volume label `:Z` on SELinux hosts.
- Ports below 1024 are not needed.
- SMB/CIFS on the same data is served by the same image and JVM (pure Java, no extra privileges):
  start with `--smb-port=4450` and publish `445:4450`. See [CIFS.md](CIFS.md), also for port 445 on each host.
- For a trusted certificate on a LAN name, put Caddy in front (internal CA or a DNS-01 cert) and
  set `--behind-proxy=true` (`CNT-12`).

## 6. Safety checks at start (entrypoint)

The container **refuses to start** (exit code != 0, clear log message) if:

| Check                                                    | Why                                                                      |
|:---------------------------------------------------------|:-------------------------------------------------------------------------|
| `/data/.fileserv-volume` is missing                      | disk not mounted -> would write into an empty mount point on the system disk |
| `/data` is not writable by the container user            | wrong `PUID`/`PGID` or mount options                                     |
| filesystem probe fails (no rename, no `fsync`, names < 255 B) | below the minimum of REQ-FS-01                                      |
| `/etc/fileserv/users` is missing or empty                | no way to log in                                                         |
| no root `/data/.davaccess` **and** no admin group member | nobody could access anything                                          |
| TLS files are present but unreadable or do not match     | silent fallback to self-signed would confuse clients                     |

A Tier 3 filesystem only causes a warning.

## 7. Operations

| Task                   | How                                                                         |
|:-----------------------|:----------------------------------------------------------------------------|
| Start / stop           | `docker compose up -d` / `docker compose down` (or `podman compose`)        |
| Update                 | `docker compose pull && docker compose up -d`                               |
| Add user               | `fileserv-passwd` CLI on the host, or `docker compose run --rm fileserv passwd add bob` with a rw mount |
| Change permissions     | owners/admins: open `.davaccess` over WebDAV in any text editor (applies at once, invalid content is refused), or edit it on the host (applies within about 1 s) |
| Logs                   | `docker compose logs -f`. The audit log goes to stdout with the `AUDIT` marker |
| Mount on macOS         | Finder -> Go -> Connect to Server -> `https://<host>:8443/`                    |
| Mount on Windows       | Map network drive -> `https://<host>:8443/` (WebClient service, TLS required)|
| Mount on Linux         | GNOME Files `davs://<host>:8443/`, `davfs2`, or `rclone mount`              |

---

## Appendix A - Debian host (Tier 1, reference)

1. Install Docker Engine from Docker's apt repository (`docker-ce`, `docker-compose-plugin`),
   or `apt install podman podman-compose`.
2. `systemctl enable --now docker` (Podman rootless: `loginctl enable-linger <user>` and
   `podman generate systemd`/Quadlet for autostart).
3. Data disk: format ext4 or XFS, mount it with a `nofail` entry in `/etc/fstab` (by UUID) at e.g. `/srv/fileserv`.
   `nofail` keeps the host booting without the disk; the marker check (section 6) keeps the container from
   writing to the empty mount point.
4. `chown -R 1000:1000 /srv/fileserv/data` to match `PUID`/`PGID`.
5. Disable suspend: `systemctl mask sleep.target suspend.target hibernate.target hybrid-sleep.target`.
   Turn on "power on after power loss" in the firmware if the machine has it.

## Appendix B - macOS host (Tier 2)

1. Install OrbStack, Docker Desktop or Colima (`brew install colima docker docker-compose`), and enable start at login.
2. Give the runtime access to the data directory
   (Colima: `colima start --mount /Volumes/FileServData:w --vm-type vz --mount-type virtiofs`).
3. The data volume may be APFS case-sensitive or case-insensitive. FileServ handles both (REQ-FS-03).
4. System Settings -> Energy: "Prevent automatic sleeping", "Start up automatically after a power failure".
5. Bind mounts go through the VM's file sharing layer (virtiofs). Many-small-file workloads are slower than on Linux.
