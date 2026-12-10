package net.exylia.lib.pack;

import net.exylia.lib.config.Comment;
import net.exylia.lib.config.Key;

/**
 * The library's optional resource pack: {@code plugins/ExyliaLib/pack.yml}.
 *
 * @param mode   {@code off}, {@code send} or {@code external}; see {@link ResourcePacks}
 * @param port   the port the library serves the pack on, for {@code send}
 * @param url    the address players download it from, for {@code send}: {@code http://host:port}
 * @param prompt the line the client's pack prompt shows, for {@code send}; empty for none
 * @param pictures         screen and HUD pictures drawn as one character each
 * @param chestBackgrounds chest menus drawn over a background, frame panes hidden
 * @since 1.764.0
 */
@Comment("The optional resource pack that lets ExyliaLib draw with fewer")
@Comment("entities: one item display per model bone instead of one per cube,")
@Comment("one character per screen picture instead of one per pixel.")
@Comment("")
@Comment("Everything keeps working without it. Players without the pack")
@Comment("(Bedrock, clients older than 1.21.4, or who declined it) are drawn")
@Comment("the vanilla way, decided player by player.")
@Comment("")
@Comment("While mode is off here, the model-pack keys of models.yml still")
@Comment("apply, as they did before this file existed.")
@Comment("")
@Comment("Run /exylialib reload after editing. No restart is needed.")
public record PackSettings(

        @Key("mode")
        @Comment("off: no pack (the default).")
        @Comment("send: the library serves the pack itself on the port below")
        @Comment("  and offers it to every Java 1.21.4+ player as they join.")
        @Comment("  It is optional and stacks beside the server's own pack.")
        @Comment("external: the pack is written to plugins/ExyliaLib/pack.zip")
        @Comment("  and unzipped in plugins/ExyliaLib/pack/ for you to merge")
        @Comment("  into the server's own pack. With Nexo it is copied into")
        @Comment("  Nexo's external_packs folder by itself.")
        @Comment("Needs a 1.21.4 or newer server; on older ones it stays off.")
        String mode,

        @Key("port")
        @Comment("send: the port the pack is served on. Open it to players.")
        int port,

        @Key("url")
        @Comment("send: the address players download the pack from, the")
        @Comment("server's public address and the port above, for example")
        @Comment("http://play.example.com:8163. Nothing is sent while empty.")
        String url,

        @Key("prompt")
        @Comment("send: the line shown on the client's download prompt.")
        @Comment("Empty for the client's own text.")
        String prompt,

        @Key("pictures")
        @Comment("Screen and HUD pictures drawn as one character each instead")
        @Comment("of one character per pixel.")
        boolean pictures,

        @Key("chest-backgrounds")
        @Comment("Chest menus drawn over a background in the server's palette,")
        @Comment("their frame panes hidden: the client's own cursor, no entities.")
        boolean chestBackgrounds
) {

    /** Off, ready to serve on port 8163 when turned on, every part on. */
    public PackSettings() {
        this("off", 8163, "", "", true, true);
    }
}
