# FileServ Architecture and Design Documentation

This document describes the high-level architecture and design
of the FileServ WebDAV server,
focusing on pluggable storage backends
and a fine-grained authorization layer.

## 1. Architectural Overview

The application is built on a modular architecture using Java 21 and Maven.
It leverages Jetty as the underlying HTTP engine and provides a WebDAV interface.
The core logic is decoupled from specific storage implementations
and authorization rules
through well-defined Service Provider Interfaces (SPIs).

## Big Picture

A user can manage his files with common tools while having control of redundancy and performance.

1. Spread a file over multiple disks and mirror it.
2. Mirror it locally in RAM and on disks or remotely on cloud storage.
3. Find storage nodes from the local network and combine them automatically.
4. Balance the spread of the files based on importance and distance or access speed. Use cheap big hard disks for decoupled storage, more expensive SSDs as upper level storage and RAM as hot cache.

Give the user tools to control his data easily:
1. Reduce redundancy and get more space (and risks).
2. Plug-in a new HDD and rebalance the spread of files.

## High-Level Architecture

```mermaid
flowchart TB
    %% ---------------- Outside world ----------------
    User([User])
    UserGroup[Group]

    subgraph ClientsUser["Client Devices (User)"]
        WinExplorer[Windows Explorer]
        MacFinder[macOS Finder]
    end

    %% ---------------- API ----------------
    subgraph Frontend["Service Frontend"]
        CifsFE[CIFS Frontend]
        DavFE[WebDAV Frontend]
        ApiFE[OpenAPI Frontend]
    end

    %% ---------------- FileServ Services ----------------
    subgraph Service["FileServ Service"]
        Authn[FileServ Authentication]
        Authz[FileServ Authorization]
        Acct[FileServ Accounting]
        subgraph LoadBalancer["FileServ Service Load Balancer"]
            LoadSched[Load Scheduler]
            subgraph LifeCycle["Life-Cycle Scheduler"]
                PreSched[Pre-Phase Scheduler]
                PostSched[Post-Change Job Scheduler]
            end
        end
    end

    %% ---------------- Base Data Services ----------------
    subgraph DataStore["Data Store Service"]
        subgraph MultiRedundancy["Multi-Redundancy Persistence Service"]
            RedSched[Redundant Persistence Scheduler]
            Rebalance[Rebalance Redundancy]
            Spread[Spread Redundancy]
        end
        subgraph PersistSvc["Persist Service"]
            Persist[Persist]
        end
        subgraph Stores["Data Stores"]
            FileStore[(File-based Store ...)]
            DbStore[(Database-based Store ...)]
            RemoteStore[(Remote Store ...)]
        end
    end

    subgraph DataJobs["Data Jobs Service"]
        Thumbs[Thumbnail Generator]
        MetaExtract[Metadata Extraction]
        ChangeEvents[Change Event Propagation]
    end

    %% ---------------- Admin Service ----------------
    AdminUser([Admin User])
    Role[Role]

    subgraph ClientsAdmin["Client Devices (Admin)"]
        AdminApp["Admin (Web-)App"]
    end

    subgraph AdminSvc["Admin Service"]
        subgraph AdminAAA["Admin AAA"]
            AdminAuthn[Admin Service Authentication]
            AdminAuthz[Admin Service Authorization]
            AdminAcct[Admin Service Accounting]
        end
        subgraph AdminMgmt["Admin Management Services"]
            Monitoring[Monitoring]
            JobMgmt[Data Job Management]
            StoreMgmt[Data Store Management]
            PersistMgmt[Persistence Management]
        end
    end

    %% ---------------- Relations ----------------
    User -->|0..n| UserGroup
    User --> WinExplorer
    User --> MacFinder
    WinExplorer --> CifsFE
    WinExplorer --> DavFE
    MacFinder --> CifsFE
    MacFinder --> DavFE

    CifsFE --> Service
    DavFE --> Service

    Authn --> Authz
    Authz --> Acct
    Authz --> LoadBalancer
    LoadBalancer --> Authz
    LoadSched --> LifeCycle

    Service --> DataStore
    RedSched --> Rebalance --> Spread
    MultiRedundancy --> PersistSvc
    PersistSvc --> Stores

    AdminUser -->|0..n| Role
    AdminUser --> AdminApp
    AdminApp --> ApiFE
    ApiFE --> AdminSvc
    AdminAuthn --> AdminAuthz
    AdminAuthz --> AdminAcct
    AdminAuthz --> AdminMgmt
    AdminMgmt --> AdminAuthz
    JobMgmt --> DataJobs
    StoreMgmt --> DataStore
    PersistMgmt --> DataStore
```

## Component Diagram

```mermaid
flowchart LR
    subgraph app["fileserv-app"]
        FileServApp[FileServApp]
    end

    subgraph core["fileserv-core"]
        WebDavServlet[WebDavServlet]
        Storage{{"Storage (interface)"}}
        Authorizator{{"Authorizator (interface)"}}
        LockManager[LockManager]
        FileStorage[FileStorage]
        FileAuthorizator[FileAuthorizator]
    end

    subgraph db["fileserv-storage-db"]
        DbStorage[DbStorage]
        DbAuthorizator[DbAuthorizator]
    end

    FileServApp -->|configures| WebDavServlet
    WebDavServlet -->|uses| Storage
    WebDavServlet -->|uses| Authorizator
    WebDavServlet -->|checks locks| LockManager

    FileStorage -.->|implements: core| Storage
    DbStorage -.->|implements: DB| Storage
    FileAuthorizator -.->|implements: core| Authorizator
    DbAuthorizator -.->|implements: DB| Authorizator
```

