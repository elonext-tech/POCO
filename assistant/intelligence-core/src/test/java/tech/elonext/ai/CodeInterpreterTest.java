package tech.elonext.ai;

import org.junit.jupiter.api.*;
import tech.elonext.ai.core.*;
import tech.elonext.ai.interp.CodeRunner;
import tech.elonext.ai.interp.MiniPy;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Capability 111: an interpreter that is isolated by construction. Its own small language (no import, files, network,
 * clock, reflection or Java objects), hard limits on steps, depth, sizes and wall time, and errors with the line.
 */
class CodeInterpreterTest {

    private static MiniPy.Result run(String code) { return MiniPy.run(code); }

    private static void ok(MiniPy.Result r) { assertNull(r.error, () -> "erro inesperado: " + r.error + " | saída: " + r.output); }

    @Test void recursiveFactorial() {
        MiniPy.Result r = run("def fat(n):\n    if n <= 1:\n        return 1\n    return n * fat(n - 1)\nfat(20)");
        ok(r);
        assertEquals("2432902008176640000", r.value);
    }

    @Test void fibonacciWithWhileAndLists() {
        MiniPy.Result r = run("a, b = 0, 1\nfib = []\nwhile len(fib) < 10:\n    fib.append(a)\n    a, b = b, a + b\nprint(fib)");
        ok(r);
        assertEquals("[0, 1, 1, 2, 3, 5, 8, 13, 21, 34]\n", r.output);
    }

    @Test void forLoopOverRangeAndList() {
        MiniPy.Result r = run("total = 0\nfor i in range(1, 101):\n    total += i\nprint('soma', total)\nfor nome in ['Ana', 'Bia']:\n    print(nome.upper())\n# comentário\nsum([1, 2, 3]) + max(4, 9) - min([7, 2])");
        ok(r);
        assertEquals("soma 5050\nANA\nBIA\n", r.output);
        assertEquals("13", r.value);
    }

    @Test void listsAndDictionaries() {
        MiniPy.Result r = run("d = {'a': 1}\nd['b'] = 2\nd['a'] += 10\nfor k in sorted(d.keys()):\n    print(k, d[k])\n"
            + "xs = [3, 1, 2]\nxs.append(0)\nprint(sorted(xs), len(xs), xs[-1], xs[1:3])\nprint(d.get('z', 'nada'), 'a' in d, str(round(2.567, 2)))\nd");
        ok(r);
        assertEquals("a 11\nb 2\n[0, 1, 2, 3] 4 0 [1, 2]\nnada True 2.57\n", r.output);
        assertEquals("{'a': 11, 'b': 2}", r.value);
    }

    @Test void pythonArithmeticAndConditions() {
        MiniPy.Result r = run("x = 7\nif x > 10:\n    print('grande')\nelif x > 5 and not x == 6:\n    print('médio')\nelse:\n    print('pequeno')\n"
            + "print(7 / 2, 7 // 2, -7 % 3, 2 ** 10, abs(-4), int('12') + 1, float(3), int(9.9))");
        ok(r);
        assertEquals("médio\n3.5 3 2 1024 4 13 3.0 9\n", r.output);
    }

    @Test void errorsCarryTheLineNumber() {
        MiniPy.Result r = run("x = 1\ny = 2\nprint(z)");
        assertNotNull(r.error);
        assertEquals(3, r.line);
        assertTrue(r.error.contains("linha 3") && r.error.contains("'z'"), r.error);
        MiniPy.Result syntax = run("x = 1\nif x\n    print(x)");
        assertNotNull(syntax.error);
        assertTrue(syntax.error.contains("linha 2"), syntax.error);
    }

    @Test void divisionByZeroIsAnErrorWithTheLine() {
        MiniPy.Result r = run("a = 10\nb = 0\nprint(a / b)");
        assertTrue(r.error != null && r.error.contains("linha 3") && r.error.contains("divisão por zero"), String.valueOf(r.error));
        assertTrue(run("1 % 0").error.contains("divisão por zero"));
    }

    @Test void anInfiniteLoopIsStoppedByTheStepLimit() {
        long t = System.nanoTime();
        MiniPy.Result r = run("i = 0\nwhile True:\n    i += 1");
        assertTrue(r.error != null && r.error.contains("passos"), String.valueOf(r.error));
        assertTrue(System.nanoTime() - t < 2_500_000_000L, "parou dentro do tempo");
    }

    @Test void wallTimeStopsWorkThatStaysUnderTheStepLimit() {
        MiniPy.Limits slow = new MiniPy.Limits(Long.MAX_VALUE, 100, 100_000, 100_000, 150);
        long t = System.nanoTime();
        MiniPy.Result r = MiniPy.run("while True:\n    pass", slow);
        assertTrue(r.error != null && r.error.contains("tempo"), String.valueOf(r.error));
        assertTrue(System.nanoTime() - t < 1_500_000_000L, "parou perto de 150 ms");
    }

    @Test void infiniteRecursionIsStopped() {
        MiniPy.Result r = run("def f(n):\n    return f(n + 1)\nf(0)");
        assertTrue(r.error != null && r.error.contains("profundidade"), String.valueOf(r.error));
        assertEquals(2, r.line);
    }

