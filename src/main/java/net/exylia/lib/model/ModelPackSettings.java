package net.exylia.lib.model;

import net.exylia.lib.config.Comment;
import net.exylia.lib.config.Key;

/**
 * How Blockbench models reach players: {@code plugins/ExyliaLib/models.yml}.
 *
 * @param modelPack {@code off}, {@code send} or {@code external}; see {@link ModelPack}
 * @param port      the port the library serves the pack on, for {@code send}
 * @param url       the address players download it from, for {@code send}: {@code http://host:port}
 * @since 1.728.0
 */
@Comment("How Blockbench models are drawn.")
@Comment("")
@Comment("Without a resource pack every cube of a model is a block, item or")
@Comment("head display. With one, every bone is a single item display that")
@Comment("holds all its cubes with their real textures: a pet goes from")
@Comment("about 25-57 entities a player to about 6-10, and looks exactly")
@Comment("like it does in Blockbench. Players without the pack (Bedrock,")
@Comment("older than 1.21.4, or who declined it) keep seeing the cubes.")
@Comment("")
@Comment("Since ExyliaLib 1.764.0 the models are one part of the library's")
@Comment("resource pack, set in pack.yml. The keys below apply while the")
@Comment("mode in pack.yml is off.")
@Comment("")
@Comment("Run /exylialib reload after editing. No restart is needed.")
public record ModelPackSettings(

        @Key("model-pack")
        @Comment("off: no pack, every model is drawn from cubes (the default).")
        @Comment("send: the library serves the pack itself on the port below")
        @Comment("  and offers it to every Java 1.21.4+ player as they join.")
        @Comment("  It is optional: a player who declines sees the cubes.")
        @Comment("external: the pack is written to plugins/ExyliaLib/model-pack.zip")
        @Comment("  for you to merge into the server's own resource pack.")
        @Comment("  Every Java 1.21.4+ player is then drawn the pack models, so")
        @Comment("  merge it again whenever a model changes.")
        @Comment("Needs a 1.21.4 or newer server; on older ones it stays off.")
        String modelPack,

        @Key("model-pack-port")
        @Comment("send: the port the pack is served on. Open it to players.")
        int port,

        @Key("model-pack-url")
        @Comment("send: the address players download the pack from, the")
        @Comment("server's public address and the port above, for example")
        @Comment("http://play.example.com:8163. Nothing is sent while empty.")
        String url
) {

    /** Off, ready to serve on port 8163 when turned on. */
    public ModelPackSettings() {
        this("off", 8163, "");
    }
}
