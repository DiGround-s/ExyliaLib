package net.exylia.lib.item.internal;

import net.exylia.lib.platform.AttributeLines;
import net.exylia.lib.platform.Features;

import net.exylia.lib.item.Appearance;
import net.exylia.lib.item.Item;
import net.exylia.lib.item.Source;
import net.exylia.lib.placeholder.Placeholders;
import net.exylia.lib.skull.SkullHandle;
import net.exylia.lib.skull.SkullSource;
import net.exylia.lib.skull.Skulls;
import net.exylia.lib.skull.internal.PendingHeads;
import net.exylia.lib.text.Lines;
import net.exylia.lib.text.Text;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * Turns a definition into an item, for one player.
 *
 * <p>Nothing here parses configuration and nothing here goes to the network. A
 * head is asked of {@link Skulls}, which answers with what it has and fills in
 * the rest later; text goes through {@link Text}, which caches what it parses.
 * The rendering itself is metadata writes and nothing else.
 */
public final class ItemRenderer {

    /**
     * What splits a row value into several lore lines.
     *
     * <p>The same spelling {@link ItemReader} splits templates on, so a value a
     * plugin passes in and a line written in a file mean the same thing by it.
     */
    private static final String NEWLINE = Lines.NEWLINE;

    private ItemRenderer() {
    }

    /**
     * Builds an item.
     *
     * <p>An item that cannot look different for different players is built once
     * and copied thereafter, which is what makes a menu full of decorations
     * cost nothing to redraw.
     *
     * @param definition what to build
     * @param viewer     who it is for, or {@code null} for nobody in particular
     * @param owner      whose namespace stored values go under, or {@code null}
     * @param problems   where to report parts that could not be applied
     * @return the item
     */
    public static ItemStack render(Item definition, Player viewer, Plugin owner,
                                   TraitApplier.Reporter problems) {
        return render(definition, viewer, owner, Map.of(), problems);
    }

    /**
     * Builds an item with extra values for its placeholders.
     *
     * <p>For a row of a list, whose values belong to the row rather than to the
     * viewer: the same template drawn twenty times with a different
     * {@code %kit_name%} each time.
     *
     * @param definition what to build
     * @param viewer     who it is for, or {@code null} for nobody in particular
     * @param owner      whose namespace stored values go under, or {@code null}
     * @param values     placeholder names to what they resolve to, without percent signs
     * @param problems   where to report parts that could not be applied
     * @return the item
     */
    public static ItemStack render(Item definition, Player viewer, Plugin owner,
                                   Map<String, String> values,
                                   TraitApplier.Reporter problems) {
        return render(definition, viewer, owner, values, Set.of(), problems);
    }

    /**
     * Builds an item where some values carry their own formatting.
     *
     * <p>A value named in {@code formatted} is parsed rather than inserted as
     * text, so a rank written {@code {highlight}&lMVP} in configuration arrives
     * as colour. Only for values the server owner wrote: anything a player
     * typed stays literal, or naming yourself {@code {error}} would recolour
     * whatever line you appear on.
     *
     * @param definition what to build
     * @param viewer     who it is for, or {@code null} for nobody in particular
     * @param owner      whose namespace stored values go under, or {@code null}
     * @param values     placeholder names to what they resolve to, without percent signs
     * @param formatted  which of those values are parsed rather than inserted literally
     * @param problems   where to report parts that could not be applied
     * @return the item
     */
    public static ItemStack render(Item definition, Player viewer, Plugin owner,
                                   Map<String, String> values, Set<String> formatted,
                                   TraitApplier.Reporter problems) {
        return render(definition, viewer, owner, values, formatted, Set.of(), problems);
    }

    /**
     * The same, with values whose letters are left as written.
     *
     * <p>A value named in {@code verbatim} is parsed like a formatted one and
     * then left in the letters it came in, whatever {@code small-text} says:
     * for a chat line drawn into a lore, or a name somebody wrote for
     * themselves, where the small-capitals look would be the server speaking
     * over them.
     *
     * @param definition what to build
     * @param viewer     who it is for, or {@code null} for nobody in particular
     * @param owner      whose namespace stored values go under, or {@code null}
     * @param values     placeholder names to what they resolve to, without percent signs
     * @param formatted  which of those values are parsed rather than inserted literally
     * @param verbatim   which of the formatted ones keep their own letters
     * @param problems   where to report parts that could not be applied
     * @return the item
     */
    public static ItemStack render(Item definition, Player viewer, Plugin owner,
                                   Map<String, String> values, Set<String> formatted,
                                   Set<String> verbatim, TraitApplier.Reporter problems) {
        return render(definition, viewer, owner, values, formatted, verbatim, false, problems);
    }

