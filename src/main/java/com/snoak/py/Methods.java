package com.snoak.py;

import com.snoak.py.Interpreter.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Methods on str, list and dict values (e.g. {@code "a,b".split(",")}). */
final class Methods {
    private Methods() {}

    @SuppressWarnings("unchecked")
    static Object invoke(Interpreter in, Object t, String name, List<Object> a) {
        if (t instanceof Native n) return n.call(name, a);
        if (t instanceof String s) return str(in, s, name, a);
        if (t instanceof PyTuple tu) return tuple(in, tu, name, a);
        if (t instanceof List<?> l) return list(in, (List<Object>) l, name, a);
        if (t instanceof Map<?, ?> m) return dict(in, (Map<Object, Object>) m, name, a);
        throw new PyException("AttributeError", "'" + Interpreter.typeName(t) + "' object has no attribute '" + name + "'");
    }

    private static PyException noAttr(Object t, String n) {
        return new PyException("AttributeError", "'" + Interpreter.typeName(t) + "' object has no attribute '" + n + "'");
    }

    private static Object arg(List<Object> a, int i, String fn) {
        if (a.size() <= i) throw new PyException("TypeError", fn + "() missing required argument");
        return a.get(i);
    }

    private static String sarg(List<Object> a, int i, String fn) {
        if (!(arg(a, i, fn) instanceof String s)) throw new PyException("TypeError", fn + "() argument must be str");
        return s;
    }

    private static Object str(Interpreter in, String s, String n, List<Object> a) {
        switch (n) {
            case "upper": return s.toUpperCase(java.util.Locale.ROOT);
            case "lower": return s.toLowerCase(java.util.Locale.ROOT);
            case "strip": return a.isEmpty() ? s.strip() : stripChars(s, sarg(a, 0, n), true, true);
            case "lstrip": return a.isEmpty() ? s.stripLeading() : stripChars(s, sarg(a, 0, n), true, false);
            case "rstrip": return a.isEmpty() ? s.stripTrailing() : stripChars(s, sarg(a, 0, n), false, true);
            case "capitalize": return s.isEmpty() ? s : s.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + s.substring(1).toLowerCase(java.util.Locale.ROOT);
            case "title": {
                StringBuilder sb = new StringBuilder();
                boolean up = true;
                for (char c : s.toCharArray()) {
                    sb.append(up ? Character.toUpperCase(c) : Character.toLowerCase(c));
                    up = !Character.isLetter(c);
                }
                return sb.toString();
            }
            case "startswith": return s.startsWith(sarg(a, 0, n));
            case "endswith": return s.endsWith(sarg(a, 0, n));
            case "find": return (long) s.indexOf(sarg(a, 0, n));
            case "count": {
                String sub = sarg(a, 0, n);
                if (sub.isEmpty()) return (long) s.length() + 1;
                long c = 0;
                for (int i = s.indexOf(sub); i >= 0; i = s.indexOf(sub, i + sub.length())) c++;
                return c;
            }
            case "replace": {
                String from = sarg(a, 0, n), to = sarg(a, 1, n);
                long hits = from.isEmpty() ? s.length() + 1L : 0;
                for (int i = from.isEmpty() ? -1 : s.indexOf(from); i >= 0; i = s.indexOf(from, i + from.length())) hits++;
                if (s.length() + hits * ((long) to.length() - from.length()) > in.limits().maxCollectionSize()) throw new PyException("LimitError", "string too large");
                return s.replace(from, to);
            }
            case "isdigit": return !s.isEmpty() && s.chars().allMatch(Character::isDigit);
            case "isalpha": return !s.isEmpty() && s.chars().allMatch(Character::isLetter);
            case "split": {
                List<Object> r = new ArrayList<>();
                if (a.isEmpty() || a.get(0) == null) {
                    String st = s.strip();
                    if (!st.isEmpty()) r.addAll(List.of(st.split("\\s+")));
                } else {
                    String sep = sarg(a, 0, n);
                    if (sep.isEmpty()) throw new PyException("ValueError", "empty separator");
                    int from = 0, i;
                    while ((i = s.indexOf(sep, from)) >= 0) { r.add(s.substring(from, i)); from = i + sep.length(); }
                    r.add(s.substring(from));
                }
                return r;
            }
            case "join": {
                StringBuilder sb = new StringBuilder();
                boolean first = true;
                for (Object o : in.iterate(arg(a, 0, n))) {
                    if (!(o instanceof String x)) throw new PyException("TypeError", "join() items must be str");
                    if (!first) sb.append(s);
                    first = false;
                    sb.append(x);
                    if (sb.length() > in.limits().maxCollectionSize()) throw new PyException("LimitError", "string too large");
                }
                return sb.toString();
            }
            case "format": {
                StringBuilder sb = new StringBuilder();
                int auto = 0;
                for (int i = 0; i < s.length(); i++) {
                    char c = s.charAt(i);
                    if (c == '{' && i + 1 < s.length() && s.charAt(i + 1) == '{') { sb.append('{'); i++; }
                    else if (c == '}' && i + 1 < s.length() && s.charAt(i + 1) == '}') { sb.append('}'); i++; }
                    else if (c == '{' && i + 1 < s.length() && s.charAt(i + 1) == '}') {
                        if (auto >= a.size()) throw new PyException("IndexError", "format() missing positional argument");
                        sb.append(Interpreter.str(a.get(auto++)));
                        i++;
                    } else sb.append(c);
                }
                return sb.toString();
            }
            default: throw noAttr(s, n);
        }
    }

