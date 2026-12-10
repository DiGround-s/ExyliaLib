package net.exylia.lib.config;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A credential: a password, a token, a webhook URL, a connection string with a user in it.
 * Kept in the file and read as usual, but never shown on the in-game settings screens, never
 * sent to the web editor and never taken back from it (a value the browser sends for it is
 * dropped and the file keeps its own).
 *
 * <pre>{@code
 * public record Settings(
 *         @Comment("The Discord webhook reports go to.") @Secret String webhook) { ... }
 * }</pre>
 *
 * @since 1.785.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.RECORD_COMPONENT)
public @interface Secret {
}
