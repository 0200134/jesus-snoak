package com.snoak.py;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Runs the network blocks against a real local HTTP server. */
class NetworkIntegrationTest {
    private HttpServer server;
    private String base;
    private final AtomicReference<String> lastBody = new AtomicReference<>();
    private final AtomicReference<String> lastHeader = new AtomicReference<>();

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/json", ex -> reply(ex, 200, "{\"n\": 41, \"tags\": [\"a\", \"b\"]}"));
        server.createContext("/echo", ex -> {
            lastBody.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            lastHeader.set(ex.getRequestHeaders().getFirst("X-Test"));
            reply(ex, 201, "{\"ok\": true}");
        });
        server.createContext("/missing", ex -> reply(ex, 404, "nope"));
        server.createContext("/redirect", ex -> {
            ex.getResponseHeaders().add("Location", "/json");
            reply(ex, 302, "");
        });
        server.createContext("/big", ex -> reply(ex, 200, "x".repeat(10_000)));
        server.start();
        base = "http://localhost:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() { server.stop(0); }

    private static void reply(com.sun.net.httpserver.HttpExchange ex, int code, String body) throws java.io.IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.sendResponseHeaders(code, b.length == 0 ? -1 : b.length);
        if (b.length > 0) ex.getResponseBody().write(b);
        ex.close();
    }

    private PythonEngine engine(NetPolicy p) {
        return new PythonEngine(Limits.defaults().withMaxMillis(5000)).withNet(p);
    }

    private NetPolicy open() {
        return NetPolicy.allow("localhost").withAllowHttp(true).withAllowPrivateAddresses(true);
    }

    @Test
    void getParsesJsonAndChainsLikeBlocks() {
        String src = "r = net.get('" + base + "/json').timeout(2000).send()\n"
            + "d = r.json()\nprint(r.status(), r.ok(), d['n'] + 1, d['tags'])\n";
        assertEquals("200 True 42 ['a', 'b']\n", engine(open()).run(src).output());
    }

    @Test
    void postSendsJsonBodyAndHeaders() {
        String src = "r = net.post('" + base + "/echo', {'x': 1}).header('X-Test', 'yes').send()\n"
            + "print(r.status(), r.json()['ok'])\n";
        assertEquals("201 True\n", engine(open()).run(src).output());
        assertEquals("{\"x\":1}", lastBody.get().replace(" ", ""));
        assertEquals("yes", lastHeader.get());
    }

    @Test
    void httpErrorsAreCatchableAndRedirectsAreNotFollowed() {
        String src = "r = net.get('" + base + "/missing').send()\nprint(r.status(), r.ok())\n"
            + "try:\n    r.raise_for_status()\nexcept NetworkError:\n    print('raised')\n"
            + "print(net.get('" + base + "/redirect').send().status())\n";
        assertEquals("404 False\nraised\n302\n", engine(open()).run(src).output());
    }

    @Test
    void responseSizeAndRequestCountCapsAreEnforced() {
        PythonEngine.Outcome big = engine(open().withMaxResponseBytes(100))
            .runSafe("net.get('" + base + "/big').send().text()", null);
        assertFalse(big.ok());
        assertEquals("NetworkError", big.errorKind());

        PythonEngine.Outcome many = engine(open().withMaxRequests(2))
            .runSafe("for i in range(5):\n    net.get('" + base + "/json').send()", null);
        assertEquals("LimitError", many.errorKind());
    }

    @Test
    void loopbackIsBlockedWithoutExplicitPrivateAccessAndHostMustBeAllowListed() {
        PythonEngine.Outcome priv = engine(NetPolicy.allow("localhost").withAllowHttp(true))
            .runSafe("net.get('" + base + "/json').send()", null);
        assertEquals("NetworkError", priv.errorKind());
        PythonEngine.Outcome other = engine(open())
            .runSafe("net.get('http://127.0.0.1:" + server.getAddress().getPort() + "/json').send()", null);
        assertEquals("NetworkError", other.errorKind());
    }
}
