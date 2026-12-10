# Requests

Pending requests between two players: sent, answered with clickable
`[✔ ACCEPT]` / `[✘ DECLINE]` buttons, withdrawn or expired. Teleport requests,
duel requests, party and clan invitations all have this shape. Since 1.785.0.

Entry point: `net.exylia.lib.request.Requests`.

## Using

```java
private Requests<Direction> tpa;

@Override
public void onEnable() {
    tpa = Requests.of(this, "/tpa", Duration.ofSeconds(60), () -> messages.get().tpa());  // RequestMessages
}

// /tpa <player>: refuse what is the plugin's to refuse first (blocked, busy, other world)
tpa.send(sender, target, Direction.TO_THEM);
tpa.send(sender, target, Direction.TO_THEM, Values.of().putText("world", world));  // extra placeholders

// /tpa accept [player], /tpa deny [player], /tpa cancel [player]
tpa.accept(target, name).ifPresent(request -> teleport(request.from(), request.to(), request.payload()));
tpa.decline(target, name);
tpa.cancel(sender, name);

// tab completion for accept/deny
tpa.pendingFor(target.getUniqueId());   // sender names, newest first
```

## What it takes care of

- **The request block.** The receiver gets `RequestMessages.request()`, a centred
  block (blank, title, who, how long it waits, blank, buttons, blank). The
  buttons run `<command> accept <sender>` and `<command> deny <sender>`, so the
  plugin's command needs `accept` and `deny` subcommands that take an optional
  name. `Requests.button(command, hover, label)` draws one such button.
- **One per pair.** A second request from the same sender to the same player
  while the first waits is refused (`alreadySent`). A request to oneself is
  refused (`self`).
- **Answering.** `accept` and `decline` without a name answer the newest
  request; with a name, the one from that sender (any casing). A request is
  answered once: whoever removes it first wins, and the second answer gets
  `none`. `accept` hands the request back; what it does is the plugin's.
- **Expiry.** After the expiry both sides are told (`expired`,
  `expiredTarget`). The timer is the plugin's task.
- **Quit.** A player who quits takes every request they sent or received with
  them, silently. `forget(uuid)` does the same by hand; `clear()` drops all.

## Messages

`RequestMessages` is a record the plugin embeds in its own messages record, one
per kind of request, so each reads in its own words (`TELEPORT REQUEST`,
`DUEL`). Every line goes through the plugin's `%prefix%`; a blank line sends
nothing (`youAccepted` is blank by default). `%player%` is the other side,
`%command%` the root command, and each request's extra values reach every one
of its lines. `new RequestMessages()` holds the English defaults.

## Threads

Every method is safe from any thread. Messages are sent on each player's own
thread.

## Not covered

- Requests that need more than two players, or that seat anyone: see
  [Lobby](lobby.md).
- Refusals that are the plugin's rule (busy, blocked, toggled off, another
  world): checked before `send`.

## Source and tests

- Public: `request/Requests.java`, `Request.java`, `RequestMessages.java`.
- Tests: `src/test/java/net/exylia/lib/request/RequestsTest.java` — the block
  and its buttons, one per pair, newest first, answered once, decline,
  withdraw, expiry, quit cleanup.
