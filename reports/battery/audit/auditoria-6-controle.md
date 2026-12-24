CONFERÊNCIA DE b8c79bb, PILAR 06, CONTROLE. Por leitura de código e XML; não reexecutei testes.

1. **BI-04.1: pode ir a VERIFIED.** A leitura atrasada agora é recusada com `OUT_OF_ORDER`, e a próxima em ordem limpa o aviso. O XML anterior mostra o teste novo falhando com `[]`; em b8c79bb ele passa.
2. **Defeito novo: nenhum encontrado.** A recusa não troca a leitura válida nem muda nível, fase ou limites; só acrescenta o motivo ao diagnóstico.
3. **Suítes:** núcleo 188 (soma dos 18 XML) e Android 60, 0 falhas e 0 pulados, iniciadas às 03:51:00 UTC, depois do commit das 03:50:53.
4. **A lista de 45 vale para b8c79bb**, mais BI-04.1 e, com `regressao.txt` anexado no registro, BI-11.2: 47 no total. Destes, 41 estão livres agora e 6 têm condição:
   - **BI-02.1, 02.3 e 13.1:** aguardam os instrumentados com o APK de b8c79bb, sem falha nem pulado nas APIs 27, 30 e 36.
   - **BI-01.1, 12.3, 12.4 e também 02.1:** citam `python.txt`, que ainda é de 05dae7b, anterior à mudança em `src/main`. Reexecute `python3 -m unittest discover -s tests/policy` e atualize o arquivo. Pela leitura, a mudança não deve afetar o resultado, mas falta a execução.
5. **Textos:** `ARCHITECTURE.md` (linhas 43, 44 e 46) e `resumo.md` estão corretos. Concordo em não levar BI-04.1 a `SECURITY.md`.
6. **Veredito: APROVADO COM RESSALVAS**, só pelas condições acima e pelos físicos BI-02.4, 06.4, 07.4, 08.4 e 13.4, que seguem BLOCKED. Não é homologação nem aprovação do proprietário.
