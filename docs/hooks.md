# Hooks

Turning other plugins' mechanics off for a player while they play something an
Exylia plugin owns. Each hook works without a compile-time dependency: a server
that does not run the hooked plugin pays nothing, and every call is a no-op.

## Skills

*Since 1.409.0.* Entry point: `net.exylia.lib.hook.skill.SkillHooks`.

An event, a duel or an arena is only fair if a level-80 skill player hits like
everybody else. Suspend the player on the way in and resume them on the way out:

```java
SkillHooks.suspend(plugin, player);   // false when this plugin already had them suspended
SkillHooks.resume(plugin, player);
SkillHooks.isSuspended(player.getUniqueId());
SkillHooks.plugins();                 // ["AuraSkills", "MythicLib"]: what a suspension holds back on this server
```

While a player is suspended:

| Plugin | Held back |
| --- | --- |
| AuraSkills | skill experience (`XpGainEvent`), mana abilities (`ManaAbilityActivateEvent`), the stat and ability modifiers on their hits and on hits they take (`DamageEvent`), and the attribute modifiers its stats add (max health, luck, speed...; since 1.705.0) |
| mcMMO | experience (`McMMOPlayerXpGainEvent`), super abilities (`McMMOPlayerAbilityActivateEvent`), and the passives mcMMO announces through `SubSkillEvent` (dodge, roll, critical strikes, disarm…) |
| MMOCore *(1.705.0)* | experience (`PlayerExperienceGainEvent`) and casting mode (`PlayerEnterCastingModeEvent`, so the hotbar stays the kit's) |
| MythicLib *(1.705.0)*: MMOCore, MMOItems and every plugin on it | every skill cast, active or passive (`PlayerCastSkillEvent`); dodge, parry and block; and **every stat**: class stats, attribute points and gear (max health, damage, defense, critical strikes, speed...) read their base value |
| EcoSkills *(1.705.0)* | experience (`PlayerSkillXPGainEvent`) and every stat (health, defense, strength, crit chance, speed...), through a stat modifier multiplying it by zero |
| Fabled *(1.705.0)* | experience (`PlayerExperienceGainEvent`), skill casts (`PlayerCastSkillEvent`), and the class health it writes as the max health base value |

### Behavior

- **Nothing saved is touched.** Events are cancelled or trimmed as they fire,
  at `HIGHEST`. Stats are held in each plugin's own model, in memory: a
  MythicLib or attribute modifier is swapped for a twin worth nothing under the
  same id or key, EcoSkills gets a zero multiplier, Fabled's health base goes to
  the vanilla default. Levels, points and experience stay as they were.
- **Handed back as they are now.** On resume each twin still in place gets the
  real modifier back; one its plugin removed or replaced while the player was
  held (gear changed, class changed, a buff ran out) is left the way the plugin
  left it. Fabled recomputes its own health. Stats a plugin adds while the
  player is held are caught within half a second.
- **Quit while held:** the stats are handed back at `LOWEST`, before any plugin
  saves them. A crash mid-event leaves at most a zero attribute twin in the
  player file, which AuraSkills replaces on join.
- **Not held back:** EcoSkills' skill effects (libreforge offers no per-player
  switch; keep the event world in EcoSkills' `disabled-in-worlds` if they
  matter), Fabled attribute bonuses to damage, and a base max health another
  plugin wrote (a kit's): only the value Fabled itself sets is taken as Fabled's.
- **Per owner.** A player suspended by two plugins stays suspended until both
  resume them. Resuming a player nobody suspended does nothing.
- **Memory only.** The player's quit and the owner plugin's disable drop the
  suspension; there is nothing to recover on join.
- **Cost.** While nobody is suspended a skill event costs an empty-map check.
  A held player is checked twice a second on their own thread, and only on a
  server with a stat-holding plugin.
- **A changed API is logged once** at startup (`Skill hooks: <plugin> is not
  held back…` or `… stats are not held back…`) and that part is left out; the
  rest keep working.
- **Threads:** any for the calls. Events are answered on whatever thread fires
  them; stats are held and handed back on the player's thread (Folia-safe).
- **Reload:** not applicable, the module keeps nothing derived from the palette.

### Vanilla attributes (since 1.712.0)

```java
SkillHooks.suspend(plugin, player, true);   // also every attribute as a vanilla player's
```

Some plugins give stats without being a skill plugin (extra hearts, speed,
scale, rank perks, custom items). With `true` the player's every attribute is
also kept at what a vanilla player would have: the player's default base
values, plus only

- the game's own modifiers (`minecraft:` keys: equipment, sprinting, effects,
  enchantments; a `minecraft:<uuid>` key is a plugin's old UUID modifier and is
  not vanilla),
