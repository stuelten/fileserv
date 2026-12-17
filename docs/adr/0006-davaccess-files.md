# ADR 0006 - `.davaccess` files: magic name, owners, editing over WebDAV

Status: proposed - amends [0002](0002-sidecar-acl-files.md)

## Context

ADR 0002 put per-directory access files into the data tree and made them invisible to all clients.
That forces every permission change through the host or the RFC 3744 `ACL` method, which
Finder, Explorer and most other clients do not support.

New requirement: **owners and the admin group can edit the access files over WebDAV with any text editor.**
The same file should later carry more per-directory directives, similar to Apache's `.htaccess`
(file name rewrite, one-click sharing links, upload limits).

## Name

| Candidate        | For                                                                    | Against                                                          |
|:-----------------|:-----------------------------------------------------------------------|:-----------------------------------------------------------------|
| **`.davaccess`** | instantly understood (`.htaccess` analogy), names the protocol, not limited to ACLs, very unlikely to clash with user files | hidden in file managers by default |
| `.htaccess`      | everybody knows it                                                     | clashes with real `.htaccess` files in web projects on the share; people would expect Apache syntax |
| `.fileserv.acl`  | product prefix                                                         | says "ACL only", does not fit later directives                   |
| `.access`        | short                                                                  | too generic, likely to clash                                     |
| `_access.txt`    | visible, opens in any editor by double click                           | clutters every directory listing for owners, not a "magic" name  |

## Decision

1. The magic name is **`.davaccess`**, fixed, not configurable.
2. The format is **directive-first** (`owner`, `grant`, `deny`, later more). Unknown directives make the file invalid.
3. A new **`owner`** directive. Owners of a directory are the owners named on the path from the root to it
   (parent owners keep control of subtrees). Owners and the admin group hold `read-acl` and `write-acl`.
   `write-acl` cannot be granted by a rule.
4. Owners and admins can **read, write, move and delete** access files over WebDAV and CIFS.
   For everyone else they are invisible (`404`).
5. **Every write is validated before it is stored.** Invalid content is rejected with `422` and
   the error lines. The old file stays. Host edits that are invalid fail closed.
6. Editor temp/backup names (`.davaccess*`, `._.davaccess*`) get the same protection, but only the
   exact name is active. Case variants of the exact name are refused with `409`.
7. Server-internal files keep a separate prefix, `.fileserv*`, and stay invisible to everyone (admins included).

Details: [IAM.md](../IAM.md), sections 4 and 5.

## Consequences

- Permission management works from every WebDAV client without special support.
- Owners effectively control their subtree, like a Unix owner can `chmod`. Every change is in the audit log.
- Some editors save by delete + rename. During that short window only inherited rules apply.
  This is documented and covered by scenarios. In-place saves and `MOVE` with `Overwrite: T` have no window.
- `.davaccess` becomes the extension point for later per-directory features (`DIR-*` backlog stories).
