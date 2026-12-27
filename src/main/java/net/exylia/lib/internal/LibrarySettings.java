package net.exylia.lib.internal;

import net.exylia.lib.ExyliaLib;
import net.exylia.lib.config.Comment;
import net.exylia.lib.config.Key;
import net.exylia.lib.config.Configs;
import net.exylia.lib.config.Languages;
import net.exylia.lib.config.Time;

/**
 * Runtime settings for ExyliaLib itself.
 *
 * <p>Generated as {@code plugins/ExyliaLib/config.yml} on first start.
 * Controls whether the library checks for updates after the server is up.
 *
 * @since 1.6.0
 */
@Comment("ExyliaLib runtime settings.")
@Comment("")
@Comment("auto-update: when true (default), the library checks for a newer")
@Comment("version after startup and stages it for the next restart.")
@Comment("Set to false if you prefer to update manually.")
@Comment("")
@Comment("auto-update-major: whether a new major version (1.x to 2.0) may install")
@Comment("itself too. It is the only kind of update that may need newer versions of")
@Comment("your plugins, so it is off: the console says when there is one.")
@Comment("")
@Comment("update-check-minutes: how often to look again while the server runs.")
@Comment("The staged jar is applied on the next restart either way; checking")
@Comment("periodically means a server that crashes instead of stopping still")
@Comment("has the newest version waiting. 0 disables the periodic check and")
@Comment("leaves only the ones at startup and shutdown.")
@Comment("")
@Comment("debug: turns on the detail lines of every Exylia plugin at once.")
@Comment("Leave it false in production; turn it on to diagnose a problem")
@Comment("without editing each plugin's own config.")
@Comment("")
@Comment("small-text: draws every line in small capitals, so WELCOME reaches")
@Comment("the screen as \u1D21\u1D07\u029F\u1D04\u1D0F\u1D0D\u1D07. Applies to every message, item name,")
@Comment("lore, scoreboard and hologram of every Exylia plugin at once. This")
@Comment("is the Exylia look, so it is on by default; set it to false for a")
@Comment("server that wants ordinary capitals.")
@Comment("Values a plugin substitutes are left alone: a player named Steve")
@Comment("stays Steve, and a number stays a number.")
@Comment("")
@Comment("text-shadow: the drop shadow under every line of every Exylia")
@Comment("plugin — messages, item names, lore, scoreboards, holograms.")
@Comment("  #rrggbb    one colour under every line")
@Comment("  #rrggbbaa  the same, saying how strong it is")
@Comment("  auto       a quarter of each letter\'s own colour, so a gradient")
@Comment("             casts a gradient; what vanilla does")
@Comment("  auto:0.4   the same, keeping 40% instead of a quarter; the default,")
@Comment("             easier to see against the dark of a menu or the chat")
@Comment("  none       no shadow at all, not even the client\'s own")
@Comment("  (empty)    whatever the client draws by itself")
@Comment("A line that carries its own <shadow> tag keeps it either way.")
@Comment("Needs Minecraft 1.21.4 or newer; older servers ignore it.")
@Comment("")
@Comment("timezone: the calendar every scheduled thing is read in — the times")
@Comment("an event starts at, and any other timetable a plugin keeps. Empty")
@Comment("means the host's own zone, which is right until the host and the")
@Comment("players are in different countries. Any IANA name works, such as")
@Comment("Europe/Madrid or America/Bogota. It lives here rather than in each")
@Comment("plugin because a network runs on one clock.")
@Comment("")
@Comment("fallback-head: the texture a head is drawn with when it has none of")
@Comment("its own — a lookup that failed, or a source that never carried one.")
@Comment("Same base64 texture property every source in this module accepts.")
@Comment("An invalid value falls back to the library default and is reported")
@Comment("once, the same as any other unreadable config value.")
@Comment("")
@Comment("metrics: reports to stats.exylia.net the server software and versions,")
@Comment("memory and thread use, the names and versions of the plugins installed,")
@Comment("how the Exylia plugins are set up (event counts, region sizes) and the")
@Comment("errors they throw. No player data and no IP addresses. Set enabled to")
@Comment("false and nothing is ever sent.")
@Comment("")
@Comment("web-editor: lets an admin edit the configuration of the Exylia plugins on")
@Comment("this server from the browser, with /exylialib editor. The server never opens")
@Comment("a port: it uploads a snapshot, hands back a link, and only /exylialib editor")
@Comment("apply <code>, typed in game, brings the changes down. Set enabled to false and")
@Comment("the command refuses.")
@Comment("")
@Comment("plugin-updates: looks for newer releases of the other Exylia plugins, in")
@Comment("the GitHub repository each one names, and announces them in the console")
@Comment("and to admins. Nothing is downloaded on its own: /exylialib plugins")
@Comment("downloads them, and they are applied on the next restart.")
@Comment("")
@Comment("settings: the /settings screen every Exylia plugin registers its player")
@Comment("preferences and announcement channels into. The library adds no player")
@Comment("command unless it is enabled here; a plugin can still open the screen from")
@Comment("its own command. Changing the command needs a restart.")
@Comment("")
@Comment("toasts: the advancement popups plugins show. Without PacketEvents they")
@Comment("cannot be drawn, and fallback says what is shown instead.")
@Comment("")
@Comment("notices: messages a plugin left for a player who was away, shown when")
@Comment("they next join. keep-days is how long one waits before it is deleted.")
@Comment("")
@Comment("logs: the staff audit log every plugin records into, browsed with")
@Comment("/exylialib logs. Each plugin keeps its entries in its own database.")
@Comment("")
@Comment("share-database: when on, a plugin installed later starts on the database")
@Comment("ExyliaLib's own database.yml names (a MySQL, MariaDB, PostgreSQL or MongoDB")
@Comment("every server shares) instead of its own H2 file. Its database.yml is copied")
@Comment("from ExyliaLib's the first time it is written; one that exists is never")
@Comment("touched. /exylialib setup turns it on when this server joins a network.")
@Comment("")
@Comment("network-group: the group this server belongs to on the network, such as")
@Comment("survival or boxpvp. Servers of one group share what a plugin keeps per")
@Comment("group (a currency, an auction house, a history) and servers of another")
@Comment("group keep theirs apart. Empty means no group: plugins treat this server")
@Comment("as sharing with every server unless their own config says otherwise.")
@Comment("Letters, digits, - and _, at most 24. Restart to apply.")
public record LibrarySettings(
        @Comment("Language of the whole server: de, en, es, fr, it, nb, pl, pt, ru or tr. Every Exylia plugin whose own")
        @Comment("language is 'default' follows it, and so do the library's screens and prompts.")
        @Comment("Each one is a folder under lang/. 'custom' holds the messages this server had")
        @Comment("before languages existed; any other name starts as English.")
        String language,

        @Comment("Whether to check for and download newer versions automatically.")
        boolean autoUpdate,

        @Comment("Minutes between update checks while running. 0 disables them.")
        @Comment("Reads a written duration too: 30m, 2h.")
        @Time(Time.Unit.MINUTES) int updateCheckMinutes,

        @Comment("Whether debug lines print, for every plugin using ExyliaLib.")
        boolean debug,

        @Comment("Whether text is drawn in small capitals.")
        boolean smallText,

        @Key("text-shadow")
        @Comment("The shadow under every line: #rrggbb, #rrggbbaa, auto, auto:0.5, none, or empty.")
        String textShadow,

        @Comment("The base64 texture drawn on a head with no texture of its own.")
        String fallbackHead,

        @Comment("The zone every schedule's times are read in.")
        @Comment("Empty means the machine's own. Example: Europe/Madrid")
        String timezone,

        @Key("ragdoll-skin-quality")
        @Comment("How finely a ragdoll body in its real skin is cut into pieces:")
        @Comment("  high    18 pieces: 4-pixel cubes, every skin pixel kept, 19 pieces when a body breaks")
        @Comment("  normal  10 pieces: every skin pixel kept, each part an upper and a lower box")
        @Comment("  low      5 pieces: one per part, a third of the rows lost")
        @Comment("Each piece is made once, for every server, by Exylia Skins (skins.exylia.net, free,")
        @Comment("no key) and kept in the database of the plugin that shows the bodies. A piece any")
        @Comment("server already made arrives at once; a brand-new one waits its turn, drawn in blocks.")
        String ragdollSkinQuality,

        Metrics metrics,

        @Key("plugin-updates")
        PluginUpdates pluginUpdates,

        @Key("web-editor")
        WebEditor webEditor,

        @Key("webhook-head")
        @Comment("The image a player's head is drawn from in Discord webhook messages; %uuid% is the player's id.")
        @Comment("Any public head service works, such as https://crafatar.com/avatars/%uuid%?size=64&overlay")
        String webhookHead,

        PlayerSettings settings,

        Toasts toasts,

        Notices notices,

        Logs logs,

        @Key("share-database")
        @Comment("Whether a newly installed plugin starts on ExyliaLib's database.yml instead of H2.")
        boolean shareDatabase,

        @Key("network-group")
        @Comment("This server's group on the network (survival, boxpvp...). Empty for none.")
        String networkGroup,

        @Comment("Player parties (/party), shared by every plugin that groups players: dungeons,")
        @Comment("duels, events. The command only appears once a plugin uses parties.")
        Parties parties,

        @Key("auto-update-major")
        @Comment("Whether auto-update also installs a new major version (1.x to 2.0) by itself.")
        boolean autoUpdateMajor,

        @Key("menu-single-page")
        @Comment("Whether a menu's list with one page still draws its page arrows and its 1/1: hide or show.")
        @Comment("A menu file decides for itself with 'single-page' in its list.")
        String menuSinglePage
) {

    /** The settings before a new major had to be accepted. */
    public LibrarySettings(String language, boolean autoUpdate, int updateCheckMinutes, boolean debug, boolean smallText,
                           String textShadow, String fallbackHead, String timezone, String ragdollSkinQuality,
                           Metrics metrics, PluginUpdates pluginUpdates, WebEditor webEditor, String webhookHead,
                           PlayerSettings settings, Toasts toasts, Notices notices, Logs logs, boolean shareDatabase,
                           String networkGroup, Parties parties) {
        this(language, autoUpdate, updateCheckMinutes, debug, smallText, textShadow, fallbackHead, timezone,
                ragdollSkinQuality, metrics, pluginUpdates, webEditor, webhookHead, settings, toasts, notices, logs,
                shareDatabase, networkGroup, parties, false, "hide");
    }

    /**
     * The {@code parties:} block.
     *
     * @param command     the /party command
     * @param maxSize     most members a party holds, leader included
     * @param inviteExpiry how long an invitation waits for an answer
     * @param rejoinGrace how long a member who left the server keeps their place
     * @since 1.621.0
     */
    public record Parties(
            PlayerSettings.Command command,

            @Comment("Most members in one party, the leader included. At least 2.")
            int maxSize,

            @Comment("How long an invitation waits for an answer.")
            java.time.Duration inviteExpiry,

            @Comment("How long a member who left the server keeps their place before leaving the party.")
            java.time.Duration rejoinGrace
    ) {

        /** The default: /party (and /p), five members, a minute to answer, five minutes to come back. */
        public Parties() {
            this(new PlayerSettings.Command(true, "party", java.util.List.of("p")), 5,
                    java.time.Duration.ofSeconds(60), java.time.Duration.ofMinutes(5));
        }

        public Parties {
            if (command == null) command = new PlayerSettings.Command(true, "party", java.util.List.of("p"));
            if (inviteExpiry == null || inviteExpiry.isNegative() || inviteExpiry.isZero()) inviteExpiry = java.time.Duration.ofSeconds(60);
            if (rejoinGrace == null || rejoinGrace.isNegative()) rejoinGrace = java.time.Duration.ofMinutes(5);
            maxSize = Math.max(2, maxSize);
        }
    }

    /** The settings before parties had any. */
    public LibrarySettings(String language, boolean autoUpdate, int updateCheckMinutes, boolean debug, boolean smallText,
                           String textShadow, String fallbackHead, String timezone, String ragdollSkinQuality,
                           Metrics metrics, PluginUpdates pluginUpdates, WebEditor webEditor, String webhookHead,
                           PlayerSettings settings, Toasts toasts, Notices notices, Logs logs, boolean shareDatabase,
                           String networkGroup) {
        this(language, autoUpdate, updateCheckMinutes, debug, smallText, textShadow, fallbackHead, timezone,
                ragdollSkinQuality, metrics, pluginUpdates, webEditor, webhookHead, settings, toasts, notices, logs,
                shareDatabase, networkGroup, new Parties());
    }

    /**
     * The {@code toasts:} block.
     *
     * @param fallback what a toast becomes without PacketEvents
     * @since 1.278.0
     */
    public record Toasts(
            @Comment("What a toast becomes without PacketEvents: action-bar, title, chat or none.")
            String fallback
    ) {

        /** The default: the action bar. */
        public Toasts() {
            this("action-bar");
        }
    }

    /**
     * The {@code notices:} block.
     *
     * @param keepDays how long an undelivered notice waits
     * @since 1.278.0
     */
    public record Notices(
            @Key("keep-days")
            @Comment("Days an undelivered notice is kept before it is deleted unread. At least 1.")
            int keepDays
    ) {

        /** The default: thirty days. */
        public Notices() {
            this(30);
        }
    }

    /**
     * The {@code logs:} block.
     *
     * @param retentionDays how long an entry is kept, {@code 0} for ever
     * @param flushSeconds  how often recorded entries are written
     * @param maxRows       most entries one lookup reads
     * @param consoleRows   most entries the console prints
     * @param disabled      plugins, or {@code Plugin:action} pairs, not recorded
     * @since 1.296.0
     */
    public record Logs(
            @Key("retention-days")
            @Comment("Days an entry is kept before it is deleted. 0 keeps them for ever.")
            int retentionDays,

            @Key("flush-seconds")
            @Comment("Seconds between writes of what was recorded. Reading always writes first.")
            @Comment("Changing it needs a restart.")
            int flushSeconds,

            @Key("max-rows")
            @Comment("Most entries one lookup reads, newest first.")
            int maxRows,

            @Key("console-rows")
            @Comment("Most entries the console prints for one lookup.")
            int consoleRows,

            @Comment("What is never recorded: a plugin name such as ExyliaMarket, or one of its")
            @Comment("actions such as ExyliaMarket:trade.")
            java.util.List<String> disabled
    ) {

        /** The defaults. */
        public Logs() {
            this(30, 10, 540, 20, java.util.List.of());
        }

        public Logs {
            disabled = disabled == null ? java.util.List.of() : java.util.List.copyOf(disabled);
        }
    }

    /** The head service a webhook message draws a player's head from by default. */
    public static final String DEFAULT_WEBHOOK_HEAD = "https://mc-heads.net/avatar/%uuid%/64";

    /**
     * The {@code plugin-updates:} block: other Exylia plugins kept up to date from their
     * GitHub releases, staged for the next restart like the library itself.
     *
     * @param enabled whether they are looked up and announced at all
     * @param majors  whether a new major version is installed too, rather than only announced
     * @param owners  the GitHub accounts whose releases may be installed
     * @param skip    plugins never updated, by name
     * @since 1.233.0
     */
    public record PluginUpdates(
            @Comment("Whether newer releases of Exylia plugins that name their GitHub repository are announced.")
            @Comment("Only /exylialib plugins downloads them; they are applied on the next restart.")
            boolean enabled,

            @Comment("Whether a new major version (2.0.0 after 1.x) is installed too. Majors may change")
            @Comment("configs or commands, so by default they are only announced.")
            boolean majors,

            @Comment("The GitHub accounts whose releases may be installed. A plugin naming any other")
            @Comment("repository is never updated.")
            java.util.List<String> owners,

            @Comment("Plugins never updated, by name.")
            java.util.List<String> skip
    ) {

        /** The default: on, minor and patch releases only, Exylia's own accounts. */
        public PluginUpdates() {
            this(true, false, java.util.List.of("Exylia-Plugins", "DiGround-s"), java.util.List.of());
        }
    }


    /**
     * The {@code settings:} block.
     *
     * @param command the {@code /settings} command
     * @since 1.261.0
     */
    public record PlayerSettings(Command command) {

        /** The default: no command. */
        public PlayerSettings() {
            this(new Command());
        }

        /**
         * The {@code settings.command:} block.
         *
         * @param enabled whether the library registers the command
         * @param name    its name
         * @param aliases its other names
         */
        public record Command(
                @Comment("Whether the library registers the command. Off by default: a plugin that has")
                @Comment("its own settings command opens the same screen.")
                boolean enabled,

                @Comment("The command's name.")
                String name,

                @Comment("Its other names.")
                java.util.List<String> aliases
        ) {

            /** The default: off, as /settings, /preferences and /options. */
            public Command() {
                this(false, "settings", java.util.List.of("preferences", "options"));
            }
        }
    }

    /**
     * The {@code web-editor:} block: the browser editor {@code /exylialib editor} opens.
     *
     * @param enabled whether a session can be opened at all
     * @param url     the editor sessions are opened on, without a trailing slash
     * @since 1.304.0
     */
    public record WebEditor(
            @Comment("Whether /exylialib editor may open a session. Nothing is sent until an admin runs it.")
            boolean enabled,

            @Comment("The editor sessions are opened on. Only change it to run your own copy.")
            String url
    ) {

        /** The default: on, Exylia's own editor. */
        public WebEditor() {
            this(true, "https://utils.exylia.net");
        }

        /** The url without a trailing slash, so paths can be appended to it. */
        public String baseUrl() {
            String base = url == null ? "" : url.trim();
            while (base.endsWith("/")) {
                base = base.substring(0, base.length() - 1);
            }
            return base;
        }
    }

    /**
     * The {@code metrics:} block.
     *
     * @param enabled whether anything is sent to stats.exylia.net
     * @since 1.160.0
     */
    public record Metrics(
            @Comment("Whether server software, installed plugins, Exylia plugin setup and errors")
            @Comment("are sent to stats.exylia.net. No player data, no IP addresses.")
            boolean enabled
    ) {

        /** The default: on. */
        public Metrics() {
            this(true);
        }
    }

    /**
     * The neutral head texture ExyliaCommons shipped as its default, kept so
     * a config written by neither library still draws the same fallback.
     */
    public static final String DEFAULT_FALLBACK_HEAD =
            "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0"
                    + "L3RleHR1cmUvYmFkYzA0OGE3Y2U3OGY3ZGFkNzJhMDdkYTI3ZDg1YzA5MTY4ODFlNTUyMmVl"
                    + "ZWQxZTNkYWYyMTdhMzhjMWEifX19";

    /** Safe defaults used when no config file exists yet. */
    public LibrarySettings() {
        this(Languages.ENGLISH, true, 30, false, true, "auto:0.4", DEFAULT_FALLBACK_HEAD, "", "normal", new Metrics(),
                new PluginUpdates(), new WebEditor(), DEFAULT_WEBHOOK_HEAD, new PlayerSettings(), new Toasts(), new Notices(), new Logs(), false, "", new Parties());
    }

    private static volatile LibrarySettings instance;
    private static volatile net.exylia.lib.config.ConfigFile<LibrarySettings> file;
    private static volatile boolean freshInstall;

    /** Whether this start wrote config.yml for the first time: the library was just installed. */
    static boolean freshInstall() {
        return freshInstall;
    }

    /**
     * Loads the settings, creating the config file if absent.
     * Called once from {@link ExyliaLib#onEnable()}.
     */
    public static LibrarySettings load(ExyliaLib plugin) {
        if (instance != null) return instance;
        // Asked before the file is written: a library starting with no config.yml is a fresh install,
        // the one the setup wizard is offered to.
        freshInstall = !new java.io.File(plugin.getDataFolder(), "config.yml").exists();
        file = Configs.define(plugin, "config", LibrarySettings.class)
                // A server that ran the library before languages keeps the
                // messages it had, moved into lang/custom/.
                .version(2).migration(1, Languages.ADOPT_EXISTING)
                .load();
        instance = file.get();
        return instance;
    }

    /**
     * Re-reads the file, so the debug switch takes effect without a restart.
     *
     * @return the settings now in force
     */
    public static LibrarySettings reload() {
        net.exylia.lib.config.ConfigFile<LibrarySettings> current = file;
        if (current == null) return get();
        current.reload();
        instance = current.get();
        return instance;
    }

    /**
     * The loaded file, for the setup wizard to write into; {@code null} before {@link #load}.
     *
     * @return the file
     */
    static @org.jetbrains.annotations.Nullable net.exylia.lib.config.ConfigFile<LibrarySettings> file() {
        return file;
    }

    /** Returns the singleton, or defaults if not yet loaded. */
    public static LibrarySettings get() {
        LibrarySettings s = instance;
        return s != null ? s : new LibrarySettings();
    }
}
