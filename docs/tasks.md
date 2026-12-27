# I want to...

Generated from `src/test/java/examples/TaskExamples.java`, which compiles with the tests.

## Run later, repeat, async, or on an entity's thread

```java
TaskScheduler tasks = Tasks.of(plugin);
tasks.runAtEntity(player, () -> player.setHealth(20));
tasks.runLater(20L, () -> plugin.getLogger().info("one second later"));
tasks.runAsync(() -> plugin.getLogger().info("off the server thread"));
```

Contract: [task.md](task.md)

## Read a config file as a typed record

```java
record Arena(int maxPlayers, String title) {
    Arena() { this(16, "Arena"); }
}
ConfigFile<Arena> arena = Configs.define(plugin, "arena", Arena.class).load();
int max = arena.get().maxPlayers();
```

Contract: [config.md](config.md)

## Let admins edit settings in game

```java
SettingsPages.of(plugin, file, menus, "admin/settings").page("limits", "max-players").openHub(admin);
```

Contract: [config-menus.md](config-menus.md)

## Send a message with placeholders and palette colours

```java
Text.of("{error}Ready in {highlight}%seconds%s").with("seconds", left).send(player);
```

Contract: [text.md](text.md)

## Open a menu or a paginated list

```java
Menus.of(plugin).open(player, "warps", Map.of(), () -> warps.stream()
        .map(warp -> UiEntry.of(warp).with("warp_name", warp).build())
        .toList());
```

Contract: [menus.md](menus.md)

## Open a 2D screen with a cursor

```java
Screens.of(plugin).open(player, Screen.of(session -> Node.column(Node.text("{letters}Practice")).padding(16)));
```

Contract: [screens.md](screens.md)

## Ask a player for a number

```java
PluginInputs inputs = Inputs.of(plugin);
inputs.answered(player, inputs.integer(player, "Slots").range(1L, 54L).open(),
        value -> chosen.accept(value.intValue()), () -> {});
```

Contract: [input.md](input.md)

## Ask a player for text

```java
PluginInputs inputs = Inputs.of(plugin);
inputs.answered(player, inputs.text(player, "Name").open(), named, back);
```

Contract: [input.md](input.md)

## Confirm a destructive action

```java
PluginInputs inputs = Inputs.of(plugin);
inputs.answered(player, inputs.confirm(player, "Delete this arena?").dangerous().open(),
        yes -> { if (yes) delete.run(); else back.run(); }, back);
```

Contract: [input.md](input.md)

## Let a player pick one of many, with search

```java
Inputs.of(plugin).search(player, "Warp", warps).open(warp -> player.performCommand("warp " + warp));
```

Contract: [input.md](input.md)

## Let an admin set a spawn, block or area in game

```java
Wizards.of(plugin).setup(admin, back).spawn("arena spawn", save);
```

Contract: [wizard.md](wizard.md)

## Run a click action named in YAML

```java
Actions.of(plugin).registerSync("open_kits", (context, args) -> ActionResult.success());
```

Contract: [actions.md](actions.md)

## Register a command with tab completion

```java
Lamp<BukkitCommandActor> lamp = ExyliaLamp.of(plugin)
        .ids("species", () -> species)
        .build();
```

Contract: [commands.md](commands.md)

## Build an item from config

```java
PluginItems items = Items.of(plugin);
ItemStack icon = items.render(items.parse(section), viewer);
```

Contract: [items.md](items.md)

## Put an ability or command on cooldown

```java
PluginCooldowns cooldowns = Cooldowns.forPlugin(plugin);
if (!cooldowns.tryStart(player, "dash", Duration.ofSeconds(8))) {
    Text.of("{error}Ready in {highlight}%left%")
            .with("left", cooldowns.remainingFormatted(player, "dash", TimeFormats.Style.PRECISE))
            .send(player);
}
```

Contract: [cooldowns.md](cooldowns.md)

## Write a duration or time left as text

```java
String text = TimeFormats.render(left, TimeFormats.Style.FULL);
```

Contract: [util.md](util.md)

## Format money or a big number

```java
String cost = Formats.money(price);
String mined = Numbers.compact(blocks);
```

Contract: [formats.md](formats.md)

## Move a player, with or without warmup

```java
Teleports.of(plugin).to(player, spawn).warmup(0).start();
```

Contract: [teleport.md](teleport.md)

## Choose where a player respawns

