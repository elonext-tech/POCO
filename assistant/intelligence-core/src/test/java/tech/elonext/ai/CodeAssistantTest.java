package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.code.CodeAssistant;
import tech.elonext.ai.code.CodeReader;
import tech.elonext.ai.code.CodeReader.Language;
import tech.elonext.ai.code.ErrorReader;
import tech.elonext.ai.core.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** IA PRO: código lido sem executar, erros explicados e casos de teste em texto. */
class CodeAssistantTest {
    static List<String> slips(String code) { return CodeReader.problems(code, CodeReader.language(code)).stream().map(String::valueOf).collect(Collectors.toList()); }
    static void has(String code, String part) { List<String> l = slips(code); assertTrue(l.stream().anyMatch(x -> x.contains(part)), code + "\n→ " + l); }

    @Test void languagesAreRecognized() {
        Object[][] c = {
            {"def soma(a, b):\n    return a + b\n", Language.PYTHON}, {"public class A { public static void main(String[] a) { System.out.println(1); } }", Language.JAVA},
            {"fun main() { val x = 1; println(x) }", Language.KOTLIN}, {"const soma = (a, b) => a + b;\nconsole.log(soma(1, 2));", Language.JAVASCRIPT},
            {"interface P { nome: string }\nconst p: P = { nome: \"a\" };\nfunction f(x: number): string { return \"\" + x; }", Language.TYPESCRIPT},
            {"#include <stdio.h>\nint main() { printf(\"oi\"); return 0; }", Language.C}, {"using System;\nclass A { static void Main() { Console.WriteLine(1); } }", Language.CSHARP},
            {"package main\nimport \"fmt\"\nfunc main() { fmt.Println(1) }", Language.GO}, {"<?php $a = 1; echo $a;", Language.PHP}, {"SELECT nome FROM pessoas WHERE id = 1", Language.SQL},
            {"#!/bin/bash\necho oi", Language.SHELL}, {"<html><body><p>oi</p></body></html>", Language.HTML}, {"{\"a\": 1}", Language.JSON}, {"bom dia, tudo bem?", Language.UNKNOWN}};
        for (Object[] x : c) assertEquals(x[1], CodeReader.language((String) x[0]), (String) x[0]);
    }

    @Test void commonSlipsAreFoundWithTheirLine() {
        has("public class A {\n  void f() {\n    int x = 1;\n  }\n", "Linha 1: o { aberto aqui não foi fechado");
        has("public class A {\n  void f(int[] v) {\n    int x = v[0);\n  }\n}", "Linha 3: fecha com ), mas o que está aberto é o [");
        has("public class A {\n  void f() {\n    String s = \"oi;\n  }\n}", "Linha 3: as aspas");
        has("public class A {\n  int f() {\n    int x = 1\n    return x;\n  }\n}", "Linha 3: parece faltar o ;");
        has("public class A {\n  boolean f(String s) {\n    return s == \"a\";\n  }\n}", "Linha 3: texto comparado com ==");
        has("public class A {\n  void f(int x) {\n    if (x = 5) { x++; }\n  }\n}", "Linha 3: dentro do if há um =");
        has("def f(x)\n    return x\n", "Linha 1: falta o \":\"");
        has("def f(x):\nreturn x\n", "Linha 1: falta o bloco com recuo");
        has("def f(x):\n    y = 1\n      return y\n", "Linha 3: recuo maior");
        has("def f(x):\n    if x = 1:\n        print \"oi\"\n", "Linha 2: dentro da condição");
        has("def f(x):\n    print \"oi\"\n", "print usa parênteses");
        has("function f() {\n  return [1, 2;\n}\nconst a = 1;", "Linha 3: fecha com }, mas o que está aberto é o [ da linha 2");
        has("SELECT nome, FROM pessoas", "vírgula sobrando");
        has("<div>\n<span>oi</div>", "</div> fecha uma marca que não é a última aberta");
        has("const x = 1;\nconst y = 2;\n/* comentário", "Linha 3: o comentário aberto");
    }

