package net.exylia.lib.command.lamp;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A {@code String} argument that is one of a set the plugin registered on {@link ExyliaLamp} under this name.
 *
 * <pre>{@code
 * ExyliaLamp.of(plugin).ids("species", () -> catalogue.ids()).build();
 *
 * @Subcommand("give pet")
 * public void give(CommandSender sender, Player target, @Ids("species") String species) { ... }
 * }</pre>
 *
 * <p>Tab suggests the set filtered to what is typed; a value outside it is refused with the library's message and
 * the closest accepted values; the handler gets the value as the set spells it, whatever casing was typed. The set
 * is read on every keystroke and every run, so ids added by a reload are there at once.
 *
 * <p>On a {@code List<String>} it also takes {@code all} or {@code *}: the whole set as this sender sees it (a
 * member named {@code all} still means itself). One typed id arrives as a list of one. Since 1.733.0.
 *
 * <p>Only for a plugin whose Lamp comes from {@link ExyliaLamp}. An unregistered name fails when the command is
 * registered, not when a player types it.
 *
 * @since 1.730.0
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.PARAMETER)
public @interface Ids {

    /** The name the set was registered under with {@link ExyliaLamp#ids}. */
    String value();
}
