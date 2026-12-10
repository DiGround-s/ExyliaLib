package net.exylia.lib.kits;

import net.exylia.lib.database.Databases;
import net.exylia.lib.database.Repository;
import net.exylia.lib.database.wipe.Wipes;
import net.exylia.lib.kits.internal.KitDelivery;
import net.exylia.lib.kits.internal.KitLayout;
import net.exylia.lib.kits.internal.KitReader;
import net.exylia.lib.kits.internal.LayoutRow;
import net.exylia.lib.task.Tasks;
import net.exylia.lib.text.Lore;
import net.exylia.lib.text.Phrases;
import net.exylia.lib.text.Text;
import net.exylia.lib.util.CooldownScope;
import net.exylia.lib.util.Cooldowns;
import net.exylia.lib.util.Effects;
import net.exylia.lib.util.PluginCooldowns;
import net.exylia.lib.util.TimeFormats;
import net.exylia.lib.util.editor.Editors;
import net.exylia.lib.util.editor.internal.Icons;
import net.exylia.lib.util.reward.Rewards;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A plugin's kits: claiming them on a cooldown, previewing them, and each
 * player's own layout of them.
 *
 * <pre>{@code
 * Kits kits = Kits.of(plugin);
 * Map<String, Kit> all = kits.read(config.getConfigurationSection("kits"));
 *
 * kits.claim(player, kit).thenAccept(status -> { ... });   // AVAILABLE: it was handed over
 * kits.preview(player, kit, () -> KitMenu.open(player));
 * kits.editLayout(player, kit, () -> KitMenu.open(player));
 * }</pre>
 *
 * <p>The plugin keeps its kits wherever it likes (YAML through {@link #read},
 * its own table, code) and hands a {@link Kit} to each call. What this module
 * keeps is per player: the cooldown ({@link Cooldowns}, under {@code kit:<id>})
 * and the layout (table {@code exylia_kit_layouts} in the plugin's database,
 * {@code DataKind.ACCOUNT}).
 *
 * <p>What does not fit goes through {@link Rewards#of(Plugin)}, so it follows
 * the plugin's overflow policy: configure it with {@code OverflowPolicy.QUEUE}
 * and a pending store for it to wait instead of dropping.
 *
 * @since 1.768.0
 */
public final class Kits {

    private static final Map<String, Kits> OPEN = new ConcurrentHashMap<>();
    /** A one-time kit is a cooldown that outlives the server. */
    private static final Duration ONE_TIME = Duration.ofDays(36_500);

    private final Plugin plugin;
    private final PluginCooldowns cooldowns;
    private final NamespacedKey sourceKey = new NamespacedKey("exylialib", "kit_position");
    private final Map<UUID, CompletableFuture<Map<String, KitLayout>>> layouts = new ConcurrentHashMap<>();
    private volatile @Nullable Repository<LayoutRow> rows;

    private Kits(Plugin plugin) {
        this.plugin = plugin;
        this.cooldowns = Cooldowns.forPlugin(plugin);
    }

    /**
     * The plugin's kits, the same instance every time. Released with the plugin.
     *
     * @param plugin the owning plugin
     * @return its kits
     */
    public static @NotNull Kits of(@NotNull Plugin plugin) {
        OPEN.computeIfPresent(plugin.getName(), (name, open) -> open.plugin == plugin ? open : null);
        Kits[] created = {null};
        Kits kits = OPEN.computeIfAbsent(plugin.getName(), name -> created[0] = new Kits(plugin));
        if (created[0] != null) {
            Wipes.of(plugin).onPlayerReset(kits.layouts::remove);
            try {
                Bukkit.getPluginManager().registerEvents(new Listener() {
                    @EventHandler
                    public void onQuit(PlayerQuitEvent event) {
                        kits.layouts.remove(event.getPlayer().getUniqueId());
                    }
                }, plugin);
            } catch (RuntimeException noServer) {
                // No server behind this call: a test.
            }
        }
        return kits;
    }

    /** Forgets a disabled plugin's kits. Called by the library. */
    public static void release(@NotNull Plugin plugin) {
        OPEN.computeIfPresent(plugin.getName(), (name, open) -> open.plugin == plugin ? null : open);
    }

    /** Forgets every plugin's kits. Called by the library on shutdown. */
    public static void releaseAll() {
        OPEN.clear();
    }

    // ------------------------------------------------------------------
    // Definitions
    // ------------------------------------------------------------------

    /**
     * Reads every kit under a section, one per key, in file order.
     *
     * <p>The format is in {@code docs/kits.md}: {@code name}, {@code icon},
     * {@code permission}, {@code cooldown}, {@code one-time},
     * {@code equip-armor}, {@code effects} and {@code items} by slot name.
     *
     * @param section the section holding the kits; {@code null} reads none
     * @return the kits by id
     */
    public @NotNull Map<String, Kit> read(@Nullable ConfigurationSection section) {
        Map<String, Kit> kits = new LinkedHashMap<>();
        if (section == null) return kits;
        for (String id : section.getKeys(false)) {
            ConfigurationSection kit = section.getConfigurationSection(id);
            if (kit != null) kits.put(id, read(id, kit));
        }
        return kits;
    }

    /**
     * Reads one kit.
     *
     * @param id      its id
     * @param section its section
     * @return the kit
     */
    public @NotNull Kit read(@NotNull String id, @NotNull ConfigurationSection section) {
        return KitReader.read(plugin, id, section);
    }

    // ------------------------------------------------------------------
    // Claiming
    // ------------------------------------------------------------------

    /**
     * Whether a player could claim a kit now. Reads memory only, so a list of
     * kits can ask it per row.
     *
     * @param player who
     * @param kit    which kit
     * @return {@code AVAILABLE}, or why not
     */
    public @NotNull KitStatus status(@NotNull Player player, @NotNull Kit kit) {
        if (!kit.permission().isEmpty() && !player.hasPermission(kit.permission())) return KitStatus.NO_PERMISSION;
        if (cooldowns.isActive(CooldownScope.player(player.getUniqueId()), key(kit))) {
            return kit.oneTime() ? KitStatus.USED : KitStatus.COOLDOWN;
        }
        return KitStatus.AVAILABLE;
    }

    /**
     * How long until a player may claim a kit again.
     *
     * @param player who
     * @param kit    which kit
     * @return what is left; zero when free
     */
    public @NotNull Duration remaining(@NotNull UUID player, @NotNull Kit kit) {
        return Duration.ofMillis(cooldowns.remaining(CooldownScope.player(player), key(kit)));
    }

    /**
     * Ends a player's cooldown on a kit, or lets them have a one-time kit again.
     *
     * @param player who
     * @param kit    which kit
     */
    public void resetCooldown(@NotNull UUID player, @NotNull Kit kit) {
        cooldowns.clear(CooldownScope.player(player), key(kit));
    }

    /**
     * Claims a kit: checks the permission and the cooldown, starts the
     * cooldown and hands it over in the player's layout. Sends nothing; the
     * status says what to tell them.
     *
     * <p>Any thread. Two claims at once cannot both pass: the cooldown is
     * started before anything is handed over, and given back if the player
     * leaves first.
     *
     * @param player who
     * @param kit    which kit
     * @return completes with {@code AVAILABLE} once it was handed over, or why not
     */
    public @NotNull CompletableFuture<KitStatus> claim(@NotNull Player player, @NotNull Kit kit) {
        KitStatus status = status(player, kit);
        if (status != KitStatus.AVAILABLE) return CompletableFuture.completedFuture(status);
        CooldownScope scope = CooldownScope.player(player.getUniqueId());
        Duration hold = kit.oneTime() ? ONE_TIME : kit.cooldown();
        if (!hold.isZero() && !cooldowns.tryStart(scope, key(kit), hold)) {
            return CompletableFuture.completedFuture(kit.oneTime() ? KitStatus.USED : KitStatus.COOLDOWN);
        }
        return give(player, kit).thenApply(queued -> {
            if (queued >= 0) return KitStatus.AVAILABLE;
            if (!hold.isZero()) cooldowns.clear(scope, key(kit));
            return KitStatus.GONE;
        });
    }

    /**
     * Hands a kit over without any check and without starting its cooldown:
     * an admin giving it, a respawn kit, a first-join kit.
     *
     * <p>The player's saved layout decides where each stack goes; whatever
     * does not fit goes to the plugin's reward queue; the kit's effects are
     * applied. Any thread.
     *
     * @param player who
     * @param kit    which kit
     * @return completes with how many stacks did not fit, or {@code -1} when
     *         the player left before it reached them
     */
    public @NotNull CompletableFuture<Integer> give(@NotNull Player player, @NotNull Kit kit) {
        CompletableFuture<Integer> done = new CompletableFuture<>();
        layouts(player.getUniqueId()).thenAccept(saved -> Tasks.of(plugin).runAtEntity(player, () -> {
            List<ItemStack> overflow = KitDelivery.deliver(player.getInventory(), arranged(saved, kit, kit.items()),
                    kit.equipArmor(), true);
            for (ItemStack left : overflow) Rewards.of(plugin).deliver(player.getUniqueId(), left);
            if (!kit.effects().isEmpty()) Effects.apply(player, kit.effects().toArray(new Effects.ParsedEffect[0]));
            done.complete(overflow.size());
        }, () -> done.complete(-1)));
        return done;
    }

    /**
     * Whether all of a kit fits a player's inventory now, in their layout once
     * it is read. Call it on the player's thread.
     *
     * @param player who
     * @param kit    which kit
     * @return whether nothing would be left over
     */
    public boolean fits(@NotNull Player player, @NotNull Kit kit) {
        CompletableFuture<Map<String, KitLayout>> read = layouts.get(player.getUniqueId());
        Map<String, KitLayout> saved = read != null && read.isDone() ? read.getNow(Map.of()) : Map.of();
        return KitDelivery.deliver(player.getInventory(), arranged(saved, kit, kit.items()),
                kit.equipArmor(), false).isEmpty();
    }

    // ------------------------------------------------------------------
    // Screens
    // ------------------------------------------------------------------

    /**
     * Shows a kit laid out the way this player receives it. Nothing can be
     * taken. Any thread.
     *
     * @param viewer who looks
     * @param kit    which kit
     * @param back   what the back button opens; {@code null} only closes
     */
    public void preview(@NotNull Player viewer, @NotNull Kit kit, @Nullable Runnable back) {
        layouts(viewer.getUniqueId()).thenAccept(saved -> Editors.of(plugin)
                .loadout(arranged(saved, kit, kit.items()))
                .title(Phrases.tr("{primary}&lKIT") + " {letters_black}» {highlight}" + kit.name())
                .viewOnly()
                .label(previewCard(viewer, kit))
                .onCancel(back == null ? () -> { } : back)
                .open(viewer));
    }

    /**
     * Lets a player arrange a kit once; every later claim follows it. Only
     * the kit's own stacks can be moved, whole, and armour stays in its slots.
     * Any thread.
     *
     * @param player who
     * @param kit    which kit
     * @param back   opened after saving or cancelling; {@code null} only closes
     */
    public void editLayout(@NotNull Player player, @NotNull Kit kit, @Nullable Runnable back) {
        Runnable after = back == null ? () -> { } : back;
        List<ItemStack> tagged = new ArrayList<>(kit.items().size());
        for (int position = 0; position < kit.items().size(); position++) {
            ItemStack item = kit.items().get(position);
            tagged.add(item == null ? null : tag(item, position));
        }
        layouts(player.getUniqueId()).thenAccept(saved -> Editors.of(plugin)
                .loadout(arranged(saved, kit, tagged))
                .title(Phrases.tr("{primary}&lKIT LAYOUT") + " {letters_black}» {highlight}" + kit.name())
                .rearrangeOnly()
                .label(layoutCard(kit))
                .onSave(grid -> {
                    saveLayout(player, kit, grid);
                    after.run();
                })
                .onCancel(after)
                .open(player));
    }

    /**
     * Forgets a player's layout of a kit; it arrives in its own order again.
     *
     * @param player who
     * @param kitId  which kit
     * @return completes once the row is gone
     */
    public @NotNull CompletableFuture<Void> resetLayout(@NotNull UUID player, @NotNull String kitId) {
        CompletableFuture<Map<String, KitLayout>> read = layouts.get(player);
        if (read != null) read.thenAccept(saved -> saved.remove(kitId));
        return rows().delete(player + ":" + kitId).thenAccept(ignored -> { });
    }

    // ------------------------------------------------------------------

    private void saveLayout(Player player, Kit kit, List<ItemStack> grid) {
        List<Integer> sources = new ArrayList<>(grid.size());
        boolean whole = true;
        for (ItemStack item : grid) {
            Integer source = item == null || item.getType().isAir() ? null : sourceOf(item);
            if (source != null) {
                ItemStack original = source < kit.items().size() ? kit.items().get(source) : null;
                whole &= original != null && original.getAmount() == item.getAmount();
            }
            sources.add(source);
        }
        KitLayout layout = whole ? KitLayout.capture(sources, KitLayout.occupied(kit.items())) : null;
        if (layout == null) {
            Text.of(Phrases.tr("{error}✘ {letters}That layout was not kept: every stack of the kit has to stay whole in the grid."))
                    .send(player);
            player.playSound(player, Sound.ENTITY_VILLAGER_NO, 0.6f, 1f);
            return;
        }
        UUID id = player.getUniqueId();
        layouts(id).thenAccept(saved -> saved.put(kit.id(), layout));
        rows().save(new LayoutRow(id + ":" + kit.id(), id.toString(), kit.id(), layout.encode()));
        Text.of(Phrases.tr("{success}✔ {letters}Layout saved: every claim of this kit follows it.")).send(player);
        player.playSound(player, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.5f, 1.2f);
    }

    /** A player's layouts, read once per session; a failed read is no layouts. */
    private CompletableFuture<Map<String, KitLayout>> layouts(UUID player) {
        return layouts.computeIfAbsent(player, id -> rows().where("player", id.toString()).find()
                .thenApply(found -> {
                    Map<String, KitLayout> saved = new ConcurrentHashMap<>();
                    for (LayoutRow row : found) {
                        KitLayout layout = KitLayout.decode(row.layout());
                        if (layout != null) saved.put(row.kit(), layout);
                    }
                    return saved;
                })
                .exceptionally(failure -> {
                    plugin.getLogger().warning("Could not read kit layouts of " + id + ": " + failure.getMessage());
                    return new ConcurrentHashMap<>();
                }));
    }

    private static List<ItemStack> arranged(Map<String, KitLayout> saved, Kit kit, List<ItemStack> items) {
        KitLayout layout = saved.get(kit.id());
        return layout == null ? items : layout.arrange(items);
    }

    private Repository<LayoutRow> rows() {
        Repository<LayoutRow> current = rows;
        if (current == null) {
            current = Databases.of(plugin).repository(LayoutRow.class);
            rows = current;
        }
        return current;
    }

    private static String key(Kit kit) {
        return "kit:" + kit.id();
    }

    private ItemStack tag(ItemStack item, int position) {
        ItemStack copy = item.clone();
        copy.editMeta(meta -> meta.getPersistentDataContainer().set(sourceKey, PersistentDataType.INTEGER, position));
        return copy;
    }

    private @Nullable Integer sourceOf(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        return meta == null ? null : meta.getPersistentDataContainer().get(sourceKey, PersistentDataType.INTEGER);
    }

    private ItemStack base(Kit kit) {
        return kit.icon() != null ? kit.icon() : new ItemStack(Material.CHEST);
    }

    private ItemStack previewCard(Player viewer, Kit kit) {
        Duration left = remaining(viewer.getUniqueId(), kit);
        String cooldown = kit.oneTime() ? Phrases.tr("Once")
                : kit.cooldown().isZero() ? Phrases.tr("None")
                : TimeFormats.render(kit.cooldown(), TimeFormats.Style.COMPACT);
        String status = switch (status(viewer, kit)) {
            case AVAILABLE, GONE -> "{success}" + Phrases.tr("Ready");
            case NO_PERMISSION -> "{error}" + Phrases.tr("Locked");
            case USED -> "{error}" + Phrases.tr("Claimed");
            case COOLDOWN -> "{warning}" + TimeFormats.render(left, TimeFormats.Style.COMPACT);
        };
        Lore lore = Lore.of(Lore.Tone.INFO).subtitle(Phrases.tr("Kit preview"))
                .section("✦", Phrases.tr("Status"))
                .stat("star", "info", Phrases.tr("Claim"), status)
                .stat("clock", "info", Phrases.tr("Cooldown"), cooldown);
        if (!kit.effects().isEmpty()) {
            lore.section("✦", Phrases.tr("Effects"));
            for (Effects.ParsedEffect effect : kit.effects()) lore.text(effectLine(effect));
        }
        lore.section(Phrases.tr("Information"))
                .text(Phrases.tr("Laid out the way you receive it."));
        return Icons.dress(base(kit), Lore.name(Lore.Tone.INFO, Phrases.tr("Kit"), kit.name()), lore.lines());
    }

    private ItemStack layoutCard(Kit kit) {
        return Icons.dress(base(kit), Lore.name(Lore.Tone.PRIMARY, Phrases.tr("Kit layout"), kit.name()),
                Lore.of(Lore.Tone.PRIMARY).subtitle(Phrases.tr("Your own layout"))
                        .section(Phrases.tr("Information"))
                        .text(Phrases.tr("Move each stack where you want it."))
                        .text(Phrases.tr("Every claim follows this layout."))
                        .note(Phrases.tr("Armour stays in its own slots."))
                        .lines());
    }

    private static String effectLine(Effects.ParsedEffect effect) {
        String name = effect.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        String shown = Character.toUpperCase(name.charAt(0)) + name.substring(1) + " " + (effect.amplifier() + 1);
        return effect.duration() == Effects.INFINITE ? shown
                : shown + " {letters_black}· {info}" + TimeFormats.render(effect.duration() / 20.0, TimeFormats.Style.COMPACT);
    }
}
