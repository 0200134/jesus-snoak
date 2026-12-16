package com.snoak.py;

import com.snoak.py.Ast.*;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/** Tree-walking evaluator. Instances are single-use per execution; not thread-safe. */
final class Interpreter {
    /** Host- or built-in function. */
    interface Builtin { Object call(List<Object> args); }

    /** Host-provided object with script-callable methods (network blocks). */
    interface Native {
        String typeName();
        Object call(String method, List<Object> args);
    }

    static final class PyTuple extends ArrayList<Object> {
        PyTuple(List<Object> src) { super(src); }
    }

    record PyRange(long start, long stop, long step) implements Iterable<Object> {
        long size() {
            long n = step > 0 ? (stop - start + step - 1) / step : (start - stop - step - 1) / -step;
            return Math.max(0, n);
        }

        @Override public Iterator<Object> iterator() {
            return new Iterator<>() {
                long i = 0, n = size();
                public boolean hasNext() { return i < n; }
                public Object next() { if (i >= n) throw new NoSuchElementException(); return start + step * i++; }
            };
        }
    }

    private final java.util.ArrayDeque<PyException> active = new java.util.ArrayDeque<>();

    static final class PyError {
        final String kind, message;
        PyError(String kind, String message) { this.kind = kind; this.message = message; }
    }

    static final class Scope {
        final Map<String, Object> vars = new HashMap<>();
        final Scope parent;
        Scope(Scope parent) { this.parent = parent; }

        Object lookup(String n) {
            for (Scope s = this; s != null; s = s.parent) if (s.vars.containsKey(n)) return s.vars.get(n);
            throw new PyException("NameError", "name '" + n + "' is not defined");
        }
    }

    final class PyFunction implements Builtin {
        final String name;
        final List<String> params;
        final List<Object> defaults;
        final List<Stmt> body;
        final Expr exprBody;
        final Scope closure;
        final List<Contract> requires, ensures;

        PyFunction(String name, List<String> params, List<Object> defaults, List<Stmt> body, Expr exprBody, Scope closure) {
            this(name, params, defaults, body, exprBody, closure, List.of(), List.of());
        }

        PyFunction(String name, List<String> params, List<Object> defaults, List<Stmt> body, Expr exprBody, Scope closure,
                   List<Contract> requires, List<Contract> ensures) {
            this.name = name; this.params = params; this.defaults = defaults;
            this.body = body; this.exprBody = exprBody; this.closure = closure;
            this.requires = requires; this.ensures = ensures;
        }

        @Override public Object call(List<Object> args) {
            if (args.size() > params.size()) throw new PyException("TypeError", name + "() takes " + params.size() + " arguments but " + args.size() + " were given");
            Scope s = new Scope(closure);
            for (int i = 0; i < params.size(); i++) {
                Object v;
                if (i < args.size()) v = args.get(i);
                else if (defaults.get(i) != NO_DEFAULT) v = defaults.get(i);
                else throw new PyException("TypeError", name + "() missing argument '" + params.get(i) + "'");
                s.vars.put(params.get(i), v);
            }
            if (++depth > limits.maxCallDepth()) { depth--; throw new PyException("RecursionError", "maximum recursion depth exceeded"); }
            try {
                check(requires, s, "PreconditionError", "precondition failed", " in " + name + "()");
                if (!ensures.isEmpty()) for (String p : params) s.vars.put("old_" + p, snapshot(s.vars.get(p)));
                if (exprBody != null) return eval(exprBody, s);
                Object r = execBlock(body, s);
                Object result = r instanceof Return2 rr ? rr.value : null;
                if (!ensures.isEmpty()) {
                    s.vars.put("result", result);
                    check(ensures, s, "PostconditionError", "postcondition failed", " in " + name + "()");
                }
                return result;
            } finally { depth--; }
        }

        @Override public String toString() { return "<function " + name + ">"; }
    }

    private static final Object NO_DEFAULT = new Object();
    private enum Flow { BREAK, CONTINUE }
    private record Return2(Object value) {}

