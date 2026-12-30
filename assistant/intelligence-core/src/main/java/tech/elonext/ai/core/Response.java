package tech.elonext.ai.core;

import java.util.*;

/** The answer plus everything needed to audit it: route, intent and confidence, sources, tool outcomes and timings. */
public final class Response {
    public enum Route { RULE, TOOL, MEMORY, KNOWLEDGE, PLAN, GENERATIVE, DELEGATE, CLARIFY, REFUSE, ERROR }

    public final String requestId, text, intent, model;
    public final Route route;
    public final double confidence;
    public final List<String> sources;
    public final List<String> tools;
    public final Map<String, Object> action;   // DELEGATE: structured device action for an authorized client
    public final long latencyMs;
    public final String engineStats;
    /** The request as the conversation made it complete ("e amanhã?" → "que dia é amanhã?"), or null when it was taken as said. */
    public final String understood;
    /** The question this answer leaves open for a yes or a no, or null. */
    public final Asked asked;

    public Response(String requestId, Route route, String text, String intent, double confidence, List<String> sources, List<String> tools,
                    Map<String, Object> action, String model, long latencyMs, String engineStats) {
        this(requestId, route, text, intent, confidence, sources, tools, action, model, latencyMs, engineStats, null, null);
    }

    private Response(String requestId, Route route, String text, String intent, double confidence, List<String> sources, List<String> tools,
                     Map<String, Object> action, String model, long latencyMs, String engineStats, String understood, Asked asked) {
        this.requestId = requestId; this.route = route; this.text = text; this.intent = intent; this.confidence = confidence;
        this.sources = sources == null ? Collections.<String>emptyList() : Collections.unmodifiableList(sources);
        this.tools = tools == null ? Collections.<String>emptyList() : Collections.unmodifiableList(tools);
        this.action = action; this.model = model; this.latencyMs = latencyMs; this.engineStats = engineStats; this.understood = understood; this.asked = asked;
    }

    public Response withUnderstood(String u) {
        return new Response(requestId, route, text, intent, confidence, sources, tools, action, model, latencyMs, engineStats, u, asked);
    }

    public Response withText(String t) {
        return new Response(requestId, route, t, intent, confidence, sources, tools, action, model, latencyMs, engineStats, understood, asked);
    }

    static final String TOUCH = "touch";
    /** Nothing was done: this yes came from a voice nobody checked, and {@link #asked} still waits, for a touch. */
    public boolean needsTouch() { return TOUCH.equals(intent) && asked != null; }

    Response withAsked(Asked q) {
        return q == asked ? this : new Response(requestId, route, text, intent, confidence, sources, tools, action, model, latencyMs, engineStats, understood, q);
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("requestId", requestId); m.put("route", route.name()); m.put("text", text); m.put("intent", intent);
        m.put("confidence", confidence); m.put("sources", sources); m.put("tools", tools); m.put("action", action);
        m.put("model", model); m.put("latencyMs", latencyMs); m.put("engine", engineStats);
        if (understood != null) m.put("understood", understood);
        return m;
    }

    @Override public String toString() { return route + (intent == null ? "" : "/" + intent) + ": " + text; }
}
