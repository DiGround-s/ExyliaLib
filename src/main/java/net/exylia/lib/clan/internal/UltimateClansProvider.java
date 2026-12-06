package net.exylia.lib.clan.internal;

import net.exylia.lib.clan.Clan;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

/**
 * UltimateClans 8.x+ integration through reflection.
 *
 * <p>The entry point is {@code me.ulrich.clans.Clans#getClanCore()}, which exposes
 * {@code getClanAPI()} and {@code getPlayerAPI()} (confirmed against the 8.20.2 and
 * 9.3.1 jars). Older versions ({@code me.ulrich.clans.UClans}) are handled by
 * {@link UltimateClansLegacyProvider}.
 */
final class UltimateClansProvider implements ClanProvider {

    private static final String PLUGIN = "UltimateClans";
    private static final AtomicBoolean WARNED = new AtomicBoolean();

    private final boolean present;

    private UltimateClansProvider(boolean present) {
        this.present = present;
    }

    static void warnOnce(Throwable e) {
        if (WARNED.compareAndSet(false, true)) {
            Logger.getLogger("ExyliaLib").warning(
                    "UltimateClans is installed but its API could not be reached: " + e);
        }
    }

    static ClanProvider tryCreate() {
        try {
            if (!Bukkit.getPluginManager().isPluginEnabled(PLUGIN)) {
                return new UltimateClansProvider(false);
            }
            try {
                Class.forName("me.ulrich.clans.Clans");
            } catch (ClassNotFoundException old) {
                return UltimateClansLegacyProvider.tryCreate();
            }
            Class<?> core = Class.forName("me.ulrich.clans.Clans");
            Object instance = core.getMethod("getClanCore").invoke(null);
            core.getMethod("getClanAPI").invoke(instance);
            core.getMethod("getPlayerAPI").invoke(instance);
            return new UltimateClansProvider(true);
        } catch (Throwable e) {
            warnOnce(e);
            return new UltimateClansProvider(false);
        }
    }

    @Override
    public boolean enabled() {
        return present;
    }

    @Override
    public String name() {
        return "UltimateClans";
    }

    private static Object core() throws ReflectiveOperationException {
        return Class.forName("me.ulrich.clans.Clans").getMethod("getClanCore").invoke(null);
    }

    private static Object clanApi() throws ReflectiveOperationException {
        Object core = core();
        return core.getClass().getMethod("getClanAPI").invoke(core);
    }

    private static Object playerApi() throws ReflectiveOperationException {
        Object core = core();
        return core.getClass().getMethod("getPlayerAPI").invoke(core);
    }

    private static Object call(Object target, String method, Class<?> type, Object arg)
            throws ReflectiveOperationException {
        Method m = target.getClass().getMethod(method, type);
        return m.invoke(target, arg);
    }

    private Optional<Clan> fromOptional(Object optional) {
        return ((Optional<?>) optional).map(this::toClan);
    }

    @Override
    public Optional<Clan> clanOf(UUID player) {
        try {
            return fromOptional(call(playerApi(), "getPlayerClan", UUID.class, player));
        } catch (Throwable e) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<Clan> clanOf(Player player) {
        return clanOf(player.getUniqueId());
    }

    @Override
    public Optional<Clan> byTag(String tag) {
        try {
            return fromOptional(call(clanApi(), "getClanDataByTag", String.class, tag));
        } catch (Throwable e) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<Clan> byId(String id) {
        return byTag(id);
    }

    @Override
    public Collection<Clan> all() {
        try {
            Object api = clanApi();
            List<?> clans = (List<?>) api.getClass().getMethod("getAllClansData").invoke(api);
            return clans.stream().map(this::toClan).toList();
        } catch (Throwable e) {
            return List.of();
        }
    }

    @Override
    public boolean hasClan(UUID player) {
        try {
            return (boolean) call(playerApi(), "hasClan", UUID.class, player);
        } catch (Throwable e) {
            return false;
        }
    }

    @Override
    public Collection<String> alliesOf(String clanId) {
        return relations("getAlliances", clanId);
    }

    @Override
    public Collection<String> rivalsOf(String clanId) {
        return relations("getRivalries", clanId);
    }

    private Collection<String> relations(String method, String clanTag) {
        try {
            Object api = clanApi();
            Optional<?> clan = (Optional<?>) call(api, "getClanDataByTag", String.class, clanTag);
            if (clan.isEmpty()) return List.of();
            UUID id = (UUID) clan.get().getClass().getMethod("getId").invoke(clan.get());
            List<?> related = (List<?>) call(api, method, UUID.class, id);
            List<String> tags = new ArrayList<>(related.size());
            for (Object c : related) tags.add(tagOf(c));
            return tags;
        } catch (Throwable e) {
            return List.of();
        }
    }

    @Override
    public boolean areInSameClan(UUID player, UUID other) {
        try {
            Object api = playerApi();
            Method m = api.getClass().getMethod("isSameClan", UUID.class, UUID.class);
            return (boolean) m.invoke(api, player, other);
        } catch (Throwable e) {
            return false;
        }
    }

    @Override
    public Collection<UUID> onlineMembersOf(UUID player) {
        try {
            Optional<?> clan = (Optional<?>) call(playerApi(), "getPlayerClan", UUID.class, player);
            if (clan.isEmpty()) return List.of();
            List<?> online = (List<?>) clan.get().getClass().getMethod("getOnlineMembers")
                    .invoke(clan.get());
            List<UUID> ids = new ArrayList<>(online.size());
            for (Object member : online) ids.add((UUID) member);
            return ids;
        } catch (Throwable e) {
            return List.of();
        }
    }

    private static String tagOf(Object clan) throws ReflectiveOperationException {
        return (String) clan.getClass().getMethod("getTagNoColor").invoke(clan);
    }

    private Clan toClan(Object clan) {
        try {
            Class<?> c = clan.getClass();
            String tag = tagOf(clan);
            UUID leaderId = (UUID) c.getMethod("getLeader").invoke(clan);

            Clan.Builder builder = Clan.builder(tag).name(tag).tag(tag)
                    .displayName(tag).leader(leaderId).provider("UltimateClans");

            Collection<?> members = (Collection<?>) c.getMethod("getMembers").invoke(clan);
            if (members != null) {
                for (Object member : members) builder.member((UUID) member);
            }
            return builder.build();
        } catch (Throwable e) {
            throw new IllegalStateException("Could not read UltimateClans data for "
                    + clan.getClass().getName() + ": " + e.getMessage(), e);
        }
    }
}