    private final Limits limits;
    private final Appendable out;
    private final Scope globals = new Scope(null);
    private final long deadline;
    private long steps;
    private int depth;
    private long outChars;

    Interpreter(Limits limits, Appendable out, Map<String, Object> hostGlobals) {
        this.limits = limits;
        this.out = out;
        this.deadline = limits.maxMillis() > 0 ? System.nanoTime() + limits.maxMillis() * 1_000_000L : Long.MAX_VALUE;
        Builtins.install(this, globals.vars);
        globals.vars.putAll(hostGlobals);
    }

    Map<String, Object> globals() { return globals.vars; }

    void run(List<Stmt> program) {
        try {
            execBlock(program, globals);
        } catch (StackOverflowError e) {
            throw new PyException("RecursionError", "maximum recursion depth exceeded");
        } catch (PyException e) {
            throw e;
        } catch (RuntimeException e) {
            throw PyException.internal(e);
        }
    }

    void print(String s) {
        outChars += s.length();
        if (outChars > limits.maxOutputChars()) throw new PyException("LimitError", "output limit exceeded");
        try { out.append(s); } catch (java.io.IOException e) { throw new PyException("IOError", e.getMessage()); }
    }

    private void tick() {
        if (++steps > limits.maxSteps()) throw new PyException("LimitError", "step limit exceeded");
        if ((steps & 1023) == 0 && System.nanoTime() > deadline) throw new PyException("LimitError", "time limit exceeded");
        if (Thread.currentThread().isInterrupted()) throw new PyException("LimitError", "execution interrupted");
    }

    // ---- statements -------------------------------------------------

    private Object execBlock(List<Stmt> body, Scope s) {
        for (Stmt st : body) {
            Object r = exec(st, s);
            if (r != null) return r;
        }
        return null;
    }

    private Object exec(Stmt st, Scope s) {
        tick();
        switch (st) {
            case ExprStmt e -> eval(e.e(), s);
            case Assign a -> assign(a.target(), eval(a.value(), s), s);
            case AugAssign a -> {
                Object cur = eval(a.target(), s);
                assign(a.target(), binary(a.op(), cur, eval(a.value(), s)), s);
            }
            case If i -> { return execBlock(truthy(eval(i.cond(), s)) ? i.then() : i.orElse(), s); }
            case While w -> {
                check(w.invariants(), s, "InvariantError", "loop invariant failed", " on entry");
                Long prev = null;
                while (truthy(eval(w.cond(), s))) {
                    tick();
                    if (w.decreases() != null) prev = variant(w.decreases(), s, prev);
                    Object r = execBlock(w.body(), s);
                    if (r instanceof Return2) return r;
                    check(w.invariants(), s, "InvariantError", "loop invariant failed", " after iteration");
                    if (r == Flow.BREAK) break;
                }
            }
            case For f -> {
                check(f.invariants(), s, "InvariantError", "loop invariant failed", " on entry");
                for (Object item : iterate(eval(f.iter(), s))) {
                    tick();
                    assign(f.target(), item, s);
                    Object r = execBlock(f.body(), s);
                    if (r instanceof Return2) return r;
                    check(f.invariants(), s, "InvariantError", "loop invariant failed", " after iteration");
                    if (r == Flow.BREAK) break;
                }
            }
            case ContractStmt c -> throw new PyException("InternalError", "unextracted contract clause");
            case Def d -> {
                List<Object> defs = new ArrayList<>();
                for (Expr e : d.defaults()) defs.add(e == null ? NO_DEFAULT : eval(e, s));
                s.vars.put(d.name(), new PyFunction(d.name(), d.params(), defs, d.body(), null, s, d.requires(), d.ensures()));
            }
            case Return r -> { return new Return2(r.value() == null ? null : eval(r.value(), s)); }
            case Break b -> { return Flow.BREAK; }
            case Continue c -> { return Flow.CONTINUE; }
            case Pass p -> { }
            case Raise r -> throw raise(r, s);
            case Try t -> { return tryStmt(t, s); }
            case Assert a -> {
                if (!truthy(eval(a.cond(), s))) {
                    throw new PyException("AssertionError", a.msg() == null ? "" : str(eval(a.msg(), s)), a.line());
                }
            }
        }
        return null;
    }