```java
Respawns.of(plugin).location(EventPriority.NORMAL, context -> lobby);
```

Contract: [respawns.md](respawns.md)

## Add an on/off player preference

```java
Settings.register(plugin, Setting.toggle("trade-requests", true)
        .icon("EMERALD").name("Trade requests").description("Whether players can ask you to trade.")
        .build());
boolean accepts = Settings.enabled(player, plugin, "trade-requests");
```

Contract: [settings.md](settings.md)

## Find a player by name, online or not

```java
ExyliaPlayers.then(sender, name, found -> sender.sendMessage(found.id().toString()));
String shown = ExyliaPlayers.nameOr(stored, "?");
```

Contract: [players.md](players.md)

## Send a request the other player accepts or declines

```java
Requests<String> duels = Requests.of(plugin, "/duel", Duration.ofSeconds(60), messages);
duels.send(from, to, "nodebuff");
duels.accept(to, from.getName()).ifPresent(request -> {});
```

Contract: [requests.md](requests.md)

## Offer a cosmetic players buy or unlock

```java
Unlockables.kind(plugin, "trail");
```

Contract: [cosmetics.md](cosmetics.md)

## Confirm, charge and grant a purchase

```java
CosmeticPurchases.confirmAndPurchase(plugin, player, "flame", "Flame trail", price, owned, grant);
```

Contract: [cosmetics.md](cosmetics.md)

## Store player data in the database

```java
@Table(value = "example_stats", data = DataKind.PROGRESS)
record Stats(@Id @Owner UUID player, long kills) {
}
Repository<Stats> stats = Databases.of(plugin).repository(Stats.class);
```

Contract: [database.md](database.md)

## Share data between some servers only

```java
String scope = NetworkGroups.scope(plugin, "default");
```

Contract: [network.md](network.md)

## Send a message between servers

```java
Channel channel = Channels.of(plugin).channel("events");
channel.subscribe(message -> plugin.getLogger().info(message.payload()));
channel.publish("started");
```

Contract: [redis.md](redis.md)

## Show a top or ranking

```java
Leaderboards.of(plugin);
```

Contract: [leaderboards.md](leaderboards.md)

## Charge or pay a player

```java
if (Economy.has(player.getUniqueId(), price)) {
    Economy.charge(player.getUniqueId(), price);
}
```

Contract: [economy.md](economy.md)

## Give rewards or items even with a full inventory

```java
PluginRewards rewards = Rewards.of(plugin)
        .overflow(OverflowPolicy.QUEUE)
        .pending(PendingRewards.database(plugin))
        .claimOnJoin();
rewards.deliver(player.getUniqueId(), item);
```

Contract: [rewards.md](rewards.md)

## Save and restore a player's inventory and state

```java
PluginSnapshots snapshots = Snapshots.of(plugin);
snapshots.saveAndClear(player, "ffa");
snapshots.restore(player, "ffa", goHome);
```

Contract: [snapshots.md](snapshots.md)

## Take a player into an arena and give them back

```java
PluginStays stays = Stays.of(plugin);
stays.enter(player, "duel", () -> true).ifPresent(stay -> stay.ready().thenRun(() -> {}));
stays.leave(player);
```

Contract: [stays.md](stays.md)

## Block something while a player is in combat

```java
if (Combat.isTagged(player)) {
    Text.of("{error}You cannot do that in combat.").send(player);
}
```

Contract: [combat.md](combat.md)

## Protect or add rules to an area

```java
Regions.of(plugin);
```

Contract: [regions.md](regions.md)

## Show a sidebar scoreboard

```java
Scoreboards.show(plugin, player, config);
```

Contract: [scoreboard.md](scoreboard.md)

## Show a hologram

```java
Holograms.show(plugin, "info", location, config);
```

Contract: [hologram.md](hologram.md)

## Show a title, boss bar or sound

```java
Effects.of(plugin).play(effect, player);
```

Contract: [effects.md](effects.md)

## Add a line to the action bar

```java
ActionBars.register(plugin, "status", 100, player -> Text.component("{info}Ready"));
```

Contract: [actionbars.md](actionbars.md)

## Send a Discord webhook

```java
Webhooks.of(plugin).send(target, template);
```

Contract: [discord.md](discord.md)

## Count an action for Rewards or Journey goals

```java
Objectives.fire(player, "arena_win", "duel", 1);
```

Contract: [objectives.md](objectives.md)
