package net.exylia.lib.display;

import net.exylia.lib.config.Comment;
import net.exylia.lib.config.Key;

/**
 * The ceiling on what display effects may cost a server.
 *
 * <p>Generated as {@code plugins/ExyliaLib/displays.yml} on first start. One
 * file for every Exylia plugin that draws, because what a client can be sent is
 * a fact about the server rather than about the plugin that happened to send
 * it.
 *
 * <h2>Why the budget counts viewers</h2>
 * A display costs one spawn, one state and a handful of pose packets
 * <em>per player who can see it</em>. Two hundred displays in an empty corner
 * of the map are nothing; the same two hundred with thirty players around them
 * are six thousand entities on clients that also have a fight to render. The
 * budget is therefore displays multiplied by their viewers, which is the number
 * that actually reaches the network.
 *
 * @param maxViewerDisplays how many display-viewer pairs may exist at once
 * @param maxPerEffect      how many displays one shape may put on screen
 * @param maxModelParts     how many model cubes multiplied by their viewers may
 *                          be drawn before viewers are drawn as if from further
 *                          away (since 1.317.0)
 * @param modelBudgetFull   per viewer, how many of the nearest budgeted models (pets) are drawn
 *                          in full (since 1.728.0)
 * @param modelBudgetHead   per viewer, how many budgeted models after those are drawn as only
 *                          their head; the rest are not drawn to them (since 1.728.0)
 * @since 1.90.0
 */
@Comment("What display effects are allowed to cost.")
@Comment("")
@Comment("Kill, hit and arrow effects draw solid blocks and items through")
@Comment("packets. They are free for the server to simulate — nothing is")
@Comment("ticked, nothing is saved — but every one of them is sent to every")
@Comment("player close enough to see it, and that is what these limits are")
@Comment("about.")
@Comment("")
@Comment("Run /exylialib reload after editing. No restart is needed.")
public record DisplaySettings(

        @Key("max-viewer-displays")
        @Comment("The ceiling on display-viewer pairs on the whole server.")
        @Comment("One display seen by thirty players counts as thirty.")
        @Comment("Effects that would go over it are dropped, so a crowded")
        @Comment("arena loses the tail of an effect instead of the tick rate.")
        @Comment("Set it to 0 to remove the ceiling entirely.")
        int maxViewerDisplays,

        @Key("max-per-effect")
        @Comment("The ceiling on how many displays a single shape may draw.")
        @Comment("A ring written with points:500 is a mistake in a file, not")
        @Comment("a design; this catches it before it reaches a client.")
        int maxPerEffect,

        @Key("max-model-parts")
        @Comment("The ceiling on model cubes multiplied by the players drawing")
        @Comment("them. Past three quarters of it every viewer is drawn as if")
        @Comment("further away: fewer cubes, fewer poses. Nothing is refused.")
        @Comment("Set it to 0 to remove the ceiling entirely.")
        int maxModelParts,

        @Key("model-budget-full")
        @Comment("Models that take part in a budget (pets): each player sees")
        @Comment("their own and the nearest ones in full, up to this many.")
        int modelBudgetFull,

        @Key("model-budget-head")
        @Comment("After those, this many more are drawn as only their head.")
        @Comment("Any further are not drawn to that player at all.")
        int modelBudgetHead
) {

    /**
     * The Exylia defaults.
     *
     * <p>Twenty thousand pairs is roughly six large kill effects playing at
     * once in front of thirty players, or a great many more in front of two.
     * A hundred and twenty-eight per shape is above every effect the ecosystem
     * ships and below anything that could be meant seriously.
     */
    public DisplaySettings() {
        this(20_000, 128, 30_000, 6, 10);
    }

    /**
     * The three limits before models had a budget per viewer.
     *
     * @param maxViewerDisplays how many display-viewer pairs may exist at once
     * @param maxPerEffect      how many displays one shape may put on screen
     * @param maxModelParts     how many model cubes multiplied by their viewers may be drawn
     */
    public DisplaySettings(int maxViewerDisplays, int maxPerEffect, int maxModelParts) {
        this(maxViewerDisplays, maxPerEffect, maxModelParts, 6, 10);
    }

    /**
     * The two limits before models had one of their own.
     *
     * @param maxViewerDisplays how many display-viewer pairs may exist at once
     * @param maxPerEffect      how many displays one shape may put on screen
     */
    public DisplaySettings(int maxViewerDisplays, int maxPerEffect) {
        this(maxViewerDisplays, maxPerEffect, 30_000);
    }
}
