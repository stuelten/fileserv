# ADR 0001 - Documentation: Markdown in `./docs`, rendered with MkDocs

Status: proposed

## Context

- Documentation already exists as Markdown in `./docs`, with PlantUML diagrams.
  GitHub does not render PlantUML.
- The project is a Java/Maven project. A docs tool should need no change to the build.
- Hugo is built for websites/blogs and needs a theme and a content layout.
  MkDocs is built for project documentation and reads a plain `docs/` folder as it is.

## Decision

1. **Plain Markdown in `./docs` is the source of truth.** Every page must read well on GitHub.
2. **MkDocs with the Material theme** renders it as an optional site (`mkdocs.yml` in the repo root).
   No build step is needed to read the docs.
   (Material for MkDocs is in maintenance mode. Its successor, Zensical, reads the same
   `mkdocs.yml`, so moving to it later costs little.)
3. **New diagrams use Mermaid.** GitHub and MkDocs render it natively.
   The former PlantUML diagrams in `Architecture.md` have been converted to Mermaid (DOC-08). Do not add PlantUML.
4. **Decisions go into ADRs** under `docs/adr/`. **Work items go into `BACKLOG.md`** at the repo root.
5. `CHANGELOG.md` stays the user-facing record of released changes.

## Consequences

- No Hugo theme to maintain, no Java docs toolchain.
- A GitHub Pages workflow is optional (backlog item `DOC-07`).