    private void check(List<Contract> cs, Scope s, String kind, String what, String where) {
        for (Contract c : cs) {
            if (!truthy(eval(c.cond(), s))) throw new PyException(kind, what + ": " + c.text() + where, c.line());
        }
    }

    // A loop variant must be a non-negative int that strictly decreases every iteration.
    private Long variant(Contract c, Scope s, Long prev) {
        Object v = eval(c.cond(), s);
        if (!(v instanceof Long n) || n < 0) {
            throw new PyException("VariantError", "loop variant must be a non-negative int: " + c.text(), c.line());
        }
        if (prev != null && n >= prev) {
            throw new PyException("VariantError", "loop variant did not decrease: " + c.text() + " (" + prev + " -> " + n + ")", c.line());
        }
        return n;
    }

    private static Object snapshot(Object v) {
        if (v instanceof PyTuple) return v;
        if (v instanceof List<?> l) { List<Object> r = new ArrayList<>(); for (Object o : l) r.add(snapshot(o)); return r; }
        if (v instanceof Map<?, ?> m) { Map<Object, Object> r = new LinkedHashMap<>(); m.forEach((k, x) -> r.put(k, snapshot(x))); return r; }
        return v;
    }

    private PyException raise(Raise r, Scope s) {
        if (r.value() == null) {
            if (active.isEmpty()) return new PyException("RuntimeError", "no active exception to re-raise", r.line());
            return active.peek();
        }
        Object v = eval(r.value(), s);
        if (v instanceof PyError pe) return new PyException(pe.kind, pe.message, r.line());
        throw new PyException("TypeError", "exceptions must derive from BaseException", r.line());
    }

    private Object tryStmt(Try t, Scope s) {
        try {
            PyException caught = null;
            Object result = null;
            try {
                result = execBlock(t.body(), s);
            } catch (PyException | ArithmeticException | StackOverflowError ex) {
                caught = convert(ex);
            } catch (RuntimeException ex) {
                caught = PyException.internal(ex);
            }
            if (caught == null) {
                return result != null || t.orelse() == null ? result : execBlock(t.orelse(), s);
            }
            for (Handler h : t.handlers()) {
                if (!catchable(caught, h.types())) continue;
                if (h.var() != null) s.vars.put(h.var(), new PyError(caught.kind(), caught.getMessage().replaceFirst("^[A-Za-z]+: ", "").replaceFirst(" \\(line \\d+\\)$", "")));
                active.push(caught);
                try {
                    return execBlock(h.body(), s);
                } finally {
                    active.pop();
                }
            }
            throw caught;
        } finally {
            if (t.fin() != null) {
                Object r = execBlock(t.fin(), s);
                if (r instanceof Return2) return r;
            }
        }
    }

    private static PyException convert(Throwable ex) {
        if (ex instanceof PyException pe) return pe;
        if (ex instanceof ArithmeticException) return new PyException("OverflowError", ex.getMessage());
        return new PyException("RecursionError", "maximum recursion depth exceeded");
    }

    // Exception class hierarchy: kind -> parent kind.
    static final Map<String, String> PARENTS = Map.ofEntries(
            Map.entry("ZeroDivisionError", "ArithmeticError"), Map.entry("OverflowError", "ArithmeticError"),
            Map.entry("KeyError", "LookupError"), Map.entry("IndexError", "LookupError"),
            Map.entry("ArithmeticError", "Exception"), Map.entry("LookupError", "Exception"),
            Map.entry("ValueError", "Exception"), Map.entry("TypeError", "Exception"),
            Map.entry("RuntimeError", "Exception"), Map.entry("RecursionError", "RuntimeError"),
            Map.entry("PermissionError", "Exception"), Map.entry("AssertionError", "Exception"),
            Map.entry("NameError", "Exception"), Map.entry("AttributeError", "Exception"),
            Map.entry("IOError", "Exception"), Map.entry("NetworkError", "Exception"), Map.entry("TimeoutError", "NetworkError"),
            Map.entry("ContractError", "AssertionError"), Map.entry("PreconditionError", "ContractError"),
            Map.entry("PostconditionError", "ContractError"), Map.entry("InvariantError", "ContractError"),
            Map.entry("VariantError", "ContractError"), Map.entry("InternalError", "Exception"));

