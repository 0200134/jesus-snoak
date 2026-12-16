package com.snoak.py;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PythonEngineTest {
    private final PythonEngine engine = new PythonEngine(Limits.defaults().withMaxMillis(2000));

    private String out(String src) { return engine.run(src).output(); }

    @Test
    void mathBuiltins() {
        assertEquals("3.0 3 -3 4 6 12 3628800 10 5 8\n", out(
                "print(sqrt(9), floor(3.7), floor(-2.5), ceil(3.2), gcd(12, 18), lcm(4, 6), factorial(10), comb(5, 2), isqrt(30), powmod(2, 3, 100))"));
        assertEquals("True 0.0 1.0 2.0\n", out("print(abs(sin(pi) - 0.0) < 1e-9, log(1), exp(0), log(100, 10))"));
        assertThrows(PyException.class, () -> engine.run("sqrt(-1)"));
        assertThrows(PyException.class, () -> engine.run("factorial(21)"));
        assertThrows(PyException.class, () -> engine.run("log(0)"));
    }

    @Test
    void mathEdgeCasesStayBoundedAndExact() {
        assertEquals("3.0 10 0\n", out("print(log2(8), comb(62, 31) // comb(62, 31) * 10, lcm(0, 5))"));
        assertEquals("1\n", out("print(gcd(-9223372036854775807 - 1, 3))"));
        assertThrows(PyException.class, () -> engine.run("comb(4000000000000000000, 2000000000000000000)"));
        assertThrows(PyException.class, () -> engine.run("gcd(-9223372036854775807 - 1, 0)"));
        assertThrows(PyException.class, () -> engine.run("floor(inf)"));
        assertThrows(PyException.class, () -> engine.run("sqrt('x')"));
    }

    @Test
    void malformedMacrosAreSyntaxErrorsNotInternalErrors() {
        for (String src : new String[] {"macro f(", "macro f($x", "macro f($x) =>", "macro f($x) =>\nf!(",
                "macro f($x) => $x\nf!(", "macro f($x) => $x\nf!()", "macro f($x) => $x\nf!(,)", "macro f($ ) => 1", "macro f($x, $x) => 1",
                "macro f() => 1\nmacro f() => 2", "$", "x = 1 !", "f!(1)"}) {
            var o = engine.runSafe(src, Map.of());
            assertEquals("SyntaxError", o.errorKind(), src);
        }
    }

    @Test
    void macroInsideBlockIsRejectedAndClampKeepsInts() {
        assertEquals("SyntaxError", engine.runSafe("def f():\n    macro g($x) => $x\n    return 1\n", Map.of()).errorKind());
        assertEquals("3 1\n", out("print(clamp(5, 1, 3), clamp(True, 0, 1))"));
    }

    @Test
    void stringBehaviourIgnoresDefaultLocale() {
        var old = java.util.Locale.getDefault();
        java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr-TR"));
        try {
            assertEquals("TITLE title Title\n", out("print('title'.upper(), 'TITLE'.lower(), 'tITLE'.capitalize())"));
        } finally {
            java.util.Locale.setDefault(old);
        }
    }

    @Test
    void macrosExpandAtParseTimeWithoutPrecedenceLeaks() {
        assertEquals("9 14 13\n", out("""
macro square($x) => $x * $x
macro sum_sq($a, $b) => square!($a) + square!($b)
macro two() => 2
print(square!(1 + 2), sum_sq!(2, 3) + two!() - 1, sum_sq!(2, 3))
"""));
        assertThrows(PyException.class, () -> engine.run("macro f($x) => $x\nprint(f!(1, 2))\n"));
        assertThrows(PyException.class, () -> engine.run("macro f($x) => f!($x)\nprint(f!(1))\n"));
        assertThrows(PyException.class, () -> engine.run("macro f($x) => $y\n"));
    }

    @Test
    void decoratorsWrapFunctionsBottomUp() {
        assertEquals("5 6\n", out("""
def twice(f):
    def w(x):
        return f(f(x))
    return w

def plus(n):
    return lambda f: lambda x: f(x) + n

@plus(1)
@twice
def inc(x):
    return x + 2

print(inc(0), inc(1))
"""));
        assertThrows(PyException.class, () -> engine.run("@twice\nx = 1\n"));
    }

    @Test
    void functionalStyleComprehensionsAndHigherOrderBuiltins() {
        assertEquals("[0, 4, 16] {1: 1, 2: 4} [1, 3, 2, 4]\n", out("""
evens = [x * x for x in range(6) if x % 2 == 0]
sq = {k: k * k for k in [1, 2]}
pairs = [a + b for a in [0, 1] for b in [1, 3] if a + b > 0]
print(evens, sq, pairs)
"""));
        assertEquals("30 [2, 4] 12 7\n", out("""
add = lambda a, b: a + b
inc = partial(add, 1)
double = lambda x: x * 2
print(reduce(add, map(double, [1, 2, 3, 4]), 10), filter(lambda x: x % 2 == 0, [1, 2, 3, 4]), compose(double, inc)(5), pipe(3, inc, double) - 1)
"""));
        assertEquals("TypeError", engine.runSafe("reduce(lambda a, b: a, [])", null).errorKind());
        assertEquals("TypeError", engine.runSafe("map(5, [1])", null).errorKind());
        assertEquals("NameError", engine.runSafe("[i for i in range(2)]\nprint(i)", null).errorKind());
        assertEquals("LimitError", new PythonEngine(new Limits(5_000_000L, 200, 2000L, 1_000_000L, 100))
            .runSafe("[x for x in range(1000)]", null).errorKind());
    }

    @Test
    void floatsUseFixedPointDecimalArithmetic() {
        assertEquals("0.3 True 0.33\n", out("print(0.1 + 0.2, 0.1 + 0.2 == 0.3, 1.1 * 0.3)"));
    }

    @Test
    void richErrorHandling() {
        assertEquals("arith\nelse\nfin\nrerun\nassert boom\n", out("""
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
        PythonEngine.Outcome o = engine.runSafe("print('partial')\n1 / 0", null);
        assertEquals("partial\n", o.output());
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
            String kind = assertThrows(PyException.class, () -> w.run("net.get('" + url + "')")).kind();
            assertTrue(kind.equals("NetworkError") || kind.equals("ValueError"), url + " -> " + kind);
        }
    }

    @Test
    void contractsAndBoundedVerification() {
        String sum = "def isum(n):\n    requires n >= 0\n    ensures result == n * (n + 1) // 2\n    i = 0\n    t = 0\n"
                + "    while i < n:\n        invariant t == i * (i + 1) // 2\n        decreases n - i\n        i += 1\n        t += i\n    return t\n";
        assertEquals("55\n", out(sum + "print(isum(10))"));
        assertEquals("PreconditionError", assertThrows(PyException.class, () -> engine.run(sum + "isum(-1)")).kind());
        assertEquals("InvariantError", assertThrows(PyException.class, () -> engine.run(sum.replace("t += i", "t += 1") + "isum(3)")).kind());
        assertEquals("VariantError", assertThrows(PyException.class, () -> engine.run(sum.replace("n - i", "5") + "isum(3)")).kind());
        assertEquals("SyntaxError", assertThrows(PyException.class, () -> engine.run("requires 1 > 0")).kind());
        assertEquals(Verifier.Status.HOLDS_WITHIN_BOUND, engine.verify(sum).get(0).status());
        assertEquals(Verifier.Status.VIOLATED, engine.verify(sum.replace("// 2\n    i", "// 2 + 1\n    i")).get(0).status());
        assertEquals(Verifier.Status.VIOLATED, engine.verify("def d(a, b):\n    ensures result * b <= a\n    return a // b").get(0).status());
    }

    @Test
    void hostFailuresAndHostileInputDoNotLeakOrCrash() {
        engine.register("boom", a -> { throw new IllegalStateException("secret /etc/passwd"); });
        PythonEngine.Outcome o = engine.runSafe("boom()", null);
        assertEquals("internal error", o.errorMessage().replaceFirst("^InternalError: ", ""));
        assertEquals("SyntaxError", engine.runSafe("x=" + "(".repeat(5000), null).errorKind());
        assertEquals("SyntaxError", assertThrows(PyException.class, () -> engine.verify("x=" + "(".repeat(50000))).kind());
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

    @Test
    void growthAndBuiltinLoopsAreBounded() {
        PythonEngine e = new PythonEngine(Limits.defaults().withMaxMillis(1500));
        assertEquals("LimitError", e.runSafe("l=[0]\nfor i in range(40):\n    l = l + l", Map.of()).errorKind());
        assertEquals("LimitError", e.runSafe("print(sum(range(10**12)))", Map.of()).errorKind());
    }

    @Test
    void benchmarkWorkloadsAllSucceed() {
        PythonEngine e = new PythonEngine(Limits.defaults());
        for (String src : Benchmark.WORKLOADS.values()) assertTrue(e.runSafe(src, Map.of()).ok(), src);
    }

    @Test
    void powerWithBaseMinusOneReturnsWithoutSpinning() {
        assertEquals("1 -1 0 1 1024 -8\n", out("print((-1) ** 1000, (-1) ** 1001, 0 ** 1000000000000000000, 1 ** 1000000000000000000, 2 ** 10, (-2) ** 3)"));
        assertEquals("1\n", out("print((-1) ** 1000000000000000000)"));
    }

    @Test
    void repetitionTicksEachStepAndRejectsOverflowingSizes() {
        assertEquals("LimitError", new PythonEngine(Limits.defaults().withMaxSteps(1_000)).runSafe("x = [0] * 5000", null).errorKind());
        assertEquals("LimitError", engine.runSafe("x = 'ab' * 4611686018427387909", null).errorKind());
        assertEquals("LimitError", engine.runSafe("x = [1, 2] * 4611686018427387904", null).errorKind());
        assertEquals("0 0\n", out("print(len('' * 2147483648), len([] * 4611686018427387904))"));
    }

    @Test
    void replaceRespectsCollectionLimit() {
        PythonEngine small = new PythonEngine(new Limits(5_000_000L, 200, 2000L, 1_000_000L, 100));
        assertEquals("LimitError", small.runSafe("t = ('a' * 50).replace('a', 'bbb')", null).errorKind());
        assertEquals("100\n", small.run("print(len(('a' * 50).replace('a', 'bb')))").output());
        assertEquals("xaxbx\n", small.run("print('ab'.replace('', 'x'))").output());
    }

    @Test
    void guestMemoryExhaustionIsALimitErrorAndDoesNotOpenTheBreaker() {
        PythonEngine e = new PythonEngine(Limits.defaults()).register("exhaust", a -> { throw new OutOfMemoryError("simulated"); });
        assertEquals("LimitError", e.runSafe("exhaust()", null).errorKind());
        ResilientPythonExecutor r = new ResilientPythonExecutor(e, ResilientPythonExecutor.Config.defaults());
        for (int i = 0; i < 10; i++) r.runSafe("exhaust()", Map.of());
        assertEquals(CircuitBreaker.State.CLOSED, r.circuitBreaker().getState());
    }
}
