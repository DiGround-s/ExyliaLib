# Cosmetics

What every cosmetic plugin (kill effects, hit effects, arrow trails, shields,
armour trims and skins, chat cosmetics) shares, in `net.exylia.lib.cosmetic`.

| Type | For | Since |
| --- | --- | --- |
| `Cosmetics` / `CosmeticRule` | whether a player's cosmetics are drawn at all (staff on duty, event kits); rules from mode plugins, `Cosmetics.shows(player)` from cosmetic plugins | 1.94.0 |
| `CosmeticPurchases` / `Price` | buying a cosmetic: confirm, charge, grant, refund on failure | 1.239.0 |
| `CosmeticDefault` | what a player who never picked one gets, by rank | 1.468.0 |
| `Unlockables` / `Unlockable` | everything players unlock, from every plugin: list, preview, owns, grant, revoke by `<kind>:<id>` | 1.738.0 |

## Unlockables: one door to every plugin's things (1.738.0)

A store, a battle pass or a crate wants to sell, show and hand out a kill effect, a pet or a trim without depending on
the plugin that owns it. Each plugin registers its kind once; everybody else names things by reference.

```java
// the owner, in onEnable
Unlockables.kind(this, "killeffect")
        .name("Kill effect")
        .entries(() -> registry.all().stream()
                .map(e -> new Unlockable("killeffect", e.id(), e.displayName(), e.icon())).toList())
        .owns((player, id) -> data.owns(player, id))
        .grant((player, id) -> data.unlock(player, id))
        .revoke((player, id) -> data.lock(player, id))
        .preview((viewer, id) -> SpatialPreview.sequence(registry.sequenceOf(id), null))
        .register();

// anyone
Unlockables.find("killeffect:lightning").map(Unlockable::name);
Unlockables.preview(viewer, "pet:ember_fox");      // for a screen <window> or a spatial pedestal
Unlockables.grant(player, "pet:ember_fox");        // on the player's thread
```

- References are `<kind>:<id>`, compared without regard to case; one whose kind is not registered resolves to nothing,
  so a server without that plugin simply does not offer it.
- `entries`, `owns` and `preview` may be asked from any thread and read memory only. `grant` and `revoke` run on the
  player's own thread with the player online here; a caller with an offline player keeps the change for their join.
  Each answers whether anything changed, so granting twice is visible.
- A kind that throws is logged and answers nothing. Kinds are released when their plugin disables; registering an id
  again replaces the earlier kind.

## A choice of currencies (1.629.0)

A price (`price:` of a cosmetic, or a line of `shop.tier-prices`) can be a list: the player pays in
any one of them.

```yaml
shop:
  tier-prices:
    rare:
      - {amount: 1500, currency: dinero}   # counts on this server only, with ownership.scope: server
      - {amount: 250, currency: zenith}    # counts everywhere, in ownership.global-currencies
```

A currency this server has no economy for is left out (`Price.options()`), so one list works on
every server. When the player can pay more than one, `CosmeticPurchases` asks which, each choice
saying whether it unlocks on this server only or the whole network (`purchase.choose`,
`option-local`, `option-shared` in ExyliaLib's messages); with only one they can pay, it is charged.
`%price%` shows every choice, as `1,500 Dinero / 250 Zeniths`. No plugin change is needed.

## Defaults by rank

A server wants new players to have *something*, and VIPs something better,
without each of them opening a menu. A permission per cosmetic cannot say
that: ranks inherit, so a VIP holds the default group's node too and nothing
says which one wins. The plugin keeps an ordered list instead, and the first
line the player qualifies for is theirs:

```yaml
defaults:
  - permission: group.vip
    cosmetic: lightning
  - permission: ''        # everyone else
    cosmetic: blood
```

```java
// Settings record (editable in game: a list of records opens its entries)
@Comment("What a player who never picked one gets. The first line they qualify for wins.")
List<CosmeticDefault> defaults

// Where the plugin decides what to draw
String chosen = data.effect();
if (CosmeticDefault.isNone(chosen)) return null;              // they turned it off
if (chosen != null && usable(player, chosen)) return chosen;   // their own choice wins
return CosmeticDefault.resolve(player, settings().defaults(), registry::exists);
```

The contract every plugin keeps:

- **Read live, never stored.** The default is resolved where the cosmetic is
  drawn. Nothing is written to the player's row, so a rank bought or expired,
  or a line edited in the file, shows on the next draw.
- **The player's own choice always wins.** A choice they can no longer use
  (the rank that granted it ran out) falls back to the default.
- **Unequipping stores `CosmeticDefault.NONE`**, not an empty column. Empty
  means "never chose", which is when the default applies; without the
  sentinel nobody given a default could go without one. A line whose cosmetic
  is `none` gives that group nothing and stops the search.
- **Not an unlock.** A default plays whether or not the player owns it and
  never becomes theirs: not added to unlocks, not shown as owned. Menus show
  it as the active entry with a *Default* marker so the player knows where it
  came from.
- **Unknown ids fall through** to the next line, so removing a cosmetic from
  the catalogue never leaves a rank with nothing.
- Defaults ship **empty**: a server that never sets them behaves exactly as
  before.

A plugin with several slots (armour pieces, chat cosmetic types) keeps one
list per slot, as a record of lists so each one is editable in game.

`resolve` asks `Player#hasPermission`, which Bukkit allows on any thread.
