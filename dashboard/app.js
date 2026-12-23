"use strict";
(() => {
  const D = window.POCO_DATA;
  const main = document.getElementById("conteudo");
  const LABELS = {
    NOT_STARTED: ["Não iniciado", ""], IN_PROGRESS: ["Em andamento", "half"], IMPLEMENTED: ["Implementado", "full"],
    TESTED: ["Testado", "full"], VERIFIED: ["Verificado", "done"], BLOCKED: ["Bloqueado", "bad"], FAILED: ["Falhou", "bad"],
    LOCKED: ["Travado", ""], ANTICIPATED: ["Antecipado", "half"], APPROVED: ["Aprovado", "done"], REJECTED: ["Rejeitado", "bad"], WAITING: ["Em espera", ""],
    DONE: ["Concluída", "full"], CANCELLED: ["Cancelada", ""], OPEN: ["Aberto", "bad"], RESOLVED: ["Resolvido", "full"],
    PENDING: ["Aguarda auditoria", ""], INVALID: ["Deixou de valer", "bad"],
  };
  // Component states as the owner names them; the criteria keep the detailed ones.
  const COMPONENT = { NOT_STARTED: "Não iniciado", IN_PROGRESS: "Em implementação", IMPLEMENTED: "Implementado", TESTED: "Em validação",
    VERIFIED: "Validado", BLOCKED: "Bloqueado", FAILED: "Bloqueado" };
  const ENVIRONMENTS = { host: "computador", qemu: "QEMU", emulator: "emulador", physical: "aparelho físico" };

  // Every value from the registry enters the page as text, never as HTML.
  function h(tag, props, ...children) {
    const el = document.createElement(tag);
    for (const [key, value] of Object.entries(props || {})) {
      if (value === null || value === undefined || value === false) continue;
      if (key === "on") for (const [name, fn] of Object.entries(value)) el.addEventListener(name, fn);
      else el.setAttribute(key, value === true ? "" : String(value));
    }
    for (const child of children.flat(Infinity)) {
      if (child !== null && child !== undefined && child !== false) el.append(child instanceof Node ? child : String(child));
    }
    return el;
  }

  const pct = (n) => `${n.toLocaleString("pt-BR", { maximumFractionDigits: 1 })}%`;
  const when = (iso) => iso ? new Date(iso).toLocaleString("pt-BR", { dateStyle: "short", timeStyle: "short" }) : "sem data";
  const state = (code) => h("span", { class: `state ${(LABELS[code] || ["", ""])[1]}` }, (LABELS[code] || [code])[0]);
  const componentState = (code) => h("span", { class: `state ${LABELS[code][1]}` }, COMPONENT[code]);
  const plural = (n, one, many) => `${n} ${n === 1 ? one : many}`;

  function duration(seconds) {
    if (seconds === null || seconds === undefined) return "sem registro";
    if (seconds < 60) return `${Math.round(seconds)} s`;
    const minutes = Math.round(seconds / 60);
    return minutes < 60 ? `${minutes} min` : `${Math.floor(minutes / 60)} h ${minutes % 60} min`;
  }

  function bar(value, name, homol) {
    const fill = h("i");
    fill.style.setProperty("--value", `${value}%`);
    return h("div", { class: `bar${homol ? " homol" : ""}`, role: "meter", "aria-valuemin": 0, "aria-valuemax": 100,
      "aria-valuenow": value, "aria-label": name }, fill);
  }

  const pair = (s) => h("div", { class: "pair num" },
    bar(s.implementationPercent, "Implementação"), h("span", {}, pct(s.implementationPercent)),
    bar(s.homologationPercent, "Homologação", true), h("span", {}, pct(s.homologationPercent)));

  const total = (name, value, note, homol) => h("div", { class: "total" },
    h("div", { class: "label" }, h("span", { class: `key${homol ? " homol" : ""}` }), name),
    h("strong", {}, pct(value)), bar(value, name, homol), h("p", { class: "mute small" }, note));

  const section = (title, ...body) => h("section", {}, h("h2", {}, title), ...body);
  const list = (rows, empty) => rows.length ? h("ul", { class: "rows" }, rows.map((r) => h("li", {}, r))) : h("p", { class: "empty" }, empty);
  const item = (head, text, meta) => h("div", { class: "item" }, head, text && h("div", {}, text), meta && h("div", { class: "meta" }, meta));

  function table(columns, rows, empty) {
    if (!rows.length) return h("p", { class: "empty" }, empty);
    return h("div", { class: "scroll", tabindex: 0 }, h("table", {},
      h("thead", {}, h("tr", {}, columns.map(([name, right]) => h("th", { scope: "col", class: right && "r" }, name)))),
      h("tbody", {}, rows.map((row) => h("tr", {}, row.map((cell, i) => h("td", { class: columns[i][1] && "r" }, cell)))))));
  }

  // -- shared blocks -----------------------------------------------------------

  const taskRow = (t) => item(
    h("div", {}, h("span", { class: "cid" }, t.id, " "), state(t.state)), t.title,
    [t.agent, t.component, t.requirement, t.priority, t.dependsOn.length && `depende de ${t.dependsOn.join(", ")}`,
      t.startedAt && `início ${when(t.startedAt)}`, t.finishedAt && `duração ${duration(t.durationSeconds)}`,
      t.tests.run && `${t.tests.passed} testes ok, ${t.tests.failed} falhas, ${t.tests.skipped} pulados`,
      t.files.length && plural(t.files.length, "arquivo", "arquivos"), t.commit && `commit ${t.commit}`,
      t.state === "DONE" && LABELS[t.approval][0].toLowerCase()].filter(Boolean).join(" · "));

  const issueRow = (i) => item(h("div", {}, h("span", { class: "cid" }, i.id, " "), state(i.status)), i.title,
    [i.kind === "bug" ? "bug" : "bloqueio", i.component, i.mandatory ? "impede o gate" : "não impede o gate", `aberto ${when(i.openedAt)}`,
      i.resolution && `solução: ${i.resolution}`].filter(Boolean).join(" · "));

  const suites = (rows) => table([["Suíte"], ["Ambiente"], ["Aprovados", 1], ["Falhas", 1], ["Pulados", 1], ["Execução"], ["Commit"]],
    rows.map((r) => [h("span", {}, r.suite, h("br"), h("code", { class: "mute" }, r.command)), ENVIRONMENTS[r.environment], r.passed, r.failed, r.skipped, when(r.at), r.commit || "sem commit"]),
    "Nenhuma execução de testes registrada.");

  function filters(fields, onChange) {
    const chosen = Object.fromEntries(fields.map((f) => [f.key, ""]));
    const selects = fields.map((f) => h("select", { on: { change: (e) => { chosen[f.key] = e.target.value; onChange(chosen); } } },
      h("option", { value: "" }, "Todos"), f.options.map((o) => h("option", { value: o }, f.label ? f.label(o) : o))));
    return h("div", { class: "filters" }, fields.map((f, i) => h("label", {}, f.name, selects[i])),
      h("button", { type: "button", on: { click: () => { selects.forEach((s) => { s.value = ""; }); fields.forEach((f) => { chosen[f.key] = ""; }); onChange(chosen); } } }, "Limpar"));
  }
  const unique = (values) => [...new Set(values.filter(Boolean))].sort();
  const stateName = (code) => (LABELS[code] || [code])[0];

  // -- pages -------------------------------------------------------------------

  function overview() {
    const current = D.pillars.find((p) => p.id === D.currentPillar);
    const s = current.summary;
    const active = D.tasks.filter((t) => t.state === "IN_PROGRESS");
    const waiting = D.tasks.filter((t) => t.state === "WAITING");
    const open = D.issues.filter((i) => i.status === "OPEN");
    const worked = D.tasks.reduce((sum, t) => sum + (t.durationSeconds || 0), 0);
    const metric = (value, unit) => value === null ? "indisponível" : `${value.toLocaleString("pt-BR")}${unit}`;
    return [
      h("h1", {}, `Pilar ${current.id}: ${current.title}`),
      h("p", { class: "lead" }, `${s.verified} de ${s.mandatory} requisitos obrigatórios verificados. ${D.pillars.some((p) => p.status === "ANTICIPATED") ? "Um pilar foi antecipado só para desenvolvimento; a aprovação dele depende deste." : "Os outros pilares ficam travados até a aprovação deste."}`),
      h("div", { class: "totals" },
        total("Implementação do pilar", s.implementationPercent, `Projeto: ${pct(D.overall.implementationPercent)} (média dos 20 pilares)`),
        total("Homologação do pilar", s.homologationPercent, `Projeto: ${pct(D.overall.homologationPercent)} (média dos 20 pilares)`, true)),
      section("Pilares", h("ul", { class: "rows" }, D.pillars.map((p) => h("li", {},
        h("a", { class: `pillar${p.id === current.id ? " current" : ""}${p.status === "LOCKED" ? " locked" : ""}`, href: `#/pilar/${p.id}` },
          h("span", { class: "id num" }, p.id), h("span", { class: "name" }, p.title), state(p.status),
          p.status === "LOCKED" ? h("span", { class: "wait small" }, "Aguarda especificação") : pair(p.summary)))))),
      h("div", { class: "columns" },
        section(`Agentes ativos (${active.length} de ${D.resources.maxAgents})`, list(active.map(taskRow), "Nenhum agente com tarefa aberta.")),
        section("Tarefas em espera", list(waiting.map(taskRow), "Nenhuma tarefa em espera.")),
        section("Bloqueios e bugs abertos", list(open.map(issueRow), "Nenhum bloqueio ou bug registrado.")),
        section("Recursos", h("dl", { class: "facts" },
          h("dt", {}, "Tempo em tarefas concluídas"), h("dd", {}, worked ? duration(worked) : "sem registro"),
          h("dt", {}, "Tokens de entrada"), h("dd", {}, metric(D.resources.tokensIn, "")),
          h("dt", {}, "Tokens de saída"), h("dd", {}, metric(D.resources.tokensOut, "")),
          h("dt", {}, "GitHub Actions"), h("dd", {}, metric(D.resources.actionsMinutes, " min"))))),
    ];
  }

  function criterion(c) {
    const code = c.invalid.length ? "INVALID" : c.state;
    const more = [];
    const add = (name, values) => { if (values.length) more.push(h("div", {}, `${name}: ${values.join(", ")}`)); };
    if (c.needsPhysicalDevice) more.push(h("div", {}, "Exige aparelho físico"));
    if (c.derivedFrom) more.push(h("div", {}, "Calculado automaticamente"));
    add("Implementação", c.implementation);
    add("Testes", c.tests);
    add("Evidências", c.evidence.map((e) => `${e.path} (${e.kind}${e.device ? `, ${e.device}` : ""})`));
    add("Limitações", c.limitations);
    if (c.result) more.push(h("div", {}, `Resultado: ${c.result}`));
    add("Executor", c.implementedBy);
    if (c.verifiedBy) more.push(h("div", {}, `Verificado por ${c.verifiedBy}`));
    if (c.commit) more.push(h("div", {}, `Commit ${c.commit}`));
    if (c.invalid.length) more.push(h("div", { class: "alert" }, c.invalid.join("; ")));
    return h("div", { class: "criterion" }, h("span", { class: "cid" }, c.id), h("div", { class: "title" }, c.title), state(code),
      more.length ? h("div", { class: "more" }, more) : null);
  }

  function components(p) {
    const all = p.components.flatMap((c) => c.criteria);
    const holder = h("div");
    const agentsOf = (c) => [...c.implementedBy, c.verifiedBy];
    const draw = (f) => {
      const filtering = f.state || f.component || f.agent;
      const shown = p.components.map((comp) => [comp, comp.criteria.filter((c) => (!f.state || c.state === f.state)
        && (!f.component || c.component === f.component) && (!f.agent || agentsOf(c).includes(f.agent)))]).filter(([, cs]) => cs.length);
      holder.replaceChildren(list(shown.map(([comp, cs]) => h("details", { open: Boolean(filtering) && shown.length <= 3 },
        h("summary", {}, h("span", { class: "cid" }, comp.id), h("h3", {}, comp.title), componentState(comp.state), pair(comp.summary)),
        h("div", { class: "inside" }, comp.details ? h("p", { class: "mute small" }, [`Responsável: ${comp.details.responsible}`, `Depende de: ${comp.details.dependsOn.join(", ") || "nenhum componente"}`].join(" · ")) : null, comp.ownerCriteria ? h("p", { class: "quote" }, comp.ownerCriteria) : null, cs.map(criterion)))),
      "Nenhum requisito com esses filtros."));
    };
    draw({});
    return [filters([
      { key: "state", name: "Status", options: unique(all.map((c) => c.state)), label: stateName },
      { key: "component", name: "Componente", options: p.components.map((c) => c.id),
        label: (id) => `${id} ${p.components.find((c) => c.id === id).title}` },
      { key: "agent", name: "Agente", options: unique(all.flatMap(agentsOf)) }], draw), holder];
  }

  function pillar(id) {
    const p = D.pillars.find((x) => x.id === id);
    if (!p) return [h("h1", {}, "Pilar não encontrado"), h("p", { class: "lead" }, h("a", { href: "#/" }, "Voltar aos pilares"))];
    const back = h("a", { class: "back", href: "#/" }, "Voltar aos pilares");
    const depends = p.dependencies.length ? p.dependencies.map((d, i) => [i ? ", " : "", h("a", { href: `#/pilar/${d}` }, `Pilar ${d}`)]) : "Nenhuma";
    if (p.status === "LOCKED") return [back, h("h1", {}, `Pilar ${p.id}: ${p.title}`),
      h("p", { class: "lead" }, "Travado. A especificação ainda não foi fornecida, e o trabalho só começa depois da aprovação do pilar anterior."),
      section("Dependência", h("p", {}, depends))];
    const s = p.summary;
    const evidence = new Map();
    p.components.forEach((c) => c.criteria.forEach((k) => k.evidence.forEach((e) => {
      const row = evidence.get(e.path) || { ...e, ids: [] };
      row.ids.push(k.id);
      evidence.set(e.path, row);
    })));
    const groups = new Map();
    p.missing.forEach((m) => { const kind = m.slice(1, m.indexOf("]")); groups.set(kind, [...(groups.get(kind) || []), m.slice(m.indexOf("]") + 2)]); });
    const gate = [...groups].map(([kind, rows]) => item(h("h3", {}, `${kind[0].toUpperCase()}${kind.slice(1)} (${rows.length})`),
      kind === "requisito" ? `${plural(rows.length, "requisito obrigatório", "requisitos obrigatórios")} sem verificação válida` : rows.join("; ")));
    return [back, h("h1", {}, `Pilar ${p.id}: ${p.title}`),
      h("div", { class: "totals" },
        total("Implementação", s.implementationPercent, `${s.implemented} de ${s.mandatory} obrigatórios`),
        total("Homologação", s.homologationPercent, `${s.verified} de ${s.mandatory} obrigatórios`, true)),
      p.status === "ANTICIPATED" ? h("p", { class: "lead" }, "Desenvolvimento antecipado com autorização do proprietário. A homologação do pilar anterior continua pendente e bloqueia a aprovação deste.") : null,
      section("Componentes e requisitos", components(p)),
      p.compatibility.rows ? section("Compatibilidade de hardware", h("p", { class: "mute small" }, p.compatibility.note),
        table(p.compatibility.columns.map((c) => [c]), p.compatibility.rows, "Nenhum registro.")) : null,
      section("O que falta para liberar o próximo pilar", list(gate, "Todas as condições foram cumpridas.")),
      section("Testes, última execução", suites(D.suites.filter((s) => p.components.some((c) => c.criteria.some((r) => r.tests.some((x) => x.split("::")[0] === s.suite)))))),
      section("Evidências", table([["Arquivo"], ["Tipo"], ["Aparelho"], ["Requisitos"]],
        [...evidence.values()].map((e) => [h("code", {}, e.path), e.kind, e.device || "não se aplica", e.ids.join(", ")]), "Nenhuma evidência registrada.")),
      h("div", { class: "columns" },
        section("Auditorias", list(D.audits.filter((a) => a.pillar === p.id).reverse().map((a) => item(h("div", {}, h("span", { class: "cid" }, a.scope, " "), state(a.verdict)),
          a.findings, `${a.auditor} · ${when(a.at)} · ${a.evidence.path}`)), "Nenhuma auditoria registrada.")),
        section("Bloqueios e bugs", list(D.issues.filter((i) => i.pillar === p.id).map(issueRow), "Nenhum bloqueio ou bug registrado.")),
        section("Gestão", h("dl", { class: "facts" },
          h("dt", {}, "Início"), h("dd", {}, when(p.time.startedAt)),
          h("dt", {}, "Tempo somado das tarefas"), h("dd", {}, p.time.workedSeconds ? duration(p.time.workedSeconds) : "sem registro"),
          h("dt", {}, "Agentes ativos"), h("dd", {}, D.tasks.filter((t) => t.pillar === p.id && t.state === "IN_PROGRESS").map((t) => t.agent).join(", ") || "nenhum"),
          h("dt", {}, "Dependências"), h("dd", {}, depends),
          h("dt", {}, "Documentos declarados"), h("dd", {}, p.requiredDocs.length ? p.requiredDocs.join(", ") : "nenhum"),
          h("dt", {}, "Aprovação do proprietário"), h("dd", {}, p.approval ? `“${p.approval.quote}” (${when(p.approval.at)})` : "não registrada"))),
        section("Agentes e skills", h("dl", { class: "facts" },
          h("dt", {}, "Agentes"), h("dd", {}, p.agents.join(", ")), h("dt", {}, "Skills"), h("dd", {}, p.skills.join(", ")))))];
  }

  function tasks() {
    const holder = h("div");
    const order = { IN_PROGRESS: 0, WAITING: 1 };
    const sorted = [...D.tasks].sort((a, b) => (order[a.state] ?? 2) - (order[b.state] ?? 2) || a.priority.localeCompare(b.priority) || b.id.localeCompare(a.id));
    const draw = (f) => holder.replaceChildren(list(sorted.filter((t) => ["state", "component", "agent", "priority"].every((k) => !f[k] || t[k] === f[k])).map(taskRow),
      D.tasks.length ? "Nenhuma tarefa com esses filtros." : "Nenhuma tarefa registrada."));
    draw({});
    return [h("h1", {}, "Tarefas"), h("section", {}, filters([
      { key: "state", name: "Status", options: unique(D.tasks.map((t) => t.state)), label: stateName },
      { key: "component", name: "Componente", options: unique(D.tasks.map((t) => t.component)) },
      { key: "agent", name: "Agente", options: unique(D.tasks.map((t) => t.agent)) },
      { key: "priority", name: "Prioridade", options: unique(D.tasks.map((t) => t.priority)) }], draw), holder)];
  }

  function log() {
    return [h("h1", {}, "Registro"),
      section("Histórico", table([["Evento", 1], ["Quando"], ["Quem"], ["O quê"]],
        D.history.map((e) => [e.seq, when(e.at), e.actor, e.text]), "Nenhum evento.")),
      section("Execuções de testes", suites([...D.runs].reverse())),
      section("Commits recentes", table([["Commit"], ["Quando"], ["Mensagem"]],
        D.commits.map((c) => [h("code", {}, c.hash), when(c.at), c.subject]), "Nenhum commit."))];
  }

  function render(moved) {
    const route = location.hash.replace(/^#\/?/, "").split("/");
    const page = { "": overview, pilar: () => pillar(route[1]), tarefas: tasks, registro: log }[route[0]] || overview;
    main.replaceChildren(...page().flat(Infinity));
    document.querySelectorAll("nav a").forEach((a) => {
      const own = a.getAttribute("href").slice(2);
      if (own === route[0] || (own === "" && route[0] === "pilar")) a.setAttribute("aria-current", "page");
      else a.removeAttribute("aria-current");
    });
    document.title = `${main.querySelector("h1").textContent} | POCO CORE`;
    if (moved) { window.scrollTo(0, 0); main.focus({ preventScroll: true }); }
  }

  if (!D) {
    main.replaceChildren(h("h1", {}, "Sem dados"), h("p", { class: "lead" }, "Rode python3 -m orchestration dashboard-build e recarregue a página."));
    return;
  }
  document.getElementById("rodape").textContent = `Evento ${D.seq} do registro, ${when(D.updatedAt)}. Os números vêm de registry/ e mudam quando um comando de orquestração grava.`;
  window.addEventListener("hashchange", () => { if (location.hash !== "#conteudo") render(true); else main.focus(); });
  render(false);
})();