---

## 2. Storage Layer

The storage layer abstracts all filesystem-like operations.
This allows the server to serve files from the local disk,
a relational database,
or a combination of both.

### Key Interfaces

- `Storage`: The main entry point for file operations (put, delete, move, copy, mkcol).
- `StorageResource`: Represents a single item (file or collection) in the storage,
  providing metadata like size, last modified, and access to content via `InputStream`.
- `StorageFactory`: Used by `ServiceLoader` to discover and instantiate storage backends.

## Storage Class Diagram

```mermaid
classDiagram
    class Storage {
        <<interface>>
        +resolve(String path) StorageResource
        +put(String path, InputStream in) boolean
        +delete(String path) void
        +mkcol(String path) void
        +move(String src, String dst) void
        +copy(String src, String dst) void
    }

    class StorageResource {
        <<interface>>
        +getPath() String
        +exists() boolean
        +isDirectory() boolean
        +size() long
        +lastModified() Instant
        +etag() String
        +inputStream() InputStream
        +list() List~StorageResource~
    }

    class FileStorage
    class DbStorage
    class MultiStorage {
        -List~Storage~ backends
    }

    Storage ..> StorageResource : produces
    Storage <|.. FileStorage
    Storage <|.. DbStorage
    Storage <|.. MultiStorage
```

---

## 3. Authorization Layer (ACL)

Authorization is handled by the `Authorizator` interface,
which provides fine-grained control based on RFC 3744.

> The target design for file-based IAM (`.davaccess` access files, owners, groups,
> evaluation order, `ACL` method) is specified in [IAM.md](IAM.md). It replaces
> the method -> permission table below (see IAM.md section 4.5).

### Permissions

The `Permission` enum defines several levels of access:

- `READ`, `WRITE`: Generic access.
- `READ_CONTENT`, `WRITE_CONTENT`: Specific to data.
- `READ_ACL`, `WRITE_ACL`: Access to permission metadata.
- `BIND`, `UNBIND`: Controlling child resources (important for WebDAV collections).
- `UNLOCK`: Overriding locks.

## Authorization Class Diagram

```mermaid
classDiagram
    class Authorizator {
        <<interface>>
        +isAuthorized(User user, String path, Permission perm) boolean
    }

    class Permission {
        <<enumeration>>
        READ
        WRITE
        READ_ACL
        WRITE_ACL
        READ_CONTENT
        WRITE_CONTENT
        UNLOCK
        EXECUTE
        DELETE
        MKCOL
        BIND
        UNBIND
    }

    class User
    class InMemoryAuthorizator
    class FileAuthorizator
    class DbAuthorizator

    Authorizator ..> Permission : uses
    Authorizator ..> User : checks
    Authorizator <|.. InMemoryAuthorizator
    Authorizator <|.. FileAuthorizator
    Authorizator <|.. DbAuthorizator
```

---

## 4. WebDAV Integration

The `WebDavServlet` coordinates the flow
between HTTP requests, Authorization, Locking, and Storage.

## Request Flow Sequence

```mermaid
sequenceDiagram
    actor Client
    participant WebDavServlet
    participant Authorizator
    participant LockManager
    participant Storage

    Client->>+WebDavServlet: PUT /file.txt
    WebDavServlet->>Authorizator: isAuthorized(user, "/file.txt", WRITE_CONTENT)
    Authorizator-->>WebDavServlet: true
    WebDavServlet->>LockManager: checkWriteLock("/file.txt", ifHeader)
    LockManager-->>WebDavServlet: ok
    WebDavServlet->>Storage: put("/file.txt", inputStream)
    Storage-->>WebDavServlet: success
    WebDavServlet-->>-Client: 201 Created / 204 No Content
```

## Mapping WebDAV Methods to Permissions

| WebDAV Method       | Required Permission(s)                |
|:--------------------|:--------------------------------------|
| GET, HEAD, PROPFIND | `READ` / `READ_CONTENT`               |
| PUT                 | `WRITE_CONTENT` and `BIND` (if new)   |
| DELETE              | `DELETE` and `UNBIND`                 |
| MKCOL               | `MKCOL` and `BIND`                    |
| MOVE                | `UNBIND` (source) and `BIND` (target) |
| COPY                | `READ` (source) and `BIND` (target)   |
| LOCK                | `WRITE`                               |
| UNLOCK              | `WRITE` (owner) or `UNLOCK` (admin)   |

---

## 5. Module Structure

> SMB/CIFS on the same data: a pure-Java SMB2/3 server (module `fileserv-smb`, ported from SMBLibrary) runs in the
> same JVM and uses the same `Storage`, `Authorizator` and `LockManager`. See [CIFS.md](CIFS.md) and ADR 0007.

- `fileserv-core`: Contains the interfaces and basic filesystem implementations.
- `fileserv-storage-db`: Provides JDBC-backed storage and database authorization.
- `fileserv-app`: The main entry point that wires components together using `FileServApp`.
- `fileserv-auth-*`: Various authentication modules (LDAP, File, Dummy)
  that provide the `User` context to the `Authorizator`.
