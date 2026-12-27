package net.exylia.lib.config.internal;

import org.jetbrains.annotations.NotNull;

import java.util.regex.Pattern;

/**
 * Where a menu file may take a block from a component. Here rather than beside the component reader because the merge
 * of new defaults, a layer below menus, needs the same answer.
 */
public final class MenuBlocks {

    /** The key naming the component a block is taken from. */
    public static final String USE = "use";

    /** The blocks the loader reads an item or the arrows from. */
    private static final Pattern BLOCK = Pattern.compile("items\\.[^.]+|filler\\.(global|border|pagination|custom\\.[^.]+)"
            + "|(pagination|sections\\.[^.]+)\\.(filler|[^.]*templates?|navigation(\\.(previous|next)(\\.muted)?)?)");

    private MenuBlocks() {
    }

    /** Whether {@link #USE} names a component in the block at a dotted path. Anywhere else it is a plugin's own key. */
    public static boolean takesComponent(@NotNull String path) {
        return BLOCK.matcher(path).matches();
    }
}
