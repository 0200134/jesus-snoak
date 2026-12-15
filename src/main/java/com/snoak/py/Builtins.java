package com.snoak.py;

import com.snoak.py.Interpreter.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Built-in global functions. There is deliberately no file, network, import or reflection access. */
final class Builtins {
    private Builtins() {}

    static void install(Interpreter in, Map<String, Object> g) {
        g.put("print", (Builtin) a -> {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < a.size(); i++) { if (i > 0) sb.append(' '); sb.append(Interpreter.str(a.get(i))); }
            in.print(sb.append('\n').toString());
            return null;
        });
        g.put("len", (Builtin) a -> {
            Object v = arg(a, 0, "len");
            if (v instanceof String s) return (long) s.codePointCount(0, s.length());
            if (v instanceof List<?> l) return (long) l.size();
            if (v instanceof Map<?, ?> m) return (long) m.size();
            if (v instanceof PyRange r) return r.size();
            throw new PyException("TypeError", "object of type '" + Interpreter.typeName(v) + "' has no len()");
        });
        g.put("range", (Builtin) a -> {
            if (a.isEmpty() || a.size() > 3) throw new PyException("TypeError", "range expects 1 to 3 arguments");
            long[] n = new long[a.size()];
            for (int i = 0; i < n.length; i++) n[i] = toLong(a.get(i));
            long step = n.length == 3 ? n[2] : 1;
            if (step == 0) throw new PyException("ValueError", "range() arg 3 must not be zero");
            return n.length == 1 ? new PyRange(0, n[0], 1) : new PyRange(n[0], n[1], step);
        });
        g.put("int", (Builtin) a -> {
            Object v = a.isEmpty() ? 0L : a.get(0);
            if (v instanceof Long) return v;
            if (v instanceof Boolean b) return b ? 1L : 0L;
            if (v instanceof Double d) return (long) (double) d;
            if (v instanceof String s) {
                try { return Long.parseLong(s.strip().replace("_", "")); }
                catch (NumberFormatException e) { throw new PyException("ValueError", "invalid literal for int(): " + Interpreter.repr(s)); }
            }
            throw new PyException("TypeError", "int() argument must be a string or number");
        });
        g.put("float", (Builtin) a -> {
            Object v = a.isEmpty() ? 0.0 : a.get(0);
            if (v instanceof Number n) return n.doubleValue();
            if (v instanceof Boolean b) return b ? 1.0 : 0.0;
            if (v instanceof String s) {
                try { return Double.parseDouble(s.strip()); }
                catch (NumberFormatException e) { throw new PyException("ValueError", "could not convert string to float: " + Interpreter.repr(s)); }
            }
            throw new PyException("TypeError", "float() argument must be a string or number");
        });
        g.put("str", (Builtin) a -> a.isEmpty() ? "" : Interpreter.str(a.get(0)));
        g.put("repr", (Builtin) a -> Interpreter.repr(arg(a, 0, "repr")));
        g.put("bool", (Builtin) a -> !a.isEmpty() && Interpreter.truthy(a.get(0)));
        g.put("list", (Builtin) a -> a.isEmpty() ? new ArrayList<>() : listOf(in, a.get(0)));
        g.put("tuple", (Builtin) a -> a.isEmpty() ? new PyTuple(List.of()) : new PyTuple(listOf(in, a.get(0))));
        g.put("dict", (Builtin) a -> {
            Map<Object, Object> m = new LinkedHashMap<>();
            if (!a.isEmpty()) {
                if (a.get(0) instanceof Map<?, ?> src) m.putAll(src);
                else for (Object pair : in.iterate(a.get(0))) {
                    List<Object> kv = listOf(in, pair);
                    if (kv.size() != 2) throw new PyException("ValueError", "dict update sequence element has wrong length");
                    m.put(in.hashable(kv.get(0)), kv.get(1));
                }
            }
            return m;
        });
        g.put("abs", (Builtin) a -> {
            Object v = arg(a, 0, "abs");
            if (v instanceof Long l) return Math.abs(l);
            if (v instanceof Double d) return Math.abs(d);
            throw new PyException("TypeError", "bad operand type for abs()");
        });
        g.put("round", (Builtin) a -> {
            Object v = arg(a, 0, "round");
            if (!(v instanceof Number n)) throw new PyException("TypeError", "round() argument must be a number");
            if (a.size() > 1) {
                double f = Math.pow(10, toLong(a.get(1)));
                return Math.rint(n.doubleValue() * f) / f;
            }
            return v instanceof Long ? v : (Object) (long) Math.rint(n.doubleValue());
        });
        g.put("sum", (Builtin) a -> {
            Object acc = a.size() > 1 ? a.get(1) : (Object) 0L;
            for (Object o : in.iterate(arg(a, 0, "sum"))) acc = in.binary("+", acc, o);
            return acc;
        });
        g.put("min", (Builtin) a -> extreme(in, a, -1, "min"));
        g.put("max", (Builtin) a -> extreme(in, a, 1, "max"));
        g.put("sorted", (Builtin) a -> {
            List<Object> l = listOf(in, arg(a, 0, "sorted"));
            l.sort((x, y) -> in.order(x, y, 0));
            return l;
        });
        g.put("reversed", (Builtin) a -> {
            List<Object> l = listOf(in, arg(a, 0, "reversed"));
            java.util.Collections.reverse(l);
            return l;
        });
        g.put("enumerate", (Builtin) a -> {
            List<Object> r = new ArrayList<>();
            long i = a.size() > 1 ? toLong(a.get(1)) : 0;
            for (Object o : in.iterate(arg(a, 0, "enumerate"))) { List<Object> t = new ArrayList<>(); t.add(i++); t.add(o); r.add(new PyTuple(t)); }
            return r;
        });
        g.put("zip", (Builtin) a -> {
            List<List<Object>> ls = new ArrayList<>();
            int n = Integer.MAX_VALUE;
            for (Object o : a) { List<Object> l = listOf(in, o); ls.add(l); n = Math.min(n, l.size()); }
            List<Object> r = new ArrayList<>();
            for (int i = 0; ls.size() > 0 && i < n; i++) {
                List<Object> t = new ArrayList<>();
                for (List<Object> l : ls) t.add(l.get(i));
                r.add(new PyTuple(t));
            }
            return r;
        });
        g.put("any", (Builtin) a -> { for (Object o : in.iterate(arg(a, 0, "any"))) if (Interpreter.truthy(o)) return true; return false; });
        g.put("all", (Builtin) a -> { for (Object o : in.iterate(arg(a, 0, "all"))) if (!Interpreter.truthy(o)) return false; return true; });
        g.put("slice", (Builtin) a -> new Interpreter.SliceSpec(a.get(0), a.get(1), a.get(2)));
        for (String kind : new String[]{"Exception", "ValueError", "TypeError", "KeyError", "IndexError",
                "RuntimeError", "ZeroDivisionError", "ArithmeticError", "PermissionError", "LookupError",
                "OverflowError", "AssertionError", "NameError", "AttributeError", "RecursionError", "IOError", "NetworkError", "TimeoutError", "ContractError", "PreconditionError", "PostconditionError", "InvariantError", "VariantError"}) {
            g.put(kind, (Builtin) a -> new PyError(kind, a.isEmpty() ? "" : Interpreter.str(a.get(0))));
        }
    }

    private static Object arg(List<Object> a, int i, String fn) {
        if (a.size() <= i) throw new PyException("TypeError", fn + "() missing required argument");
        return a.get(i);
    }

    static long toLong(Object o) {
        if (o instanceof Long l) return l;
        if (o instanceof Boolean b) return b ? 1 : 0;
        throw new PyException("TypeError", "'" + Interpreter.typeName(o) + "' object cannot be interpreted as an integer");
    }

    static List<Object> listOf(Interpreter in, Object o) {
        List<Object> r = new ArrayList<>();
        long max = in.limits().maxCollectionSize();
        for (Object x : in.iterate(o)) {
            if (r.size() >= max) throw new PyException("LimitError", "collection too large");
            r.add(x);
        }
        return r;
    }

    private static Object extreme(Interpreter in, List<Object> a, int sign, String name) {
        List<Object> items = a.size() == 1 ? listOf(in, a.get(0)) : a;
        if (items.isEmpty()) throw new PyException("ValueError", name + "() arg is an empty sequence");
        Object best = items.get(0);
        for (Object o : items) if (in.order(o, best, 0) * sign > 0) best = o;
        return best;
    }
}
