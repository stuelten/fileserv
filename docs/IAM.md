# Identity and Access Management

This document specifies how FileServ authenticates users, resolves groups and
authorizes WebDAV requests. The basic setup needs nothing but text files.
Background: [ADR 0002](adr/0002-sidecar-acl-files.md) (sidecar files in the data tree) and
[ADR 0006](adr/0006-davaccess-files.md) (the `.davaccess` name, owners, editing over WebDAV).

## 1. Overview

```mermaid
flowchart LR
    C[WebDAV client] -->|Basic Auth over TLS| F[BasicAuthFilter]
    F -->|user name| R[PrincipalResolver<br/>users + groups]
    R -->|Principal: user, groups| S[WebDavServlet]
    S -->|privileges needed by method| A[AccessFileAuthorizator]
    A -->|reads, cached| ACL[(.davaccess<br/>in data tree)]
    R -->|reads, hot reload| ETC[(/etc/fileserv/users<br/>/etc/fileserv/groups)]
    S -->|"PUT .davaccess (owner/admin)<br/>or ACL method"| W[AccessFileWriter<br/>validate + atomic write] --> ACL
```

| Concern         | Where it lives                       | Who changes it                                                           |
|:----------------|:-------------------------------------|:-------------------------------------------------------------------------|
| Users/passwords | `/etc/fileserv/users` (bcrypt)       | Admin, with the `fileserv-passwd` CLI or an editor on the host           |
| Groups          | `/etc/fileserv/groups`               | Admin, with an editor on the host                                        |
| Permissions     | `.davaccess` in any data directory   | **Owners** of the directory and the **admin group**: over WebDAV with any text editor, with the `ACL` method, or on the host |
| Superusers      | `--admin-group` (default `admins`)   | Admin, through group membership                                          |

All files are **reloaded when they change**. Changes are found by polling (size + mtime + content hash,
at most once per second), not by OS change notifications, so this works on every host OS and
filesystem (REQ-FS-07). Writes through WebDAV take effect immediately.
Files may use LF or CRLF line endings and may start with a UTF-8 BOM (REQ-FS-08).
No restart is needed.

## 2. Users: `/etc/fileserv/users`

The existing bcrypt file format (module `fileserv-auth-file-bcrypt`):

```text
# user:bcrypt-hash
alice:$2y$12$....
bob:$2y$12$....
```

- User names: `[a-z0-9][a-z0-9._-]{0,63}`. The reserved names `all`, `authenticated`, `unauthenticated`
  and `owner` are rejected.
- Other authenticators (LDAP, smbpasswd) keep working. They only deliver the user name.

## 3. Groups: `/etc/fileserv/groups`

```text
# group: member, member, @nested-group
admins:  alice
parents: alice, bob
family:  @parents, carol
kids:    carol, dave
```

- `@name` nests another group. Cycles are detected at load time and reported as an error;
  the file is then rejected and the previous version stays active.
- A user can be in any number of groups.
- With LDAP, groups may come from LDAP instead (later, `IAM-14`).

## 4. Access files: `.davaccess`

### 4.1 Name and placement

The magic file name is **`.davaccess`**. The name follows the well-known `.htaccess` idea:
a per-directory text file that controls the directory and everything below it.
It is plain ASCII, so it is valid on every supported filesystem (REQ-FS-05).

- Each directory **may** contain one `.davaccess`. It applies to the directory itself,
  to its files, and, unless restricted, to everything below it.
- The root `/.davaccess` holds the baseline for the whole share.
- The name is fixed (not configurable), so the security checks have exactly one name to protect.
- Dot files are hidden by default in macOS Finder and in Linux file managers.
  Show them with `Cmd+Shift+.` (Finder) or `Ctrl+H` (GNOME Files).

### 4.2 Format

One directive per line. The first word is the directive. `#` starts a comment.
Fields are separated by whitespace. The file is UTF-8.

```text
# /Family/.davaccess
owner   group:parents
grant   group:family    read, write
grant   group:kids      read
deny    group:kids      write          on taxes*
grant   user:bob        all            on bob-notes.md
grant   authenticated   read           this-only
```

