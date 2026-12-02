# Imports

Bringing a server over from another plugin: the crates, homes, vaults or
levels it kept, read from that plugin's files or tables and written into
yours, with a preview the admin confirms first.

Available since 1.706.0. Entry point: `net.exylia.lib.imports.Imports`.

A plugin writes only the part that knows both formats — a **reader** that
says what an import would bring and how to write it. The library owns the
rest, the same in every plugin:

- the **sources screen** (a compact list: every source, found or not, with
  its folder, whether it is installed and when it was last imported),
- the **preview** (what comes over, the notes, what stays behind) and the
  confirm input,
- one import at a time per plugin, reading and writing on the async pool,
- progress in chat every few seconds, the result, the audit log line
  (`import`), and a hint to remove the old plugin once done,
- `plugins/<plugin>/imports/<source>.txt`, the full report of every read,
- `plugins/<plugin>/imports/backup/<when>/…`, copies of the files a write
  replaced,
- `plugins/<plugin>/imports/done.yml`, when each source was last imported.

## Using

```java
Imports imports = Imports.of(plugin)
        .permission(Permissions.ADMIN)
        .back(player -> adminHub.open(player))
        .source(ImportSource.of("excellentcrates", "ExcellentCrates", ExcellentCratesReader::read)
                .icon("TRIPWIRE_HOOK")
                .about(words.excellentCratesAbout()));
```

The admin hub's Migration card opens `imports.open(player)`. The admin
command is a few lines in the plugin's own Lamp class (Lamp is not shared
across plugin class loaders, so the library cannot register it for you):

```java
@Subcommand("import")
public void importFrom(BukkitCommandActor actor,
                       @Single @Suggest({"excellentcrates", "crazycrates"}) String source,
                       @Optional @Single @Suggest({"-dry", "-confirm"}) String option) {
    Imports.of(plugin).command(actor.sender(), source, option);
}
```

`command` checks the permission, the source (its id, name or folder) and the
option, and answers in chat when one is wrong. Alone it opens the preview for
a player and prints it for the console; `-dry` only prints; `-confirm`
imports at once. `--dry` and `--confirm` are read too.

| Method | What it does |
| --- | --- |
| `Imports.of(plugin)` | The plugin's imports; the same registry every call until it disables |
| `permission(node)` | Who may use them; without it only operators and the console |
| `commandRoot(root)` | The admin command for chat hints; default `<name without Exylia>admin` |
| `back(player -> …)` | Where the sources screen's Back goes; without it there is no Back |
| `source(ImportSource)` | Adds a source, or replaces the one with its id |
| `sources()`, `ids()` | What is registered, for suggestions |
| `open(player)` | The sources screen |
| `command(sender, source, option)` | The admin command |
| `run(sender, source, Mode)` | `PREVIEW`, `DRY` or `CONFIRMED` without parsing |
| `importedAt(source)` | Epoch ms of the last import, `-1` if never |

## Writing a reader

```java
static ImportPlan read(ImportContext context) throws Exception {
    Path crates = context.require("crates");          // NoSuchFileException → "not found"
    List<Crate> found = new ArrayList<>();
    ImportPlan.Builder plan = ImportPlan.builder();
    for (Path file : list(crates)) {
        try {
            found.add(parse(file));
        } catch (BadCrate bad) {
            plan.skipped(file.getFileName() + ": " + bad.getMessage());
        }
    }
    return plan.found(words.crates(), found.size())
            .note(words.hologramsNotImported())
            .writes(run -> {
                for (Crate crate : found) {
                    Path target = ourFolder.resolve(crate.id() + ".yml");
                    run.backup(target);
                    write(crate, target);
                    run.progress(++done, found.size());
                }
                run.wrote(words.crates(), found.size());
                run.global(() -> plugin.reloadCrates());
            })
            .build();
}
```

- **The read runs off the server's thread and writes nothing.** Read files
  and foreign databases (`ForeignDatabase.sqlite`/`mysql`, see
  [database.md](database.md)); keep what the write needs in the lambda.
- **Labels are in the server's language**: pass the plugin's own words.
  Notes and skipped lines are plain text, shown as typed.
- **`skipped` lists every entry that is not imported and why**, one line
  each. The preview shows the first few, the report all of them. Nothing a
  source holds is dropped silently.
- **The write runs off the server's thread and may block.** Hop to it with
  `run.global(...)` for a reload or anything that touches the world.
- **Back up before overwriting** with `run.backup(file)`; a failed copy throws
  and should stop the write.
- **An import is safe to run twice.** A second run changes nothing, or only
  what changed in the source since: keep what is already here (a higher
  level, an existing crate) unless the preview said it is replaced.
- **A player's items go through the reward queue** when they cannot be
  written straight into storage, never onto the floor.

## Contracts

- `Imports` is thread-safe. `open` and `command` may be called from any
  thread; screens open on the player's own thread.
- A run that finds nothing (`ImportPlan.empty()`) says so and writes nothing.
- A run while another import of the same plugin is running is refused; the
  lock is released when the read fails or the write ends either way.
- A missing folder or file thrown as `NoSuchFileException` is told as "not
  found here: plugins/<path>"; any other exception as a failure, logged with
  its stack.
- Everything is forgotten when the plugin disables.
- Reload: the screens are compiled with the library's own and recoloured
  with it; nothing else is derived from the palette.
