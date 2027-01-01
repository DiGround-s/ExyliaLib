# ExyliaLib: find it before writing it

Examples: [tasks.md](tasks.md). Contracts: the module doc linked below.
Signatures of one capability: `java tools/catalog/Catalog.java --lib .` writes `build/capabilities/<name>.md`.

## I want to

Task | Start with | Doc
--- | --- | ---
Run later, repeat, async, or on an entity's thread | `Tasks.of` | [task.md](task.md)
Read a config file as a typed record | `Configs.define` | [config.md](config.md)
Let admins edit settings in game | `SettingsPages.of` | [config-menus.md](config-menus.md)
Send a message with placeholders and palette colours | `Text.of` | [text.md](text.md)
Open a menu or a paginated list | `Menus.of` | [menus.md](menus.md)
Open a 2D screen with a cursor | `Screens.of` | [screens.md](screens.md)
Ask a player for a number | `Inputs.of` | [input.md](input.md)
Ask a player for text | `Inputs.of` | [input.md](input.md)
Confirm a destructive action | `Inputs.of` | [input.md](input.md)
Let a player pick one of many, with search | `Inputs.of` | [input.md](input.md)
Let an admin set a spawn, block or area in game | `Wizards.of` | [wizard.md](wizard.md)
Run a click action named in YAML | `Actions.of` | [actions.md](actions.md)
Register a command with tab completion | `ExyliaLamp.of` | [commands.md](commands.md)
Build an item from config | `Items.of` | [items.md](items.md)
Put an ability or command on cooldown | `Cooldowns.forPlugin` | [cooldowns.md](cooldowns.md)
Write a duration or time left as text | `TimeFormats.render` | [util.md](util.md)
Format money or a big number | `Formats.money` | [formats.md](formats.md)
Move a player, with or without warmup | `Teleports.of` | [teleport.md](teleport.md)
Choose where a player respawns | `Respawns.of` | [respawns.md](respawns.md)
Add an on/off player preference | `Settings.register` | [settings.md](settings.md)
Find a player by name, online or not | `ExyliaPlayers.then` | [players.md](players.md)
Send a request the other player accepts or declines | `Requests.of` | [requests.md](requests.md)
Offer a cosmetic players buy or unlock | `Unlockables.kind` | [cosmetics.md](cosmetics.md)
Confirm, charge and grant a purchase | `CosmeticPurchases.confirmAndPurchase` | [cosmetics.md](cosmetics.md)
Store player data in the database | `Databases.of` | [database.md](database.md)
Share data between some servers only | `NetworkGroups.scope` | [network.md](network.md)
Send a message between servers | `Channels.of` | [redis.md](redis.md)
Show a top or ranking | `Leaderboards.of` | [leaderboards.md](leaderboards.md)
Charge or pay a player | `Economy.has` | [economy.md](economy.md)
Give rewards or items even with a full inventory | `Rewards.of` | [rewards.md](rewards.md)
Save and restore a player's inventory and state | `Snapshots.of` | [snapshots.md](snapshots.md)
Take a player into an arena and give them back | `Stays.of` | [stays.md](stays.md)
Block something while a player is in combat | `Combat.isTagged` | [combat.md](combat.md)
Protect or add rules to an area | `Regions.of` | [regions.md](regions.md)
Show a sidebar scoreboard | `Scoreboards.show` | [scoreboard.md](scoreboard.md)
Show a hologram | `Holograms.show` | [hologram.md](hologram.md)
Show a title, boss bar or sound | `Effects.of` | [effects.md](effects.md)
Add a line to the action bar | `ActionBars.register` | [actionbars.md](actionbars.md)
Send a Discord webhook | `Webhooks.of` | [discord.md](discord.md)
Count an action for Rewards or Journey goals | `Objectives.fire` | [objectives.md](objectives.md)

## Every capability: main entry points (+n)

