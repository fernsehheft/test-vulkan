package io.github.fernsehheft.pyroclast.core.shaderpack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A C style preprocessor for GLSL and for the properties files of shader packs.
 *
 * <p>It is more forgiving than the one in the shader compiler, as OpenGL drivers are, and it keeps comments, because
 * packs put settings such as {@code DRAWBUFFERS} into them.
 */
public final class Preprocessor {
    /** @param parameters null for a macro without a parameter list */
    private record Macro(List<String> parameters, List<String> body) {}

    private static final class Conditional {
        final boolean parentActive;
        boolean active;
        boolean taken;

        Conditional(boolean parentActive, boolean condition) {
            this.parentActive = parentActive;
            this.active = parentActive && condition;
            this.taken = condition;
        }
    }

    private static final Pattern DIRECTIVE = Pattern.compile("^\\s*#\\s*(\\w+)\\s*(.*)$", Pattern.DOTALL);
    private static final Pattern VERSION = Pattern.compile("^(\\d+)\\s*(\\w*)");
    private static final Pattern DEFINE = Pattern.compile("^(\\w+)(\\(([^)]*)\\))?(.*)$", Pattern.DOTALL);

    private final Map<String, Macro> macros = new HashMap<>();
    private final boolean properties;
    private final StringBuilder out = new StringBuilder();
    private final StringBuilder pending = new StringBuilder();
    private int version = 110;
    private String profile = "";

    private Preprocessor(Map<String, String> defines, boolean properties) {
        this.properties = properties;
        defines.forEach((name, value) -> macros.put(name, new Macro(null, tokenize(value))));
    }

    /** @param profile "compatibility", "core" or empty */
    public record Result(String text, int version, String profile) {}

    public static Result glsl(String source, Map<String, String> defines) {
        Preprocessor p = new Preprocessor(defines, false);
        p.run(source);
        return new Result(p.out.toString(), p.version, p.profile);
    }

    /** For .properties files: only the directives count, other lines stay as they are apart from macro values. */
    public static String properties(String source, Map<String, String> defines) {
        Preprocessor p = new Preprocessor(defines, true);
        p.run(source);
        return p.out.toString();
    }

    private void run(String source) {
        source = source.replace("\\\n", properties ? "\\\n" : "");
        List<Conditional> stack = new ArrayList<>();
        boolean inComment = false;
        int at = 0;
        while (at < source.length()) {
            int end = source.indexOf('\n', at);
            if (end < 0) end = source.length();
            String line = source.substring(at, end);
            at = end + 1;
            boolean active = stack.isEmpty() || stack.get(stack.size() - 1).active;
            Matcher directive = inComment ? null : DIRECTIVE.matcher(line);
            if (directive == null || !directive.matches() || properties && !isConditional(directive.group(1))) {
                if (!properties) inComment = endsInComment(line, inComment);
                if (active) pending.append(line);
                pending.append('\n');
                continue;
            }
            String rest = directive.group(2);
            boolean opensComment = endsInComment(rest, false);
            rest = stripComments(rest).strip();
            switch (directive.group(1)) {
                case "ifdef" -> stack.add(new Conditional(active, macros.containsKey(firstWord(rest))));
                case "ifndef" -> stack.add(new Conditional(active, !macros.containsKey(firstWord(rest))));
                case "if" -> stack.add(new Conditional(active, active && evaluate(rest) != 0));
                case "elif" -> {
                    if (!stack.isEmpty()) {
                        Conditional c = stack.get(stack.size() - 1);
                        c.active = c.parentActive && !c.taken && evaluate(rest) != 0;
                        c.taken |= c.active;
                    }
                }
                case "else" -> {
                    if (!stack.isEmpty()) {
                        Conditional c = stack.get(stack.size() - 1);
                        c.active = c.parentActive && !c.taken;
                        c.taken = true;
                    }
                }
                case "endif" -> {
                    if (!stack.isEmpty()) stack.remove(stack.size() - 1);
                }
                case "define" -> {
                    if (active) {
                        flush();
                        define(rest);
                    }
                }
                case "undef" -> {
                    if (active) {
                        flush();
                        macros.remove(firstWord(rest));
                    }
                }
                case "version" -> {
                    Matcher v = VERSION.matcher(rest);
                    if (active && v.find()) {
                        version = Integer.parseInt(v.group(1));
                        profile = v.group(2);
                    }
                }
                default -> { } // extension, line, pragma, error, warning
            }
            // Keep the line count, and a comment that starts behind the directive.
            if (opensComment && !properties) {
                inComment = true;
                pending.append("/*");
            }
            pending.append('\n');
        }
        flush();
    }