    @Test void bracketsInsideStringsCommentsAndRegexDoNotCount() {
        for (String ok : new String[]{
            "public class A {\n  // fecha ) aqui }\n  String s = \"(((\"; char c = '{'; /* [ */\n  void f() { g(\"a\\\"}\"); }\n}",
            "const r = /[(]{2}/;\nconst t = `a ( ${r}\n b`;\nconst d = 10 / 2; // (\nfunction f(a) { return a / 2; }",
            "def f(x):\n    \"\"\"doc (\n  solto\n\"\"\"\n    y = {\n        'a': 1,\n    }\n    # (\n    return y['a'] if x else None\n",
            "def f(a,\n      b):\n    return a\n\nclass B:\n    pass\n",
            "x = [i for i in range(3)]\nfor i in x: print(i)\nelse:\n    pass\n",
            "fun f(s: String): Int { return when (s) { \"(\" -> 1 else -> 2 } }\nval x = \"\"\"a \" ( b\"\"\"",
            "enum class C { A }\n", "public enum E {\n  A(1), B(2);\n  E(int x) {\n  }\n}\n",
            "public class A {\n  int f() {\n    return a\n      .b()\n      .c();\n  }\n  @Override\n  public String toString() {\n    return \"\";\n  }\n  int[] v = {\n    1,\n    2\n  };\n}"})
            assertEquals(Collections.emptyList(), slips(ok), ok);
    }

    /** The project's own sources compile, so anything reported in them would be a false alarm. */
    @Test void noFalseAlarmsInRealJavaSources() throws IOException {
        Path src = Paths.get("src/main/java/tech/elonext/ai");
        assertTrue(Files.isDirectory(src), src.toAbsolutePath().toString());
        List<String> wrong = new ArrayList<>();
        int files = 0;
        try (Stream<Path> all = Files.walk(src)) {
            for (Path p : all.filter(x -> x.toString().endsWith(".java")).collect(Collectors.toList())) {
                String code = new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
                files++;
                if (CodeReader.language(code) != Language.JAVA) { wrong.add(p + ": " + CodeReader.language(code)); continue; }
                for (CodeReader.Problem x : CodeReader.problems(code, Language.JAVA)) wrong.add(p.getFileName() + ": " + x);
            }
        }
        assertTrue(files > 80);
        assertEquals(Collections.emptyList(), wrong);
    }

    @Test void javaTraceNamesTheRootCauseAndTheOwnersLine() {
        String t = "explica esse erro:\nE/AndroidRuntime(1234): FATAL EXCEPTION: main\nE/AndroidRuntime(1234): java.lang.RuntimeException: Unable to start activity ComponentInfo{a.b/a.b.Main}\n"
            + "E/AndroidRuntime(1234): \tat android.app.ActivityThread.performLaunchActivity(ActivityThread.java:3000)\n"
            + "E/AndroidRuntime(1234): Caused by: java.lang.NullPointerException: Attempt to invoke virtual method 'int java.lang.String.length()' on a null object reference\n"
            + "E/AndroidRuntime(1234): \tat java.util.Objects.requireNonNull(Objects.java:20)\nE/AndroidRuntime(1234): \tat com.loja.app.Carrinho.total(Carrinho.java:42)\nE/AndroidRuntime(1234): \tat android.app.Activity.performCreate(Activity.java:8000)";
        String e = CodeAssistant.of(t).answer;
        assertTrue(e.startsWith("Erro: NullPointerException, isto é, o código usou um objeto que ainda era nulo."), e);
        assertTrue(e.contains("provocou o RuntimeException") && e.contains("na linha 42 de Carrinho.java, em Carrinho.total") && e.contains("chamou length() em algo que era nulo"), e);
    }

