package com.snoak.py.spring;

import com.snoak.py.PyException;
import com.snoak.py.PythonEngine;
import com.snoak.py.ResilientPythonExecutor;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.util.Map;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Executes a script and returns its output. Enabled via {@code snoak.python.web.enabled=true}. */
@RestController
public class PythonController {
    public record RunRequest(String source, Map<String, Object> variables) {}

    public record RunResponse(String output, Map<String, Object> globals, String error, Integer errorLine) {}

    private final ResilientPythonExecutor executor;
    private final PythonProperties props;
    private final SecurityGuard guard;

    public PythonController(ResilientPythonExecutor executor, PythonProperties props, SecurityGuard guard) {
        this.executor = executor;
        this.props = props;
        this.guard = guard;
    }

    @PostMapping("${snoak.python.web.path:/python/run}")
    public ResponseEntity<RunResponse> run(@RequestBody RunRequest req,
            @RequestHeader(value = "X-Snoak-Key", required = false) String key, HttpServletRequest http) {
        ResponseEntity<RunResponse> r = handle(req, key, http.getRemoteAddr());
        return ResponseEntity.status(r.getStatusCode()).headers(r.getHeaders())
                .header("Cache-Control", "no-store").header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'")
                .header("X-Frame-Options", "DENY").header("Referrer-Policy", "no-referrer").body(r.getBody());
    }

    private ResponseEntity<RunResponse> handle(RunRequest req, String key, String client) {
        switch (guard.admit(client)) {
            case BANNED -> {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new RunResponse("", Map.of(), "forbidden", null));
            }
            case RATE_LIMITED -> {
                return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "60")
                        .body(new RunResponse("", Map.of(), "too many requests", null));
            }
            default -> { }
        }
        if (!authorized(key)) {
            guard.strike(client, "AUTH_FAILURE", "invalid or missing key");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(new RunResponse("", Map.of(), "unauthorized", null));
        }
        if (req.source() == null || req.source().isBlank()) {
            return ResponseEntity.badRequest().body(new RunResponse("", Map.of(), "source is required", null));
        }
        if (req.source().length() > props.getMaxSourceChars()) {
            return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                    .body(new RunResponse("", Map.of(), "source exceeds " + props.getMaxSourceChars() + " characters", null));
        }
        if (req.variables() != null && req.variables().size() > props.getWeb().getMaxVariables()) {
            return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                    .body(new RunResponse("", Map.of(), "too many variables", null));
        }
        String hit = guard.scan(req.source());
        if (hit != null) {
            guard.strike(client, "VACCINE", hit);
            return ResponseEntity.badRequest().body(new RunResponse("", Map.of(), "source rejected by security policy", null));
        }
        try {
            PythonEngine.Result r = executor.run(req.source(), req.variables() == null ? Map.of() : req.variables());
            return ResponseEntity.ok(new RunResponse(r.output(), r.globals(), null, null));
        } catch (BulkheadFullException | CallNotPermittedException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header("Retry-After", "5")
                    .body(new RunResponse("", Map.of(), "service busy or temporarily unavailable", null));
        } catch (PyException e) {
            HttpStatus status = switch (e.kind()) {
                case "LimitError" -> HttpStatus.UNPROCESSABLE_ENTITY;
                case "HostError", "InternalError", "IOError" -> HttpStatus.BAD_GATEWAY;
                default -> HttpStatus.BAD_REQUEST;
            };
            return ResponseEntity.status(status).body(new RunResponse("", Map.of(), e.getMessage(), e.line() > 0 ? e.line() : null));
        } catch (RuntimeException e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(new RunResponse("", Map.of(), "internal error", null));
        }
    }

    private boolean authorized(String key) {
        String expected = props.getWeb().getApiKey();
        if (expected == null || expected.isEmpty()) return true;
        if (key == null) return false;
        return MessageDigest.isEqual(sha256(expected), sha256(key));
    }

    // Hashing first makes the comparison independent of the key length.
    private static byte[] sha256(String s) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