    // Sandbox limit errors must never be swallowed by guest code.
    private static boolean catchable(PyException pe, List<String> types) {
        String k = pe.kind();
        if (k.equals("LimitError")) return false;
        if (types.isEmpty()) return true;
        for (String want : types) {
            if (want.equals("BaseException")) return true;
            for (String c = k; c != null; c = PARENTS.get(c)) if (c.equals(want)) return true;
        }
        return false;
    }

    /** Comprehensions run in their own scope so loop variables do not leak, as in Python 3. */
    private Object comprehension(Comp c, Scope outer) {
        Scope inner = new Scope(outer);
        List<Object> list = new ArrayList<>();
        Map<Object, Object> map = new LinkedHashMap<>();
        compLoop(c, 0, inner, list, map);
        return c.kind().equals("dict") ? map : list;
    }

    private void compLoop(Comp c, int i, Scope s, List<Object> list, Map<Object, Object> map) {
        if (i == c.clauses().size()) {
            if (c.kind().equals("dict")) map.put(hashable(eval(c.key(), s)), eval(c.elem(), s));
            else list.add(eval(c.elem(), s));
            if (list.size() + map.size() > limits.maxCollectionSize()) throw new PyException("LimitError", "collection too large", c.line());
            return;
        }
        Ast.CompClause cl = c.clauses().get(i);
        for (Object item : iterate(eval(cl.iter(), s))) {
            tick();
            assign(cl.target(), item, s);
            if (cl.cond() == null || truthy(eval(cl.cond(), s))) compLoop(c, i + 1, s, list, map);
        }
    }

    private void assign(Expr target, Object v, Scope s) {
        switch (target) {
            case Name n -> s.vars.put(n.id(), v);
            case Index ix -> {
                Object c = eval(ix.target(), s), k = eval(ix.index(), s);
                if (c instanceof PyTuple) throw new PyException("TypeError", "tuple does not support item assignment", ix.line());
                if (c instanceof List<?> l) {
                    @SuppressWarnings("unchecked") List<Object> lst = (List<Object>) l;
                    lst.set(listIndex(lst, k, ix.line()), v);
                } else if (c instanceof Map<?, ?> m) {
                    @SuppressWarnings("unchecked") Map<Object, Object> mm = (Map<Object, Object>) m;
                    mm.put(hashable(k), v);
                } else throw new PyException("TypeError", typeName(c) + " does not support item assignment", ix.line());
            }
            case Tuple tu -> {
                List<Object> vals = new ArrayList<>();
                for (Object o : iterate(v)) vals.add(o);
                if (vals.size() != tu.items().size()) throw new PyException("ValueError", "cannot unpack " + vals.size() + " values into " + tu.items().size() + " targets");
                for (int i = 0; i < vals.size(); i++) assign(tu.items().get(i), vals.get(i), s);
            }
            default -> throw new PyException("SyntaxError", "cannot assign to expression");
        }
    }

    // ---- expressions ------------------------------------------------

