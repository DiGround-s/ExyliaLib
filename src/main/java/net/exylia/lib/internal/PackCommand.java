package net.exylia.lib.internal;

import net.exylia.lib.pack.ResourcePacks;
import net.exylia.lib.pack.internal.PackServer;
import net.exylia.lib.text.Phrases;
import net.exylia.lib.text.Text;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import revxrsal.commands.annotation.Command;
import revxrsal.commands.annotation.Subcommand;
import revxrsal.commands.bukkit.annotation.CommandPermission;

import java.util.List;

/**
 * {@code /exylialib pack [rebuild]}: the library's resource pack (1.764.0): how it reaches players, what is in it, how
 * many players have it, and what it could not hold.
 */
@Command("exylialib")
@CommandPermission("exylialib.admin")
public final class PackCommand {

    private static final int SHOWN = 10;

    /** The pack's state. */
    @Subcommand("pack")
    public void status(@NotNull CommandSender sender) {
        StringBuilder out = new StringBuilder("{primary}&lRESOURCE PACK");
        ResourcePacks.Mode mode = ResourcePacks.mode();
        out.append("\n").append(Phrases.tr("{letters_black}▎ {letters}Mode{letters_black}: {info}{0}",
                mode.name().toLowerCase(java.util.Locale.ROOT)));
        if (mode == ResourcePacks.Mode.OFF) {
            out.append("\n").append(Phrases.tr("{letters_black}▎ {warning}Off {letters_black}» {letters}set a mode in pack.yml"));
            Text.of(out.toString()).send(sender);
            return;
        }
        String hash = ResourcePacks.hash();
        if (hash == null) {
            out.append("\n").append(Phrases.tr("{letters_black}▎ {warning}Not built yet"));
        } else {
            out.append("\n").append(Phrases.tr("{letters_black}▎ {letters}Hash{letters_black}: {info}{0} {letters_black}» {letters}Size{letters_black}: {info}{1} KB",
                    hash.substring(0, 8), PackServer.size() / 1024));
            out.append("\n").append(Phrases.tr("{letters_black}▎ {letters}Contributors{letters_black}: {info}{0} {letters_black}» {letters}Pictures{letters_black}: {info}{1}",
                    ResourcePacks.contributors().size(), PackServer.glyphCount()));
            out.append("\n").append(Phrases.tr("{letters_black}▎ {letters}Players with it{letters_black}: {success}{0}{letters_black}/{info}{1}",
                    PackServer.holders(), Bukkit.getOnlinePlayers().size()));
        }
        List<String> report = ResourcePacks.report();
        for (String line : report.subList(0, Math.min(SHOWN, report.size()))) {
            out.append("\n{letters_black}  · {warning}").append(Text.escape(line));
        }
        Text.of(out.toString()).send(sender);
    }

    /** Builds the pack again now (it also rebuilds by itself when its content changes). */
    @Subcommand("pack rebuild")
    public void rebuild(@NotNull CommandSender sender) {
        ResourcePacks.rebuildSoon();
        Text.of("{primary}&lRESOURCE PACK\n" + Phrases.tr("{letters_black}▎ {success}Building again {letters_black}» {letters}ready in a few seconds"))
                .send(sender);
    }
}
