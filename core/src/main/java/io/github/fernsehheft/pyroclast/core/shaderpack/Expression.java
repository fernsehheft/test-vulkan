package io.github.fernsehheft.pyroclast.core.shaderpack;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleSupplier;

/** A formula for a custom uniform in shaders.properties. Truth values are 1 and 0. */
final class Expression {
    private final List<DoubleSupplier> parts;

    private Expression(List<DoubleSupplier> parts) {
        this.parts = parts;
    }

    void store(double[] target) {
        for (int i = 0; i < parts.size(); i++) target[i] = parts.get(i).getAsDouble();
    }

    static Expression parse(String text, UniformValues values) {
        List<String> tokens = new ArrayList<>();
        for (String token : Preprocessor.tokenize(text)) {
            if (Preprocessor.isSpace(token)) continue;
            String last = tokens.isEmpty() ? "" : tokens.get(tokens.size() - 1);
            if (token.equals("=") && List.of("=", "!", "<", ">").contains(last) || token.equals("&") && last.equals("&") || token.equals("|") && last.equals("|")) {
                tokens.set(tokens.size() - 1, last + token);
            } else {
                tokens.add(token);
            }
        }
        Parser parser = new Parser(tokens, values);
        List<DoubleSupplier> parts = tokens.get(0).matches("vec[234]") ? parser.vector() : List.of(parser.or());
        if (parser.at < tokens.size()) throw new IllegalArgumentException("Unexpected '" + tokens.get(parser.at) + "' in " + text);
        return new Expression(parts);
    }

    private static final class Parser {
        private final List<String> tokens;
        private final UniformValues values;
        private int smoothers;
        int at;

        Parser(List<String> tokens, UniformValues values) {
            this.tokens = tokens;
            this.values = values;
        }

        private boolean take(String token) {
            if (at >= tokens.size() || !tokens.get(at).equals(token)) return false;
            at++;
            return true;
        }

        List<DoubleSupplier> vector() {
            at++;
            return arguments();
        }

        private List<DoubleSupplier> arguments() {
            if (!take("(")) throw new IllegalArgumentException("Expected '('");
            List<DoubleSupplier> result = new ArrayList<>();
            if (take(")")) return result;
            do result.add(or()); while (take(","));
            if (!take(")")) throw new IllegalArgumentException("Expected ')'");
            return result;
        }

        DoubleSupplier or() {
            DoubleSupplier left = and();
            while (take("||")) {
                DoubleSupplier a = left;
                DoubleSupplier b = and();
                left = () -> a.getAsDouble() != 0 || b.getAsDouble() != 0 ? 1 : 0;
            }
            return left;
        }

        private DoubleSupplier and() {
            DoubleSupplier left = comparison();
            while (take("&&")) {
                DoubleSupplier a = left;
                DoubleSupplier b = comparison();
                left = () -> a.getAsDouble() != 0 && b.getAsDouble() != 0 ? 1 : 0;
            }
            return left;
        }

        private DoubleSupplier comparison() {
            DoubleSupplier a = sum();
            if (at >= tokens.size()) return a;
            String operator = tokens.get(at);
            if (!List.of("==", "!=", "<", ">", "<=", ">=").contains(operator)) return a;
            at++;
            DoubleSupplier b = sum();
            return switch (operator) {
                case "==" -> () -> a.getAsDouble() == b.getAsDouble() ? 1 : 0;
                case "!=" -> () -> a.getAsDouble() != b.getAsDouble() ? 1 : 0;
                case "<" -> () -> a.getAsDouble() < b.getAsDouble() ? 1 : 0;
                case ">" -> () -> a.getAsDouble() > b.getAsDouble() ? 1 : 0;
                case "<=" -> () -> a.getAsDouble() <= b.getAsDouble() ? 1 : 0;
                default -> () -> a.getAsDouble() >= b.getAsDouble() ? 1 : 0;
            };
        }