| Directive | Syntax                                                                 | Meaning                                                     |
|:----------|:-----------------------------------------------------------------------|:------------------------------------------------------------|
| `owner`   | `owner <user:NAME or group:NAME>`                                      | adds an owner of this directory and its subtree (see 4.6)    |
| `grant`   | `grant <principal> <privileges> [on <name-glob>] [this-only]`          | allows privileges                                           |
| `deny`    | `deny <principal> <privileges> [on <name-glob>] [this-only]`           | refuses privileges                                          |

| Field       | Values                                                                                     |
|:------------|:-------------------------------------------------------------------------------------------|
| principal   | `user:<name>`, `group:<name>`, `authenticated`, `unauthenticated`, `all`                   |
| privileges  | comma-separated list, see 4.3                                                              |
| `on <glob>` | optional. Only applies to direct children whose name matches the glob (`*`, `?`)           |
| `this-only` | optional. Applies to this collection itself, not to its contents (RFC 3744 "not inheritable"). See 4.4 |

Unknown directives, unknown privileges, unknown principal types and syntax errors make the
**whole file invalid**:

- written through WebDAV: the write is **rejected** (see 5.2). The old file stays active.
- edited on the host: the file is treated as **deny all** for its subtree (owners and admins
  keep their access to the `.davaccess` itself, see 4.6) and the error is logged at `ERROR`.

This fails closed. A typo must never widen access.
New directives (see section 8) will be added the same way: a server that does not know a directive
rejects the file instead of ignoring the line.

### 4.3 Privileges

Names and aggregation follow RFC 3744, section 3:

| Privilege                         | Includes                                                         | Maps to `Authorizator.Permission`   |
|:----------------------------------|:-----------------------------------------------------------------|:------------------------------------|
| `read`                            | read content and properties, list collection                     | `READ`, `READ_CONTENT`              |
| `write`                           | `write-content`, `write-properties`, `bind`, `unbind`            | `WRITE`                             |
| `write-content`                   | change file bytes (PUT on existing)                              | `WRITE_CONTENT`                     |
| `write-properties`                | PROPPATCH                                                        | new: `WRITE_PROPERTIES`             |
| `bind`                            | create child (PUT new, MKCOL, MOVE/COPY into)                    | `BIND`, `MKCOL`                     |
| `unbind`                          | remove child (DELETE, MOVE out of)                               | `UNBIND`, `DELETE`                  |
| `unlock`                          | remove another user's lock                                       | `UNLOCK`                            |
| `read-acl`                        | read the `.davaccess` and `DAV:acl`                              | `READ_ACL`                          |
| `read-current-user-privilege-set` | read own effective privileges                                    | new                                 |
| `all`                             | everything above                                                 | all grantable                       |
| `write-acl`                       | change the `.davaccess` (PUT, `ACL` method, ...)                 | `WRITE_ACL`                         |

**`write-acl` cannot be granted with a rule.** Only owners and the admin group hold it (4.6).
A rule that names `write-acl` makes the file invalid. `all` does not include it.
`EXECUTE` is dropped (it means nothing for WebDAV).

### 4.4 Evaluation

```mermaid
flowchart TD
    Q["isAuthorized(principal, /a/b/file, priv)"] --> ADM{member of admin group?}
    ADM -- yes --> Y[ALLOW]
    ADM -- no --> ACLP{"priv is read-acl or write-acl<br/>and principal is an owner?"}
    ACLP -- yes --> Y
    ACLP -- no --> L0["first level (see level table below)"]
    L0 --> RD["read that level's .davaccess (cached)"]
    RD --> M{"matching rules for principal + priv?<br/>(own 'on glob' rules first, then directory rules)"}
    M -- deny matches --> N[DENY]
    M -- only grant matches --> Y
    M -- none --> UP{level is root?}
    UP -- no --> P["level = parent (see level table below)"] --> RD
    UP -- yes --> N2[DENY: default]
```

Rules in order:

1. Members of the **admin group** are always allowed. This is the break-glass path, so a
   broken access file cannot lock everyone out.
2. **Owners** always hold `read-acl` and `write-acl` (4.6). No `deny` rule can take that away.
3. Walk from the resource's directory up to the root. **The nearest level with a matching rule decides.**
4. Within one level, **deny beats grant**. Rules with `on <glob>` that match the resource name
   come before rules for the whole directory.
