package com.snoak.py;

import java.util.Objects;

/**
 * Optional native execution of Quartz's bounded integer-bytecode subset.
 * This is not a class-file loader or a replacement for Snoak's sandbox.
 */
public final class QuartzEngine {
    public enum Status {
        SUCCESS, INVALID_PROGRAM, STACK_UNDERFLOW, STACK_OVERFLOW,
        INVALID_METHOD, INVALID_LOCAL_ACCESS, FRAME_OVERFLOW, RETURN_TYPE_MISMATCH
    }

    public record Result(Status status, int value) {}

    private QuartzEngine() {}

    /** Loads the optional native library; throws UnsatisfiedLinkError if unavailable. */
    public static QuartzEngine load() {
        System.loadLibrary("quartz_jni");
        return new QuartzEngine();
    }

    /** Executes at most 256 bytes of the supported straight-line integer instructions. */
    public Result execute(byte[] code) {
        Objects.requireNonNull(code, "code");
        if (code.length > 256) {
            throw new IllegalArgumentException("bytecode exceeds 256 bytes");
        }
        long packed = executeNative(code);
        int status = (int) (packed >>> 32);
        if (status < 0 || status >= Status.values().length) {
            throw new IllegalStateException("Quartz native error: " + status);
        }
        return new Result(Status.values()[status], (int) packed);
    }

    private static synchronized native long executeNative(byte[] code);
}
