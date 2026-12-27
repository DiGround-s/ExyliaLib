# Candidate channel (off)

`release.yml` publishes every version as stable, for every server, minutes after the push. This folder
holds the alternative, written and tested offline but **disabled**: a version is born as a GitHub
prerelease, which no server looks at, and the newest one that has waited 4 hours becomes stable with the
same bytes.

What keeps it off: `channel.state` says `off`, `promote.yml` has no schedule and stops at its first step,
and `private-gate.yml` is not under `.github/workflows` and needs a variable nobody has created.

## Turning it on

`tools/release/channel.sh enable` refuses unless all of this is true:

1. The `exylia-release-tools` that plugins build with, in `~/.m2`, has `checkLibMinimum`. The minimum a
   plugin declares is whatever version it was built with; without the check, a plugin built next to a
   candidate asks for it and stable servers switch the plugin off.
2. `release.yml` creates releases with `--prerelease`.
3. `release.yml` no longer writes the manifest, Modrinth or BuiltByBit. Those steps move to `promote.yml`.

It then writes the proof in `channel.state`; the bare word `on` is not accepted. Commit it with both
workflows, and add the schedule in `promote.yml`. Try it in a scratch repository first.

## Living with it

- **Whoever pushes the fix of a bad candidate rejects the bad one**: `channel.sh reject <version>`.
  Otherwise the bad one is promoted while its fix is still waiting.
- An urgent fix does not wait: run `promote.yml` with its version.
- API that only existed in candidates can still change, because no plugin is released against one.

## Withdrawing a stable version (works today)

```bash
CONFIRM=<bad> tools/release/channel.sh yank <bad> <good>
```

From a clean checkout at `origin/main`, with `gh` signed in. Servers that have not downloaded it get
`<good>`; servers that downloaded it and have not restarted drop it at their next check, if they already
run a library that knows how. Servers running it only move forward: revert and release a higher number.

## A 1.x fix once 2.0 exists

Servers that did not accept 2.0 ask the **newest** release for its `lib-manifest.json` and install what
`latest.major1` says. Libraries older than this one do not know that and stay where they are: they need
one 1.x release with it before 2.0. `release.yml` does not publish an older major (its version guard
refuses), so it is done by hand, in this order:

1. `gate.sh` against the last **1.x** jar; `fetch-stable.sh` would bring 2.x.
2. `gh release create v1.x.y --latest=false` with the four assets `release.yml` uploads. Never `yank`
   to an older major: it makes that release the latest one for everybody.
3. On `main`, `./update-lib-manifest.sh 1.x.y <jar> stable <commit> v1.x.y`, commit, push, and
   `gh release upload <newest 2.x tag> lib-manifest.json --clobber`. This is what servers see.

`channel-test.sh` checks all of this with a fake `gh`.
