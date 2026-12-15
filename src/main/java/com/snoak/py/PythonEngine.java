package com.snoak.py;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/**
 * Embeddable entry point. Thread-safe: every {@link #run} call uses an isolated interpreter.
 * Scripts run on a dedicated large-stack thread so deep recursion maps to a Python RecursionError.
 */
public final class PythonEngine {
    private static final long STACK_BYTES = 128L * 1024 * 1024;

    private final Limits limits;
    private final Map<String, Function<Object[], Object>> hostFunctions = new LinkedHashMap<>();

    public PythonEngine() { this(Limits.defaults()); }

    public PythonEngine(Limits limits) { this.limits = limits; }

    /** Exposes a host (Java) function to scripts, e.g. to call a Spring bean. */
    public PythonEngine register(String name, Function<Object[], Object> fn) {
        hostFunctions.put(name, fn);
        return this;
    }

    public Limits limits() { return limits; }

    /** Result of a script run: captured output plus final global variables. */
    public record Result(String output, Map<String, Object> globals) {}

    public Result run(String source) { return run(source, Map.of()); }

    /** Runs a script; {@code variables} (str, long, double, boolean, List, Map) are visible as globals. */
    public Result run(String source, Map<String, ?> variables) {
        StringBuilder out = new StringBuilder();
        AtomicReference<Object> outcome = new AtomicReference<>();
        Thread t = new Thread(null, () -> {
            try {
                Map<String, Object> host = new LinkedHashMap<>();
                variables.forEach((k, v) -> host.put(k, normalize(v)));
                hostFunctions.forEach((k, f) -> host.put(k, (Interpreter.Builtin) args -> f.apply(args.toArray())));
                Interpreter in = new Interpreter(limits, out, host);
                in.run(new Parser(source).parseProgram());
                Map<String, Object> g = new LinkedHashMap<>();
                in.globals().forEach((k, v) -> { if (!(v instanceof Interpreter.Builtin) && !k.startsWith("_")) g.put(k, v); });
                outcome.set(g);
            } catch (Throwable e) {
                outcome.set(e);
            }
        }, "pyengine", STACK_BYTES);
        t.setDaemon(true);
        t.start();
        try {
            t.join(limits.maxMillis() > 0 ? limits.maxMillis() + 2_000 : 0);
        } catch (InterruptedException e) {
            t.interrupt();
            Thread.currentThread().interrupt();
            throw new PyException("LimitError", "execution interrupted");
        }
        if (t.isAlive()) {
            t.interrupt();
            throw new PyException("LimitError", "time limit exceeded");
        }
        Object r = outcome.get();
        if (r instanceof PyException pe) throw pe;
        if (r instanceof Throwable th) throw new PyException("InternalError", String.valueOf(th));
        @SuppressWarnings("unchecked") Map<String, Object> g = (Map<String, Object>) r;
        return new Result(out.toString(), g);
    }

    // Maps Java values (e.g. from JSON) onto the interpreter's value model.
    private static Object normalize(Object v) {
        if (v == null || v instanceof String || v instanceof Boolean || v instanceof Long || v instanceof Double) return v;
        if (v instanceof Integer || v instanceof Short || v instanceof Byte) return ((Number) v).longValue();
        if (v instanceof Float || v instanceof java.math.BigDecimal) return ((Number) v).doubleValue();
        if (v instanceof java.util.Collection<?> c) {
            java.util.List<Object> l = new java.util.ArrayList<>();
            c.forEach(x -> l.add(normalize(x)));
            return l;
        }
        if (v instanceof Map<?, ?> m) {
            Map<Object, Object> r = new LinkedHashMap<>();
            m.forEach((k, x) -> r.put(normalize(k), normalize(x)));
            return r;
        }
        throw new PyException("TypeError", "unsupported variable type " + v.getClass().getSimpleName());
    }
}
