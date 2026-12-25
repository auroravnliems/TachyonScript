package dev.tachyonscript.security;

import dev.tachyonscript.api.type.ClassType;
import dev.tachyonscript.api.type.FunctionType;
import dev.tachyonscript.api.type.ListType;
import dev.tachyonscript.api.type.MapType;
import dev.tachyonscript.api.type.NullableType;
import dev.tachyonscript.api.type.Type;
import dev.tachyonscript.language.semantic.LocalSymbol;
import dev.tachyonscript.language.source.Span;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * What the scan knows about one value.
 *
 * @param texts     every constant the value can be. In a text, {@link #GAP} stands for a part only known when the script runs
 *                  and {@link #WORD_GAP} for a word a player typed. Empty for a value that cannot exist, and for a list or
 *                  map the script made: what those hold is in {@code sites}
 * @param typed     how much of it players decide
 * @param secret    whether it contains a credential written in the source
 * @param actor     the player who caused this execution (command sender, event player, menu viewer): a command they are made
 *                  to run has only their own permissions
 * @param sites     the lists, maps, records and functions it can be, by the code that creates them
 * @param whenTrue  what holds where a condition with this value is true; for other values, where they are not null
 * @param whenFalse what holds where it is false or null
 * @param trail     how the value got here. This is evidence, not knowledge, so {@link #equals} ignores it: reaching the same
 *                  value a second way is nothing new, and the scan has to come to an end
 */
record Flow(Set<Object> texts, Typed typed, boolean secret, boolean actor, Set<Site> sites, Proof whenTrue, Proof whenFalse,
            Trail trail) {
    static final String GAP = "\uFFFC", WORD_GAP = "\uFFFD";
    /** More different constants than this count as unknown. */
    static final int ALTERNATIVES = 8;
    private static final int MAX_TEXT = 4096;
    /** The constant null, which a set cannot hold itself. */
    private static final Object NULL = new Object() {
        @Override public String toString() { return "null"; }
    };
    private static final Set<String> TEXT_TYPES = Set.of("any", "string", "Component", "Error", "List", "Map", "Row");

    static final Flow NOTHING = new Flow(Set.of(), Typed.NO, false, false, Set.of(), Proof.NONE, Proof.NONE, null);
    static final Flow UNKNOWN = NOTHING.known(Set.of(GAP));

    static Flow constant(Object value) {
        boolean no = value == null || value.equals(false);
        return NOTHING.known(Set.of(value == null ? NULL : value)).proving(no ? Proof.NEVER : Proof.NONE, no ? Proof.NONE : Proof.NEVER);
    }

    static Flow join(List<Flow> flows) {
        Flow all = NOTHING;
        for (Flow flow : flows) all = all.join(flow);
        return all;
    }

    boolean isNothing() { return texts.isEmpty() && sites.isEmpty(); }
    boolean tainted() { return trail != null && trail.tainted; }
    /** Some of it is only known when the script runs. */
    boolean open() { return texts.stream().anyMatch(Flow::open); }
    static boolean open(Object text) { return text instanceof String known && (known.contains(GAP) || known.contains(WORD_GAP)); }

    /** The one constant this value always is, or null. */
    Object constant() { return texts.size() == 1 && !open() ? texts.iterator().next() : null; }

    Flow known(Set<Object> value) { return new Flow(value, typed, secret, actor, sites, whenTrue, whenFalse, trail); }
    Flow typed(Typed value) { return typed == value ? this : new Flow(texts, value, secret, actor, sites, whenTrue, whenFalse, trail); }
    Flow asSecret() { return new Flow(texts, typed, true, actor, sites, whenTrue, whenFalse, trail); }
    Flow asActor() { return new Flow(texts, typed, secret, true, sites, whenTrue, whenFalse, trail); }
    Flow proving(Proof yes, Proof no) { return new Flow(texts, typed, secret, actor, sites, yes, no, trail); }
    /** As given to other code, which cannot see the variables this value says something about. */
    Flow passed() { return proving(whenTrue.elsewhere(), whenFalse.elsewhere()); }
    Flow after(Trail step) { return new Flow(texts, typed, secret, actor, sites, whenTrue, whenFalse, step); }
    /** The list, map, record or function made at {@code site}. */
    Flow at(Site site) { return new Flow(texts, typed, secret, false, Set.of(site), Proof.NONE, Proof.NONE, trail); }
    /** The same text where a check has proved that it is one word. */
    Flow asWord() { return typed.compareTo(Typed.WORD) <= 0 ? this : text().typed(Typed.WORD).known(Set.of(WORD_GAP)); }
    /** The value alone, without who it is, what it proves and which containers it can be. */
    Flow text() { return new Flow(texts, typed, secret, false, Set.of(), Proof.NONE, Proof.NONE, trail); }
    /** What a computation over this value returns when nothing more is known about it. Words put together are no longer a word. */
    Flow computed() { return text().known(UNKNOWN.texts).typed(typed == Typed.WORD ? Typed.FREELY : typed); }
    /** As kept in a global, list, map or record: whoever reads it later is someone else. */
    Flow kept(boolean byStaff) {
        Set<Site> later = sites.isEmpty() ? sites : sites.stream().map(Site::kept).collect(Collectors.toCollection(LinkedHashSet::new));
        return new Flow(texts, byStaff && typed == Typed.FREELY ? Typed.BY_STAFF : typed, secret, false, later, Proof.NONE, Proof.NONE, trail);
    }
    /** With no more constants than a function that calls itself can pass on without ever repeating one. */
    Flow generalized() { return known(either(Set.of(), texts, 0)); }

    Flow join(Flow other) { return join(other, ALTERNATIVES); }

    /** Either value. Constants beyond {@code alternatives} become unknown, which ends loops that keep building new texts. */
    Flow join(Flow other, int alternatives) {
        if (other.isNothing() || equals(other)) return this;
        if (isNothing()) return other;
        boolean otherWay = trail == null || other.typed.compareTo(typed) > 0 || !trail.tainted && other.tainted();
        return new Flow(either(texts, other.texts, alternatives), typed.compareTo(other.typed) >= 0 ? typed : other.typed,
                secret || other.secret, actor && other.actor, union(sites, other.sites), whenTrue.or(other.whenTrue),
                whenFalse.or(other.whenFalse), otherWay && other.trail != null ? other.trail : trail);
    }

    private static <T> Set<T> union(Set<T> known, Set<T> more) {
        if (known.containsAll(more)) return known;
        Set<T> all = new LinkedHashSet<>(known);
        all.addAll(more);
        return all;
    }

    private static Set<Object> either(Set<Object> known, Set<Object> more, int alternatives) {
        if (known.containsAll(more)) return known;
        Set<Object> all = new LinkedHashSet<>(known);
        for (Object text : more) {
            if (all.contains(text)) continue;
            // A permission command is remembered however many harmless texts stand beside it.
            String privilege = TextChecks.privilege(text);
            boolean room = privilege == null ? all.size() < alternatives && !all.contains(GAP)
                    : alternatives > 0 && all.size() < 2 * ALTERNATIVES;
            all.add(room ? text : privilege != null ? privilege + " " + GAP
                    : text instanceof String word && word.contains(WORD_GAP) ? WORD_GAP : GAP);
        }
        return all;
    }

    /** The parts written one after another. */
    static Flow concat(List<Flow> parts) {
        Flow all = join(parts);
        String unknown = all.typed == Typed.WORD ? WORD_GAP : GAP;
        Set<Object> texts = Set.of("");
        for (Flow part : parts) {
            Set<Object> next = part.texts.isEmpty() ? Set.of(GAP) : part.texts;
            if (texts.size() * next.size() > 2 * ALTERNATIVES) next = Set.of(unknown);
            Set<Object> longer = new LinkedHashSet<>();
            for (Object text : texts) for (Object end : next) longer.add(append((String) text, String.valueOf(end)));
            texts = longer;
        }
        return all.computed().typed(all.typed).known(texts);
    }

    private static String append(String text, String end) {
        String all = text.endsWith(GAP) && end.startsWith(GAP) ? text + end.substring(GAP.length()) : text + end;
        return all.length() <= MAX_TEXT ? all : all.substring(0, MAX_TEXT) + GAP;
    }

    /** What this list, map or record holds in one part. */
    Flow held(Object part, int pass) {
        Flow all = text();
        for (Site site : sites) {
            site.readIn = pass;
            Cell cell = site.cells.get(part);
            if (cell != null) all = all.join(cell.read(pass));
        }
        return all;
    }

    /** Everything that can be read through this value, in however many steps. */
    Flow contents(int pass) {
        if (sites.isEmpty()) return this;
        Flow all = text();
        Set<Site> seen = new LinkedHashSet<>(sites);
        Deque<Site> waiting = new ArrayDeque<>(sites);
        while (!waiting.isEmpty()) {
            Site site = waiting.remove();
            site.readIn = pass;
            for (Cell cell : site.cells.values()) {
                Flow held = cell.read(pass);
                for (Site inner : held.sites) if (seen.add(inner)) waiting.add(inner);
                all = all.join(held.text());
            }
        }
        return all.isNothing() ? UNKNOWN : all;
    }

    @Override
    public boolean equals(Object other) {
        return this == other || other instanceof Flow flow && typed == flow.typed && secret == flow.secret && actor == flow.actor
                && tainted() == flow.tainted() && texts.equals(flow.texts) && sites.equals(flow.sites)
                && whenTrue.equals(flow.whenTrue) && whenFalse.equals(flow.whenFalse);
    }

    @Override
    public int hashCode() { return Objects.hash(texts, sites, typed.ordinal(), secret, actor, tainted()); }

    /** Whether a value of this type can hold text a player typed; a number, a player or a material cannot. */
    static boolean holdsText(Type type) {
        return switch (type) {
            case NullableType nullable -> holdsText(nullable.inner());
            case ListType list -> holdsText(list.element());
            case MapType map -> holdsText(map.key()) || holdsText(map.value());
            case FunctionType ignored -> true;
            case ClassType named -> named.isScriptDefined() || named.isConstantText() || TEXT_TYPES.contains(named.name());
            default -> false;
        };
    }

    /** Whether a value of this type can be a list, map, record or function. */
    static boolean isContainer(Type type) {
        return switch (type.nonNullable()) {
            case ListType ignored -> true;
            case MapType ignored -> true;
            case FunctionType ignored -> true;
            case ClassType named -> named.isScriptDefined() || named.name().equals("any");
            default -> false;
        };
    }

    /** The parts of a list or map. The parts of a record are the positions of its fields. */
    enum Part { KEYS, VALUES }

    /** How much of a text players decide. */
    enum Typed {
        /** Nothing: script constants, numbers, player names, files, placeholders. */
        NO,
        /** Words the script checked to be only letters, digits and the like. */
        WORD,
        /** Anything, but whoever typed it had passed a permission check. */
        BY_STAFF,
        /** Anything, by anyone. */
        FREELY
    }

    /**
     * What a condition proves about the code behind it.
     *
     * @param never  the condition cannot come out this way, as {@code false} cannot be true
     * @param staff  the acting player passed a permission check
     * @param values what local variables hold there, where players decide less of it than was known before
     */
    record Proof(boolean never, boolean staff, Map<LocalSymbol, Flow> values) {
        static final Proof NONE = new Proof(false, false, Map.of());
        static final Proof STAFF = new Proof(false, true, Map.of());
        static final Proof NEVER = new Proof(true, false, Map.of());

        /** Both hold. */
        Proof and(Proof other) {
            if (never || other == NONE) return this;
            if (other.never || this == NONE) return other;
            Map<LocalSymbol, Flow> all = new HashMap<>(values);
            other.values.forEach((local, value) -> all.merge(local, value, Proof::safer));
            return new Proof(false, staff || other.staff, all);
        }

        /** One of them holds. */
        Proof or(Proof other) {
            if (never || equals(other)) return other;
            if (other.never) return this;
            Map<LocalSymbol, Flow> both = new HashMap<>();
            values.forEach((local, value) -> {
                Flow second = other.values.get(local);
                if (second != null) both.put(local, value.join(second));
            });
            return new Proof(false, staff && other.staff, both);
        }

        static Flow safer(Flow known, Flow proved) { return proved.typed.compareTo(known.typed) < 0 ? proved : known; }

        Proof elsewhere() { return values.isEmpty() ? this : new Proof(never, staff, Map.of()); }

        /** What is still true after the condition was saved in {@code local}: nothing about variables that may change since. */
        Proof savedIn(LocalSymbol local) {
            if (values.isEmpty()) return this;
            Map<LocalSymbol, Flow> lasting = new HashMap<>(values);
            lasting.keySet().removeIf(about -> about.isMutable() || local.isMutable());
            return new Proof(never, staff, lasting);
        }
    }

    /**
     * One step of the way a value took, linked to the step before it.
     *
     * @param expression what the step is about; null for the code at {@code span}
     * @param tainted    whether the way starts outside the script; otherwise it only follows a credential
     */
    record Trail(Evidence.Context context, Span span, String kind, String expression, Trail previous, boolean tainted, int length) { }

    /** Something one part of a script leaves for another: a global, player data, or a part of a list, map or record. */
    static final class Cell {
        private Flow held = NOTHING;
        private int readIn;

        Flow read(int pass) {
            readIn = pass;
            return held;
        }

        /** Adds a value. Returns whether code already scanned in this pass has read the cell without it. */
        boolean write(Flow value, int alternatives, int pass) {
            Flow joined = held.join(value, alternatives);
            if (joined.equals(held)) return false;
            held = joined;
            return readIn == pass;
        }
    }

    /** Code that creates a list, map, record or function. Everything it creates is followed as one. */
    static class Site {
        private final int id;
        final Object creator;
        private final Map<Object, Cell> cells = new LinkedHashMap<>();
        private int readIn;

        Site(int id, Object creator) {
            this.id = id;
            this.creator = creator;
        }

        Cell cell(Object part) {
            return cells.computeIfAbsent(part, ignored -> {
                Cell cell = new Cell();
                cell.readIn = readIn;
                return cell;
            });
        }

        /** The same for whoever finds it in a global, list, map or record. */
        Site kept() { return this; }

        /** Not the identity hash: sets of sites must have the same order in every scan of the same source. */
        @Override public final int hashCode() { return id; }
        @Override public final boolean equals(Object other) { return this == other; }
    }
}
