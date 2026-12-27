# For AI agents writing a plugin

Paste the block below into the plugin's `AGENTS.md` (or `CLAUDE.md`). Replace `<ExyliaLib>` with where the
library's checkout lives.

```markdown
## ExyliaLib

- Look a feature up before writing it: read `<ExyliaLib>/docs/index.md` (task -> first call -> module doc) and
  `docs/tasks.md` (compiled examples). The module doc holds the contract (threads, lifecycle). For signatures, run
  `java tools/catalog/Catalog.java --lib .` in the library: it writes `build/capabilities/<name>.md`.
- Say which entry points you will use, or what you searched for when there is nothing, before writing a helper.
- Generic code belongs in the library; this plugin's own mechanic stays here.
- Verify: `java <ExyliaLib>/tools/lint/LintLib.java .` (what the library already does; fails only on findings over
  `lib-lint.baseline`) and `<ExyliaLib>/tools/compat/check-fleet.sh .` (server version compatibility).
  A deliberate exception is `// lib-lint: allow <rule> - <reason>` on the line above.
```

## The tools

| Command (from the library root) | What it does |
| --- | --- |
| `java tools/catalog/Catalog.java --lib .` | regenerates `docs/index.md` and `docs/tasks.md`; writes the pages to `build/capabilities/` |
| `java tools/catalog/Catalog.java --lib . --check` | fails when `index.md` or `tasks.md` are stale, or on a new public entry point without doc or `@since`; also run by `./gradlew test` |
| `java tools/lint/LintLib.java <plugin>` | lists code the library replaces; warnings until the plugin has a baseline (`--update-baseline`), `--strict` to fail without one |

A new task goes in `src/test/java/examples/TaskExamples.java`: one method, its Javadoc is the task and its body
the example, so it compiles with the library.