- the modifiers written on the items the player wears now (the kit),
- the modifiers of the plugins holding the player (the namespace is the
  plugin's name in lower case) and of `exylialib`.

How it holds:

- **Nothing another plugin wrote is touched.** One transient multiplier per
  attribute (`exylialib:vanilla_attributes`) scales the value the player has
  now to the vanilla one. Other plugins keep adding, replacing and removing
  their modifiers and base values; the multiplier follows them twice a second
  on the player's thread.
- **Nothing to restore.** Transient modifiers are never saved: a quit, a crash
  or the resume (which removes the multiplier) leaves the player exactly as
  their plugins keep them, including whatever changed while they were held.
- **Health:** a lower max health trims the current health as the game always
  does; it is not raised back on resume.
- **Not held back:** stats a plugin applies without attributes (damage it adds
  in its own damage listener; the skill hooks above cover the skill plugins),
  and an attribute whose value is exactly 0 now while vanilla is not (nothing
  can scale it).
- Asked by one owner, kept until that owner resumes the player, even if
  another owner (without it) still holds them.

A plugin that keeps players through [Stays](stays.md) gets this for every
stay with `Stays.of(plugin).holdSkillsBack()` (since 1.411.0), without calling
`suspend` and `resume` itself.

Code: `hook/skill/SkillHooks` (API), `hook/skill/internal/SkillHookRuntime`
(suspensions and the listened events), `StatHolds` (stat holds per player),
`VanillaAttributes` (the vanilla attributes multiplier) and
one class per stat model (`MythicStats`, `EcoSkillsStats`, `AttributeStats`,
`FabledHealth`). Adding a skill plugin's events is one line in
`SkillHookRuntime.SOURCES`; adding its stats is one case in `StatHolds.hook`.

## Pets

*Since 1.604.0.* Entry point: `net.exylia.lib.hook.pet.PetHooks`.

A vanished staff member whose pet keeps following them is not vanished. Put
the pets away while the player must not be seen, and call them back after:

```java
PetHooks.hide(plugin, player);    // false when this plugin already hid them
PetHooks.show(plugin, player);
PetHooks.isHidden(player.getUniqueId());
PetHooks.plugins();               // ["MCPets", "MyPet"]: what a hold puts away on this server
```

| Plugin | Put away | Called back |
| --- | --- | --- |
| MCPets | every active pet, despawned as a teleport (still the pet the player has out) | `spawn` at the player |
| MyPet | the active pet, removed as one the player wants back | `createEntity` |

### Behavior

- **Held back while hidden.** A pet the player or the pet plugin calls while
  they are hidden (a menu, a respawn timer, the respawn on join) is cancelled
  and comes back with the rest on `show`.
- **Per owner.** Pets come back once every plugin hiding the player showed them.
- **Memory only.** On quit the hold is dropped and the pet plugin saves what
  the player had out as usual, so a relog brings the pets back unless the
  player is hidden again. The owner's disable drops its holds without
  calling pets back.
- **A changed API is logged once** at startup (`Pet hooks: <plugin> pets are
  not put away…`) and that plugin is left out.
- **Threads:** the player's thread; MCPets and MyPet are not Folia plugins.

Code: `hook/pet/PetHooks` (API), `hook/pet/internal/PetHookRuntime` (holds and
one `Source` per pet plugin). Adding a pet plugin is one entry in `SOURCES`.

## Permission groups

*Since 1.469.0.* Entry point: `net.exylia.lib.hook.group.PermissionGroups`.

Rules written by rank ("staff never play events", "VIP arenas") need to know
which groups a player is in, and a menu that offers those ranks needs the list:

```java
PermissionGroups.isIn(player, "staff");          // inherited groups count
PermissionGroups.isInAny(player, blockedRanks);
PermissionGroups.of(player);                     // ["default", "vip"]
PermissionGroups.all();                          // every group, for a picker
PermissionGroups.canList();                      // false: offer typing a name instead
```

### Behavior

- **Vault first.** With Vault and a permission plugin that has groups
  (LuckPerms, PermissionsEx, GroupManager...), every answer comes from Vault's
  permission service, reached by reflection: no compile dependency, and a
  server without Vault loads the class fine.
- **Without Vault** membership falls back to the `group.<name>` node LuckPerms
  and most permission plugins grant, counted only when it is explicitly set.
  An operator, who holds every unset node, is never taken as a member of every
  group. `all()` is empty there, so a picker falls back to a typed name.
- Names are lower-cased; comparisons are case-insensitive.
- **Threads:** whatever the permission plugin allows (LuckPerms: any).
- **Reload:** nothing is cached but the reflected method handles; the service
  is asked for on every call, so a permission plugin swapped at runtime is seen.

Code: `hook/group/PermissionGroups`.