    /**
     * Builds an item that is only ever looked at.
     *
     * <p>The same thing, with one liberty a menu slot can take and an item a
     * player keeps cannot: two item types describe themselves in a tooltip
     * nothing can hide, and drawing them as their model rather than as
     * themselves is the only way to a clean icon. See {@link #undescribed}.
     *
     * @param definition what to build
     * @param viewer     who it is for, or {@code null} for nobody in particular
     * @param owner      whose namespace stored values go under, or {@code null}
     * @param values     placeholder names to what they resolve to, without percent signs
     * @param formatted  which of those values are parsed rather than inserted literally
     * @param problems   where to report parts that could not be applied
     * @return the item
     * @since 1.68.0
     */
    public static ItemStack renderIcon(Item definition, Player viewer, Plugin owner,
                                       Map<String, String> values, Set<String> formatted,
                                       TraitApplier.Reporter problems) {
        return renderIcon(definition, viewer, owner, values, formatted, Set.of(), problems);
    }

    /** The same, with values whose letters are left as written; see {@link #render}. */
    public static ItemStack renderIcon(Item definition, Player viewer, Plugin owner,
                                       Map<String, String> values, Set<String> formatted,
                                       Set<String> verbatim, TraitApplier.Reporter problems) {
        return render(definition, viewer, owner, values, formatted, verbatim, true, problems);
    }

    private static ItemStack render(Item definition, Player viewer, Plugin owner,
                                    Map<String, String> values, Set<String> formatted,
                                    Set<String> verbatim, boolean icon, TraitApplier.Reporter problems) {
        // Row values make the result specific to that row, so an item that
        // would otherwise be shared is not. Nor is an icon that comes out as a
        // different item than the definition names: the cache is keyed by the
        // definition alone, and a disguise stored under it would be handed to
        // whoever renders the same definition to give it away.
        boolean cacheable = values.isEmpty() && ItemCache.isCacheable(definition)
                && !(icon && (disguises(definition) || hidesMoreAsIcon(definition)));
        var cache = ItemCache.current();
        if (cacheable) {
            ItemStack held = ItemCache.get(cache, definition);
            if (held != null) {
                return held;
            }
        }
        List<SkullHandle> fetching = new ArrayList<>(0);
        ItemStack item = PendingHeads.collect(
                () -> build(definition, viewer, owner, values, formatted, verbatim, icon, problems),
                fetching);
        // A head still on its way would be remembered as the fallback head.
        if (cacheable && fetching.isEmpty()) {
            ItemCache.put(cache, definition, item);
        }
        return item;
    }

    private static ItemStack build(Item definition, Player viewer, Plugin owner,
                                   Map<String, String> values, Set<String> formatted,
                                   Set<String> verbatim, boolean icon, TraitApplier.Reporter problems) {
        UnaryOperator<String> resolve = resolver(viewer, values);
        ItemStack item = base(definition.source(), viewer, resolve, problems);
        // Before anything is written, so the writing lands on the item that
        // ends up on the screen rather than on the one it stood in for.
        if (icon) {
            item = undescribed(item, definition.appearance());
        }
        write(item, definition, viewer, values, formatted, verbatim, resolve, problems);
        TraitApplier.apply(item, definition.traits(), owner, resolve,
                hiddenTraitLines(definition.appearance(), icon), problems);
        hideAttributeLines(item, definition.appearance());
        // Last of all, and that is the whole point: every setItemMeta replaces
        // the item's component map, and TraitApplier calls it six times. Writing
        // this inside write() set the component and then had it wiped a moment
        // later — no warning, because it was written; no effect, because it was
        // gone by the time the item was handed over.
        hideAdditionalTooltip(item, definition.appearance(), problems);
        return item;
    }

    /**
     * Resolves placeholders to plain text.
     *
     * <p>Row values first and registered placeholders after, so a row can shadow
     * a global name — a list of players showing each row's {@code %player_name%}
     * rather than the viewer's, which is what a leaderboard means.
     *
     * <p>With nobody looking and no values, text is left as written: a
     * definition rendered for the console keeps its placeholders visible rather
     * than losing them.
     */
    private static UnaryOperator<String> resolver(Player viewer, Map<String, String> values) {
        if (viewer == null && values.isEmpty()) {
            return value -> value;
        }
        return value -> value(value, viewer, values);
    }

    /**
     * Resolves a placeholder that names something rather than saying it.
     *
     * <p>A material, a head's owner, a trim pattern: the answer is looked up in
     * a registry or sent to Mojang, so it has to come back with the letters it
     * was written with. Nothing here is drawn on the screen, which is why the
     * text module's presentation — small capitals above all — must not touch
     * it.
     *
     * <p>The bug this exists for is not subtle once seen: with small text on,
     * {@code material: "%effect_material%"} resolved to {@code ғɪʀᴇ_ᴄʜᴀʀɢᴇ},
     * no registry has ever heard of that, and every icon in the menu came out
     * as stone with one console line each.
     */
    static String value(String written, Player viewer, Map<String, String> values) {
        if (written.indexOf('%') < 0) {
            return written;
        }
        String filled = fill(written, values);
        // Through the placeholder module, never through Text: the value is
        // wanted, its presentation is not. Text would resolve the same names
        // and then draw the answer — small capitals, palette tokens, centring —
        // and a drawn registry key is not a registry key any more.
        return viewer == null ? filled : Placeholders.apply(filled, viewer);
    }