    private static String stripChars(String s, String chars, boolean left, boolean right) {
        int b = 0, e = s.length();
        while (left && b < e && chars.indexOf(s.charAt(b)) >= 0) b++;
        while (right && e > b && chars.indexOf(s.charAt(e - 1)) >= 0) e--;
        return s.substring(b, e);
    }

    private static Object tuple(Interpreter in, PyTuple t, String n, List<Object> a) {
        switch (n) {
            case "index": return list(in, t, n, a);
            case "count": return list(in, t, n, a);
            default: throw noAttr(t, n);
        }
    }

    private static Object list(Interpreter in, List<Object> l, String n, List<Object> a) {
        switch (n) {
            case "append": check(in, l); l.add(arg(a, 0, n)); return null;
            case "extend": for (Object o : in.iterate(arg(a, 0, n))) { check(in, l); l.add(o); } return null;
            case "insert": {
                long i = Builtins.toLong(arg(a, 0, n));
                int idx = (int) Math.max(0, Math.min(l.size(), i < 0 ? i + l.size() : i));
                check(in, l);
                l.add(idx, arg(a, 1, n));
                return null;
            }
            case "pop": {
                if (l.isEmpty()) throw new PyException("IndexError", "pop from empty list");
                return l.remove(a.isEmpty() ? l.size() - 1 : in.listIndex(l, a.get(0), 0));
            }
            case "remove": {
                for (int i = 0; i < l.size(); i++) if (Interpreter.equal(l.get(i), arg(a, 0, n))) { l.remove(i); return null; }
                throw new PyException("ValueError", "list.remove(x): x not in list");
            }
            case "index": {
                for (int i = 0; i < l.size(); i++) if (Interpreter.equal(l.get(i), arg(a, 0, n))) return (long) i;
                throw new PyException("ValueError", Interpreter.repr(a.get(0)) + " is not in list");
            }
            case "count": return l.stream().filter(x -> Interpreter.equal(x, a.get(0))).count();
            case "reverse": java.util.Collections.reverse(l); return null;
            case "sort": l.sort((x, y) -> in.order(x, y, 0)); return null;
            case "copy": return new ArrayList<>(l);
            case "clear": l.clear(); return null;
            default: throw noAttr(l, n);
        }
    }

    private static void check(Interpreter in, List<Object> l) {
        if (l instanceof PyTuple) throw new PyException("AttributeError", "'tuple' object is immutable");
        if (l.size() >= in.limits().maxCollectionSize()) throw new PyException("LimitError", "list too large");
    }

