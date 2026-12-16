package com.snoak.py.spring;

import com.snoak.py.PyException;
import com.snoak.py.PythonEngine;
import com.snoak.py.ResilientPythonExecutor;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.util.Map;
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

    public PythonController(ResilientPythonExecutor executor, PythonProperties props) {
        this.executor = executor;
        this.props = props;
    }

    @PostMapping("${snoak.python.web.path:/python/run}")
    public ResponseEntity<RunResponse> run(@RequestBody RunRequest req,
            @RequestHeader(value = "X-Snoak-Key", required = false) String key) {
        ResponseEntity<RunResponse> r = handle(req, key);
        return ResponseEntity.status(r.getStatusCode()).headers(r.getHeaders())
                .header("Cache-Control", "no-store").header("X-Content-Type-Options", "nosniff").body(r.getBody());
    }

    private ResponseEntity<RunResponse> handle(RunRequest req, String key) {
        if (!authorized(key)) {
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
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), key.getBytes(StandardCharsets.UTF_8));
    }
}