    private static boolean isConditional(String directive) {
        return switch (directive) {
            case "ifdef", "ifndef", "if", "elif", "else", "endif", "define", "undef" -> true;
            default -> false;
        };
    }

    private static String firstWord(String s) {
        int end = 0;
        while (end < s.length() && isWord(s.charAt(end))) end++;
        return s.substring(0, end);
    }

    private static boolean endsInComment(String line, boolean inComment) {
        for (int i = 0; i < line.length() - 1; i++) {
            if (inComment) {
                if (line.charAt(i) == '*' && line.charAt(i + 1) == '/') {
                    inComment = false;
                    i++;
                }
            } else if (line.charAt(i) == '/') {
                if (line.charAt(i + 1) == '/') return false;
                if (line.charAt(i + 1) == '*') {
                    inComment = true;
                    i++;
                }
            }
        }
        return inComment;
    }

    static String stripComments(String s) {
        if (s.indexOf('/') < 0) return s;
        StringBuilder result = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            char next = i + 1 < s.length() ? s.charAt(i + 1) : 0;
            if (c == '/' && next == '/') {
                while (i < s.length() && s.charAt(i) != '\n') i++;
                if (i < s.length()) result.append('\n');
            } else if (c == '/' && next == '*') {
                int end = s.indexOf("*/", i + 2);
                if (end < 0) end = s.length();
                for (int j = i; j < end; j++) if (s.charAt(j) == '\n') result.append('\n');
                result.append(' ');
                i = end + 1;
            } else {
                result.append(c);
            }
        }
        return result.toString();
    }

    private void define(String text) {
        Matcher m = DEFINE.matcher(text);
        if (!m.matches()) return;
        List<String> parameters = null;
        if (m.group(2) != null) {
            parameters = new ArrayList<>();
            for (String p : m.group(3).split(",")) if (!p.isBlank()) parameters.add(p.strip());
        }
        macros.put(m.group(1), new Macro(parameters, tokenize(m.group(4).strip())));
    }

    private void flush() {
        if (pending.length() == 0) return;
        // A property like "program.world0/x.enabled=FOO" is evaluated by whoever reads it.
        if (properties) out.append(pending);
        else for (String token : expand(tokenize(pending), Set.of())) out.append(token);
        pending.setLength(0);
    }

    // ---- macro expansion ----

    private static boolean isWord(char c) {
        return c == '_' || c >= '0' && c <= '9' || c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z';
    }

    static boolean isIdentifier(String token) {
        char c = token.charAt(0);
        return c == '_' || c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z';
    }

    static boolean isSpace(String token) {
        return Character.isWhitespace(token.charAt(0)) || token.startsWith("//") || token.startsWith("/*");
    }

    /** Splits into words, numbers, runs of white space, comments and single characters. */
    static List<String> tokenize(CharSequence s) {
        List<String> tokens = new ArrayList<>(s.length() / 4 + 4);
        int length = s.length();
        for (int i = 0; i < length; ) {
            int start = i;
            char c = s.charAt(i++);
            if (c >= '0' && c <= '9' || c == '.' && i < length && Character.isDigit(s.charAt(i))) {
                boolean hex = c == '0' && i < length && (s.charAt(i) == 'x' || s.charAt(i) == 'X');
                while (i < length) {
                    char n = s.charAt(i);
                    char before = s.charAt(i - 1);
                    if (isWord(n) || n == '.' || !hex && (n == '+' || n == '-') && (before == 'e' || before == 'E')) i++;
                    else break;
                }
            } else if (isWord(c)) {
                while (i < length && isWord(s.charAt(i))) i++;
            } else if (Character.isWhitespace(c)) {
                while (i < length && Character.isWhitespace(s.charAt(i))) i++;
            } else if (c == '/' && i < length && s.charAt(i) == '/') {
                while (i < length && s.charAt(i) != '\n') i++;
            } else if (c == '/' && i < length && s.charAt(i) == '*') {
                i++;
                while (i < length && !(s.charAt(i) == '/' && s.charAt(i - 1) == '*' && i > start + 2)) i++;
                i = Math.min(length, i + 1);
            }
            tokens.add(s.subSequence(start, i).toString());
        }
        return tokens;
    }

    private List<String> expand(List<String> tokens, Set<String> hidden) {
        List<String> result = new ArrayList<>(tokens.size());
        for (int i = 0; i < tokens.size(); i++) {
            String token = tokens.get(i);
            Macro macro = isIdentifier(token) && !hidden.contains(token) ? macros.get(token) : null;
            if (macro == null) {
                result.add(token);
                continue;
            }
            List<String> body = macro.body;
            if (macro.parameters != null) {
                int open = i + 1;
                while (open < tokens.size() && isSpace(tokens.get(open))) open++;
                if (open >= tokens.size() || !tokens.get(open).equals("(")) {
                    result.add(token);
                    continue;
                }
                List<List<String>> arguments = new ArrayList<>();
                int close = arguments(tokens, open, arguments);
                if (close < 0) {
                    result.add(token);
                    continue;
                }
                body = substitute(macro, arguments, hidden);
                i = close;
            }
            Set<String> inner = new HashSet<>(hidden);
            inner.add(token);
            List<String> expanded = expand(body, inner);
            // The result of an object-like macro may be the name of a function-like one.
            if (!expanded.isEmpty() && i + 1 < tokens.size() && isIdentifier(expanded.get(expanded.size() - 1))) {
                String last = expanded.get(expanded.size() - 1);
                Macro next = inner.contains(last) ? null : macros.get(last);
                if (next != null && next.parameters != null) {
                    List<String> joined = new ArrayList<>(List.of(last));
                    joined.addAll(tokens.subList(i + 1, tokens.size()));
                    result.addAll(expanded.subList(0, expanded.size() - 1));
                    result.addAll(expand(joined, hidden));
                    return result;
                }
            }
            result.addAll(expanded);
        }
        return result;
    }

    /** Collects the arguments after an opening parenthesis. Returns the index of the closing one, or -1. */
    private static int arguments(List<String> tokens, int open, List<List<String>> arguments) {
        int depth = 0;
        List<String> current = new ArrayList<>();
        for (int i = open; i < tokens.size(); i++) {
            String token = tokens.get(i);
            if (token.equals("(") || token.equals("[")) {
                if (depth++ > 0) current.add(token);
            } else if (token.equals(")") || token.equals("]")) {
                if (--depth == 0) {
                    arguments.add(current);
                    return i;
                }
                current.add(token);
            } else if (token.equals(",") && depth == 1) {
                arguments.add(current);
                current = new ArrayList<>();
            } else {
                current.add(token);
            }
        }
        return -1;
    }

    private List<String> substitute(Macro macro, List<List<String>> arguments, Set<String> hidden) {
        List<String> result = new ArrayList<>();
        List<String> body = macro.body;
        for (int i = 0; i < body.size(); i++) {
            String token = body.get(i);
            int parameter = macro.parameters.indexOf(token);
            boolean pasteBefore = result.size() >= 1 && endsWithPaste(result);
            boolean pasteAfter = isPaste(body, i + 1);
            if (pasteBefore) removePaste(result);
            List<String> value = parameter < 0 || parameter >= arguments.size() ? parameter < 0 ? List.of(token) : List.of()
                    : pasteBefore || pasteAfter ? trim(arguments.get(parameter)) : expand(arguments.get(parameter), hidden);
            if (pasteBefore && !result.isEmpty() && !value.isEmpty()) {
                String joined = result.remove(result.size() - 1) + value.get(0);
                result.addAll(tokenize(joined));
                result.addAll(value.subList(1, value.size()));
            } else {
                result.addAll(value);
            }
        }
        return result;
    }

    private static List<String> trim(List<String> tokens) {
        int start = 0;
        int end = tokens.size();
        while (start < end && isSpace(tokens.get(start))) start++;
        while (end > start && isSpace(tokens.get(end - 1))) end--;
        return tokens.subList(start, end);
    }

    private static boolean isPaste(List<String> body, int i) {
        while (i < body.size() && isSpace(body.get(i))) i++;
        return i + 1 < body.size() && body.get(i).equals("#") && body.get(i + 1).equals("#");
    }

    private static boolean endsWithPaste(List<String> tokens) {
        int i = tokens.size() - 1;
        while (i >= 0 && isSpace(tokens.get(i))) i--;
        return i >= 1 && tokens.get(i).equals("#") && tokens.get(i - 1).equals("#");
    }

    private static void removePaste(List<String> tokens) {
        while (isSpace(tokens.get(tokens.size() - 1))) tokens.remove(tokens.size() - 1);
        tokens.remove(tokens.size() - 1);
        tokens.remove(tokens.size() - 1);
        while (!tokens.isEmpty() && isSpace(tokens.get(tokens.size() - 1))) tokens.remove(tokens.size() - 1);
    }

    // ---- #if expressions ----

    /** Evaluates a condition with the given definitions, for example from shaders.properties. */
    public static boolean condition(String expression, Map<String, String> defines) {
        return new Preprocessor(defines, true).evaluate(expression) != 0;
    }

    private double evaluate(String expression) {
        // "defined" must see the names before they are expanded.
        List<String> tokens = tokenize(expression);
        List<String> resolved = new ArrayList<>();
        for (int i = 0; i < tokens.size(); i++) {
            if (!tokens.get(i).equals("defined")) {
                resolved.add(tokens.get(i));
                continue;
            }
            int name = i + 1;
            while (name < tokens.size() && (isSpace(tokens.get(name)) || tokens.get(name).equals("("))) name++;
            if (name >= tokens.size()) break;
            boolean parenthesis = tokens.subList(i, name).contains("(");
            resolved.add(macros.containsKey(tokens.get(name)) ? "1" : "0");
            i = name;
            if (parenthesis) while (i + 1 < tokens.size() && !tokens.get(i).equals(")")) i++;
        }
        List<String> terms = new ArrayList<>();
        for (String token : expand(resolved, Set.of())) if (!isSpace(token)) terms.add(token);
        try {
            return new Condition(terms).parse(0);
        } catch (RuntimeException e) {
            return 0;
        }
    }

    private static final class Condition {
        private static final String[][] LEVELS = {{"||"}, {"&&"}, {"|"}, {"^"}, {"&"}, {"==", "!="}, {"<=", ">=", "<", ">"}, {"<<", ">>"}, {"+", "-"}, {"*", "/", "%"}};
        private final List<String> tokens = new ArrayList<>();
        private int at;

        Condition(List<String> raw) {
            for (int i = 0; i < raw.size(); i++) {
                String pair = i + 1 < raw.size() ? raw.get(i) + raw.get(i + 1) : "";
                switch (pair) {
                    case "||", "&&", "==", "!=", "<=", ">=", "<<", ">>" -> {
                        tokens.add(pair);
                        i++;
                    }
                    default -> tokens.add(raw.get(i));
                }
            }
        }

        double parse(int level) {
            if (level == LEVELS.length) return unary();
            double left = parse(level + 1);
            while (at < tokens.size() && List.of(LEVELS[level]).contains(tokens.get(at))) {
                String operator = tokens.get(at++);
                double right = parse(level + 1);
                left = apply(operator, left, right);
            }
            return left;
        }

        private static double apply(String operator, double a, double b) {
            return switch (operator) {
                case "||" -> a != 0 || b != 0 ? 1 : 0;
                case "&&" -> a != 0 && b != 0 ? 1 : 0;
                case "|" -> (long) a | (long) b;
                case "^" -> (long) a ^ (long) b;
                case "&" -> (long) a & (long) b;
                case "==" -> a == b ? 1 : 0;
                case "!=" -> a != b ? 1 : 0;
                case "<=" -> a <= b ? 1 : 0;
                case ">=" -> a >= b ? 1 : 0;
                case "<" -> a < b ? 1 : 0;
                case ">" -> a > b ? 1 : 0;
                case "<<" -> (long) a << (long) b;
                case ">>" -> (long) a >> (long) b;
                case "+" -> a + b;
                case "-" -> a - b;
                case "*" -> a * b;
                case "%" -> b == 0 ? 0 : a % b;
                default -> b == 0 ? 0 : a == Math.rint(a) && b == Math.rint(b) ? (long) a / (long) b : a / b;
            };
        }

        private double unary() {
            String token = tokens.get(at++);
            switch (token) {
                case "!" -> { return unary() == 0 ? 1 : 0; }
                case "-" -> { return -unary(); }
                case "+" -> { return unary(); }
                case "~" -> { return ~(long) unary(); }
                case "(" -> {
                    double value = parse(0);
                    at++;
                    return value;
                }
                default -> { }
            }
            if (token.equals("true")) return 1;
            if (isIdentifier(token)) return 0;
            return number(token);
        }
    }

    static double number(String token) {
        String t = token.toLowerCase(java.util.Locale.ROOT);
        if (t.startsWith("0x")) return Long.parseLong(t.substring(2).replaceAll("u$", ""), 16);
        t = t.replaceAll("(lf|f|u|l)$", "");
        if (t.length() > 1 && t.matches("0[0-7]+")) return Long.parseLong(t, 8);
        return Double.parseDouble(t);
    }
}