    @Test void pythonJavascriptNativeAndUnknownErrors() {
        String py = ErrorReader.explain("Traceback (most recent call last):\n  File \"/home/a/app.py\", line 10, in <module>\n    main()\n  File \"/home/a/app.py\", line 7, in main\n    print(d['x'])\n  File \"/usr/lib/python3.11/json/decoder.py\", line 3, in x\nKeyError: 'x'");
        assertTrue(py.contains("KeyError") && py.contains("na linha 7 de app.py, na função main"), py);
        String js = ErrorReader.explain("TypeError: Cannot read properties of undefined (reading 'nome')\n    at mostrar (/srv/app/index.js:12:20)\n    at node:internal/main:1:1");
        assertTrue(js.contains("tentou ler \"nome\" de algo que era undefined") && js.contains("na linha 12, coluna 20, de index.js, em mostrar"), js);
        String nat = ErrorReader.explain("Fatal signal 11 (SIGSEGV), code 1\n#00 pc 0001 /apex/lib64/bionic/libc.so (abort+1)\n#01 pc 00ab /data/app/lib/arm64/libmotor.so (carregar+20)");
        assertTrue(nat.contains("libmotor.so, em carregar"), nat);
        String unknown = ErrorReader.explain("com.loja.EstoqueMalucoException: acabou\n\tat com.loja.Estoque.baixa(Estoque.java:9)");
        assertTrue(unknown.contains("não conheço esse erro") && unknown.contains("na linha 9 de Estoque.java"), unknown);
        String idx = ErrorReader.explain("java.lang.IndexOutOfBoundsException: Index: 0, Size: 0\n\tat a.B.c(B.java:1)");
        assertTrue(idx.contains("numa lista de 0 itens, que estava vazia"), idx);
        assertNull(ErrorReader.explain("bom dia"));
    }

    @Test void testCasesComeFromTheSignatureWithoutInventingResults() {
        String t = CodeAssistant.of("cria casos de teste para esse código:\ndef media(notas):\n    if not notas:\n        raise ValueError\n    return sum(notas) / len(notas)").answer;
        assertTrue(t.contains("Casos para media:") && t.contains("notas vazia") && t.contains("Divisor igual a zero") && t.contains("não diz o resultado esperado"), t);
        String j = CodeAssistant.of("gera testes para a função: public static int soma(int a, String nome) { return a; }").answer;
        assertTrue(j.contains("a negativo") && j.contains("nome vazio (\"\")"), j);
    }

    @Test void ordinarySentencesAreNotProgramming() {
        for (String s : new String[]{"tem erro no código?", "analisa a situação do time", "qual o problema do meu celular", "o que é um script", "cria um lembrete para testar o código amanhã", "faz um teste comigo",
                "explica o erro que eu cometi", "corrige isso", "me explica a segunda guerra"}) assertNull(CodeAssistant.of(s), s);
    }

    @Test void requestsToWriteCodeGoToTheModelWithTheInstructionOnlyThatTurn() {
        RoutinesTest.Env e = new RoutinesTest.Env();
        FakeLlm llm = new FakeLlm();
        e.ai.setLlmProvider(llm);
        llm.answer = "```python\ndef f(x):\n    return x\n```";
        Response r = e.say("corrige esse código:\ndef f(x)\n    return x");
        assertEquals(Response.Route.GENERATIVE, r.route, r.toString());
        assertTrue(llm.lastPrompt.contains("Pedido de programação") && llm.lastPrompt.contains("falta o \":\""), llm.lastPrompt);
        assertTrue(llm.lastPrompt.contains("def f(x)\n    return x"), "quebras de linha preservadas");
        e.say("me conta uma história curta de um gato");
        assertFalse(llm.lastPrompt.contains("Responda em português. Escreva o código completo"), "a instrução vale só para aquele pedido");
        assertTrue(e.fx.ran.isEmpty());

        llm.installed = false;
        Response none = e.say("corrige esse código:\ndef f(x)\n    return x");
        assertTrue(none.text.contains("falta o \":\"") && none.text.contains("inteligência de conversa"), none.text);
        assertEquals(Response.Route.TOOL, e.say("tem erro nesse código: int x = (1 + 2;").route);
    }
}
