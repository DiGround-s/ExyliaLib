package net.exylia.lib.command.lamp.internal;

import net.exylia.lib.command.lamp.Suggestions;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import revxrsal.commands.Lamp;
import revxrsal.commands.annotation.list.AnnotationList;
import revxrsal.commands.autocomplete.AsyncSuggestionProvider;
import revxrsal.commands.autocomplete.SuggestionProvider;
import revxrsal.commands.command.CommandActor;

import java.lang.reflect.Type;

/** Cuts every suggestion provider down to what is typed; see {@link LampGlue} for why it lives here. */
@ApiStatus.Internal
public final class Filtering<A extends CommandActor> implements SuggestionProvider.Factory<A> {

    @Override
    public @Nullable SuggestionProvider<A> create(@NotNull Type type,
                                                  @NotNull AnnotationList annotations,
                                                  @NotNull Lamp<A> lamp) {
        SuggestionProvider<A> source = lamp.findNextSuggestionProvider(type, annotations, this, lamp);
        // Nothing behind this factory suggests anything for this argument,
        // so it is left alone: Brigadier's own argument type goes on
        // suggesting — and filtering — the way the client expects.
        if (source.equals(SuggestionProvider.empty())) {
            return null;
        }
        if (source instanceof AsyncSuggestionProvider<?>) {
            @SuppressWarnings("unchecked")
            AsyncSuggestionProvider<A> async = (AsyncSuggestionProvider<A>) source;
            // Still answered off the main thread: a provider that reads a
            // database must not start doing it inside the tab key.
            return SuggestionProvider.fromAsync(context -> async.getSuggestionsAsync(context)
                    .thenApply(values -> Suggestions.matching(context.input().source(), values)));
        }
        return context -> Suggestions.matching(context.input().source(), source.getSuggestions(context));
    }
}
