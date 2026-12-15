package com.snoak.py;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;
import org.junit.jupiter.api.Test;

class PythonEngineTest {
    private final PythonEngine engine = new PythonEngine(Limits.defaults().withMaxMillis(2000));

    private String out(String src) { return engine.run(src).output(); }

    @Test
    void floatsUseFixedPointDecimalArithmetic() {
        assertEquals("0.3 True 0.33\n", out("print(0.1 + 0.2, 0.1 + 0.2 == 0.3, 1.1 * 0.3)"));
    }

    @Test
    void richErrorHandling() {
        assertEquals("arith\\nelse\\nfin\\nrerun\\nassert boom\\n", out("""
try:
    1 / 0
except (KeyError, ArithmeticError) as e:
    print("arith")
try:
    x = 1
except ValueError:
    print("no")
else:
    print("else")
finally:
    print("fin")
try:
    try:
        int("z")
    except ValueError:
        raise
except Exception:
    print("rerun")
try:
    assert 1 == 2, "boom"
except AssertionError as e:
    print("assert", e)
"""));
        PythonEngine.Outcome o = engine.runSafe("print('partial')\\n1 / 0", null);
        assertEquals("partial\\n", o.output());
        assertEquals("ZeroDivisionError", o.errorKind());
    }

    @Test
    void lifetimeAnnotationsAreCheckedAndErased() {
        assertEquals("[1, 2]\n", out("def longest<'a>(x: &'a list, y: &'a list) -> &'a list:\n    return x if len(x) < len(y) else y\n"
                + "print(longest([1, 2], [1, 2, 3]))"));
        assertEquals("SyntaxError", assertThrows(PyException.class, () -> engine.run("def f(x: &'a list):\n    return x")).kind());
        assertEquals("SyntaxError", assertThrows(PyException.class,
                () -> engine.run("def f<'a>(x: &'a list, y: &'a list) -> &list:\n    return x")).kind());
        assertEquals("a b\n", out("def f(y='a b'):\n    return y\nprint(f())"));
    }

    @Test
    void networkBlocksAreOffByDefaultAndPolicyChecked() {
        assertEquals("NameError", assertThrows(PyException.class, () -> engine.run("net.channel()")).kind());
        PythonEngine e = new PythonEngine(Limits.defaults()).withNet(NetPolicy.channelsOnly());
        assertEquals("[1, 2] 2\n", e.run("a = net.channel('x')\nb = net.channel()\n"
                + "a.send(1).send(2)\nnet.channel('x').pipe(b)\nprint(b.drain(), a.size() + 2)").output());
        assertEquals("caught\n", e.run("try:\n    net.get('https://example.com')\nexcept NetworkError:\n    print('caught')").output());
        PythonEngine w = new PythonEngine(Limits.defaults()).withNet(NetPolicy.allow("example.com"));
        for (String url : new String[]{"https://evil.test/", "http://example.com/", "https://example.com@evil.test/",
                "https://localhost/"}) {
            assertEquals("NetworkError", assertThrows(PyException.class, () -> w.run("net.get('" + url + "')")).kind(), url);
        }
    }

    @Test
    void functionsLoopsAndFStrings() {
        assertEquals("55\nfib=[0, 1, 1, 2, 3, 5]\n", out("""
                def fib(n):
                    a, b = 0, 1
                    r = []
                    for _ in range(n):
                        r.append(a)
                        a, b = b, a + b
                    return r
                total = 0
                for i in range(1, 11):
                    total += i
                print(total)
                print(f"fib={fib(6)}")
                """));
    }

    @Test
    void controlFlowCollectionsAndSlices() {
        assertEquals("a:1\nb:2\nello\n[3, 2, 1]\n7 -7 3.5 True\n", out("""
                d = {"a": 1, "b": 2}
                for k, v in d.items():
                    print(k + ":" + str(v))
                print("hello"[1:])
                print([1, 2, 3][::-1])
                print(7 // 1, -7 // 1, 7 / 2, 1 < 2 < 3)
                """));
    }

    @Test
    void exceptionsAndClosures() {
        assertEquals("caught\ndone\n5\n", out("""
                try:
                    x = 1 // 0
                except ZeroDivisionError:
                    print("caught")
                finally:
                    print("done")
                def adder(n):
                    return lambda x: x + n
                print(adder(2)(3))
                """));
    }

    @Test
    void sandboxLimitsCannotBeCaughtByGuest() {
        PythonEngine tight = new PythonEngine(Limits.defaults().withMaxSteps(10_000));
        PyException e = assertThrows(PyException.class, () -> tight.run("""
                while True:
                    try:
                        pass
                    except Exception:
                        pass
                """));
        assertEquals("LimitError", e.kind());
        assertEquals("RecursionError", assertThrows(PyException.class, () -> engine.run("def f(): return f()\nf()")).kind());
    }

    @Test
    void noImportOrFileAccess() {
        assertThrows(PyException.class, () -> engine.run("import os"));
        assertEquals("NameError", assertThrows(PyException.class, () -> engine.run("open('/etc/passwd')")).kind());
    }

    @Test
    void hostFunctionsAndVariables() {
        PythonEngine e = new PythonEngine().register("double", a -> (Long) a[0] * 2);
        assertEquals(42L, e.run("r = double(x)", Map.of("x", 21)).globals().get("r"));
    }

    @Test
    void syntaxErrorReportsLine() {
        assertEquals(2, assertThrows(PyException.class, () -> engine.run("x = 1\ny = = 2")).line());
    }
}
