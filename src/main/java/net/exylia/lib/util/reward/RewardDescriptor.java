package net.exylia.lib.util.reward;

import net.exylia.lib.input.FormKey;
import net.exylia.lib.input.FormValues;
import net.exylia.lib.input.Inputs;
import net.exylia.lib.input.internal.InsertWindow;
import net.exylia.lib.item.Source;
import net.exylia.lib.text.Lore;
import net.exylia.lib.text.Phrases;
import net.exylia.lib.text.Text;
import net.exylia.lib.util.command.NamedCommands;
import net.exylia.lib.input.FormField;
import net.exylia.lib.util.editor.EditorButton;
import net.exylia.lib.util.editor.EditorDescriptor;
import net.exylia.lib.util.editor.EditorForm;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;

/**
 * How a reward draws and edits itself on screen.
 *
 * <p>Handed to the list editor by {@link PluginRewards#editor}; a plugin does
 * not normally construct one.
 *
 * <h2>Creating a reward is a question</h2>
 * What a reward gives decides what its form can even ask, so the type is chosen
 * first and the form is built around the answer. A command reward is never asked
 * for a stack size, and an item reward is never asked for a currency.
 *
 * @since 1.56.0
 */
public final class RewardDescriptor implements EditorDescriptor<RewardEntry> {

    /** The clipboard bucket rewards share, whichever plugin's editor copied them. */
    public static final String TYPE_KEY = "exylia:rewards";

    /**
     * How long a stored item payload may be.
     *
     * <p>Half of what {@code rewardsJson} holds, so one heavily written item
     * cannot fill a list that has to hold several of them.
     */
    private static final int ITEM_MAX_LENGTH = 4096;

    private static final FormKey<String> NAME = FormKey.text("name");
    private static final FormKey<Boolean> ICON = FormKey.flag("icon");
    private static final FormKey<Boolean> EFFECTS = FormKey.flag("effects");
    private static final FormKey<String> PAYLOAD = FormKey.text("payload");
    private static final FormKey<String> CURRENCY = FormKey.text("currency");
    private static final FormKey<Long> MINIMUM = FormKey.integer("minimum");
    private static final FormKey<Long> MAXIMUM = FormKey.integer("maximum");
    private static final FormKey<BigDecimal> CHANCE = FormKey.decimal("chance");
    private static final FormKey<BigDecimal> WEIGHT = FormKey.decimal("weight");
    private static final FormKey<Long> LIMIT = FormKey.integer("limit");
    private static final FormKey<String> PERMISSION = FormKey.text("permission");
    private static final FormKey<String> CONDITION = FormKey.text("condition");
    private static final FormKey<String> MESSAGE = FormKey.text("message");

    /** The extra answer to "what does it give?" that adds one item reward per item put down. */
    private static final String SEVERAL_ITEMS = "SEVERAL_ITEMS";

    /** The same for commands: one command reward per line typed. */
    private static final String SEVERAL_COMMANDS = "SEVERAL_COMMANDS";

    /** In the edit-all form, what a text field is written as to clear it on every row. */
    private static final String CLEAR = "-";

    private final Plugin plugin;

    /** Whether the list is a draw by weight rather than every reward rolling on its own. */
    private final boolean weighted;

    /** The owning plugin's own lines under each row, drawn fresh every redraw. */
    private final BiFunction<RewardEntry, List<RewardEntry>, List<String>> extraLore;

    /** Whether the form asks for {@link RewardEntry#limit()}, for a plugin that counts it. */
    private final boolean limits;

    RewardDescriptor(Plugin plugin) {
        this(plugin, false, (entry, siblings) -> List.of());
    }

    RewardDescriptor(Plugin plugin, boolean weighted, BiFunction<RewardEntry, List<RewardEntry>, List<String>> extraLore) {
        this(plugin, weighted, extraLore, false);
    }

