# FileServ Documentation

FileServ is a small WebDAV server written in Java 21 on Jetty.
The current goal is a **WebDAV server for a home network**:

- it runs as a **container on a home server** (e.g. a Mac mini). Neither the host OS (Debian, macOS, ...)
  nor the filesystem of the data disk (ext4, XFS, Btrfs, APFS, NTFS, ...) is fixed,
- its **data lives outside the container** on an external volume,
- **users, groups and permissions are managed from outside** with plain text files,
  so no admin UI or database is needed,
- permissions live in **`.davaccess`** files (like `.htaccess`) in the data directories.
  Owners and admins edit them over WebDAV with any text editor, or with the RFC 3744 `ACL` method,
- optionally the **same data is also served over SMB/CIFS**, with the same permissions and locks.

## Where to read what

| Document                                     | Content                                                          |
|:---------------------------------------------|:-----------------------------------------------------------------|
| [Requirements](Requirements.md)              | What the system must do                                          |
| [Architecture](Architecture.md)              | Modules, SPIs, request flow                                      |
| [Identity & Access Management](IAM.md)       | Users, groups, `.davaccess` format, owners, evaluation, `ACL` method |
| [SMB/CIFS](CIFS.md)                          | SMB access to the same data: pure-Java SMB server in the FileServ JVM |
| [Deployment](Deployment.md)                  | Container image, volumes, host setup (Debian, macOS)             |
| [Testing](Testing.md)                        | Test strategy, test layers, tooling, CI stages                   |
| [Monitoring](Monitoring.md)                  | Console monitoring (vision)                                      |
| [Decisions](adr/README.md)                   | Architecture Decision Records                                    |
| [`BACKLOG.md`](https://github.com/stuelten/fileserv/blob/main/BACKLOG.md) | Every implementation step and its status |

## Building the docs

The Markdown files are the source and read fine on GitHub.
To get a searchable site with rendered Mermaid diagrams:

```bash
pipx run --spec mkdocs-material mkdocs serve   # http://127.0.0.1:8000
```
