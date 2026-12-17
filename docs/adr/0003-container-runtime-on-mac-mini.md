# ADR 0003 - Docker-compatible runtime + compose on the Mac mini

Status: **superseded by [0005](0005-host-and-filesystem-independence.md)**.
This ADR assumed macOS and an APFS data volume on the host. The setup must be independent of
the host OS and the filesystem.

## Context

The server runs as a container on a Mac mini (Apple Silicon, `linux/arm64`).
Linux containers on macOS always run inside a lightweight VM. Data must sit on a volume outside
the container, ideally an external disk.

Runtimes considered: Docker Desktop, OrbStack, Colima (FOSS, Lima-based), Apple `container` CLI.

## Decision (superseded)

- Ship one OCI image (`linux/arm64` + `linux/amd64`) and one `compose.yaml`. *(kept in 0005)*
- Recommended runtime on macOS: OrbStack, Colima as the open-source alternative. *(kept as Tier 2 host notes)*
- Data: a bind mount of a host directory, not a named Docker volume. *(kept in 0005)*
- ~~The data volume should be formatted APFS (Case-sensitive).~~ *(dropped: any supported filesystem)*

## Consequences

See ADR 0005.
