# Chat module

Who reads whose chat messages. A plugin registers one rule and the library
takes the receivers that rule refuses off every message before the server
delivers it — an event whose players talk only to each other, an arena whose
chat never leaves it, a spectator who reads a match without being read back.
Since 1.89.0.

Entry point: `net.exylia.lib.chat.Chats`.

```java
// an event's chat is its own: outside is deaf to it, and it is deaf to outside
Chats.rule(this, (listener, speaker) -> {
    var theirs = events.eventOf(listener);
    var his = events.eventOf(speaker);
    if (theirs.isEmpty() && his.isEmpty()) return true;   // both outside
    if (theirs.isEmpty() || his.isEmpty()) return false;  // never crosses
    return theirs.get() == his.get();
});
```

## Tags

A plugin can put a short tag before every chat line of a player: a rank, a clan,
a rebirth count (since 1.638.0).

```java
Chats.tag(this, player -> {
    Profile profile = profiles.online(player.getUniqueId());   // memory, never a database
    return profile == null || profile.rebirths() == 0 ? null : Text.of("{info}[R" + profile.rebirths() + "]").build();
});
```

- The tag goes around the renderer the chat plugin left, so its format, hovers
  and clicks stay. Several plugins' tags line up in plugin-name order, each
  followed by a space.
- The function runs on the chat thread for every line: read memory only.
  Null or an empty component leaves that line untagged; a tag that throws is
  left out and reported once.
- A chat plugin that cancels the line and sends its own copy skips tags. Give
  that plugin your placeholder instead.
- `Chats.untag(plugin)` drops it; a disabled plugin's tag goes with it.

## API

| Method | Contract |
| --- | --- |
| `rule(plugin, rule)` | registers this plugin's rule, replacing its previous one |
| `clear(plugin)` | drops this plugin's rule |
| `tag(plugin, player -> component)` | puts this plugin's tag before each chat line of a player (1.638.0) |
| `untag(plugin)` | drops this plugin's tag |
| `canHear(listener, speaker)` | the answer every rule agrees on, for text a plugin delivers itself |
| `canHear(listener, UUID speaker)` | the same for a speaker who may be on another server (1.786.0): one online here is asked about as a player, anyone else through each rule's `canHearRemote` |
| `bypass(player, bypass)` | puts a player above every rule, or back under them |
| `bypassing(uuid)` | whether they are above the rules right now |

`ChatRule` is a functional interface: `boolean canHear(Player listener, Player
speaker)`. Since 1.786.0 it also has `default boolean canHearRemote(Player
listener, UUID speaker)`, asked for a line written on another server. The
speaker is in no arena, match or event here, so an isolating rule usually
answers from the listener alone (`!inMatch(listener)`). The default is `true`:
a rule that does not override it has no say over remote lines, which is how
cross-server chat behaved before.

## Behavior

- **Nothing is cancelled and nothing is re-sent.** The message keeps the format,
  hover text and click events its chat plugin gave it; only the audience is
  smaller. The console keeps the full line, because non-player audiences are
  never removed.
- **Every rule has to agree.** Rules are combined with AND, the way
  `VisibilityRule` is: a message reaches a player only when no plugin objects.
  One rule per plugin, dropped when that plugin is disabled.
- **The question is asymmetric.** `canHear(a, b)` and `canHear(b, a)` are
  separate answers, which is what lets a spectator read the players of a match
  while the players read nothing back.
- **A speaker always reads themselves.** Rules are never asked about that.
- **A bypass is the only way past a no.** Since rules agree with AND, no rule
  can undo another plugin's refusal; `Chats.bypass` takes the player out of the
  question instead. They read every message and every message of theirs is read,
  in both directions. Staff reading an isolated chat is what it is for. It lasts
  while the player is online — a quit drops it, and so does a restart — so a
  plugin that wants it remembered stores it and sets it again on join.
- **Nothing is remembered between messages.** A rule is asked while the message
  is being delivered, so a player who joins an event mid-sentence is already
  inside it for the next line.
- **A broken rule loses its say, not the server's chat.** A rule that throws is
  ignored for that message and reported once, by plugin name.
- **A server with no rules pays nothing.** Both handlers read one map and
  return.

## What is needed

A chat plugin that lets the server deliver the message: Paper's own chat and
every renderer-based chat plugin do. Only the modern `AsyncChatEvent` is
handled: when a plugin still listens to the legacy `AsyncPlayerChatEvent`, Paper
runs that one first and hands its recipients to the modern event's viewers, so
the audience trimmed here is the audience delivered either way.

A plugin that instead cancels the event and sends each line itself has taken
delivery over; those copies are out of reach, and an audience handed over as
unmodifiable is reported once and left alone. Both cases fail open: chat keeps
working, isolation does not apply.

## What this does not cover

Chat, and only chat. Join and quit lines, death messages, broadcasts and
private messages are not chat events and are not touched. Neither is a message
that arrives from another server through Redis, because it never was a chat
event here — filter it where it is delivered, with
`Chats.canHear(listener, speakerUuid)`.

## Threads

Rules are asked on the chat thread, which is not the main thread. A rule must
be cheap and must only read shared state: no world access, no entity access,
nothing that blocks. Registering and clearing a rule is safe from any thread.

## Reload

Nothing derived from the palette is cached here, so the module has no
`invalidateAll()` and is deliberately absent from `ExyliaLib.loadPalette`.

## Taking a line out of chat

`ChatIntercept` is the other half of the module, and a different job: not who
reads a message, but a message that never becomes one. Staff chat, a clan
channel, a freeze session, an answer to a prompt — each reads what a player
typed and cancels it. Since 1.185.0.

```java
intercept = ChatIntercept.register(this, EventPriority.LOWEST, true, (player, message) -> {
    if (!staffChat.isToggled(player)) return false;
    staffChat.send(player, message);
    return true;   // taken out of public chat
});
...
intercept.close();   // when the feature stops; disabling the plugin also drops it
```

| Method | Contract |
| --- | --- |
| `register(plugin, priority, ignoreCancelled, intercept)` | intercepts chat on the event this server uses |
| `close()` | stops intercepting |

The interception reads the player and the plain text they typed and returns
whether it took the message: `true` cancels it, `false` leaves it alone.

**Why it is not a plain `AsyncChatEvent` listener.** Paper runs the modern chat
event alone only while no plugin listens to the legacy `AsyncPlayerChatEvent`.
As soon as one does — DiscordSRV, WorldGuard, an older chat plugin — every
message goes through the legacy event *first*, with all of its listeners, and
only then reaches `AsyncChatEvent` carrying whatever that round decided. A
cancel on the modern event is therefore a cancel those listeners never see:
DiscordSRV reads the message at `MONITOR` on the legacy event, finds nothing
cancelled, and posts a staff channel to Discord.

So the interception goes where the server's chat really is. With a legacy
listener present it registers there, its cancel is the first thing the others
see, and Paper carries the cancel into the modern event. With none, it registers
on `AsyncChatEvent` and the legacy path stays off — registering a legacy
listener is what turns it on, and chat signatures, Velocity's signed chat and
component formatting are all better off without it.

The choice is made one tick after `register`, once every plugin has registered
its listeners; nobody is online before that tick. The interception runs on the
chat thread: read shared state and hop with `Tasks` before touching the world.

## Source

- Public: `chat/Chats.java`, `chat/ChatRule.java`, `chat/ChatIntercept.java`.
- Internal: `chat/internal/ChatRuntime.java` (the rules and their AND),
  `chat/internal/ChatListener.java` (the chat event and the quit that
  drops a bypass).