5. A principal matches if it is the user, one of the user's (transitive) groups,
   `authenticated` (any logged-in user), `unauthenticated` (anonymous shares only) or `all`.
6. **Nothing matches: deny.**

Levels, precisely, for a resource `/a/b/x`:

| Level | File                  | Rules used                                                                    |
|:------|:----------------------|:------------------------------------------------------------------------------|
| 0     | `/a/b/x/.davaccess`   | only if `x` is a collection: its directory rules, **including** `this-only`   |
| 1     | `/a/b/.davaccess`     | `on` rules matching `x` first, then directory rules **without** `this-only`   |
| 2..n  | ancestors up to `/`   | directory rules **without** `this-only` (`on` rules match the ancestor's child on the path) |

So `this-only` means "this collection itself, not its contents". For example,
`grant authenticated read this-only` in `/` lets every user list the root, but not read the shares below it.

### 4.5 Method to privilege mapping (fixes the current single-permission check)

| Method      | Checks                                                                                       |
|:------------|:---------------------------------------------------------------------------------------------|
| OPTIONS     | authenticated only                                                                           |
| GET, HEAD   | `read` on resource                                                                           |
| PROPFIND    | `read` on resource. Depth 1: children without `read` are **left out** of the listing         |
| PUT (new)   | `bind` on parent                                                                             |
| PUT (exist) | `write-content` on resource                                                                  |
| MKCOL       | `bind` on parent                                                                             |
| DELETE      | `unbind` on parent. For a collection, also `unbind` on every descendant collection (fail = 403, nothing deleted) |
| COPY        | `read` on source (recursive for Depth infinity). `bind` on destination parent. If overwriting: `unbind` on destination parent |
| MOVE        | `unbind` on source parent. `bind` on destination parent. If overwriting: `unbind` on destination parent |
| PROPPATCH   | `write-properties` on resource                                                               |
| LOCK        | `write-content` (existing) or `bind` on parent (lock-null / new)                             |
| UNLOCK      | lock owner, or `unlock`                                                                      |
| ACL         | `write-acl` on resource                                                                      |

Requests on access files follow their own table in 5.2.

Status codes: not authenticated: `401`. Authenticated but denied: `403`.
A `404` is returned instead of `403` when the user has no `read` on the **parent**,
so the server does not reveal what exists (configurable, default on).

### 4.6 Owners

- The owners of a directory `D` are the principals named in `owner` lines of `D/.davaccess`
  **and of every ancestor's `.davaccess`**, up to the root.
  An owner of `/Family` is therefore also an owner of `/Family/bob`, even if
  `/Family/bob/.davaccess` names `user:bob` as owner. A parent owner can never be locked out of its subtree.
- `owner group:parents` makes every member of the group an owner.
- Owners of `D` hold `read-acl` and `write-acl` on `D` and on everything below it.
  They can read and edit every `.davaccess` in that subtree.
- Ownership does **not** grant access to the data by itself. An owner who wants to read or write files
  adds a `grant` rule for themselves. That change is in the audit log like every other.
- Without any `owner` line on the path, only the admin group can edit the access files.
- `MKCOL` creates no access file. New directories inherit owners and rules from their parent.
- Home directories get `owner user:<name>` written by `fileserv init` or by the admin.
- `DAV:owner` in PROPFIND returns the first `owner` of the nearest level that has one.

## 5. Changing permissions over WebDAV

There are two ways, and both end up in the same `.davaccess` file:

1. **Edit the file as text** over WebDAV, e.g. open `/Family/.davaccess` in TextEdit, Notepad or vim
   on a mounted WebDAV drive. This works with every WebDAV client.
2. **The RFC 3744 `ACL` method**, for clients and scripts that speak it.

### 5.1 RFC 3744 support

| Feature                                   | Support                                                                                            |
|:------------------------------------------|:---------------------------------------------------------------------------------------------------|
| `DAV:` header                             | `1, 2, access-control`                                                                             |
| PROPFIND `DAV:acl`                        | yes. Needs `read-acl`. Inherited ACEs come with `<D:inherited><D:href>/parent/</D:href></D:inherited>`. Owner ACEs for `read-acl`/`write-acl` are marked `<D:protected/>` |
| PROPFIND `DAV:current-user-privilege-set` | yes                                                                                                |
| PROPFIND `DAV:supported-privilege-set`    | yes (the tree from 4.3, `write-acl` marked as not grantable through ACEs)                          |
| PROPFIND `DAV:acl-restrictions`           | `<D:grant-only/>` is **not** set. `<D:no-invert/>` is set. Deny-before-grant is not required, because at one level deny always wins |
| PROPFIND `DAV:owner`                      | see 4.6                                                                                            |
| PROPFIND `DAV:principal-collection-set`   | `/.principals/`                                                                                    |
| `ACL` method                              | yes. Replaces the **non-inherited** ACEs of that resource                                          |
| Principal resources `/.principals/users/<n>`, `/.principals/groups/<n>` | read-only, PROPFIND only (`DAV:displayname`, `DAV:group-member-set`, `DAV:group-membership`) |
| `REPORT` (`acl-principal-prop-set`, `principal-match`, `principal-property-search`) | later (`IAM-15`)                                                    |

`ACL` method details:

- For a **collection**: replaces the `grant`/`deny` lines without `on` in `<coll>/.davaccess`.
- For a **file**: replaces the lines `on <exact-file-name>` in the parent's `.davaccess`.
  The name is escaped, so glob characters are matched literally.
- Comments, `owner` lines, other directives and lines for other resources are kept as they are.
- Preconditions from RFC 3744, section 8.1.1, are enforced and returned as `403` with the
  matching `DAV:error` element:
  `no-ace-conflict`, `no-protected-ace-conflict`, `no-inherited-ace-conflict`, `limited-number-of-aces`,
  `not-supported-privilege`, `recognized-principal`, `allowed-principal` (no `DAV:property`, `DAV:self` principals).

### 5.2 Requests on access files

"Access-file names" are `.davaccess` itself and every name that **starts with** `.davaccess`
or `._.davaccess`, compared **case-insensitively after Unicode NFC normalization**.
This covers editor temp and backup files (`.davaccess~`, `.davaccess.swp`, `.davaccess.sb-1234`)
and macOS AppleDouble files (`._.davaccess`), which can contain a copy of the rules.
Only the exact name `.davaccess` is active.

Below, "acl-read" means `read-acl` on the directory that holds the file, "acl-write" means `write-acl` on it
(owners and admins, see 4.6).

| Request                                              | Needs      | Result                                                                    |
|:-----------------------------------------------------|:-----------|:--------------------------------------------------------------------------|
| PROPFIND listing of the directory                    | acl-read   | access-file names are listed only for users with acl-read                 |
| GET, HEAD, PROPFIND on an access-file name           | acl-read   | without it: `404`                                                         |
| PUT `.davaccess`                                     | acl-write  | body is **validated first**. Invalid: `422` with a text body listing line numbers and errors, nothing changed. Valid: atomic replace, cache invalidated, `201`/`204` |
| PUT other access-file name (temp/backup)             | acl-write  | stored as is, not validated, not active                                   |
| MOVE/COPY **onto** `.davaccess` (editor safe-save)   | acl-write on the destination directory | source content is validated like a PUT                         |
| MOVE/COPY **from** an access-file name to an ordinary name | acl-write on the source directory | allowed (the owner decides to publish the rules)                |
| MOVE/COPY between directories of an access-file name | acl-write on both directories | as above                                                         |
| DELETE an access-file name                           | acl-write  | deleting `.davaccess` removes the rules of that level                     |
| LOCK, UNLOCK, PROPPATCH on an access-file name       | acl-write  |                                                                           |
| MKCOL with an access-file name                       | -          | always `403`                                                              |
| create `.DavAccess` or any case/NFD variant of the exact name | -  | `409 Conflict` ("use .davaccess"), so there is only ever one active spelling |
| PUT with `If-Match` and a stale ETag                 | -          | `412`. Access files always have a strong ETag, so two editors (or an editor and the `ACL` method) cannot overwrite each other |

Other rules:

- Size limit 64 KiB. Larger: `413`.
- COPY of a **directory** never copies access-file names. The copy inherits from its new parent
  (RFC 3744, section 7.3). MOVE of a directory keeps them.
- DELETE of a directory deletes its access files with it. That needs `unbind` as usual (4.5), not acl-write.
- Every successful write to `.davaccess` (PUT, MOVE, COPY, DELETE, `ACL`) is logged on the audit logger:
  who, when, path, old content, new content.
- Writes are atomic: lock the path in-process, write a temp file in the same directory, `fsync`, rename.
- Safe-save editors that **delete** `.davaccess` and then move a temp file in its place leave a short window
  with only the inherited rules. Editors that overwrite in place or MOVE with `Overwrite: T` do not.
  Scenarios for TextEdit, Notepad and vim cover this (see Testing.md).
- The same rules apply to the CIFS frontend.

### 5.3 Internal files (never visible)

Files the server keeps for itself use the separate prefix **`.fileserv`**:
`.fileserv-volume` (volume marker), `.fileserv-probe-*` (filesystem probe), `.fileserv-props`
(dead properties, `WD-05`), `.fileserv-tmp-*` (atomic writes).

- Every path segment that matches `.fileserv*`, compared case-insensitively after NFC normalization,
  is invisible and untouchable through every protocol, **for admins too**: listings leave them out,
  GET/HEAD/PROPFIND/LOCK return `404`, every write and MOVE/COPY with them as source or destination returns `403`.
- Admins manage them on the host only.

### 5.4 Path checks (both prefixes)

- Checks run on the **decoded and normalized** path, after `..` and `%2e%2e` handling
  and after `%2f` (encoded slash) handling, and also on the `Destination` header.
- Comparison is case-insensitive and NFC-normalized on **every** filesystem. Many filesystems
  (APFS by default, NTFS, exFAT, ext4 with `casefold`) are case-insensitive, and APFS/HFS+ treat
  NFC and NFD names as the same file. The security outcome must not depend on the filesystem (REQ-FS-06).

## 6. Client reality

| Way to change permissions                         | Works with                                                          |
|:--------------------------------------------------|:--------------------------------------------------------------------|
| Open `.davaccess` in a text editor over WebDAV    | every client that can mount WebDAV: Finder + TextEdit, Explorer + Notepad, Linux + any editor, iOS Files + a text app |
| Edit `.davaccess` on the host                     | the admin, with any editor                                          |
| `fileserv-acl` CLI (`IAM-09`)                     | the admin on the host, e.g. `fileserv-acl grant group:family read,write /Photos` |
| `ACL` method                                      | RFC 3744 clients and scripts (`curl -X ACL ...`, see Testing.md)     |

macOS Finder and Windows Explorer do not use the `ACL` method, so text editing is the main way.

## 7. Migration from the current state

| Today                                         | Target                                                              |
|:----------------------------------------------|:--------------------------------------------------------------------|
| `.acl` properties file, keys `/path.user.x`   | one-time converter `fileserv-acl migrate` to `.davaccess`           |
| xattr `user.fileserv.acl.<user>`              | removed (the converter reads them once)                             |
| OS-permission fallback                        | removed. Default deny                                               |
| `InMemoryAuthorizator` (tests)                | stays for tests                                                     |
| `DbAuthorizator`                              | stays for `DbStorage`. Later it gets the same evaluation semantics  |

## 8. Future directives (later stories, not part of 1.0)

The directive format is meant to grow, similar to `.htaccess`. Ideas, each a separate later story
in the backlog (`DIR-*`). Syntax below is a sketch only:

| Directive (sketch)                                    | Idea                                                                     |
|:------------------------------------------------------|:-------------------------------------------------------------------------|
| `share <name-glob> [expires 7d] [password ...]`       | one-click sharing: the server creates a secret link for anonymous read access |
| `rewrite <pattern> <target>`                          | file name rewrite or aliases, e.g. `latest.pdf` to the newest `report-*.pdf` |
| `index <file>`                                        | file to return for GET on the directory (e.g. `index.html`)              |
| `upload-limit <size>` / `allow-types <globs>`         | restrict uploads in a drop-box folder                                    |
| `quota <size>`                                        | size limit for the subtree                                               |
| `expire <name-glob> <age>`                            | delete old files automatically (e.g. a scratch folder)                   |

Rules for adding a directive:

- It goes through the same validation, audit log and owner/admin restriction.
- It must not weaken access control: a directive that opens access (like `share`) is itself a privilege
  decision and is only accepted from owners and admins.
- It gets a requirement ID and an ADR before implementation.