    Object eval(Expr e, Scope s) {
        tick();
        return switch (e) {
            case Const c -> c.value();
            case Name n -> {
                try { yield s.lookup(n.id()); }
                catch (PyException ex) { throw new PyException(ex.kind(), ex.getMessage().replaceFirst("^[A-Za-z]+: ", ""), n.line()); }
            }
            case Bin b -> binary(b.op(), eval(b.l(), s), eval(b.r(), s), b.line());
            case Un u -> unary(u, eval(u.e(), s));
            case Logic l -> {
                Object a = eval(l.l(), s);
                yield l.and() ? (truthy(a) ? eval(l.r(), s) : a) : (truthy(a) ? a : eval(l.r(), s));
            }
            case Compare c -> {
                Object left = eval(c.first(), s);
                boolean ok = true;
                for (int i = 0; i < c.ops().size() && ok; i++) {
                    Object right = eval(c.rest().get(i), s);
                    ok = compare(c.ops().get(i), left, right, c.line());
                    left = right;
                }
                yield ok;
            }
            case Call c -> call(c, s);
            case Index ix -> index(eval(ix.target(), s), eval(ix.index(), s), ix.line());
            case Attr a -> throw new PyException("AttributeError", "attribute access requires a call: ." + a.name(), a.line());
            case ListLit l -> { List<Object> r = new ArrayList<>(); for (Expr x : l.items()) r.add(eval(x, s)); yield r; }
            case Tuple t -> { List<Object> r = new ArrayList<>(); for (Expr x : t.items()) r.add(eval(x, s)); yield new PyTuple(r); }
            case DictLit d -> {
                Map<Object, Object> m = new LinkedHashMap<>();
                for (int i = 0; i < d.keys().size(); i++) m.put(hashable(eval(d.keys().get(i), s)), eval(d.values().get(i), s));
                yield m;
            }
            case IfExp i -> truthy(eval(i.cond(), s)) ? eval(i.a(), s) : eval(i.b(), s);
            case Comp c -> comprehension(c, s);
            case Lambda l -> new PyFunction("<lambda>", l.params(), new ArrayList<>(java.util.Collections.nCopies(l.params().size(), NO_DEFAULT)), null, l.body(), s);
            case FString f -> {
                StringBuilder sb = new StringBuilder();
                for (Object part : f.parts()) sb.append(part instanceof Expr x ? str(eval(x, s)) : (String) part);
                yield sb.toString();
            }
        };
    }

    private Object call(Call c, Scope s) {
        List<Object> args = new ArrayList<>();
        try {
            if (c.fn() instanceof Attr a) {
                Object target = eval(a.target(), s);
                for (Expr x : c.args()) args.add(eval(x, s));
                return Methods.invoke(this, target, a.name(), args);
            }
            Object fn = eval(c.fn(), s);
            for (Expr x : c.args()) args.add(eval(x, s));
            if (!(fn instanceof Builtin b)) throw new PyException("TypeError", "'" + typeName(fn) + "' object is not callable");
            return b.call(args);
        } catch (PyException ex) {
            if (c.line() > 0 && ex.line() == 0) throw new PyException(ex.kind(), ex.getMessage().replaceFirst("^[A-Za-z]+: ", ""), c.line());
            throw ex;
        }
    }

    private Object unary(Un u, Object v) {
        return switch (u.op()) {
            case "not" -> !truthy(v);
            case "-" -> v instanceof Long l ? (Object) (-l) : v instanceof Double d ? (Object) (-d) : bad(u.op(), v, u.line());
            default -> v instanceof Long || v instanceof Double ? v : bad(u.op(), v, u.line());
        };
    }

    private Object bad(String op, Object v, int line) {
        throw new PyException("TypeError", "bad operand type for unary " + op + ": '" + typeName(v) + "'", line);
    }

    Object binary(String op, Object a, Object b) { return binary(op, a, b, 0); }