    /** Substitutes row values into a string, before anything else looks at it. */
    private static String fill(String text, Map<String, String> values) {
        if (values.isEmpty()) {
            return text;
        }
        String filled = text;
        for (Map.Entry<String, String> entry : values.entrySet()) {
            filled = filled.replace('%' + entry.getKey() + '%', entry.getValue());
        }
        return filled;
    }

    /**
     * Builds the object an icon string names, with nothing written on it.
     *
     * <p>The same grammar {@link #base} reads, asked without a definition, a
     * viewer or anywhere to report to — which is the question a stored icon is:
     * a column holds {@code DIAMOND_SWORD} or {@code bytes:...}, and something
     * has to draw it.
     *
     * <p>Falls back to paper rather than to stone, and swallows what
     * {@link #base} would have reported. A row nobody can see is a row nobody
     * can delete, and paper reads as "this could not be read" where a stone
     * block reads as somebody's configuration.
     */
    public static ItemStack icon(String source) {
        try {
            return switch (Source.of(source)) {
                case Source.OfSnapshot snapshot -> ItemBytes.read(
                        Base64.getDecoder().decode(snapshot.base64()));
                case Source.OfMaterial material -> {
                    if (CustomItems.isCustom(material.raw())) {
                        ItemStack custom = CustomItems.item(material.raw());
                        yield custom == null ? new ItemStack(Material.PAPER) : custom;
                    }
                    Material type = Registries.material(material.raw());
                    yield new ItemStack(type == null ? Material.PAPER : type);
                }
                case Source.OfHead head -> Skulls.of(head.head()).item();
                // No viewer, so there is nobody to resolve the owner against.
                // It draws as the plain head it will become.
                case Source.OfHeadTemplate ignored -> new ItemStack(Material.PLAYER_HEAD);
            };
        } catch (RuntimeException | LinkageError unreadable) {
            return new ItemStack(Material.PAPER);
        }
    }

    /** Builds the object the item starts as. */
    private static ItemStack base(Source declared, Player viewer, UnaryOperator<String> resolve,
                                  TraitApplier.Reporter problems) {
        return switch (effective(declared, resolve)) {
            // Already resolved by effective(), so the text is final here.
            case Source.OfMaterial material -> material(material.raw(), problems);
            // Whatever Skulls has now. A head it has not fetched comes back
            // plain rather than blocking; the caller that wants the finished
            // one wraps the render in PendingHeads.collect.
            case Source.OfHead head -> PendingHeads.item(head.head(), viewer);
            case Source.OfHeadTemplate template -> head(template, viewer, resolve, problems);
            case Source.OfSnapshot snapshot -> snapshot(snapshot, problems);
        };
    }

    /**
     * What a source turns out to be once its placeholders are filled.
     *
     * <p>{@link Source} classifies a value when the file is read, and at that
     * point {@code material: "%arena_icon%"} is a material: no prefix, nothing
     * to read. What the row hands back very often is not one — an icon a server
     * owner picked is a head far more often than it is a block, and every icon
     * picker in the ecosystem stores {@code headbase-eyJ0…}, {@code playerhead-}
     * or a {@code bytes:} stack under exactly that key.
     *
     * <p>So a material that was written as a placeholder is read once more,
     * through the same grammar, rather than handed straight to the registry —
     * which has never heard of {@code headbase-eyJ0…} and answers with a stone
     * block and a console line per row. That is the whole bug this exists for.
     *
     * <p>Only a value that carried a placeholder comes through here: a literal
     * material was decided when the file was read and is not read twice. Nor is
     * the answer: whatever this returns is what gets built, so a placeholder
     * that resolved to another placeholder is reported by whoever it lands on
     * rather than chased around in a loop.
     *
     * @param declared what the file said
     * @param resolve  how a value carrying placeholders is filled in
     * @return what to build
     */
    static Source effective(Source declared, UnaryOperator<String> resolve) {
        if (declared instanceof Source.OfMaterial material && material.isDynamic()) {
            return Source.of(resolve.apply(material.raw()));
        }
        return declared;
    }

    private static ItemStack material(String name, TraitApplier.Reporter problems) {
        if (CustomItems.isCustom(name)) {
            return custom(name, problems);
        }
        Material material = Registries.material(name);
        if (material == null) {
            problems.found("material", "there is no material called \"" + name + "\"");
            return new ItemStack(Material.STONE);
        }
        return new ItemStack(material);
    }

    /**
     * The item a resource-pack plugin names, such as {@code nexo:ruby_sword}.
     *
     * <p>Paper when it cannot be had, like an unreadable stored icon: stone
     * would read as somebody's configuration. A provider that has not finished
     * loading lands here too, and the cache is dropped when it does.
     */
    private static ItemStack custom(String name, TraitApplier.Reporter problems) {
        ItemStack item = CustomItems.item(name);
        if (item == null) {
            problems.found("material", CustomItems.plugin(name) + " has no item \""
                    + CustomItems.id(name) + "\", or it is not running");
            return new ItemStack(Material.PAPER);
        }
        return item;
    }