    @Test void giantListsTextsAndNumbersAreStopped() {
        assertTrue(run("x = [0] * 100000000").error.contains("lista"), "lista gigante");
        assertTrue(run("xs = []\nwhile True:\n    xs.append(1)").error != null);
        assertTrue(run("s = 'a' * 100000000").error.contains("texto"), "texto gigante");
        assertTrue(run("n = 2 ** 100000000").error.contains("número"), "número gigante");
        assertTrue(run("xs = list(range(100000000))").error != null, "range gigante");
    }

    @Test void importOpenAndTheSystemDoNotExist() {
        assertNotNull(run("import os\nos.system('ls')").error);
        assertNotNull(run("open('/etc/passwd').read()").error);
        CodeRunner.Reply imp = CodeRunner.handle("roda este código:\nimport os\nprint(os.listdir('/'))");
        assertEquals(CodeRunner.Kind.REFUSED, imp.kind);
        assertTrue(imp.text.contains("isolado"), imp.text);
        CodeRunner.Reply open = CodeRunner.handle("executa em python: print(open('/etc/passwd').read())");
        assertEquals(CodeRunner.Kind.REFUSED, open.kind);
        assertEquals(CodeRunner.Kind.REFUSED, CodeRunner.handle("roda esse script: subprocess.run(['ls'])").kind);
        // A word inside a string is not a use of the system.
        CodeRunner.Reply text = CodeRunner.handle("roda este código: print('import os')");
        assertEquals(CodeRunner.Kind.RAN, text.kind, text.text);
    }

    @Test void noReflectionOrHiddenNames() {
        for (String code : new String[] {"x = 1\nprint(x.__class__)", "print([].__class__.__bases__)", "print(__builtins__)",
                "print(''.__class__.__mro__)", "f = len\nprint(f.__globals__)", "print(getattr(1, 'real'))", "eval('1+1')", "exec('x=1')"}) {
            MiniPy.Result r = run(code);
            assertNotNull(r.error, code);
        }
    }

    @Test void printOutputIsBoundedAndHasNoSideEffect() {
        MiniPy.Result r = run("for i in range(100000):\n    print('linha longa de saída', i)");
        assertNotNull(r.error, "a saída também tem limite");
        assertTrue(r.output.length() <= 70_000, "saída guardada só até o limite");
    }

    @Test void requestsAreRecognisedOnlyWithCode() {
        assertNull(CodeRunner.handle("executa o backup agora"));
        assertNull(CodeRunner.handle("o que é um código de barras?"));
        assertEquals(CodeRunner.Kind.EMPTY, CodeRunner.handle("roda esse código").kind);
        CodeRunner.Reply fenced = CodeRunner.handle("roda este código:\n```python\nprint(2 + 3)\n```");
        assertEquals(CodeRunner.Kind.RAN, fenced.kind);
        assertTrue(fenced.text.contains("5"), fenced.text);
    }

    // Through the real core, without a model (as MissionT64Test builds it).

    private Intelligence core(FakeLlm llm) {
        Intelligence ai = new Intelligence(JdbcDb.memory(), () -> 1_798_000_000_000L, () -> ZoneId.of("America/Sao_Paulo"));
        ai.setLlmProvider(llm);
        return ai;
    }

    @Test void theOwnersCodeRunsAsARuleWithoutAModel() {
        FakeLlm llm = new FakeLlm();
        llm.installed = false;
        Intelligence ai = core(llm);
        Response r = ai.handle(Request.text("roda este código:\n```python\ndef fat(n):\n    if n <= 1:\n        return 1\n    return n * fat(n - 1)\nprint('fat 5 =', fat(5))\nfat(10)\n```"), null);
        assertEquals(Response.Route.RULE, r.route, r.toString());
        assertEquals("code.run", r.intent);
        assertTrue(r.text.contains("fat 5 = 120") && r.text.contains("3628800"), r.text);
        assertEquals(0, llm.loads, "nenhum modelo carregado");
        Response err = ai.handle(Request.text("executa em python:\nx = 1\nprint(x / 0)"), null);
        assertEquals(Response.Route.RULE, err.route, err.toString());
        assertTrue(err.text.contains("linha 2") && err.text.contains("divisão por zero"), err.text);
    }

    @Test void theSystemIsRefusedAndOtherAppsCannotRunCode() {
        Intelligence ai = core(new FakeLlm());
        Response sys = ai.handle(Request.text("executa em python: import os\nos.system('rm -rf /')"), null);
        assertEquals(Response.Route.REFUSE, sys.route, sys.toString());
        assertTrue(sys.text.contains("isolado"), sys.text);
        Request other = new Request("r1", "roda este código: print(1 + 1)", "com.example.app", "s", true, 256, Collections.singleton(Request.CHAT));
        Response r = ai.handle(other, null);
        assertEquals(Response.Route.REFUSE, r.route, r.toString());
        assertFalse(r.text.contains("2\n") || r.text.endsWith("2"), r.text);
        // "roda esse código" with nothing in the message never runs what a model wrote earlier.
        Response empty = ai.handle(Request.text("roda esse código"), null);
        assertEquals(Response.Route.CLARIFY, empty.route, empty.toString());
    }
}
