package dev.otectus.mcakingdoms.compat.mca;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Read-only MCA family facts with cached reflection handles. Missing/unloaded people never become deceased by inference. */
public final class McaFamilyEvidence {
    public record Marriage(UUID first, UUID second) { }

    /**
     * One person's family record as MCA keeps it (A1): their recorded parents, partner and children, whether MCA recorded
     * their death, and whether they are a player. A read of MCA's own record; an unknown parent (MCA's nil id) is left
     * out, and nothing is inferred from names or ids.
     */
    public record FamilyRecord(UUID id, Set<UUID> parents, UUID partner, Set<UUID> children, boolean deceased, boolean player, String name) { }

    private static final UUID NIL = new UUID(0, 0);
    private static final MethodHandle MISSING_HANDLE = MethodHandles.constant(Object.class, null);
    private static final Map<Class<?>, MethodHandle> AGE_STATE_HANDLES = new ConcurrentHashMap<>();
    private static volatile TreeHandles TREE_HANDLES;
    private static volatile NodeHandles NODE_HANDLES;

    private record TreeHandles(MethodHandle getTree, MethodHandle getOrEmpty) {
        static final TreeHandles ABSENT = new TreeHandles(null, null);
        boolean ready() { return getTree != null && getOrEmpty != null; }
    }

    private record NodeHandles(
            Class<?> nodeClass,
            MethodHandle father,
            MethodHandle mother,
            MethodHandle partner,
            MethodHandle children,
            MethodHandle getName,
            MethodHandle isPlayer,
            MethodHandle isDeceased,
            MethodHandle getRelationshipState,
            MethodHandle isMarried) { }

    private static TreeHandles treeHandles() {
        TreeHandles current = TREE_HANDLES;
        if (current != null) return current;
        String root = McaAccess.root();
        if (root == null || root.isBlank() || "unresolved".equals(root)) {
            TREE_HANDLES = TreeHandles.ABSENT;
            return TreeHandles.ABSENT;
        }
        try {
            Class<?> treeType = Class.forName(root + ".server.world.data.FamilyTree", false, McaFamilyEvidence.class.getClassLoader());
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            MethodHandle get = lookup.unreflect(treeType.getMethod("get", ServerLevel.class));
            MethodHandle getOrEmpty = lookup.unreflect(treeType.getMethod("getOrEmpty", UUID.class));
            TreeHandles built = new TreeHandles(get, getOrEmpty);
            TREE_HANDLES = built;
            return built;
        } catch (Throwable unavailable) {
            TREE_HANDLES = TreeHandles.ABSENT;
            return TreeHandles.ABSENT;
        }
    }

    private static NodeHandles nodeHandles(Object node) throws ReflectiveOperationException {
        Class<?> type = node.getClass();
        NodeHandles current = NODE_HANDLES;
        if (current != null && current.nodeClass() == type) return current;
        MethodHandles.Lookup lookup = MethodHandles.publicLookup();
        Method relMethod = type.getMethod("getRelationshipState");
        MethodHandle isMarried = lookup.unreflect(relMethod.getReturnType().getMethod("isMarried"));
        NodeHandles built = new NodeHandles(
                type,
                lookup.unreflect(type.getMethod("father")),
                lookup.unreflect(type.getMethod("mother")),
                lookup.unreflect(type.getMethod("partner")),
                lookup.unreflect(type.getMethod("children")),
                lookup.unreflect(type.getMethod("getName")),
                lookup.unreflect(type.getMethod("isPlayer")),
                lookup.unreflect(type.getMethod("isDeceased")),
                lookup.unreflect(relMethod),
                isMarried);
        NODE_HANDLES = built;
        return built;
    }

    public static Optional<Marriage> marriage(MinecraftServer server, UUID person) {
        if (!server.isSameThread()) throw new IllegalStateException("Family evidence requires server thread");
        TreeHandles treeH = treeHandles();
        if (!treeH.ready() || person == null) return Optional.empty();
        try {
            Object tree = treeH.getTree().invoke(server.overworld());
            Object first = ((Optional<?>) treeH.getOrEmpty().invoke(tree, person)).orElse(null);
            if (first == null) return Optional.empty();
            NodeHandles nh = nodeHandles(first);
            if (deceased(first, nh) || !married(first, nh)) return Optional.empty();
            UUID spouse = (UUID) nh.partner().invoke(first);
            if (spouse == null || spouse.equals(person)) return Optional.empty();
            Object second = ((Optional<?>) treeH.getOrEmpty().invoke(tree, spouse)).orElse(null);
            if (second == null || deceased(second, nh) || !married(second, nh)
                    || !person.equals(nh.partner().invoke(second))) return Optional.empty();
            return Optional.of(new Marriage(person, spouse));
        } catch (Throwable unavailable) { return Optional.empty(); }
    }

