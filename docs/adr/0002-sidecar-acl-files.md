# ADR 0002 - Per-directory sidecar ACL files in the data tree

Status: proposed - amended by [0006](0006-davaccess-files.md) (file name `.davaccess`, owners and admins may edit the files over WebDAV)

## Context

Permissions must be manageable **from outside the server** with no admin UI,
and changeable through WebDAV (RFC 3744 `ACL`) where clients support it.

`FileAuthorizator` currently checks three sources:

1. extended attributes `user.fileserv.acl.<user>`,
2. one `.acl` properties file per directory, keyed by path,
3. a fallback to OS file permissions.

Problems with this:

- **Source 3 is unsafe.** The server process (in a container usually root, or the owner
  of the volume) can read and write everything, so *every authenticated user gets full access*.
- **Source 1 is not portable.** Extended attributes are missing or limited on exFAT, FAT, many NFS/SMB
  mounts and FUSE filesystems, behave differently on Linux (`user.` namespace) and macOS, may be lost on
  VM bind mounts (macOS/Windows hosts), and many backup tools drop them. They also cannot be edited easily.
  See REQ-PLT-04.
- **Source 2 can be reached through WebDAV.** Any user with write access can `PUT /dir/.acl`
  and grant themselves anything. Its keys also repeat the path, it has no groups and no inheritance.

Options considered:

| Option                                                    | Edit by hand | Moves with data | Hidden from clients | Atomic with data ops |
|:----------------------------------------------------------|:------------:|:---------------:|:-------------------:|:--------------------:|
| A. Sidecar per directory **in the data tree**             | yes          | yes (MOVE)      | must be enforced    | yes (same FS)        |
| B. Shadow tree under `/etc/fileserv/acl/<path>`           | yes          | no, must mirror | yes                 | no                   |
| C. Single central ACL file                                | yes          | no, path rewrite| yes                 | no                   |
| D. Extended attributes (not portable, REQ-PLT-04)         | no           | partly          | yes                 | yes                  |
| E. SQLite (`DbAuthorizator`)                              | no           | no              | yes                 | no                   |

## Decision

Option **A**: one access file per directory, in the data tree (named `.davaccess`, see ADR 0006),
with the format given in [IAM.md](../IAM.md).

- Rules inherit down the tree. Rules in a deeper file override rules in a higher file.
- **Default deny.** Drop the xattr and OS-permission fallbacks.
- ~~Sidecar files are invisible and untouchable through WebDAV and CIFS~~ (changed by ADR 0006: visible and editable for owners and admins, invisible for everyone else):
  they are left out of listings, and any request whose path *or destination* has a segment
  matching `.fileserv.*` (case-insensitive) fails. See IAM.md section 6.
- Users and groups live **outside** the data tree in `/etc/fileserv/` (mounted read-only by default).
- Superseded later only if a non-file storage backend needs ACLs. `DbAuthorizator` keeps
  its own table for that case.

## Consequences

- Admins manage ACLs with any text editor, `git` or a small CLI (`fileserv-acl`, backlog `IAM-09`).
- A WebDAV `MOVE` of a directory takes its ACL with it, which is the expected behaviour.
  A `COPY` must **not** copy the ACL (RFC 3744 section 7.3). The copy inherits from its new parent.
- A data backup includes the permissions.
- Each lookup reads O(depth) files, so parsed ACL files are cached by path + mtime + size.