        private DoubleSupplier sum() {
            DoubleSupplier left = product();
            while (true) {
                DoubleSupplier a = left;
                if (take("+")) {
                    DoubleSupplier b = product();
                    left = () -> a.getAsDouble() + b.getAsDouble();
                } else if (take("-")) {
                    DoubleSupplier b = product();
                    left = () -> a.getAsDouble() - b.getAsDouble();
                } else {
                    return left;
                }
            }
        }

        private DoubleSupplier product() {
            DoubleSupplier left = unary();
            while (true) {
                DoubleSupplier a = left;
                if (take("*")) {
                    DoubleSupplier b = unary();
                    left = () -> a.getAsDouble() * b.getAsDouble();
                } else if (take("/")) {
                    DoubleSupplier b = unary();
                    left = () -> a.getAsDouble() / b.getAsDouble();
                } else if (take("%")) {
                    DoubleSupplier b = unary();
                    left = () -> a.getAsDouble() % b.getAsDouble();
                } else {
                    return left;
                }
            }
        }

        private DoubleSupplier unary() {
            if (take("-")) {
                DoubleSupplier a = unary();
                return () -> -a.getAsDouble();
            }
            if (take("+")) return unary();
            if (take("!")) {
                DoubleSupplier a = unary();
                return () -> a.getAsDouble() == 0 ? 1 : 0;
            }
            if (take("(")) {
                DoubleSupplier a = or();
                if (!take(")")) throw new IllegalArgumentException("Expected ')'");
                return a;
            }
            if (at >= tokens.size()) throw new IllegalArgumentException("Unexpected end");
            String token = tokens.get(at++);
            if (!Preprocessor.isIdentifier(token)) {
                double number = Preprocessor.number(token);
                return () -> number;
            }
            if (at < tokens.size() && tokens.get(at).equals("(")) return function(token);
            return variable(token);
        }

        private DoubleSupplier variable(String name) {
            switch (name) {
                case "true" -> { return () -> 1; }
                case "false" -> { return () -> 0; }
                case "pi" -> { return () -> Math.PI; }
                case "PPT_NONE" -> { return () -> 0; }
                case "PPT_RAIN" -> { return () -> 1; }
                case "PPT_SNOW" -> { return () -> 2; }
                default -> { }
            }
            if (name.startsWith("BIOME_") || name.startsWith("CAT_")) {
                // Biomes of other game versions never match.
                Double number = values.constant(name);
                double value = number == null ? -1 : number;
                return () -> value;
            }
            int index = 0;
            // The tokenizer reads ".0" and ".0.1" of a matrix as numbers.
            if (at < tokens.size() && tokens.get(at).matches("\\.\\d(\\.\\d)?")) {
                String part = tokens.get(at++);
                index = part.charAt(1) - '0';
                if (part.length() > 2) index = index * 4 + part.charAt(3) - '0';
                else if (at < tokens.size() && tokens.get(at).matches("\\.\\d")) index = index * 4 + tokens.get(at++).charAt(1) - '0';
            } else if (take(".")) {
                String part = tokens.get(at++);
                index = Math.max("xyzw".indexOf(part), "rgba".indexOf(part));
                if (index < 0 || part.length() != 1) throw new IllegalArgumentException("Unknown component '" + part + "'");
            }
            double[] array = values.get(name);
            int i = index;
            return () -> array[i];
        }

