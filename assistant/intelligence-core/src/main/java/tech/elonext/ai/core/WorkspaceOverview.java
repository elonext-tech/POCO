package tech.elonext.ai.core;

import tech.elonext.ai.agent.Procedures;
import tech.elonext.ai.agent.Reminders;
import tech.elonext.ai.memory.KnowledgeGraph;
import tech.elonext.ai.memory.Memory;
import java.util.*;

/**
 * What the owner is working on, in one read (objective 8, T31): projects remembered in conversation, pending tasks
 * and reminders, the relationships in the knowledge graph and the procedures taught. Only reads what is already stored;
 * the Memórias screen shows it and each item keeps its own way to be changed or forgotten.
 */
public final class WorkspaceOverview {
    public final List<String> projects;
    public final List<Reminders.Item> tasks;
    public final List<KnowledgeGraph.Edge> relations;
    public final List<Procedures.Procedure> procedures;

    private WorkspaceOverview(List<String> projects, List<Reminders.Item> tasks, List<KnowledgeGraph.Edge> relations, List<Procedures.Procedure> procedures) {
        this.projects = Collections.unmodifiableList(projects);
        this.tasks = Collections.unmodifiableList(tasks);
        this.relations = Collections.unmodifiableList(relations);
        this.procedures = Collections.unmodifiableList(procedures);
    }

    public static WorkspaceOverview of(Intelligence ai, int limit) {
        List<String> projects = new ArrayList<>();
        for (Memory m : ai.memory.withAttributePrefix("usuário", "projeto")) if (projects.size() < limit) projects.add(m.value);
        List<Reminders.Item> tasks = ai.reminders.pending();
        if (tasks.size() > limit) tasks = new ArrayList<>(tasks.subList(0, limit));
        return new WorkspaceOverview(projects, tasks, ai.graph.allCurrent(limit), ai.procedures.list());
    }

    public boolean isEmpty() { return projects.isEmpty() && tasks.isEmpty() && relations.isEmpty() && procedures.isEmpty(); }
}