    /** The name MCA records for a person, when its family tree knows them; a read of MCA's own record, nothing inferred. */
    public static Optional<String> name(MinecraftServer server, UUID person) {
        if (!server.isSameThread() || person == null) return Optional.empty();
        TreeHandles treeH = treeHandles();
        if (!treeH.ready()) return Optional.empty();
        try {
            Object tree = treeH.getTree().invoke(server.overworld());
            Object node = ((Optional<?>) treeH.getOrEmpty().invoke(tree, person)).orElse(null);
            if (node == null) return Optional.empty();
            NodeHandles nh = nodeHandles(node);
            Object name = nh.getName().invoke(node);
            return name instanceof String text && !text.isBlank() ? Optional.of(text) : Optional.empty();
        } catch (Throwable unavailable) { return Optional.empty(); }
    }

    /** {@code person}'s MCA family record, or empty when MCA is absent, its family tree is unreadable, or it does not know them. */
    public static Optional<FamilyRecord> record(MinecraftServer server, UUID person) {
        if (!server.isSameThread() || person == null) return Optional.empty();
        TreeHandles treeH = treeHandles();
        if (!treeH.ready()) return Optional.empty();
        try {
            Object tree = treeH.getTree().invoke(server.overworld());
            Object node = ((Optional<?>) treeH.getOrEmpty().invoke(tree, person)).orElse(null);
            if (node == null) return Optional.empty();
            NodeHandles nh = nodeHandles(node);
            var parents = new LinkedHashSet<UUID>();
            if (nh.father().invoke(node) instanceof UUID id && !id.equals(NIL) && !id.equals(person)) parents.add(id);
            if (nh.mother().invoke(node) instanceof UUID id && !id.equals(NIL) && !id.equals(person)) parents.add(id);
            UUID partner = nh.partner().invoke(node) instanceof UUID id && !id.equals(NIL) && !id.equals(person) ? id : null;
            var children = new LinkedHashSet<UUID>();
            if (nh.children().invoke(node) instanceof Collection<?> recorded)
                for (Object child : recorded) if (child instanceof UUID id && !id.equals(NIL) && !id.equals(person) && children.size() < 64) children.add(id);
            Object name = nh.getName().invoke(node);
            return Optional.of(new FamilyRecord(person, parents, partner, children, deceased(node, nh),
                    (boolean) nh.isPlayer().invoke(node),
                    name instanceof String text ? text : ""));
        } catch (Throwable unavailable) { return Optional.empty(); }
    }

    /** MCA's age state of a loaded villager ({@code BABY}, {@code TODDLER}, {@code CHILD}, {@code TEEN}, {@code ADULT}), or empty when it has none. */
    public static Optional<String> ageState(net.minecraft.world.entity.Entity entity) {
        if (entity == null) return Optional.empty();
        MethodHandle handle = AGE_STATE_HANDLES.computeIfAbsent(entity.getClass(), cls -> {
            try {
                return MethodHandles.publicLookup().unreflect(cls.getMethod("getAgeState"));
            } catch (Throwable unavailable) {
                return MISSING_HANDLE;
            }
        });
        if (handle == MISSING_HANDLE) return Optional.empty();
        try {
            Object state = handle.invoke(entity);
            return state instanceof Enum<?> value ? Optional.of(value.name()) : Optional.empty();
        } catch (Throwable unavailable) { return Optional.empty(); }
    }

    private static boolean deceased(Object node, NodeHandles nh) throws Throwable {
        return (boolean) nh.isDeceased().invoke(node);
    }

    private static boolean married(Object node, NodeHandles nh) throws Throwable {
        Object state = nh.getRelationshipState().invoke(node);
        return state != null && (boolean) nh.isMarried().invoke(state);
    }

    private McaFamilyEvidence() { }
}