    /** Resolves a head whose owner was written as a placeholder. */
    private static ItemStack head(Source.OfHeadTemplate template, Player viewer, UnaryOperator<String> resolve,
                                  TraitApplier.Reporter problems) {
        String raw = template.raw();
        int separator = Math.max(raw.indexOf('-'), 0);
        int colon = raw.indexOf(':');
        if (colon >= 0 && (separator == 0 || colon < separator)) {
            separator = colon;
        }
        String payload = resolve.apply(raw.substring(separator + 1));
        if (payload.isBlank() || payload.indexOf('%') >= 0) {
            // The row had nobody in it, or the placeholder had no value. A
            // plain head is the honest answer; a lookup for "%player_name%"
            // would be a request to Mojang for a player who does not exist.
            problems.found("head", "\"" + raw + "\" did not resolve to anybody");
            return new ItemStack(Material.PLAYER_HEAD);
        }
        SkullSource source = template.kind().sourceOf(payload);
        return PendingHeads.item(source, viewer);
    }

    private static ItemStack snapshot(Source.OfSnapshot snapshot, TraitApplier.Reporter problems) {
        try {
            return ItemBytes.read(Base64.getDecoder().decode(snapshot.base64()));
        } catch (RuntimeException malformed) {
            problems.found("material", "the serialised item could not be read");
            return new ItemStack(Material.PAPER);
        }
    }