    @SuppressWarnings("unchecked")
    Object binary(String op, Object a, Object b, int line) {
        if (a instanceof Boolean x) a = x ? 1L : 0L;
        if (b instanceof Boolean x) b = x ? 1L : 0L;
        if (a instanceof Long x && b instanceof Long y) {
            try {
                switch (op) {
                    case "+": return Math.addExact(x, y);
                    case "-": return Math.subtractExact(x, y);
                    case "*": return Math.multiplyExact(x, y);
                    case "/": if (y == 0) throw zero(line); return (double) x / y;
                    case "//": if (y == 0) throw zero(line); return Math.floorDiv(x, y);
                    case "%": if (y == 0) throw zero(line); return Math.floorMod(x, y);
                    case "**": return y >= 0 ? (Object) ipow(x, y) : (Object) StrictMath.pow(x, y);
                    default: break;
                }
            } catch (ArithmeticException e) {
                throw new PyException("OverflowError", "integer overflow", line);
            }
        }
        if (a instanceof Number x && b instanceof Number y) {
            double p = x.doubleValue(), q = y.doubleValue();
            switch (op) {
                case "+": return fixed(p, q, '+');
                case "-": return fixed(p, q, '-');
                case "*": return fixed(p, q, '*');
                case "/": if (q == 0) throw zero(line); return p / q;
                case "//": if (q == 0) throw zero(line); return Math.floor(p / q);
                case "%": if (q == 0) throw zero(line); return p - Math.floor(p / q) * q;
                case "**": return StrictMath.pow(p, q);
                default: break;
            }
        }
        if (op.equals("+")) {
            if (a instanceof String x && b instanceof String y) return checkStr(x.concat(y), line);
            if (a instanceof PyTuple x && b instanceof PyTuple y) { checkSize((long) x.size() + y.size(), line); List<Object> r = new ArrayList<>(x); r.addAll(y); return new PyTuple(r); }
            if (a instanceof List<?> x && b instanceof List<?> y && !(a instanceof PyTuple) && !(b instanceof PyTuple)) {
                checkSize((long) x.size() + y.size(), line);
                List<Object> r = new ArrayList<>(x); r.addAll(y); return r;
            }
        }
        if (op.equals("*")) {
            if (b instanceof Long n && (a instanceof String || a instanceof List)) { Object t = a; a = b; b = t; }
            if (a instanceof Long n && b instanceof String str) {
                checkRepeat(n, str.length(), "string", line);
                return n <= 0 || str.isEmpty() ? "" : str.repeat((int) (long) n);
            }
            if (a instanceof Long n && b instanceof List<?> l) {
                checkRepeat(n, l.size(), "list", line);
                List<Object> r = new ArrayList<>();
                for (long i = 0; i < n && !l.isEmpty(); i++) { tick(); r.addAll(l); }
                return b instanceof PyTuple ? new PyTuple(r) : r;
            }
        }
        if (op.equals("%") && a instanceof String fmt) return Methods.percentFormat(this, fmt, b);
        throw new PyException("TypeError", "unsupported operand type(s) for " + op + ": '" + typeName(a) + "' and '" + typeName(b) + "'", line);
    }

    private void checkSize(long n, int line) {
        if (n > limits.maxCollectionSize()) throw new PyException("LimitError", "list too large", line);
    }

    // An overflowing n * unit cannot be below the limit, so it is reported as too large.
    private void checkRepeat(long n, long unit, String what, int line) {
        long total;
        try { total = Math.multiplyExact(n, unit); } catch (ArithmeticException e) { total = Long.MAX_VALUE; }
        if (total > limits.maxCollectionSize()) throw new PyException("LimitError", what + " too large", line);
    }

    private String checkStr(String s, int line) {
        if (s.length() > limits.maxCollectionSize()) throw new PyException("LimitError", "string too large", line);
        return s;
    }

    private static PyException zero(int line) { return new PyException("ZeroDivisionError", "division by zero", line); }

    // Exponentiation by squaring: O(log exp) multiplications, so huge exponents cannot stall the interpreter.
    private long ipow(long base, long exp) {
        if (base == 0 || base == 1) return exp == 0 ? 1 : base;
        if (base == -1) return exp % 2 == 0 ? 1 : -1;
        long r = 1;
        while (exp > 0) {
            tick();
            if ((exp & 1) == 1) r = Math.multiplyExact(r, base);
            exp >>= 1;
            if (exp > 0) base = Math.multiplyExact(base, base);
        }
        return r;
    }

    private boolean compare(String op, Object a, Object b, int line) {
        switch (op) {
            case "==": return equal(a, b);
            case "!=": return !equal(a, b);
            case "is": return a == b || (a == null && b == null) || (a instanceof Boolean && a.equals(b));
            case "is not": return !compare("is", a, b, line);
            case "in": return contains(b, a, line);
            case "not in": return !contains(b, a, line);
            default: break;
        }
        int c = order(a, b, line);
        return switch (op) { case "<" -> c < 0; case ">" -> c > 0; case "<=" -> c <= 0; default -> c >= 0; };
    }

