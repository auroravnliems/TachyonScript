package dev.tachyonscript.language.format;

import dev.tachyonscript.language.diagnostic.DiagnosticCollector;
import dev.tachyonscript.language.lexer.Comment;
import dev.tachyonscript.language.lexer.LexResult;
import dev.tachyonscript.language.lexer.Lexer;
import dev.tachyonscript.language.lexer.Token;
import dev.tachyonscript.language.lexer.TokenKind;
import dev.tachyonscript.language.source.SourceFile;

import java.util.ArrayList;
import java.util.List;

/**
 * The {@code tys fmt} layout: indentation by nesting (four spaces per level), no trailing
 * whitespace, at most one blank line in a row, one newline at the end, and the file's own line
 * endings. Text inside tokens and comments is never changed: lines that continue a multi-line
 * string or block comment are copied as they are. Every result is checked to lex to the same
 * tokens and comments as its input, so formatting cannot change what a script does.
 */
public final class Formatter {
    private static final String INDENT = "    ";

    private Formatter() { }

    /** The formatted text, or the input unchanged when it does not lex cleanly. */
    public static String format(SourceFile file) {
        DiagnosticCollector diagnostics = new DiagnosticCollector();
        LexResult lexed = Lexer.lex(file, diagnostics);
        if (diagnostics.errorCount() > 0) return file.content();
        String text = file.content();
        String newline = text.contains("\r\n") ? "\r\n" : "\n";
        List<int[]> lines = lines(text);
        List<Token> tokens = lexed.tokens();
        List<int[]> verbatim = multiLine(text, tokens, lexed.comments());

        StringBuilder out = new StringBuilder(text.length() + 64);
        List<Integer> open = new ArrayList<>(); // the line each unclosed bracket was opened on
        int next = 0;
        int blank = 0;
        boolean started = false;
        for (int index = 0; index < lines.size(); index++) {
            int start = lines.get(index)[0], end = lines.get(index)[1];
            if (inside(start, verbatim)) {
                // The text of a string or block comment, newline included: copied as it is.
                out.append(text, start, end).append(newline);
                blank = 0;
                started = true;
                while (next < tokens.size() && tokens.get(next).start() < end) apply(tokens.get(next++), index, open);
                continue;
            }
            String content = stripTrailing(text.substring(start, end));
            String body = content.stripLeading();
            if (body.isEmpty()) {
                if (started) blank++;
                continue;
            }
            if (blank > 0) out.append(newline);
            blank = 0;
            started = true;

            // Leading closing brackets belong to the level they close.
            int first = next;
            while (first < tokens.size() && tokens.get(first).start() < start) first++;
            int closers = 0;
            for (int t = first; t < tokens.size() && tokens.get(t).start() < end && closing(tokens.get(t).kind()); t++) closers++;
            int level = levels(open, Math.max(0, open.size() - closers));
            if (continuation(tokens, first, end)) level++;
            out.append(INDENT.repeat(level)).append(body).append(newline);
            while (next < tokens.size() && tokens.get(next).start() < end) apply(tokens.get(next++), index, open);
        }
        String result = out.toString();
        if (result.isEmpty()) return "";
        if (!sameTokens(lexed, Lexer.lex(new SourceFile(file.path(), result), new DiagnosticCollector())))
            throw new IllegalStateException("Formatting would change the tokens of " + file.path());
        return result;
    }

    /** Whether formatting would change the file. */
    public static boolean formatted(SourceFile file) {
        return format(file).equals(file.content());
    }

    private static void apply(Token token, int line, List<Integer> open) {
        if (opening(token.kind())) open.add(line);
        else if (closing(token.kind()) && !open.isEmpty()) open.removeLast();
    }

    /** One level per line that opened brackets: {@code foo(() => {} opens two but indents once. */
    private static int levels(List<Integer> open, int count) {
        int levels = 0;
        for (int i = 0; i < count; i++) if (i == 0 || !open.get(i).equals(open.get(i - 1))) levels++;
        return levels;
    }

    /** A line that continues an expression from the line before: {@code .call()}, {@code && b}, {@code ?: c}. */
    private static boolean continuation(List<Token> tokens, int first, int end) {
        if (first >= tokens.size() || tokens.get(first).start() >= end) return false;
        return switch (tokens.get(first).kind()) {
            case DOT, QUESTION_DOT, AMP_AMP, PIPE_PIPE, PLUS, STAR, SLASH, PERCENT, QUESTION_QUESTION, QUESTION -> true;
            default -> false;
        };
    }

    private static boolean opening(TokenKind kind) {
        return kind == TokenKind.LBRACE || kind == TokenKind.LPAREN || kind == TokenKind.LBRACKET;
    }

    private static boolean closing(TokenKind kind) {
        return kind == TokenKind.RBRACE || kind == TokenKind.RPAREN || kind == TokenKind.RBRACKET;
    }

    /** [start, end) of the tokens and comments that run over more than one line. */
    private static List<int[]> multiLine(String text, List<Token> tokens, List<Comment> comments) {
        List<int[]> spans = new ArrayList<>();
        for (Token token : tokens)
            if (token.kind() != TokenKind.NEWLINE && breaks(text, token.start(), token.end())) spans.add(new int[] {token.start(), token.end()});
        for (Comment comment : comments)
            if (breaks(text, comment.span().start(), comment.span().end())) spans.add(new int[] {comment.span().start(), comment.span().end()});
        return spans;
    }

    private static boolean breaks(String text, int start, int end) {
        for (int i = start; i < end && i < text.length(); i++) if (text.charAt(i) == '\n' || text.charAt(i) == '\r') return true;
        return false;
    }

    private static boolean inside(int lineStart, List<int[]> spans) {
        for (int[] span : spans) if (span[0] < lineStart && span[1] > lineStart) return true;
        return false;
    }

    /** [start, end) of each line without its line terminator. */
    private static List<int[]> lines(String text) {
        List<int[]> lines = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\r') {
                lines.add(new int[] {start, i});
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
                start = i + 1;
            }
        }
        if (start < text.length()) lines.add(new int[] {start, text.length()});
        return lines;
    }

    private static String stripTrailing(String line) {
        int end = line.length();
        while (end > 0 && (line.charAt(end - 1) == ' ' || line.charAt(end - 1) == '\t')) end--;
        return line.substring(0, end);
    }

    /** Blank lines only move NEWLINE tokens; everything else must be identical. */
    private static boolean sameTokens(LexResult before, LexResult after) {
        List<String> a = significant(before), b = significant(after);
        return a.equals(b);
    }

    private static List<String> significant(LexResult lexed) {
        List<String> result = new ArrayList<>();
        for (Token token : lexed.tokens()) if (token.kind() != TokenKind.NEWLINE) result.add(token.kind() + ":" + token.text());
        for (Comment comment : lexed.comments()) result.add("#" + comment.kind() + ":" + comment.text().stripTrailing());
        return result;
    }
}
