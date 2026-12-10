package net.exylia.lib.request;

import net.exylia.lib.config.Comment;

import java.util.List;

/**
 * Everything {@link Requests} tells players, as lines a plugin owns.
 *
 * <p>Like {@code LobbyMessages}, the library writes none of it to a file: a plugin embeds this
 * record in its own messages record (one per kind of request, with its own title and wording) and
 * passes it to {@link Requests#of}. Lines go through the plugin's {@code %prefix%}; a blank line
 * sends nothing. {@code %player%} is the other side of the request, {@code %command%} the root
 * command, and every line also gets the values passed with {@link Requests#send(org.bukkit.entity.Player,
 * org.bukkit.entity.Player, Object, net.exylia.lib.text.Values)}.
 *
 * @param self          refused: the sender asked themselves
 * @param alreadySent   refused: one from the same sender to the same player still waits
 * @param sent          to the sender, once it is out
 * @param request       to the receiver, a centred block; {@code %accept%} and {@code %decline%} are
 *                      the buttons, {@code %time%} how long it waits
 * @param acceptButton  the accept button's label
 * @param acceptHover   what hovering it says
 * @param declineButton the decline button's label
 * @param declineHover  what hovering it says
 * @param none          refused: no request from {@code %player%} waits
 * @param accepted      to the sender, once it was accepted
 * @param youAccepted   to the receiver, once they accepted
 * @param declined      to the sender, once it was declined
 * @param youDeclined   to the receiver, once they declined
 * @param cancelled     to the receiver, when the sender withdrew it
 * @param youCancelled  to the sender, when they withdrew it
 * @param nothingSent   refused: the sender has no request out to withdraw
 * @param expired       to the sender, when nobody answered in time
 * @param expiredTarget to the receiver, when they did not answer in time
 * @since 1.785.0
 */
public record RequestMessages(
        @Comment("Sending. %player% is the receiver.")
        String self,
        String alreadySent,
        String sent,
        @Comment("The request, a centred block. %player% sent it, %accept% and %decline% are the buttons below,")
        @Comment("%time% is how long it waits.")
        List<String> request,
        String acceptButton,
        String acceptHover,
        String declineButton,
        String declineHover,
        @Comment("Answering. %player% is the other side.")
        String none,
        String accepted,
        String youAccepted,
        String declined,
        String youDeclined,
        @Comment("Withdrawing and running out of time.")
        String cancelled,
        String youCancelled,
        String nothingSent,
        String expired,
        String expiredTarget) {

    private static final String NO = "[sound:ENTITY_VILLAGER_NO|0.7|1]%prefix% ";
    private static final String YES = "[sound:ENTITY_EXPERIENCE_ORB_PICKUP|0.7|1]%prefix% ";

    /** The library's English lines, worded for a generic request. */
    public RequestMessages() {
        this(NO + "{error}You cannot send a request to yourself.",
                NO + "{error}Your request to {highlight}%player% {error}is still waiting.",
                YES + "{letters}Request sent to {highlight}%player%{letters}.",
                List.of("[center; sound:BLOCK_NOTE_BLOCK_PLING|0.7|1.6]&f",
                        "[center]{primary}&lREQUEST",
                        "[center]{highlight}%player% {letters}sent you a request.",
                        "[center]{muted}It waits {info}%time% ⌚",
                        "[center]&f",
                        "[center]%accept% {letters_black}· %decline%",
                        "[center]&f"),
                "{success}&l[✔ ACCEPT]",
                "{letters}Click to accept",
                "{error}&l[✘ DECLINE]",
                "{letters}Click to decline",
                NO + "{error}You have no request from {highlight}%player%{error}.",
                YES + "{highlight}%player% {letters}accepted your request.",
                "",
                NO + "{highlight}%player% {error}declined your request.",
                "%prefix% {letters}You declined {highlight}%player%{letters}'s request.",
                NO + "{highlight}%player% {error}withdrew their request.",
                "%prefix% {letters}You withdrew your request to {highlight}%player%{letters}.",
                NO + "{error}You have no request waiting.",
                NO + "{error}Your request to {highlight}%player% {error}expired.",
                NO + "{error}The request from {highlight}%player% {error}expired.");
    }

    /** Copies the block. */
    public RequestMessages {
        request = request == null ? List.of() : List.copyOf(request);
    }

    /** The library's English lines; the same as {@code new RequestMessages()}. */
    public static RequestMessages defaults() {
        return new RequestMessages();
    }
}
