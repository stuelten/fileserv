# Architecture Decision Records

Short records of decisions that are hard to reverse.
Format: *Context -> Decision -> Consequences*. Status is one of
`proposed`, `accepted`, `superseded by NNNN`.

| ADR                                             | Title                                              | Status   |
|:------------------------------------------------|:---------------------------------------------------|:---------|
| [0001](0001-documentation-tooling.md)           | Markdown in `./docs`, rendered with MkDocs         | proposed |
| [0002](0002-sidecar-acl-files.md)               | Per-directory sidecar ACL files in the data tree   | proposed, amended by 0006 |
| [0003](0003-container-runtime-on-mac-mini.md)   | Docker-compatible runtime + compose on the Mac mini | superseded by 0005 |
| [0004](0004-test-strategy.md)                   | Layered test strategy, litmus + Testcontainers     | proposed |
| [0005](0005-host-and-filesystem-independence.md) | Host-OS and filesystem independence               | proposed |
| [0006](0006-davaccess-files.md)                  | `.davaccess` files: magic name, owners, editing over WebDAV | proposed |
| [0007](0007-smb-on-the-same-data.md)             | Serving the same data over WebDAV and SMB with a pure-Java SMB server | proposed (licence open) |