    RewardDescriptor(Plugin plugin, boolean weighted, BiFunction<RewardEntry, List<RewardEntry>, List<String>> extraLore,
                     boolean limits) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.weighted = weighted;
        this.extraLore = Objects.requireNonNull(extraLore, "extraLore");
        this.limits = limits;
    }

    @Override
    public @Nullable String stepped() {
        return weighted ? Phrases.tr("weight") : null;
    }

    @Override
    public @NotNull RewardEntry step(@NotNull RewardEntry entry, boolean up) {
        return entry.toBuilder().weight(stepWeight(entry.weight(), up)).build();
    }

    /**
     * Orders a weighted list by weight, most common first; pressed again on a
     * list already in that order, rarest first. A button rather than a standing
     * order, so a row never jumps out from under the cursor mid-adjustment.
     */
    static EditorButton<RewardEntry> sortByWeight() {
        return EditorButton.<RewardEntry>of("HOPPER")
                .name(Lore.name(Lore.Tone.INFO, Phrases.tr("List"), Phrases.tr("Sort by weight")))
                .lore(Lore.of(Lore.Tone.INFO).subtitle(Phrases.tr("List action"))
                        .section(Phrases.tr("Information"))
                        .line(Phrases.tr(" {letters}Most common first; press again"))
                        .line(Phrases.tr(" {letters}for the rarest first."))
                        .action(Phrases.tr("Click to sort")).lines())
                .onClick(view -> view.replaceAll(sorted(view.entries())))
                .build();
    }

    static List<RewardEntry> sorted(List<RewardEntry> entries) {
        Comparator<RewardEntry> heaviest = Comparator.comparingDouble(RewardEntry::weight).reversed();
        List<RewardEntry> sorted = new ArrayList<>(entries);
        sorted.sort(heaviest);
        if (sorted.equals(entries)) {
            sorted.sort(heaviest.reversed());
        }
        return sorted;
    }

    /**
     * One click's worth of weight: tenths below 1, then ones, fives and tens, so
     * a legendary at 0.5 and a filler at 300 are both a few clicks from anywhere
     * near them. Never below 0.1, where a reward would stop being drawn at all.
     */
    static double stepWeight(double weight, boolean up) {
        double unit;
        if (up) {
            unit = weight < 1 ? 0.1 : weight < 10 ? 1 : weight < 100 ? 5 : 10;
        } else {
            unit = weight <= 1 ? 0.1 : weight <= 10 ? 1 : weight <= 100 ? 5 : 10;
        }
        double next = Math.round((weight + (up ? unit : -unit)) * 10.0) / 10.0;
        return Math.max(0.1, next);
    }

    @Override
    public @NotNull String label(@NotNull RewardEntry entry) {
        return Lore.name(Lore.Tone.PRIMARY, Phrases.tr("Reward"), entry.displayName());
    }

    @Override
    public @NotNull String icon(@NotNull RewardEntry entry) {
        return entry.resolvedIcon();
    }

    @Override
    public @NotNull List<String> lore(@NotNull RewardEntry entry) {
        return lore(entry, List.of(entry));
    }

    /**
     * The same, plus what this reward is worth against the others.
     *
     * <p>A chance read alone lies by omission: twenty rewards at forty percent
     * and three rewards at forty percent are the same row and a different table.
     * The extra line is each reward's share of everything the list hands out,
     * which is the number an admin is actually balancing.
     */
    @Override
    public @NotNull List<String> lore(@NotNull RewardEntry entry,
                                      @NotNull List<RewardEntry> siblings) {
        List<String> lore = new ArrayList<>(9);
        lore.add(Lore.Tone.PRIMARY.colour() + "✦ " + Phrases.tr("Reward"));
        lore.add(Phrases.tr("  {letters_black}· {letters}Gives{letters_black}: {info}{0}", readable(entry.type())));
        lore.add(Phrases.tr("  {letters_black}· {letters}Value{letters_black}: {highlight}{0}", entry.preview()));
        lore.add("");
        lore.add(Lore.Tone.PRIMARY.colour() + "✦ " + Phrases.tr("Odds"));
        // In a draw the weight already answers how often; a chance below 100 is
        // only shown so an old one can still be found and cleared.
        if (asksChance(entry)) {
            lore.add(Phrases.tr("  {letters_black}· {letters}Chance{letters_black}: {0}", chance(entry)));
        }
        // Where every reward rolls on its own, the weight does nothing and a
        // share of all drops reads as "one of these", which it is not.
        if (weighted) {
            lore.add(Phrases.tr("  {letters_black}· {letters}Weight 🎲{letters_black}: {info}{0}", number(entry.weight())));
            String share = share(entry, siblings, true);
            if (share != null) {
                lore.add(Phrases.tr("  {letters_black}· {letters}Real{letters_black}: {success}{0}% {muted}of all drops",
                        share));
            }
        }
        if (entry.permission() != null || entry.condition() != null) {
            lore.add("");
            lore.add(Lore.Tone.PRIMARY.colour() + "✦ " + Phrases.tr("Only for"));
            if (entry.permission() != null) {
                lore.add(Phrases.tr("  {letters_black}· {letters}Permission{letters_black}: {info}{0}",
                        entry.permission()));
            }
            if (entry.condition() != null) {
                lore.add(Phrases.tr("  {letters_black}· {letters}Condition{letters_black}: {info}{0}",
                        entry.condition()));
            }
        }
        List<String> extra = extraLore.apply(entry, siblings);
        if (!extra.isEmpty()) {
            lore.add("");
            lore.addAll(extra);
        }
        return lore;
    }

    @Override
    public @NotNull RewardEntry create() {
        return RewardEntry.of(RewardType.COMMAND).build();
    }

    /** Asks what the reward gives, then opens the form that fits the answer. */
    @Override
    public @NotNull CompletionStage<Optional<RewardEntry>> create(@NotNull Player viewer) {
        return Inputs.of(plugin).choice(viewer, Phrases.tr("{primary}&lWHAT DOES IT GIVE?"),
                        List.of(RewardType.values()))
                .label(type -> "{primary}&l" + readable(type).toUpperCase(Locale.ROOT))
                .icon(RewardDescriptor::iconOf)
                .key(Enum::name)
                .open()
                .thenApply(result -> result.completed()
                        ? Optional.of(RewardEntry.of(result.value()).build())
                        : Optional.empty());
    }

    /**
     * The same question, with one more answer: several items at once.
     *
     * <p>Picked, it opens a window with five open rows. Every stack put in it
     * becomes its own item reward, at its own stack size, and they are added
     * without a form each: whoever is importing a whole inventory is not asking
     * to be asked thirty times.
     */
    @Override
    public @NotNull CompletionStage<List<RewardEntry>> createAll(@NotNull Player viewer) {
        List<String> answers = new ArrayList<>();
        for (RewardType type : RewardType.values()) {
            answers.add(type.name());
            if (type == RewardType.COMMAND) {
                answers.add(SEVERAL_COMMANDS);
            }
            if (type == RewardType.ITEM) {
                answers.add(SEVERAL_ITEMS);
            }
        }
        return Inputs.of(plugin).choice(viewer, Phrases.tr("{primary}&lWHAT DOES IT GIVE?"), answers)
                .label(answer -> switch (answer) {
                    case SEVERAL_ITEMS -> Phrases.tr("{primary}&lSEVERAL ITEMS");
                    case SEVERAL_COMMANDS -> Phrases.tr("{primary}&lSEVERAL COMMANDS");
                    default -> "{primary}&l" + readable(RewardType.valueOf(answer)).toUpperCase(Locale.ROOT);
                })
                .icon(answer -> switch (answer) {
                    case SEVERAL_ITEMS -> Material.HOPPER;
                    case SEVERAL_COMMANDS -> Material.CHAIN_COMMAND_BLOCK;
                    default -> iconOf(RewardType.valueOf(answer));
                })
                .key(answer -> answer)
                .open()
                .thenCompose(result -> {
                    if (!result.completed()) {
                        return CompletableFuture.completedFuture(List.<RewardEntry>of());
                    }
                    if (result.value().equals(SEVERAL_ITEMS)) {
                        return InsertWindow.openForItems(plugin, viewer, Phrases.tr("{primary}&lINSERT THE ITEMS"))
                                .thenApply(items -> fromItems(viewer, items));
                    }
                    if (result.value().equals(SEVERAL_COMMANDS)) {
                        return Inputs.of(plugin).text(viewer, Phrases.tr("{primary}&lWHAT DO THEY RUN?"))
                                .lines(6)
                                .hint(Phrases.tr("%player_name% is the player, no leading slash; one command per line"))
                                .open()
                                .thenApply(typed -> typed.completed()
                                        ? NamedCommands.lines(typed.value()).stream()
                                                .map(line -> RewardEntry.of(RewardType.COMMAND).command(line).build())
                                                .toList()
                                        : List.<RewardEntry>of());
                    }
                    return CompletableFuture.completedFuture(
                            List.of(RewardEntry.of(RewardType.valueOf(result.value())).build()));
                });
    }

    /** One item reward per stack, skipping any too big to store. */
    private List<RewardEntry> fromItems(Player viewer, List<ItemStack> items) {
        List<RewardEntry> entries = new ArrayList<>(items.size());
        int skipped = 0;
        for (ItemStack item : items) {
            String snapshot = Source.whole(item).raw();
            if (snapshot.length() > ITEM_MAX_LENGTH) {
                skipped++;
                continue;
            }
            entries.add(prefilled(RewardEntry.item(snapshot).build(), customName(item),
                    Source.of(item.getType().name()).label(), item.getAmount()));
        }
        if (!items.isEmpty()) {
            Text.from(plugin, (entries.size() == 1
                            ? Phrases.tr("{success}Added {info}{0} {success}reward.", entries.size())
                            : Phrases.tr("{success}Added {info}{0} {success}rewards.", entries.size()))
                    + (skipped == 0 ? "" : Phrases.tr(" {error}{0} too big to store were left out.", skipped)))
                    .send(viewer);
        }
        return entries;
    }

    @Override
    public boolean editsAll() {
        return true;
    }

    /**
     * One form whose answers land on every reward.
     *
     * <p>Every field starts blank, and a blank field changes nothing: an admin
     * rebalancing chances does not want every permission rewritten with it.
     * A text field written as {@value #CLEAR} empties itself on every row.
     */
    @Override
    public @NotNull CompletionStage<Optional<List<RewardEntry>>> editAll(@NotNull Player viewer,
                                                                         @NotNull List<RewardEntry> entries) {
        String clearHint = Phrases.tr("blank keeps each one; {0} removes it from all", CLEAR);
        EditorForm form = EditorForm.of(plugin, viewer, Phrases.tr("{primary}&lEDIT ALL {0} REWARDS", entries.size()))
                .field(CHANCE, FormField.decimal(CHANCE, Phrases.tr("Chance out of 100")).optional())
                .hint(Phrases.tr("blank keeps each one's own"));
        if (weighted) {
            form.field(WEIGHT, FormField.decimal(WEIGHT, Phrases.tr("Weight against its siblings")).optional())
                    .hint(Phrases.tr("blank keeps each one's own"));
        }
        return form
                .text(PERMISSION, Phrases.tr("Permission needed"), null)
                .hint(clearHint)
                .text(CONDITION, Phrases.tr("Condition"), null, 2)
                .hint(clearHint)
                .text(MESSAGE, Phrases.tr("Message when it lands"), null, 3)
                .hint(clearHint)
                .ask(values -> entries.stream().map(entry -> {
                    RewardEntry.Builder builder = entry.toBuilder();
                    if (values.has(CHANCE)) {
                        builder.chance(values.getDecimal(CHANCE).doubleValue());
                    }
                    if (values.has(WEIGHT)) {
                        builder.weight(values.getDecimal(WEIGHT).doubleValue());
                    }
                    String permission = values.getText(PERMISSION);
                    if (!permission.isBlank()) {
                        builder.permission(cleared(permission));
                    }
                    String condition = values.getText(CONDITION);
                    if (!condition.isBlank()) {
                        builder.condition(cleared(condition));
                    }
                    String message = values.getText(MESSAGE);
                    if (!message.isBlank()) {
                        builder.deliveryMessage(cleared(message));
                    }
                    return builder.build();
                }).toList());
    }

    /** What an edit-all text answer sets: nothing when it is {@value #CLEAR}. */
    private static String cleared(String answer) {
        return answer.strip().equals(CLEAR) ? null : answer;
    }

    @Override
    public @NotNull RewardEntry copy(@NotNull RewardEntry entry) {
        return entry.copy();
    }

    @Override
    public @NotNull String typeKey() {
        return TYPE_KEY;
    }

    /**
     * Whether the reward has the one thing its type needs.
     *
     * <p>A command reward with no command is a row that looks configured and
     * does nothing when it is earned.
     */
    @Override
    public boolean isComplete(@NotNull RewardEntry entry) {
        return switch (entry.type()) {
            case COMMAND -> notBlank(entry.command());
            case ITEM -> notBlank(entry.itemSnapshot());
            case MESSAGE -> notBlank(entry.message());
            case ECONOMY, EXPERIENCE, POTION -> notBlank(entry.value());
        };
    }

    /**
     * One window with every field this reward's type has.
     *
     * <p>An item reward is asked for its item only when it has none: a reward
     * being created has nothing to edit yet, while one that already holds an
     * item is edited like the rest and re-picks it through the same flag the
     * other types change their icon with.
     */
    @Override
    public @NotNull CompletionStage<Optional<RewardEntry>> edit(@NotNull Player viewer,
                                                                @NotNull RewardEntry entry) {
        if (entry.type() == RewardType.ITEM && !notBlank(entry.itemSnapshot())) {
            return pickItem(viewer, entry, true)
                    .thenCompose(picked -> picked.isPresent()
                            ? form(viewer, picked.get())
                            : CompletableFuture.completedFuture(Optional.<RewardEntry>empty()));
        }
        return form(viewer, entry);
    }

    /**
     * Asks what the reward hands out.
     *
     * <p>Whole, not as an icon: this is the item the player is handed, so the
     * name it was given and the lore under it are the reward rather than
     * decoration a screen will write again. The room is the column's:
     * rewardsJson holds 8192 characters for the whole list.
     *
     * @return the reward carrying the picked item, or empty when nothing was picked
     */
    private CompletionStage<Optional<RewardEntry>> pickItem(Player viewer, RewardEntry entry, boolean creating) {
        AtomicReference<ItemStack> inserted = new AtomicReference<>();
        return Inputs.of(plugin).icon(viewer, Phrases.tr("{primary}&lWHAT ITEM?"))
                .wholeItem()
                .maxLength(ITEM_MAX_LENGTH)
                .inserted(inserted::set)
                .open()
                .thenApply(icon -> {
                    if (!icon.completed()) {
                        return Optional.empty();
                    }
                    RewardEntry picked = entry.toBuilder().itemSnapshot(icon.value()).build();
                    if (!creating) {
                        return Optional.of(picked);
                    }
                    ItemStack item = inserted.get();
                    return Optional.of(item == null
                            ? prefilled(picked, null, Source.of(icon.value()).label(), 1)
                            : prefilled(picked, customName(item),
                                    Source.of(item.getType().name()).label(), item.getAmount()));
                });
    }

    /**
     * A reward just made from an item, opening on what that item is.
     *
     * <p>A create with a real starting value is prefilled: the name the item
     * was given, or its material read as words, and as many as were put in.
     * The name only labels the reward on screen; the item handed over keeps
     * its own.
     *
     * @param entry      the reward carrying the item
     * @param customName the item's own name in Exylia text, or {@code null}
     * @param fallback   what the item reads as without one, such as {@code Blaze Rod}
     * @param amount     how many were put in
     * @return the reward, named and counted unless it already was named
     */
    static RewardEntry prefilled(RewardEntry entry, @Nullable String customName, String fallback, int amount) {
        RewardEntry.Builder builder = entry.toBuilder().fixedAmount(Math.max(1, amount));
        if (!notBlank(entry.name())) {
            builder.name(notBlank(customName) ? customName : blankToNull(fallback));
        }
        return builder.build();
    }

    /**
     * An item's own name, written so it reads back the same.
     *
     * <p>MiniMessage is what Exylia text parses underneath, so the gradient or
     * colours the name carries survive the trip. The root's italic is dropped:
     * it is the client's default for a renamed item, not a choice.
     */
    private static @Nullable String customName(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (meta == null || !meta.hasDisplayName()) {
            return null;
        }
        Component name = meta.displayName();
        return name == null ? null : MiniMessage.miniMessage()
                .serialize(name.decoration(TextDecoration.ITALIC, TextDecoration.State.NOT_SET));
    }

    private CompletionStage<Optional<RewardEntry>> form(Player viewer, RewardEntry entry) {
        boolean isItem = entry.type() == RewardType.ITEM;
        EditorForm form = EditorForm.of(plugin, viewer, Phrases.tr("{primary}&lEDIT REWARD"))
                .text(NAME, Phrases.tr("Display name"), entry.name(), 2)
                .flag(ICON, isItem ? Phrases.tr("Change the item") : Phrases.tr("Change the icon"), false)
                .hint(iconHint(entry));

        boolean potion = entry.type() == RewardType.POTION;
        boolean payload = !isItem && !potion;
        if (potion) {
            // Picked on the effect screen, never typed: several at once, levels as the game shows them.
            form.flag(EFFECTS, Phrases.tr("Change the effects"), effectsOf(entry).isBlank())
                    .hint(Phrases.tr("now {0}; the effect list opens after submitting",
                            net.exylia.lib.util.Effects.describe(effectsOf(entry))));
        }
        if (payload) {
            form.text(PAYLOAD, payloadLabel(entry.type()), payloadOf(entry), payloadLines(entry.type()))
                    .hint(payloadHint(entry.type()));
        }
        if (entry.type() == RewardType.ECONOMY) {
            form.currency(CURRENCY, Phrases.tr("Currency"), entry.currency());
        }
        boolean counted = entry.type() == RewardType.ITEM || entry.type() == RewardType.EXPERIENCE;
        if (counted) {
            form.integer(MINIMUM, Phrases.tr("Least amount"), low(entry))
                    .integer(MAXIMUM, Phrases.tr("Most amount"), high(entry));
        }
        if (asksChance(entry)) {
            form.decimal(CHANCE, Phrases.tr("Chance out of 100"), BigDecimal.valueOf(entry.chance()));
        }
        if (weighted) {
            form.decimal(WEIGHT, Phrases.tr("Weight against its siblings"), BigDecimal.valueOf(entry.weight()));
        }
        if (limits) {
            form.integer(LIMIT, Phrases.tr("Copies in total, every player (0 for no limit)"), entry.limit());
        }
        form.text(PERMISSION, Phrases.tr("Permission needed (blank for none)"), entry.permission())
                .text(CONDITION, Phrases.tr("Condition (blank for none)"), entry.condition(), 2)
                .text(MESSAGE, Phrases.tr("Message when it lands (blank for none)"), entry.deliveryMessage(), 3)
                .hint(textHint());

        boolean withPayload = payload;
        boolean withAmounts = counted;
        boolean withCurrency = entry.type() == RewardType.ECONOMY;
        return form.<Draft>ask(values -> new Draft(
                        rebuild(entry, values, withPayload, withAmounts, withCurrency),
                        values.getBoolean(ICON), potion && values.getOr(EFFECTS, false)))
                .thenCompose(draft -> {
                    if (draft.isEmpty()) return CompletableFuture.completedFuture(Optional.<RewardEntry>empty());
                    Draft answered = draft.get();
                    CompletionStage<RewardEntry> withEffects = answered.effects()
                            ? pickEffects(viewer, answered.entry())
                            : CompletableFuture.completedFuture(answered.entry());
                    return withEffects.thenCompose(edited -> answered.pick()
                            ? pickIcon(viewer, edited)
                            : CompletableFuture.completedFuture(Optional.of(edited)));
                });
    }

    /** What the form answered, and whether the effect and icon questions follow it. */
    private record Draft(RewardEntry entry, boolean pick, boolean effects) {
    }

    /** The potion effects, on the effect screen; backing out keeps what it had. */
    private CompletionStage<RewardEntry> pickEffects(Player viewer, RewardEntry entry) {
        return net.exylia.lib.util.Effects.edit(plugin, viewer, Phrases.tr("{primary}&lWHAT EFFECTS?"), effectsOf(entry))
                .thenApply(edited -> edited.map(lines -> entry.toBuilder().value(blankToNull(lines)).build())
                        .orElse(entry));
    }

    /**
     * Asks what the reward is drawn as.
     *
     * <p>Asked after the form and only when it was asked for: an icon is picked,
     * not typed, so it cannot be a field, and a picker in front of every edit is
     * a window nobody wanted. A cancelled pick keeps the rest of the edit rather
     * than throwing the form away.
     */
    private CompletionStage<Optional<RewardEntry>> pickIcon(Player viewer, RewardEntry entry) {
        if (entry.type() == RewardType.ITEM) {
            // The item is the icon for this type, so the flag changes the
            // reward itself rather than a picture hung in front of it.
            return pickItem(viewer, entry, false).thenApply(picked -> Optional.of(picked.orElse(entry)));
        }
        return Inputs.of(plugin).icon(viewer, Phrases.tr("{primary}&lWHAT ICON?"))
                .open()
                .thenApply(result -> Optional.of(result.completed()
                        ? entry.toBuilder().icon(result.value()).build()
                        : entry));
    }

    /** What the reward is drawn as now, said in a line a tooltip can hold. */
    private static String iconHint(RewardEntry entry) {
        String icon = entry.resolvedIcon();
        String now = icon.length() > 32
                ? Phrases.tr("a custom item")
                : icon.toLowerCase(Locale.ROOT).replace('_', ' ');
        return Phrases.tr("now {0}; a picker opens after submitting", now);
    }

    private static RewardEntry rebuild(RewardEntry entry, FormValues values,
                                       boolean payload, boolean amounts, boolean currency) {
        RewardEntry.Builder builder = entry.toBuilder()
                .name(blankToNull(values.getText(NAME)))
                .permission(blankToNull(values.getText(PERMISSION)))
                .condition(blankToNull(values.getText(CONDITION)))
                .deliveryMessage(blankToNull(values.getText(MESSAGE)));
        if (values.has(CHANCE)) {
            builder.chance(values.getDecimal(CHANCE).doubleValue());
        }
        if (values.has(WEIGHT)) {
            builder.weight(values.getDecimal(WEIGHT).doubleValue());
        }
        if (values.has(LIMIT)) {
            builder.limit((int) Math.max(0, Math.min(Integer.MAX_VALUE, values.getLong(LIMIT))));
        }

        if (payload) {
            String written = values.getText(PAYLOAD);
            switch (entry.type()) {
                case COMMAND -> builder.command(blankToNull(written));
                case MESSAGE -> builder.message(blankToNull(written));
                default -> builder.value(blankToNull(written));
            }
        }
        if (currency) {
            builder.currency(EditorForm.currencyOf(values, CURRENCY));
        }
        if (amounts) {
            int least = (int) Math.max(1, values.getLong(MINIMUM));
            int most = (int) Math.max(1, values.getLong(MAXIMUM));
            if (least == most) {
                builder.fixedAmount(least);
            } else {
                builder.amountBetween(least, most);
            }
        }
        return builder.build();
    }

    // ------------------------------------------------------------------

    private static String payloadLabel(RewardType type) {
        return switch (type) {
            case COMMAND -> Phrases.tr("Command the console runs");
            case MESSAGE -> Phrases.tr("Message to send");
            case ECONOMY -> Phrases.tr("How much money");
            case EXPERIENCE -> Phrases.tr("How much experience");
            case POTION -> Phrases.tr("Effects");
            case ITEM -> Phrases.tr("Item");
        };
    }

    /**
     * What a valid payload looks like, for the fields where the label leaves it
     * open. A command that guesses {@code %player%} runs, does nothing, and is
     * only found much later; the note costs a line and saves that.
     */
    private static String payloadHint(RewardType type) {
        return switch (type) {
            case COMMAND -> Phrases.tr("%player_name% is the player, no leading slash");
            case MESSAGE -> textHint();
            default -> null;
        };
    }

    /** Commands and messages carry markup and placeholders; amounts do not. */
    private static int payloadLines(RewardType type) {
        return switch (type) {
            case COMMAND, MESSAGE -> 3;
            default -> 1;
        };
    }

    private static String payloadOf(RewardEntry entry) {
        return switch (entry.type()) {
            case COMMAND -> entry.command();
            case MESSAGE -> entry.message();
            default -> entry.value();
        };
    }

    /** A potion reward's effect lines; one being created has none yet, so its value is still null. */
    private static String effectsOf(RewardEntry entry) {
        return entry.value() == null ? "" : entry.value();
    }

    private static long low(RewardEntry entry) {
        return entry.isRanged() ? entry.minAmount() : Math.max(1, entry.itemAmount());
    }

    private static long high(RewardEntry entry) {
        return entry.isRanged() ? entry.maxAmount() : Math.max(1, entry.itemAmount());
    }

    /** Whether the chance is a knob of its own here, rather than noise beside the weight. */
    private boolean asksChance(RewardEntry entry) {
        return !weighted || entry.chance() < RewardEntry.ALWAYS;
    }

    private static String chance(RewardEntry entry) {
        return entry.isGuaranteed()
                ? Phrases.tr("{success}always")
                : "{highlight}" + number(entry.chance()) + "%";
    }

    /**
     * A reward's share of everything the list gives out, as a percentage.
     *
     * <p>Rewards roll independently, so a reward's chance is its expected count
     * and the shares are those counts normalised. Nothing is drawn for a list of
     * one &mdash; the answer is always a hundred percent &mdash; nor for a list
     * nothing can ever drop out of.
     *
     * <p>In a weighted draw a reward is first picked by its weight and then
     * passes its chance, so what it is worth is weight times chance.
     *
     * @return the share, or {@code null} when there is no useful one
     */
    static String share(RewardEntry entry, List<RewardEntry> siblings, boolean weighted) {
        if (siblings.size() < 2) {
            return null;
        }
        double total = 0.0;
        for (RewardEntry sibling : siblings) {
            total += worth(sibling, weighted);
        }
        if (total <= 0.0) {
            return null;
        }
        return number(Math.round(worth(entry, weighted) * 1000.0 / total) / 10.0);
    }

    private static double worth(RewardEntry entry, boolean weighted) {
        double chance = Math.max(0.0, entry.chance());
        return weighted ? chance * Math.max(0.0, entry.weight()) : chance;
    }

    private static String number(double value) {
        return value == Math.floor(value) ? String.valueOf((long) value) : String.valueOf(value);
    }

    private static String readable(RewardType type) {
        return switch (type) {
            case COMMAND -> Phrases.tr("command");
            case ITEM -> Phrases.tr("item");
            case MESSAGE -> Phrases.tr("message");
            case ECONOMY -> Phrases.tr("economy");
            case EXPERIENCE -> Phrases.tr("experience");
            case POTION -> Phrases.tr("potion");
        };
    }

    private static String textHint() {
        return Phrases.tr("%player_name% and colour codes work");
    }

    private static Material iconOf(RewardType type) {
        Material material = Material.matchMaterial(type.defaultIcon());
        return material == null ? Material.PAPER : material;
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