        private DoubleSupplier function(String name) {
            boolean numbered = tokens.size() > at + 2 && tokens.get(at + 1).matches("\\d+") && tokens.get(at + 2).equals(",");
            List<DoubleSupplier> a = arguments();
            int count = a.size();
            DoubleSupplier x = count > 0 ? a.get(0) : () -> 0;
            DoubleSupplier y = count > 1 ? a.get(1) : () -> 0;
            DoubleSupplier z = count > 2 ? a.get(2) : () -> 0;
            return switch (name) {
                case "sin" -> () -> Math.sin(x.getAsDouble());
                case "cos" -> () -> Math.cos(x.getAsDouble());
                case "tan" -> () -> Math.tan(x.getAsDouble());
                case "asin" -> () -> Math.asin(x.getAsDouble());
                case "acos" -> () -> Math.acos(x.getAsDouble());
                case "atan" -> count == 2 ? () -> Math.atan2(x.getAsDouble(), y.getAsDouble()) : () -> Math.atan(x.getAsDouble());
                case "atan2" -> () -> Math.atan2(x.getAsDouble(), y.getAsDouble());
                case "torad" -> () -> Math.toRadians(x.getAsDouble());
                case "todeg" -> () -> Math.toDegrees(x.getAsDouble());
                case "abs" -> () -> Math.abs(x.getAsDouble());
                case "floor" -> () -> Math.floor(x.getAsDouble());
                case "ceil" -> () -> Math.ceil(x.getAsDouble());
                case "round" -> () -> Math.round(x.getAsDouble());
                case "frac" -> () -> x.getAsDouble() - Math.floor(x.getAsDouble());
                case "signum" -> () -> Math.signum(x.getAsDouble());
                case "sqrt" -> () -> Math.sqrt(x.getAsDouble());
                case "exp" -> () -> Math.exp(x.getAsDouble());
                case "exp2" -> () -> Math.pow(2, x.getAsDouble());
                case "exp10" -> () -> Math.pow(10, x.getAsDouble());
                case "log" -> count == 2 ? () -> Math.log(y.getAsDouble()) / Math.log(x.getAsDouble()) : () -> Math.log(x.getAsDouble());
                case "log2" -> () -> Math.log(x.getAsDouble()) / Math.log(2);
                case "log10" -> () -> Math.log10(x.getAsDouble());
                case "pow" -> () -> Math.pow(x.getAsDouble(), y.getAsDouble());
                case "fmod" -> () -> x.getAsDouble() - y.getAsDouble() * Math.floor(x.getAsDouble() / y.getAsDouble());
                case "random" -> Math::random;
                case "clamp" -> () -> Math.max(y.getAsDouble(), Math.min(z.getAsDouble(), x.getAsDouble()));
                case "mix" -> () -> x.getAsDouble() + (y.getAsDouble() - x.getAsDouble()) * z.getAsDouble();
                case "edge" -> () -> y.getAsDouble() < x.getAsDouble() ? 0 : 1;
                case "between" -> () -> x.getAsDouble() >= y.getAsDouble() && x.getAsDouble() <= z.getAsDouble() ? 1 : 0;
                case "equals" -> () -> Math.abs(x.getAsDouble() - y.getAsDouble()) <= z.getAsDouble() ? 1 : 0;
                case "min" -> () -> {
                    double result = Double.POSITIVE_INFINITY;
                    for (DoubleSupplier s : a) result = Math.min(result, s.getAsDouble());
                    return result;
                };
                case "max" -> () -> {
                    double result = Double.NEGATIVE_INFINITY;
                    for (DoubleSupplier s : a) result = Math.max(result, s.getAsDouble());
                    return result;
                };
                case "in" -> () -> {
                    double value = x.getAsDouble();
                    for (int i = 1; i < a.size(); i++) if (a.get(i).getAsDouble() == value) return 1;
                    return 0;
                };
                case "if" -> () -> {
                    for (int i = 0; i + 1 < a.size(); i += 2) if (a.get(i).getAsDouble() != 0) return a.get(i + 1).getAsDouble();
                    return a.get(a.size() - 1).getAsDouble();
                };
                case "smooth" -> {
                    // The number in front of the value is optional.
                    String id = System.identityHashCode(this) + "/" + smoothers++;
                    int first = numbered ? 1 : 0;
                    DoubleSupplier target = a.get(first);
                    DoubleSupplier up = count > first + 1 ? a.get(first + 1) : () -> 1;
                    DoubleSupplier down = count > first + 2 ? a.get(first + 2) : up;
                    yield () -> values.smooth(id, target.getAsDouble(), up.getAsDouble(), down.getAsDouble());
                }
                default -> throw new IllegalArgumentException("Unknown function " + name);
            };
        }
    }
}
