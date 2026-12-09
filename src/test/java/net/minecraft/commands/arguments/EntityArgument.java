package net.minecraft.commands.arguments;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;

/** Stands in for the server's class, which Lamp's Bukkit argument types look up by name on start. */
public final class EntityArgument implements ArgumentType<Object> {

    EntityArgument(boolean single, boolean playersOnly) {
    }

    @Override
    public Object parse(StringReader reader) {
        return reader.readUnquotedString();
    }
}