    @SuppressWarnings("unchecked")
    int order(Object a, Object b, int line) {
        if (a instanceof Boolean x) a = x ? 1L : 0L;
        if (b instanceof Boolean x) b = x ? 1L : 0L;
        if (a instanceof Long x && b instanceof Long y) return Long.compare(x, y);
        if (a instanceof Number x && b instanceof Number y) return Double.compare(x.doubleValue(), y.doubleValue());
        if (a instanceof String x && b instanceof String y) return Integer.signum(x.compareTo(y));
        if (a instanceof List<?> x && b instanceof List<?> y) {
            for (int i = 0; i < Math.min(x.size(), y.size()); i++) {
                int c = order(x.get(i), y.get(i), line);
                if (c != 0) return c;
            }
            return Integer.compare(x.size(), y.size());
        }
        throw new PyException("TypeError", "'<' not supported between '" + typeName(a) + "' and '" + typeName(b) + "'", line);
    }

    static boolean equal(Object a, Object b) {
        if (a instanceof Boolean x) a = x ? 1L : 0L;
        if (b instanceof Boolean x) b = x ? 1L : 0L;
        if (a instanceof Number x && b instanceof Number y) {
            if (x instanceof Long && y instanceof Long) return x.equals(y);
            return x.doubleValue() == y.doubleValue();
        }
        return a == null ? b == null : a.equals(b);
    }

    private boolean contains(Object c, Object item, int line) {
        if (c instanceof String s && item instanceof String t) return s.contains(t);
        if (c instanceof Map<?, ?> m) return m.containsKey(item);
        if (c instanceof PyRange || c instanceof List<?>) {
            for (Object o : iterate(c)) if (equal(o, item)) return true;
            return false;
        }
        throw new PyException("TypeError", "argument of type '" + typeName(c) + "' is not iterable", line);
    }

    @SuppressWarnings("unchecked")
    Object index(Object c, Object k, int line) {
        if (k instanceof Builtin) throw new PyException("TypeError", "invalid index", line);
        if (k instanceof SliceSpec sp) return Methods.slice(c, sp, line);
        if (c instanceof List<?> l) return l.get(listIndex((List<Object>) l, k, line));
        if (c instanceof String s) {
            int i = listIndex(java.util.Collections.nCopies(s.length(), null), k, line);
            return String.valueOf(s.charAt(i));
        }
        if (c instanceof Map<?, ?> m) {
            Object key = hashable(k);
            if (!m.containsKey(key)) throw new PyException("KeyError", repr(k), line);
            return m.get(key);
        }
        if (c instanceof PyRange r) return r.start() + r.step() * (Long) k;
        throw new PyException("TypeError", "'" + typeName(c) + "' object is not subscriptable", line);
    }

    record SliceSpec(Object lo, Object hi, Object step) {}

    int listIndex(List<?> l, Object k, int line) {
        if (k instanceof Boolean b) k = b ? 1L : 0L;
        if (!(k instanceof Long i)) throw new PyException("TypeError", "indices must be integers", line);
        long idx = i < 0 ? i + l.size() : i;
        if (idx < 0 || idx >= l.size()) throw new PyException("IndexError", "index out of range", line);
        return (int) idx;
    }

    Object hashable(Object k) {
        if (k instanceof Map || (k instanceof List && !(k instanceof PyTuple))) throw new PyException("TypeError", "unhashable type: '" + typeName(k) + "'");
        if (k instanceof Boolean b) return b ? 1L : 0L;
        if (k instanceof Double d && d == Math.rint(d) && !Double.isInfinite(d)) return (long) (double) d;
        return k;
    }

    Iterable<Object> iterate(Object o) {
        if (o instanceof PyRange r) return () -> {
            java.util.Iterator<Object> it = r.iterator();
            return new java.util.Iterator<>() {
                public boolean hasNext() { return it.hasNext(); }
                public Object next() { tick(); return it.next(); }
            };
        };
        if (o instanceof List<?> l) { @SuppressWarnings("unchecked") List<Object> lo = new ArrayList<>((List<Object>) l); return lo; }
        if (o instanceof Map<?, ?> m) return new ArrayList<>(m.keySet());
        if (o instanceof String s) {
            List<Object> r = new ArrayList<>();
            s.codePoints().forEach(cp -> r.add(new String(Character.toChars(cp))));
            return r;
        }
        throw new PyException("TypeError", "'" + typeName(o) + "' object is not iterable");
    }

