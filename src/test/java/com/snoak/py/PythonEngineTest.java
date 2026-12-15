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