    private static Object dict(Interpreter in, Map<Object, Object> m, String n, List<Object> a) {
        switch (n) {
            case "get": return m.getOrDefault(in.hashable(arg(a, 0, n)), a.size() > 1 ? a.get(1) : null);
            case "keys": return new ArrayList<>(m.keySet());
            case "values": return new ArrayList<>(m.values());
            case "items": {
                List<Object> r = new ArrayList<>();
                for (Map.Entry<Object, Object> e : m.entrySet()) {
                    List<Object> kv = new ArrayList<>();
                    kv.add(e.getKey()); kv.add(e.getValue());
                    r.add(new PyTuple(kv));
                }
                return r;
            }
            case "pop": {
                Object k = in.hashable(arg(a, 0, n));
                if (m.containsKey(k)) return m.remove(k);
                if (a.size() > 1) return a.get(1);
                throw new PyException("KeyError", Interpreter.repr(a.get(0)));
            }
            case "update": if (arg(a, 0, n) instanceof Map<?, ?> o) m.putAll(o); return null;
            case "setdefault": return m.computeIfAbsent(in.hashable(arg(a, 0, n)), k -> a.size() > 1 ? a.get(1) : null);
            case "copy": return new java.util.LinkedHashMap<>(m);
            case "clear": m.clear(); return null;
            default: throw noAttr(m, n);
        }
    }

    static Object slice(Object c, SliceSpec sp, int line) {
        boolean isStr = c instanceof String;
        if (!isStr && !(c instanceof List<?>)) throw new PyException("TypeError", "'" + Interpreter.typeName(c) + "' object is not sliceable", line);
        int n = isStr ? ((String) c).length() : ((List<?>) c).size();
        long step = sp.step() == null ? 1 : Builtins.toLong(sp.step());
        if (step == 0) throw new PyException("ValueError", "slice step cannot be zero", line);
        long lo, hi;
        if (step > 0) {
            lo = sp.lo() == null ? 0 : clamp(Builtins.toLong(sp.lo()), n, 0, n);
            hi = sp.hi() == null ? n : clamp(Builtins.toLong(sp.hi()), n, 0, n);
        } else {
            lo = sp.lo() == null ? n - 1 : clamp(Builtins.toLong(sp.lo()), n, -1, n - 1);
            hi = sp.hi() == null ? -1 : clamp(Builtins.toLong(sp.hi()), n, -1, n - 1);
        }
        List<Object> out = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        for (long i = lo; step > 0 ? i < hi : i > hi; i += step) {
            if (isStr) sb.append(((String) c).charAt((int) i)); else out.add(((List<?>) c).get((int) i));
        }
        if (isStr) return sb.toString();
        return c instanceof PyTuple ? new PyTuple(out) : out;
    }

    private static long clamp(long v, int n, long min, long max) {
        if (v < 0) v += n;
        return Math.max(min, Math.min(max, v));
    }

    static String percentFormat(Interpreter in, String fmt, Object arg) {
        List<Object> args = arg instanceof PyTuple t ? t : List.of(arg == null ? "None" : arg);
        StringBuilder sb = new StringBuilder();
        int k = 0;
        for (int i = 0; i < fmt.length(); i++) {
            char c = fmt.charAt(i);
            if (c != '%') { sb.append(c); continue; }
            if (++i >= fmt.length()) throw new PyException("ValueError", "incomplete format");
            char f = fmt.charAt(i);
            if (f == '%') { sb.append('%'); continue; }
            if (k >= args.size()) throw new PyException("TypeError", "not enough arguments for format string");
            Object v = args.get(k++);
            switch (f) {
                case 's' -> sb.append(Interpreter.str(v));
                case 'r' -> sb.append(Interpreter.repr(v));
                case 'd' -> sb.append(v instanceof Number nn ? String.valueOf(nn.longValue()) : Interpreter.str(v));
                case 'f' -> sb.append(String.format(java.util.Locale.ROOT, "%f", ((Number) v).doubleValue()));
                default -> throw new PyException("ValueError", "unsupported format character '" + f + "'");
            }
        }
        return sb.toString();
    }
}
