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

    public String kind() { return kind; }

    public int line() { return line; }
}
