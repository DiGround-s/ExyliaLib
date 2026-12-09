package net.minecraft.commands.arguments.coordinates;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;

/** Stands in for the server's class, which Lamp's Bukkit argument types look up by name on start. */
public final class BlockPosArgument implements ArgumentType<Object> {

    BlockPosArgument() {
    }

    @Override
    public Object parse(StringReader reader) {
        return reader.readUnquotedString();
    }
}