- [ability](ability.md): Abilities ContextKey AreaBreaks +1
- [action](actions.md): Actions ActionContext ActionArguments +2
- [actionbar](actionbars.md): ActionBars
- [addon](addons.md): Addons
- [analytics](analytics.md): Analytics
- [block](blocks.md): Blocks PlacedBlocks BlockFills +3
- [camera](cameras.md): Cameras WorldShot CameraShot +2
- [chat](chat.md): Chats ChatIntercept
- [clan](clan.md): Clans
- [client](client.md): Clients
- [clientmob](clientmobs.md): ClientMobs
- [command](commands.md): ExyliaLamp CommandLine Commands +4
- [config](config.md): Configs Languages ConfigEdits +5
- [cosmetic](cosmetics.md): CosmeticPurchases CosmeticScopes Cosmetics +1
- [creative](creative.md): BuildVotes CreativeGuard EditLimits +1
- [database](database.md): Databases PluginDatabase Wipes +6
- [debug](debug.md): Debug
- [dialogue](dialogues.md): Dialogues
- [discord](discord.md): Webhooks
- [display](displays.md): DisplayModel DisplayMotion Displays +6
- [downed](downed.md): Downed
- [dues](dues.md): Dues
- [economy](economy.md): Economy EconomyResponse StoredCurrency +4
- [effect](effects.md): Effects Ticks
- [elimination](eliminations.md): Eliminations
- [escrow](escrow.md): Escrow
- [format](formats.md): Numbers Formats Amounts +1
- [guide](guide.md): GuidePlaces Guides Route
- [hologram](hologram.md): Holograms
- [hook](hooks.md): PermissionGroups PetHooks SkillHooks
- [hotbar](hotbars.md): Hotbars
- [hud](hud.md): Huds HudTiming
- [imports](imports.md): ImportPlan Imports
- [input](input.md): Inputs FormKey InputResult +3
- [interaction](interactions.md): Interactions Interaction
- [item](items.md): Items Containers ItemTexts
- [kitroom](kitroom.md): KitRooms
- [kits](kits.md): Kits
- [leaderboard](leaderboards.md): LeaderboardSource LeaderboardView Leaderboards
- [ledger](ledger.md): Ledger
- [log](logs.md): Logs
- [map](maps.md): MapLayers
- [mappack](map-packs.md): MapPacks
- [metrics](metrics.md): Metrics
- [model](models.md): Models ModelState ShapeCheck +1
- [modes](modes.md): Modes Mode
- [modifier](modifiers.md): Modifiers
- [module](modules.md): PluginModules
- [movement](movement.md): DoubleJump JumpPads
- [nametag](nametags.md): Nametags
- [network](network.md): NetworkGroups Network Instances +2
- [node](nodes.md): ClientNodes
- [notice](notices.md): Notices
- [npc](npcs.md): Npcs NpcModel NpcSkin +5
- [objectives](objectives.md): Objectives
- [overlay](overlays.md): Overlays OverlaySlots
- [pack](pack.md): ResourcePacks
- [packet](packets.md): Packets HeldMaps PrivateAreas +7
- [pads](pads.md): StepPads
- [party](parties.md): Parties
- [placeholder](placeholders.md): Placeholders
- [platform](server-versions.md): Attributes ArmorChanges Constants +5
- [player](players.md): ExyliaPlayers Accounts
- [playtime](playtime.md): Playtime
- [plot](plots.md): PlotWorld Plots
- [price](prices.md): Prices SellTargets
- [progression](progression.md): Prestige Pacing Waits
- [proxy](proxy.md): Proxy
- [queue](queues.md): Queues
- [ragdoll](ragdolls.md): RagdollAnimation RagdollAnimations RagdollModel +3
- [ranks](ranks.md): Ladder
- [redis](redis.md): Channels Redis RedisKeys
- [region](regions.md): Regions PolicySet CommonRegionPolicies +4
- [reload](reload.md): Reloads
- [replay](replays.md): Replays ReplayViewer
- [request](requests.md): Requests
- [respawn](respawns.md): Respawns
- [schedule](schedules.md): Schedules ScheduleCodec
- [schematic](schematics.md): Schematics PasteOptions Shells
- [scoreboard](scoreboard.md): Scoreboards
- [screen](screens.md): Screens ScreenSet ScreenMarkup +9
- [season](seasons.md): Seasons
- [session](stays.md): Stays Sessions DeathDrops +3
- [settings](settings.md): Broadcasts Setting Settings
- [setup](setup.md): SetupChoices
- [shop](restocks.md): Restocks Rotation
- [skull](skulls.md): Skulls
- [spatial](spatial.md): SpatialInput CrateScene CrateScreen +3
- [spectate](spectators.md): Spectators
- [spot](spots.md): ClickSpots
- [stage](stage.md): StageLook StageFx Chairs +1
- [stockpile](stockpiles.md): RepositoryStockpileStore StockpileRow Stockpiles +1
- [tablist](tablist.md): TabLists
- [task](task.md): Tasks
- [terrain](terrain.md): BiomeSurvey
- [text](text.md): Prefixes Text Values +11
- [toast](toasts.md): Toasts
- [tracker](trackers.md): Trackers
- [trade](trades.md): Trades
- [tuner](tuner.md): Tuner TunerAxis
- [ui](menus.md): Menus MenuStyles ClickBindings +5
- [util](util.md): TimeFormats Cooldowns PermissionNumbers Effects Expressions ItemCooldowns NetworkCooldowns PlayerStates BuildZones CooldownScope Multipliers Elo EnderPearls FairRoll Weighted CommandLabels PvpZones QrCodes CarriedItems Condition DecayingCounter EffectSnapshot Fortune Totp
- [util.arena](arenas.md): ArenaPool
- [util.combat](combat.md): Combat Culprits
- [util.command](editors.md): NamedCommands
- [util.crate](crates.md): Crates
- [util.editor](editors.md): Editors EditorForm Loadout +3
- [util.head](heads.md): Heads
- [util.loot](loot.md): Loot LootEntry LootCodec
- [util.mob](mobs.md): Mobs MobCodec MobRoutes +1
- [util.preview](previews.md): Previews
- [util.reward](rewards.md): Rewards RewardEntry RewardCodec
- [util.sequence](sequences.md): Sequences SequenceTarget Sequence +3
- [util.showcase](showcases.md): Showcases
- [util.snapshot](snapshots.md): Snapshots SnapshotCodec
- [util.teleport](teleport.md): Teleports
- [util.upgrade](util.md): Upgrades
- [util.wizard](wizard.md): Wizards WizardKey WizardValues +1
- [util.world](world.md): Worlds Chunks TemporaryWorld +4
- [util.worldguard](worldguard.md): WorldGuardRegions WorldGuardFlags
- [web](web-editor.md): WebEditor
