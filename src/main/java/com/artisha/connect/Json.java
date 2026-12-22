package com.artisha.connect;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Small dependency-free JSON reader/writer used by the desktop client and its self-tests. */
public final class Json {
    private Json() {}

    public static Object parse(String text) {
        Parser parser = new Parser(text);
        Object value = parser.parseValue();
        parser.skipWs();
        if (parser.pos != text.length()) throw new IllegalArgumentException("Unexpected JSON tail at " + parser.pos);
        return value;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> object(Object value) {
        return value instanceof Map<?, ?> ? (Map<String, Object>) value : new LinkedHashMap<>();
    }

    @SuppressWarnings("unchecked")
    public static List<Object> array(Object value) {
        return value instanceof List<?> ? (List<Object>) value : new ArrayList<>();
    }

    public static String str(Object value) {
        return value == null ? "" : value instanceof String ? (String) value : String.valueOf(value);
    }

    public static long lng(Object value) {
        if (value instanceof Number) return ((Number) value).longValue();
        if (value instanceof String) try { return Long.parseLong(((String) value).trim()); } catch (Exception ignored) {}
        return 0L;
    }

    public static int integer(Object value) {
        return (int) lng(value);
    }

    public static boolean bool(Object value) {
        if (value instanceof Boolean) return (Boolean) value;
        if (value instanceof Number) return ((Number) value).longValue() != 0L;
        if (value instanceof String) return "true".equalsIgnoreCase(((String) value).trim()) || "1".equals(((String) value).trim());
        return false;
    }

    public static String pretty(Object value) {
        StringBuilder b = new StringBuilder();
        write(value, b, true, 0);
        return b.toString();
    }

    public static String compact(Object value) {
        StringBuilder b = new StringBuilder();
        write(value, b, false, 0);
        return b.toString();
    }

    private static void write(Object value, StringBuilder b, boolean pretty, int depth) {
        if (value == null) {
            b.append("null");
        } else if (value instanceof String) {
            quote((String) value, b);
        } else if (value instanceof Boolean) {
            b.append(value);
        } else if (value instanceof Number) {
            Number n = (Number) value;
            if (n instanceof Double || n instanceof Float) {
                double d = n.doubleValue();
                if (d == Math.rint(d) && !Double.isInfinite(d)) b.append((long) d); else b.append(d);
            } else {
                b.append(n.longValue());
            }
        } else if (value instanceof Map<?, ?>) {
            Map<?, ?> map = (Map<?, ?>) value;
            b.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (!first) b.append(',');
                first = false;
                if (pretty) newline(b, depth + 1);
                quote(String.valueOf(e.getKey()), b);
                b.append(pretty ? ": " : ":");
                write(e.getValue(), b, pretty, depth + 1);
            }
            if (pretty && !map.isEmpty()) newline(b, depth);
            b.append('}');
        } else if (value instanceof List<?>) {
            List<?> list = (List<?>) value;
            b.append('[');
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) b.append(',');
                if (pretty) newline(b, depth + 1);
                write(list.get(i), b, pretty, depth + 1);
            }
            if (pretty && !list.isEmpty()) newline(b, depth);
            b.append(']');
        } else {
            quote(String.valueOf(value), b);
        }
    }

    private static void newline(StringBuilder b, int depth) {
        b.append('\n');
        for (int i = 0; i < depth; i++) b.append("  ");
    }

    private static void quote(String value, StringBuilder b) {
        b.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                case '\b': b.append("\\b"); break;
                case '\f': b.append("\\f"); break;
                default:
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c)); else b.append(c);
            }
        }
        b.append('"');
    }

    private static final class Parser {
        final String s;
        int pos;

        Parser(String s) { this.s = s; }

        void skipWs() {
            while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) pos++;
        }

        Object parseValue() {
            skipWs();
            if (pos >= s.length()) throw new IllegalArgumentException("Unexpected end of JSON");
            char c = s.charAt(pos);
            switch (c) {
                case '{': return parseObject();
                case '[': return parseArray();
                case '"': return parseString();
                case 't': expect("true"); return Boolean.TRUE;
                case 'f': expect("false"); return Boolean.FALSE;
                case 'n': expect("null"); return null;
                default: return parseNumber();
            }
        }

        void expect(String literal) {
            if (!s.startsWith(literal, pos)) throw new IllegalArgumentException("Invalid JSON token at " + pos);
            pos += literal.length();
        }

        Map<String, Object> parseObject() {
            Map<String, Object> map = new LinkedHashMap<>();
            pos++;
            skipWs();
            if (pos < s.length() && s.charAt(pos) == '}') { pos++; return map; }
            while (true) {
                skipWs();
                if (pos >= s.length() || s.charAt(pos) != '"') throw new IllegalArgumentException("Expected key at " + pos);
                String key = parseString();
                skipWs();
                if (pos >= s.length() || s.charAt(pos) != ':') throw new IllegalArgumentException("Expected ':' at " + pos);
                pos++;
                map.put(key, parseValue());
                skipWs();
                if (pos >= s.length()) throw new IllegalArgumentException("Unclosed object");
                char c = s.charAt(pos++);
                if (c == '}') return map;
                if (c != ',') throw new IllegalArgumentException("Expected ',' at " + (pos - 1));
            }
        }

        List<Object> parseArray() {
            List<Object> list = new ArrayList<>();
            pos++;
            skipWs();
            if (pos < s.length() && s.charAt(pos) == ']') { pos++; return list; }
            while (true) {
                list.add(parseValue());
                skipWs();
                if (pos >= s.length()) throw new IllegalArgumentException("Unclosed array");
                char c = s.charAt(pos++);
                if (c == ']') return list;
                if (c != ',') throw new IllegalArgumentException("Expected ',' at " + (pos - 1));
            }
        }

        String parseString() {
            pos++;
            StringBuilder b = new StringBuilder();
            while (pos < s.length()) {
                char c = s.charAt(pos++);
                if (c == '"') return b.toString();
                if (c == '\\') {
                    if (pos >= s.length()) throw new IllegalArgumentException("Bad escape");
                    char e = s.charAt(pos++);
                    switch (e) {
                        case '"': b.append('"'); break;
                        case '\\': b.append('\\'); break;
                        case '/': b.append('/'); break;
                        case 'b': b.append('\b'); break;
                        case 'f': b.append('\f'); break;
                        case 'n': b.append('\n'); break;
                        case 'r': b.append('\r'); break;
                        case 't': b.append('\t'); break;
                        case 'u':
                            if (pos + 4 > s.length()) throw new IllegalArgumentException("Bad unicode escape");
                            b.append((char) Integer.parseInt(s.substring(pos, pos + 4), 16));
                            pos += 4;
                            break;
                        default: throw new IllegalArgumentException("Bad escape \\" + e);
                    }
                } else {
                    b.append(c);
                }
            }
            throw new IllegalArgumentException("Unclosed string");
        }

        Object parseNumber() {
            int start = pos;
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if ((c >= '0' && c <= '9') || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') pos++; else break;
            }
            if (start == pos) throw new IllegalArgumentException("Invalid JSON value at " + pos);
            String token = s.substring(start, pos);
            try {
                if (token.contains(".") || token.contains("e") || token.contains("E")) return Double.parseDouble(token);
                return Long.parseLong(token);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Invalid number " + token);
            }
        }
    }
}
