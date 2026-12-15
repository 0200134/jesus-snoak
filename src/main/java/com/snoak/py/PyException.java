package com.snoak.py;

/** A Python-level error (also used for syntax and sandbox-limit errors). */
public class PyException extends RuntimeException {
    private final String kind;
    private final int line;

    public PyException(String kind, String message, int line) {
        super(kind + ": " + message + (line > 0 ? " (line " + line + ")" : ""));
        this.kind = kind;
        this.line = line;
    }

    public PyException(String kind, String message) { this(kind, message, 0); }

    /** Unexpected host-side failure: the cause is kept for logging but its text never reaches script output or HTTP responses. */
    public static PyException internal(Throwable cause) {
        PyException e = new PyException("InternalError", "internal error");
        e.initCause(cause);
        return e;
    }

    public String kind() { return kind; }

    public int line() { return line; }
}