    /** Writes everything that is not the object itself. */
    private static void write(ItemStack item, Item definition, Player viewer,
                              Map<String, String> values, Set<String> formatted, Set<String> verbatim,
                              UnaryOperator<String> resolve,
                              TraitApplier.Reporter problems) {
        amount(item, definition.amount(), resolve);

        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            // Air, and a few oddities. Nothing to write on.
            return;
        }
        boolean own = definition.appearance().keepOwnText();
        // A player's real item keeps the name it was given, and an unnamed one
        // the name the client translates, rather than wearing the file's.
        if (definition.name() != null && !own) {
            meta.displayName(text(definition.name(), viewer, values, formatted, verbatim));
        }
        if (!definition.lore().isEmpty()) {
            List<Component> written = lore(definition.lore(), viewer, values, formatted, verbatim);
            List<Component> carried = own ? meta.lore() : null;
            if (carried != null && !carried.isEmpty()) {
                List<Component> both = new ArrayList<>(carried.size() + written.size());
                both.addAll(carried);
                both.addAll(written);
                written = both;
            }
            meta.lore(written);
        }
        enchantments(meta, definition.enchantments(), resolve, problems);
        appearance(meta, definition.appearance(), resolve, problems);
        int limit = stackLimit(definition.appearance(), item.getAmount(),
                item.getType().getMaxStackSize());
        if (limit > 0) {
            meta.setMaxStackSize(limit);
        }
        item.setItemMeta(meta);
    }

    /**
     * The stack limit an item has to carry for its own count to be visible.
     *
     * <p>Since 1.20.5 the count is validated against the {@code max_stack_size}
     * component, so a menu icon written as {@code amount: 40} on a sword shows
     * as one sword: the material stacks to one and the number is quietly
     * dropped. The number is nearly always the whole point of the icon &mdash;
     * kills, tokens, how many of a thing a player owns &mdash; and every menu
     * that wanted one had to know to also write {@code max_stack_size}.
     *
     * <p>So an amount past the material's own limit raises the limit to match,
     * which is what ExyliaCommons did for every item it ever built. Two
     * differences, both deliberate: an explicit {@code max_stack_size} still
     * wins, because a file that names one means it; and an amount the material
     * already allows leaves the component off entirely, rather than stamping a
     * redundant one onto every icon in every menu.
     *
     * <p>No reflection. {@code ItemMeta.setMaxStackSize} is API as of 1.20.5 and
     * this library targets above it, so the method commons had to look up by
     * name is simply called.
     *
     * @param appearance   what the file asked for
     * @param amount       the count the item is being drawn with, already clamped
     * @param vanillaLimit what the material stacks to by itself
     * @return the limit to write, or {@code -1} to leave the material's own
     */
    static int stackLimit(Appearance appearance, int amount, int vanillaLimit) {
        if (appearance.maxStackSize() > 0) {
            return appearance.maxStackSize();
        }
        return amount > vanillaLimit ? amount : -1;
    }

    /**
     * Disables the tooltip block an item type writes for itself, when asked.
     *
     * <p>Called once the item is otherwise finished, never in the middle:
     * {@code setItemMeta} replaces the item's whole component map, so anything
     * written before the last of those calls is thrown away. That is not a
     * theoretical ordering note — it is why this had no effect at all until
     * 1.47.1 while reporting no problem, because the write did happen.
     *
     * <p>Package-private so the decision can be exercised without a server,
     * which is the part that was wrong: the flag was set all along.
     */
    static void hideAdditionalTooltip(ItemStack item, Appearance appearance,
                                      TraitApplier.Reporter problems) {
        if (appearance.hideAttributes()) {
            components.hideAdditionalTooltip(item, problems);
        }
    }

    /**
     * Makes {@code hide-attributes} stick on the servers where the flag alone
     * does not (up to 1.21.4).
     *
     * <p>There the flag is a field of the {@code attribute_modifiers}
     * component, and a sword or a chestplate that only has its type's
     * modifiers carries no such component: the flag set in {@link #write} was
     * dropped by the very {@code setItemMeta} that wrote it, and every menu
     * icon kept "When in Main Hand: 7 Attack Damage". Modifiers a file adds
     * arrive later, through the data component, with their lines shown. So
     * this runs after the traits, and {@link AttributeLines} writes the type's
     * own modifiers where the item has none, which leaves its stats as they were.
     */
    private static void hideAttributeLines(ItemStack item, Appearance appearance) {
        if (Features.tooltipDisplay() || !asksToHideAttributes(appearance)) {
            return;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta != null && AttributeLines.hide(meta, item.getType())) {
            item.setItemMeta(meta);
        }
    }

    /**
     * The trim and dye lines to hide ("Upgrade: ...", "Dyed").
     *
     * <p>An icon hides them whenever it hides what vanilla writes. An item a
     * player keeps hides only what its file names: {@code hide-attributes} is
     * on by default, and those items have always shown their trim up to 1.21.4.
     * {@link ItemReader} names both for a file that writes the key itself.
     */
    static Set<ItemFlag> hiddenTraitLines(Appearance appearance, boolean icon) {
        Set<ItemFlag> hidden = EnumSet.noneOf(ItemFlag.class);
        if (icon && appearance.hideAttributes()) {
            hidden.add(ItemFlag.HIDE_ARMOR_TRIM);
            hidden.add(ItemFlag.HIDE_DYE);
        }
        for (String written : appearance.flags()) {
            ItemFlag flag = Registries.flag(written);
            if (flag == ItemFlag.HIDE_ARMOR_TRIM || flag == ItemFlag.HIDE_DYE) {
                hidden.add(flag);
            }
        }
        return hidden;
    }

    /** Whether the icon hides a trim or dye line the same item shows when given: the cache cannot serve both. */
    static boolean hidesMoreAsIcon(Item definition) {
        return (definition.traits().trim() != null || definition.traits().dye() != null)
                && !hiddenTraitLines(definition.appearance(), true)
                .equals(hiddenTraitLines(definition.appearance(), false));
    }

    /** Whether an appearance hides the attribute lines, by the key or by naming the flag. */
    static boolean asksToHideAttributes(Appearance appearance) {
        if (appearance.hideAttributes()) {
            return true;
        }
        for (String written : appearance.flags()) {
            if (Registries.flag(written) == ItemFlag.HIDE_ATTRIBUTES) {
                return true;
            }
        }
        return false;
    }

    /**
     * The two item types whose tooltip block nothing can hide.
     *
     * <p>{@code hide_additional_tooltip} was checked before an item was asked
     * to describe itself; {@code tooltip_display}, which replaced it in 1.21.5,
     * hides <em>components</em>, and the text a smithing template and a disc
     * fragment write comes from neither a component nor anything a server can
     * reach. Paper closed it as a vanilla limitation: hiding it is not possible
     * without hiding the whole tooltip, name included.
     *
     * <p>So the icon is drawn as a sheet of paper wearing the template's model.
     * The picture is the same one, the block is gone, and the model is only
     * filled in where the file did not name its own.
     *
     * <p>Icons only, and never an item a player keeps: a kit handing out a real
     * smithing template must hand out a smithing template. That is the whole
     * reason {@link #renderIcon} exists as a separate door.
     */
    private static ItemStack undescribed(ItemStack item, Appearance appearance) {
        if (!appearance.hideAttributes() || !describesItself(item.getType())
                || components.hidesWhatATypeWrites() || !Features.itemModel()) {
            return item;
        }
        ItemStack drawn = new ItemStack(Material.PAPER, item.getAmount());
        ItemMeta meta = drawn.getItemMeta();
        if (meta == null) {
            return item;
        }
        NamespacedKey written = appearance.model() == null
                ? null
                : NamespacedKey.fromString(appearance.model());
        // The type's own model where the file named none, and where it named
        // one nobody can read — appearance() reports that, and an icon drawn as
        // a blank sheet of paper is worse than the block it was hiding.
        ModernMeta.itemModel(meta, written == null ? item.getType().getKey() : written);
        drawn.setItemMeta(meta);
        return drawn;
    }

    /** Whether this type writes a tooltip block of its own that nothing hides. */
    static boolean describesItself(Material type) {
        return type.name().endsWith("SMITHING_TEMPLATE") || type == Material.DISC_FRAGMENT_5;
    }

    /**
     * Whether a definition would be drawn as something else.
     *
     * <p>Asked of the definition rather than of the finished item, because the
     * question is whether the answer may be cached, and that is decided before
     * anything is built. Only a literal material is ever cacheable — a source
     * written as a placeholder is dynamic — so reading the source is enough.
     */
    private static boolean disguises(Item definition) {
        if (!definition.appearance().hideAttributes()
                || !(definition.source() instanceof Source.OfMaterial written)) {
            return false;
        }
        Material type = Registries.material(written.raw());
        return type != null && describesItself(type) && !components.hidesWhatATypeWrites();
    }

    /**
     * Sets the stack size.
     *
     * <p>Clamped rather than rejected: an amount driven by a placeholder can
     * legitimately arrive as zero — a player who owns none of something — and
     * an empty slot is not what the menu meant to show.
     */
    /**
     * Whether the shimmer is on for this viewer.
     *
     * <p>The written value is resolved first, so a file that says
     * {@code glow: "%kit_enabled%"} shimmers exactly while the plugin puts
     * {@code true} there. Anything else is off.
     */
    private static boolean glowing(String written, UnaryOperator<String> resolve) {
        if (written == null) {
            return false;
        }
        return Boolean.parseBoolean(resolve.apply(written).trim());
    }

    private static void amount(ItemStack item, String written, UnaryOperator<String> resolve) {
        String value = resolve.apply(written);
        try {
            item.setAmount(Math.clamp(Integer.parseInt(value.trim()), 1, 99));
        } catch (NumberFormatException notANumber) {
            item.setAmount(1);
        }
    }

    /**
     * Renders one line of item text.
     *
     * <p>Italics off unless asked for: vanilla italicises item names and lore,
     * and every plugin that forgets it ends up with a slanted menu.
     */
    // Package-private rather than private: this is the whole of what a row's
    // values do to a line, and it is the only part that can be exercised
    // without a live server, since an ItemStack needs the registry.
    static Component text(String written, Player viewer, Map<String, String> values,
                          Set<String> formatted) {
        return text(written, viewer, values, formatted, Set.of());
    }

    static Component text(String written, Player viewer, Map<String, String> values,
                          Set<String> formatted, Set<String> verbatim) {
        // Row values are substituted on the component tree rather than into the
        // string, so the template itself is parsed once and shared by every row
        // drawn from it. Literal unless the caller said otherwise: what a
        // player typed is data, and a colour written in a config is not.
        Text built = Text.of(written).withAll(values, formatted, verbatim);
        if (viewer != null) {
            // A registered placeholder's answer keeps its colours, as on a
            // scoreboard or hologram: a state message ({success}On) printed its
            // tokens raw on every item. Only colours and styles, never clicks,
            // so a nickname or clan tag inside one injects nothing more.
            built = built.forPlayerFormatted(viewer);
        }
        return built.build()
                .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    /**
     * Renders the lore, expanding any row value that spans several lines.
     *
     * <p>{@code <nl>} in the template is split by {@link ItemReader} when the
     * file is read, which cannot reach a value that only exists at render time:
     * a description a plugin passes in as one row value. Splitting it here is
     * what lets {@code %effect_description%} hold more than one line.
     *
     * <p>Every expanded line is built from the <em>same</em> written string, so
     * they all hit the same parse-cache entry and each keeps whatever the
     * template puts around the placeholder. The cost of a multi-line value is
     * one substitution per line, never one parse per line.
     */
    // Package-private for the same reason as text(): expanding a row value into
    // lines is a decision worth testing, and it needs no live server.
    /**
     * A lore line in body text where nothing coloured it.
     *
     * <p>The client draws uncoloured lore in dark purple, which no Exylia
     * screen wants: a line that is only a value — a description from a
     * config, a phrase a plugin passes in — came out in that purple. Body
     * text is {@code {letters}}; anything the line or its values colour keeps
     * its own colour.
     */
    static Component loreLine(Component line) {
        return line.colorIfAbsent(net.exylia.lib.text.Colors.get("letters",
                net.kyori.adventure.text.format.TextColor.color(0xE7CFFF)));
    }

    static List<Component> lore(List<String> written, Player viewer,
                                Map<String, String> values, Set<String> formatted) {
        return lore(written, viewer, values, formatted, Set.of());
    }

    static List<Component> lore(List<String> written, Player viewer,
                                Map<String, String> values, Set<String> formatted,
                                Set<String> verbatim) {
        List<Component> lines = new ArrayList<>(Math.min(written.size(), MAX_LORE));
        Map<String, String> normalized = normalized(values);
        // Only an omitted or a multi-line value changes how many lines a line
        // becomes; looked for once per item, not in every value for every line.
        Map<String, String> shaping = shaping(normalized);
        for (String line : written) {
            // A client disconnects on a lore past 256 lines, and a row value
            // a player wrote can hold as many line breaks as it likes.
            int spans = shaping.isEmpty() ? 1 : Math.min(spans(line, shaping), MAX_VALUE_LINES);
            for (int index = 0; index < spans && lines.size() < MAX_LORE; index++) {
                lines.add(loreLine(text(line, viewer, spans == 1 ? normalized : segment(normalized, index),
                        formatted, verbatim)));
            }
        }
        return lines;
    }

    /** The most lore lines a client accepts before it disconnects. */
    static final int MAX_LORE = 256;

    /** The most lines one row value may stretch a template line into. */
    static final int MAX_VALUE_LINES = 32;

    /**
     * Row values with every line-break spelling folded to the canonical marker.
     *
     * <p>A value read from a config arrives with a literal {@code \n}, the way
     * commons wrote it, and {@code spans} and {@code segment} only recognise
     * {@code <nl>}. Folding here keeps the writer's spellings honest in one
     * place instead of asking every plugin to normalise its own descriptions.
     */
    private static Map<String, String> normalized(Map<String, String> values) {
        boolean folded = false;
        Map<String, String> out = values;
        for (Map.Entry<String, String> entry : values.entrySet()) {
            // Only a raw or literal line break folds to anything else; the rest
            // came back as written, after a split and a join of every value of
            // the screen's context, for every item drawn.
            if (!foldable(entry.getValue())) continue;
            String foldedValue = Lines.join(Lines.split(entry.getValue()));
            if (!foldedValue.equals(entry.getValue())) {
                if (!folded) {
                    out = new LinkedHashMap<>(values);
                    folded = true;
                }
                out.put(entry.getKey(), foldedValue);
            }
        }
        return out;
    }

    /** The values that are omitted or span several lines: the only ones {@link #spans} counts. */
    private static Map<String, String> shaping(Map<String, String> values) {
        Map<String, String> shaping = Map.of();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            String value = entry.getValue();
            if (!value.equals(Lines.OMIT) && !value.contains(NEWLINE)) continue;
            if (shaping.isEmpty()) shaping = new LinkedHashMap<>();
            shaping.put(entry.getKey(), value);
        }
        return shaping;
    }

    /** Whether {@link Lines#split} would read a break other than {@code <nl>} in this value. */
    static boolean foldable(String value) {
        return value == null || (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0 || value.contains("\\n"));
    }

    /**
     * How many lines this template line turns into.
     *
     * <p>Only values the line actually mentions count: a multi-line value that
     * belongs to some other line must not stretch this one. A mentioned
     * {@link Lines#OMIT} turns it into no line at all.
     */
    private static int spans(String line, Map<String, String> values) {
        int spans = 1;
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (entry.getValue().equals(Lines.OMIT) && line.contains('%' + entry.getKey() + '%')) {
                return 0;
            }
            if (!entry.getValue().contains(NEWLINE)) {
                continue;
            }
            if (line.contains('%' + entry.getKey() + '%')) {
                spans = Math.max(spans, entry.getValue().split(NEWLINE, -1).length);
            }
        }
        return spans;
    }

    /**
     * The values as they stand on one expanded line.
     *
     * <p>A single-line value repeats, so text written beside a multi-line one
     * does not vanish after the first line. A multi-line value that runs out
     * contributes nothing further rather than repeating its last line.
     */
    private static Map<String, String> segment(Map<String, String> values, int index) {
        Map<String, String> segmented = new LinkedHashMap<>(values.size());
        for (Map.Entry<String, String> entry : values.entrySet()) {
            String value = entry.getValue();
            if (!value.contains(NEWLINE)) {
                segmented.put(entry.getKey(), value);
                continue;
            }
            String[] parts = value.split(NEWLINE, -1);
            segmented.put(entry.getKey(), index < parts.length ? parts[index] : "");
        }
        return segmented;
    }

    /**
     * Writes the enchantments.
     *
     * <p>An enchanted book keeps them somewhere else: what a book carries to
     * the anvil is its stored enchantments, and a book with
     * {@code addEnchant} instead is a book that shows a line, costs levels,
     * and enchants nothing. That is the one item type where the two are not
     * the same field.
     */
    private static void enchantments(ItemMeta meta, Map<String, Integer> enchantments,
                                     UnaryOperator<String> resolve,
                                     TraitApplier.Reporter problems) {
        for (Map.Entry<String, Integer> entry : enchantments.entrySet()) {
            String name = resolve.apply(entry.getKey());
            Enchantment enchantment = Registries.enchantment(name);
            if (enchantment == null) {
                problems.found("enchantment", "there is no enchantment called \"" + name + "\"");
                continue;
            }
            if (meta instanceof EnchantmentStorageMeta book) {
                book.addStoredEnchant(enchantment, entry.getValue(), true);
            } else {
                meta.addEnchant(enchantment, entry.getValue(), true);
            }
        }
    }

    /**
     * What writes the data components an appearance needs.
     *
     * <p>A seam rather than a direct call, because {@code DataComponentTypes}
     * resolves every one of its constants against the server's registry in a
     * static initialiser: naming the class at all is enough to need a live
     * server, which is exactly what these tests do without.
     */
    interface Components {

        /**
         * Hides the tooltip block an item type writes for itself — the one an
         * {@code ItemFlag} does not cover on its own.
         *
         * <p>Reports rather than throws when the server does not know the
         * component: the versions this library runs on do not agree on it, and
         * a tooltip is not worth a menu that fails to open.
         */
        void hideAdditionalTooltip(ItemStack item, TraitApplier.Reporter problems);

        /**
         * Whether hiding it reaches the block an item type writes for itself.
         *
         * <p>True on the versions with {@code hide_additional_tooltip}, which
         * was checked before the item was asked to describe itself. False from
         * 1.21.5 on, where {@code tooltip_display} hides components and two
         * item types write text no component owns.
         */
        boolean hidesWhatATypeWrites();
    }

    /**
     * The real one, kept out of line so the class above stays loadable.
     *
     * <p>Without the data component API (1.21.1) the flags are all there is:
     * on those versions {@code HIDE_ADDITIONAL_TOOLTIP} is still the flag that
     * hides what a type writes, so nothing more is needed or possible.
     */
    private static Components components = Features.dataComponents()
            ? ItemComponents.INSTANCE : FlagsOnly.INSTANCE;

    /** The stand-in for servers without data components: the flags already did the work. */
    private enum FlagsOnly implements Components {
        INSTANCE;

        @Override
        public void hideAdditionalTooltip(ItemStack item, TraitApplier.Reporter problems) {
        }

        @Override
        public boolean hidesWhatATypeWrites() {
            return true;
        }
    }

    /** Keys a file named that this server cannot draw, each reported once per server. */
    private static final java.util.Set<String> UNSUPPORTED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static void unsupportedOnce(TraitApplier.Reporter problems, String where, String problem) {
        if (UNSUPPORTED.add(where)) {
            problems.found(where, problem);
        }
    }

    /** Swaps in a stand-in. Tests only; returns what was there before. */
    static Components components(Components replacement) {
        Components previous = components;
        components = replacement;
        return previous;
    }

    // Package-private rather than private: writing an appearance onto meta is
    // the whole of this decision, and an ItemMeta can be stood in for, while an
    // ItemStack cannot be built at all without the server's registry.
    static void appearance(ItemMeta meta, Appearance appearance,
                           UnaryOperator<String> resolve,
                           TraitApplier.Reporter problems) {
        if (appearance.isPlain()) {
            return;
        }
        if (glowing(appearance.glow(), resolve)) {
            // The override rather than a fake enchantment: it glows without
            // putting a line in the tooltip, which is what the flag meant all
            // along and what commons faked with Unbreaking plus HIDE_ENCHANTS.
            meta.setEnchantmentGlintOverride(true);
        }
        if (appearance.hideTooltip()) {
            meta.setHideTooltip(true);
        }
        if (appearance.hideAttributes()) {
            // Everything vanilla writes on its own, not only the modifier
            // lines. A smithing template describes itself ("Applies to:
            // Armor"), a potion lists its effects and a firework its flight,
            // and a menu asking for a clean tooltip means all of it.
            //
            // ExyliaCommons applied ItemFlag.values() here, which also swept
            // up HIDE_ENCHANTS: an item asking to hide its attributes lost the
            // enchantment lines it meant to show. Named rather than "all", so
            // hiding an enchantment stays something a file asks for.
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES,
                    ItemFlag.HIDE_ADDITIONAL_TOOLTIP,
                    ItemFlag.HIDE_ARMOR_TRIM,
                    ItemFlag.HIDE_DYE);
            // The flag alone was never enough, and the API says why: a flag set
            // "without also setting the data they are hiding may not result in
            // the item flag being persisted". A smithing template holds no such
            // data — its block comes from the item type — so the flag was
            // dropped and the item kept describing itself. write() finishes the
            // job with the data component, which is defined against the type.
        }
        if (appearance.unbreakable()) {
            meta.setUnbreakable(true);
            meta.addItemFlags(ItemFlag.HIDE_UNBREAKABLE);
        }
        if (appearance.modelData() >= 0) {
            meta.setCustomModelData(appearance.modelData());
        }
        // Parsed by nobody in commons, so files asking to hide enchantment
        // lines have been showing them for years.
        for (String written : appearance.flags()) {
            ItemFlag flag = Registries.flag(written);
            if (flag == null) {
                problems.found("flag", "there is no item flag called \"" + written + "\"");
                continue;
            }
            meta.addItemFlags(flag);
        }
        if (appearance.model() != null) {
            NamespacedKey key = NamespacedKey.fromString(appearance.model());
            if (key == null) {
                problems.found("item_model",
                        "\"" + appearance.model() + "\" is not a namespace:key");
            } else if (Features.itemModel()) {
                ModernMeta.itemModel(meta, key);
            } else {
                unsupportedOnce(problems, "item_model", "item_model needs Minecraft 1.21.4 or newer;"
                        + " ignored on this server (custom-model-data still works)");
            }
        }
        if (appearance.tooltipStyle() != null) {
            NamespacedKey key = NamespacedKey.fromString(appearance.tooltipStyle());
            if (key == null) {
                problems.found("tooltip_style",
                        "\"" + appearance.tooltipStyle() + "\" is not a namespace:key");
            } else if (Features.tooltipStyle()) {
                ModernMeta.tooltipStyle(meta, key);
            } else {
                unsupportedOnce(problems, "tooltip_style", "tooltip_style needs Minecraft 1.21.2 or newer;"
                        + " ignored on this server");
            }
        }
    }
}
