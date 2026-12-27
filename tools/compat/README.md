# Compatibility checks

The library updates itself on every server; the plugins on it were compiled weeks ago and do not.
These tools answer whether they still run together. JDK 21, `jq`, `unzip`; nothing to install.

| File | What for |
| --- | --- |
| `gate.sh <candidate.jar> <stable.jar>` | What `release.yml` runs between the tests and the release |
| `fetch-stable.sh <dir>` | Downloads the last stable release, checksum included |
| `LibCompat.java` | The tool under both: `diff` (library to library), `link` (plugin jar to library), `used` |
| `consumers.used` | How many plugins name each library symbol. No plugin names: this repository is public |
| `update-used.sh <lib.jar> <dir>...` | Rewrites `consumers.used` from real plugin jars |
| `allowed-breaks.txt` | Breaks released on purpose |
| `server-allow.txt` | Guarded calls the oldest server lacks, one exact finding each |
| `self-test.sh` | Run it after touching any of these |
| `check-compat.sh`, `check-fleet.sh` | The other question: does the code run on an older server. `gate.sh` asks it too |

## The gate refused my release

It compares with the last **stable** release, the one servers run. Each `BREAK` says what changed, how
many known plugins use it and how to fix it, nearly always by keeping the old signature:

```
BREAK   METHOD_REMOVED net.exylia.lib.foo.Foo#bar()Ljava/lang/String;
        the name stays with another signature; used by 4 known plugin(s)
        fix: put the old signature back, return type included, delegating to the new method
        or allow it: METHOD_REMOVED net.exylia.lib.foo.Foo#bar()Ljava/lang/String;   # <why no installed plugin needs it>
```

To release the break anyway, paste the last line into `allowed-breaks.txt` with the reason, in the same
commit. It takes exact findings only: no wildcards, no line without a reason. "No known plugin uses it"
is a reason to write there, not a pass by itself: third parties compile against the library too. Once
the version is out the line matches nothing and is reported as `STALE`; delete it.

What counts: every public type outside `internal`, the internal types its signatures hand out, and the
internal members listed in `consumers.used`, `@ApiStatus.Internal` ones included. Annotations lose
nothing silently: a default, `RUNTIME` retention. Neither does the jar: `api-version`, each `libraries:`
line and the Java level of its classes. A method added to an interface blocks when a known plugin
implements it, and always under `net.exylia.lib.api`; make it `default`. New enum constants and sealed
subtypes only warn. Behaviour and reflection with computed names are not seen. A member that leaves a
type is reported even when a server class above it might declare the same one; if it does, allow it.

## It says a server method is missing

`class: missing method X` is code Minecraft 1.21.1 cannot run. Move the call to a class marked
`@RequiresServer` and reach it after a `Features` probe. When the guard is there and a class of its own
is not worth it, add the printed line to `server-allow.txt` with the guard as the reason.

`CANNOT CHECK` (exit 3) means there was no answer: no baseline, an unreadable jar, an empty list, a bug.
It refuses too. Do not work around it; run the release again or fix the tool.

## By hand

```bash
./gradlew shadowJar
tools/compat/gate.sh build/libs/ExyliaLib-<version>.jar <a stable jar>
```

To check a plugin jar against a library, give `link` the server API too, or what the plugin inherits
from Bukkit through a library type counts as missing:

```bash
java tools/compat/LibCompat.java link --server tools/compat/api/build/api-1.21.1-R0.1-SNAPSHOT <lib.jar> <plugin.jar>
```

Run `update-used.sh` when a plugin is born or starts using new modules. A symbol missing there still
blocks when it is public; what is lost is the count, the internal members and the implemented interfaces.
