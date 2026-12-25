package dev.tachyonscript.security;

import dev.tachyonscript.security.Flow.Typed;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** What the library's text functions return, and which checks on typed text prove something about it. */
final class TextChecks {
    /** A class of characters a word may contain. A range must stay inside the letters or the digits: {@code [.-_]} has "@" and "/". */
    private static final String CHARACTERS =
            "\\[-?(?:(?:\\p{L}-\\p{L}|\\p{N}-\\p{N}|\\\\[wd])-?|[\\p{L}\\p{M}\\p{N}_:.+]|\\\\[.\\-_+:])++-?\\]";
    /** Possessive: a script chooses what this reads, and a long text would overflow the stack otherwise. */
    private static final Pattern WORD = Pattern.compile("(?:\\(\\?i\\)|\\(\\?:|[\\^$()|*+?]|\\{\\d+(?:,\\d*)?\\}|[\\p{L}\\p{M}\\p{N}_:]|\\\\[wd.\\-_+:]|"
            + CHARACTERS + ")++");
    /** Functions whose result is a word when they are given one. */
    private static final Set<String> WORD_TO_WORD = Set.of("string.trim", "string.lower", "string.upper", "string.capitalize",
            "string.substring", "string.charAt", "string.truncate", "string.replace");

    private TextChecks() { }

    /**
     * Whether a text matching this whole pattern is one word that cannot add anything to a command: letters, digits and
     * {@code _ - . : +}. Patterns this does not understand count as letting everything through.
     */
    static boolean word(String regex) { return WORD.matcher(regex).matches(); }

    /** Whether removing what this pattern finds leaves such a word: {@code [^a-z0-9_]}. */
    private static boolean leavesWord(String regex) {
        return regex.startsWith("[^") && regex.indexOf(']') >= regex.length() - 2 && word("[" + regex.substring(2));
    }

    /** The permission command this text runs, or null. */
    static String privilege(Object text) {
        String verb = text instanceof String command ? SecurityAnalyzer.verb(command + " ") : null;
        return SecurityAnalyzer.privilegeCommand(verb) ? verb : null;
    }

    /** What a library function without a rule of its own returns. {@code all} is what is known about its arguments together. */
    static Flow result(String name, List<Flow> arguments, Flow all) {
        Typed typed = typed(name, arguments, all.typed());
        // A template can have the word anywhere, but its beginning still comes from whoever wrote it.
        String unknown = typed == Typed.WORD && !name.equals("string.replace") ? Flow.WORD_GAP : Flow.GAP;
        Set<Object> results = new LinkedHashSet<>();
        if (name.startsWith("string."))
            for (Object text : arguments.getFirst().texts()) results.add(text instanceof String known ? result(name, known, arguments, unknown) : unknown);
        return all.computed().typed(typed).known(results.isEmpty() ? Set.of(unknown) : results);
    }

    private static Typed typed(String name, List<Flow> arguments, Typed most) {
        if (most != Typed.NO && name.equals("string.replaceAll") && arguments.get(1).constant() instanceof String regex && leavesWord(regex)
                && arguments.get(2).constant() instanceof String text && (text.isEmpty() || word(text))) return Typed.WORD;
        // Received positions in a fixed alphabet can spell any text.
        if ((name.equals("string.charAt") || name.equals("string.substring")) && !arguments.getFirst().open()
                && arguments.subList(1, arguments.size()).stream().anyMatch(Flow::tainted)) return Typed.FREELY;
        // Replacing the underscores of a word by spaces makes several words of it.
        boolean word = WORD_TO_WORD.contains(name) && (!name.equals("string.replace") || arguments.getFirst().typed() == Typed.NO);
        return most == Typed.WORD && !word ? Typed.FREELY : most;
    }

    private static String result(String name, String text, List<Flow> arguments, String unknown) {
        return switch (name) {
            case "string.trim" -> text.trim();
            case "string.lower" -> text.toLowerCase(Locale.ROOT);
            case "string.upper" -> text.toUpperCase(Locale.ROOT);
            case "string.reversed" -> new StringBuilder(text).reverse().toString();
            case "string.replace" -> {
                Set<Object> replacements = arguments.get(2).texts();
                yield arguments.get(1).constant() instanceof String from && !from.isEmpty() && replacements.size() == 1
                        ? text.replace(from, String.valueOf(replacements.iterator().next())) : unknown;
            }
            case "string.substring" -> {
                int from = position(arguments.get(1), text), to = arguments.size() == 2 ? text.length() : position(arguments.get(2), text);
                yield from < 0 || to < from ? unknown : text.substring(from, to);
            }
            default -> unknown;
        };
    }

    /** A constant position inside the known beginning of a text, or -1. */
    private static int position(Flow argument, String text) {
        int known = text.split("[" + Flow.GAP + Flow.WORD_GAP + "]", 2)[0].length();
        return argument.constant() instanceof Number number && number.intValue() >= 0 && number.intValue() <= known ? number.intValue() : -1;
    }
}