    // ---- value helpers ----------------------------------------------

    static boolean truthy(Object v) {
        if (v == null) return false;
        if (v instanceof Boolean b) return b;
        if (v instanceof Long l) return l != 0;
        if (v instanceof Double d) return d != 0;
        if (v instanceof String s) return !s.isEmpty();
        if (v instanceof List<?> l) return !l.isEmpty();
        if (v instanceof Map<?, ?> m) return !m.isEmpty();
        if (v instanceof PyRange r) return r.size() > 0;
        return true;
    }

    static String typeName(Object v) {
        if (v == null) return "NoneType";
        if (v instanceof Boolean) return "bool";
        if (v instanceof Long) return "int";
        if (v instanceof Double) return "float";
        if (v instanceof String) return "str";
        if (v instanceof PyTuple) return "tuple";
        if (v instanceof List) return "list";
        if (v instanceof Map) return "dict";
        if (v instanceof PyRange) return "range";
        if (v instanceof PyError) return "exception";
        if (v instanceof Native n) return n.typeName();
        return "function";
    }

    static String str(Object v) { return v instanceof String s ? s : repr(v); }

    static String repr(Object v) {
        if (v == null) return "None";
        if (v instanceof Boolean b) return b ? "True" : "False";
        if (v instanceof Double d) return fmtDouble(d);
        if (v instanceof String s) return "'" + s.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n") + "'";
        if (v instanceof PyTuple t) {
            StringBuilder sb = new StringBuilder("(");
            for (int i = 0; i < t.size(); i++) { if (i > 0) sb.append(", "); sb.append(repr(t.get(i))); }
            return sb.append(t.size() == 1 ? ",)" : ")").toString();
        }
        if (v instanceof List<?> l) {
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < l.size(); i++) { if (i > 0) sb.append(", "); sb.append(repr(l.get(i))); }
            return sb.append("]").toString();
        }
        if (v instanceof Map<?, ?> m) {
            StringBuilder sb = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!first) sb.append(", ");
                first = false;
                sb.append(repr(e.getKey())).append(": ").append(repr(e.getValue()));
            }
            return sb.append("}").toString();
        }
        if (v instanceof PyRange r) return "range(" + r.start() + ", " + r.stop() + (r.step() != 1 ? ", " + r.step() : "") + ")";
        if (v instanceof PyError e) return e.message;
        return String.valueOf(v);
    }

    /** COBOL-style fixed-point: operands are taken as their decimal literals and combined exactly, so 0.1 + 0.2 == 0.3. */
    private static double fixed(double p, double q, char op) {
        if (Double.isNaN(p) || Double.isNaN(q) || Double.isInfinite(p) || Double.isInfinite(q)) {
            return switch (op) { case '+' -> p + q; case '-' -> p - q; default -> p * q; };
        }
        BigDecimal x = BigDecimal.valueOf(p), y = BigDecimal.valueOf(q);
        return (switch (op) { case '+' -> x.add(y); case '-' -> x.subtract(y); default -> x.multiply(y); }).doubleValue();
    }

    static String fmtDouble(double d) {
        if (Double.isNaN(d)) return "nan";
        if (Double.isInfinite(d)) return d > 0 ? "inf" : "-inf";
        if (d == Math.rint(d) && Math.abs(d) < 1e16) return new BigDecimal(d).toBigInteger() + ".0";
        String s = Double.toString(d);
        return s.contains("E") ? s.replace("E", "e").replaceFirst("e(\\d)", "e+$1") : s;
    }

    Limits limits() { return limits; }

    long remainingMillis() { return deadline == Long.MAX_VALUE ? Long.MAX_VALUE : (deadline - System.nanoTime()) / 1_000_000L; }
}
