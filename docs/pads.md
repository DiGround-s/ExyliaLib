# Step-on pads

`net.exylia.lib.pads.StepPads` (1.688.0+) keeps one viewer's buy pads in step with what is on sale: the pads of a
tycoon or ranch game, each next to what it buys, a label over it ("Iron dropper · 1.2K · Ready in 12s") and a step
on it to buy. The plugin says what is on sale and how a pad looks; the library decides what to draw again.

```java
StepPads<Entry> pads = new StepPads<>();                 // one per viewer, used on the viewer's thread

// A few times a second:
List<StepPads.Offer<Entry>> offers = forSale.stream().map(e -> new StepPads.Offer<>(
        e, place(e.pad()), 1.5, canPay(e), flat ? null : canPay(e))).toList();
pads.show(offers, offer -> draw(viewer, offer), ready -> chime(viewer, ready));
pads.labels(entry -> label(viewer, entry));               // the "Ready in" line ticks in place

// On move, and on a click of a pad's block:
Entry stood = pads.at(player.getLocation());
Entry clicked = pads.clicked(node);
```

| Call | Contract |
| --- | --- |
| `Offer(key, at, half, ready, look)` | `at` is the block a player stands in; `half` how far from its middle still counts (X and Z); `look` is what the drawing depends on besides the key, `null` when it never changes |
| `show(offers, drawer, becameReady)` | one offer per block (the first wins); a pad with the same key and look stays on screen, the rest are drawn by `drawer`, pads no longer offered are removed; `becameReady` is told once per offer that was not ready at the last `show` and is now |
| `Drawn(node, label, parts)` | what a drawer returns: a clickable block, the label (changed in place by `labels`), every other display |
| `labels(key -> text)` | writes every label again without redrawing it |
| `at(feet)` / `clicked(node)` | the key of the pad stood on or clicked, or `null` |
| `keys()`, `isEmpty()`, `clear()` | what is on screen, in order; `clear` removes everything (hide, quit, world change) |
| `StepPads.onePerSpot(offers)` | the same filter `show` applies, for code that indexes the offers itself |

Prices read as time come from [progression](progression.md) (`Waits.seconds`, `Waits.text`). The ready burst is
`DisplayBursts.ready` ([vfx](vfx.md#display-bursts)).

Reference: ExyliaTycoon `base/Factory` (`pads`, `step`).
