# Guia de integração

## Dependência

```bash
./gradlew :core:publishToMavenLocal :engine:publishToMavenLocal
```

```kotlin
implementation("com.elonext.poco:engine:0.1.0") // traz :core
```

minSdk 27. O AAR declara apenas `ACCESS_NETWORK_STATE` e bibliotecas nativas opcionais (`required="false"`). As regras de R8 vão no próprio AAR.

## Uso

```kotlin
val engine = PocoEngineFactory.create(context)          // uma instância por processo

val snapshot = engine.initialize()                       // leve, sem drivers
if (snapshot.capabilities.verified("gpu.vulkan")) { /* ... */ }

when (val slot = engine.admit(WorkRequest("tarefa", WorkPriority.USER_VISIBLE, memoryMb = 64, heavy = true))) {
    is Admission.Granted -> slot.use { executar() }
    is Admission.Refused -> mostrar(slot.reason)
}
```

Acompanhe o estado somente enquanto precisar; os ouvintes são removidos quando a coleta termina:

```kotlin
lifecycleScope.launch {
    repeatOnLifecycle(Lifecycle.State.STARTED) {
        PocoEngineFactory.providers(context).systemState.states().collect(engine::onSystemState)
    }
}
```

Diagnóstico completo, depois do consentimento: `engine.diagnose(userAuthorized = true)`. O relatório (`DiagnosticEngine.report(s).toJson()`) não é enviado a lugar nenhum pelo engine.

## Regras para os próximos pilares

- Consulte `engine.capabilities`; não detecte hardware por conta própria.
- Passe todo trabalho por `admit` e respeite `policy.operationTimeoutMs`.
- Pilares que ajustam política (`ThermalControl`, `SmartRam`, `BatteryIntelligence`) só podem restringir: use `ResourcePolicy.restrict`.
- Um backend novo implementa `RuntimeProvider` e só é escolhido depois que a capacidade `runtime.<backend>.<operação>` estiver VERIFIED.
- Permissões: siga `PermissionRequestPolicy.advise`; no máximo dois pedidos, sempre em contexto.

## Trocar um provider

`EngineProviders` recebe cada interface pelo construtor. Copie o resultado de `PocoEngineFactory.providers(context)` e substitua apenas o que precisar.

## Atualização do catálogo

```kotlin
val engine = PocoEngineFactory.create(context, catalogKey)     // chave pública ECDSA P-256 do ELONEXT
engine.installCatalog(update, CatalogUpdateVerifier(catalogKey)) // baixar o arquivo é responsabilidade do aplicativo
```

Sem `catalogKey`, atualizações guardadas são ignoradas e só o catálogo embutido é usado.
