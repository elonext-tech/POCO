package tech.elonext.neural.api;

import java.util.*;
import java.util.regex.Pattern;

/**
 * One typed argument of a tool. Values arrive as text (from rules or from constrained model output)
 * and are checked here before any tool sees them: unknown types, out-of-range numbers, values outside
 * an enum and strings over the length limit are rejected, never coerced.
 */
public final class ArgSpec {
    public enum Type { STRING, INTEGER, BOOLEAN, ENUM }

    public final String name;
    public final Type type;
    public final boolean required;
    final long min, max;
    final int maxLength;
    final Set<String> values;
    final Pattern pattern;

    private ArgSpec(String name, Type type, boolean required, long min, long max, int maxLength, Set<String> values, Pattern pattern) {
        if (name == null || !name.matches("[a-z][a-z0-9_]{0,31}")) throw new IllegalArgumentException("invalid argument name: " + name);
        this.name = name; this.type = type; this.required = required; this.min = min; this.max = max;
        this.maxLength = maxLength; this.values = values; this.pattern = pattern;
    }

    public static ArgSpec text(String name, boolean required, int maxLength) {
        return new ArgSpec(name, Type.STRING, required, 0, 0, maxLength, null, null);
    }
    public static ArgSpec text(String name, boolean required, int maxLength, String regex) {
        return new ArgSpec(name, Type.STRING, required, 0, 0, maxLength, null, Pattern.compile(regex));
    }
    public static ArgSpec integer(String name, boolean required, long min, long max) {
        if (min > max) throw new IllegalArgumentException("min > max");
        return new ArgSpec(name, Type.INTEGER, required, min, max, 0, null, null);
    }
    public static ArgSpec bool(String name, boolean required) {
        return new ArgSpec(name, Type.BOOLEAN, required, 0, 0, 0, null, null);
    }
    public static ArgSpec oneOf(String name, boolean required, String... allowed) {
        if (allowed.length == 0) throw new IllegalArgumentException("empty enum");
        return new ArgSpec(name, Type.ENUM, required, 0, 0, 0, Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(allowed))), null);
    }

    /** Limits, read by grammar builders so constrained decoding can only emit admissible values. */
    public int maxLength() { return maxLength; }
    public long min() { return min; }
    public long max() { return max; }
    public Set<String> allowed() { return values == null ? Collections.<String>emptySet() : values; }

    /** Null when the value is acceptable, otherwise a short reason without echoing the value. */
    public String check(String value) {
        if (value == null) return required ? name + ": obrigatório" : null;
        switch (type) {
            case STRING:
                if (value.length() > maxLength) return name + ": texto longo demais";
                if (value.indexOf('\0') >= 0) return name + ": caractere inválido";
                if (pattern != null && !pattern.matcher(value).matches()) return name + ": formato inválido";
                return null;
            case INTEGER:
                if (!value.matches("-?[0-9]{1,18}")) return name + ": não é número inteiro";
                long n = Long.parseLong(value);
                return n < min || n > max ? name + ": fora do intervalo " + min + ".." + max : null;
            case BOOLEAN:
                return value.equals("true") || value.equals("false") ? null : name + ": use true ou false";
            default:
                return values.contains(value) ? null : name + ": valor não permitido";
        }
    }
}
