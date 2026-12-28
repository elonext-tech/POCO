package tech.elonext.ai.agent;

import java.util.*;

/**
 * Task decomposition for compound requests ("calcule 2+2 e depois me lembre de pagar a conta"):
 * splits on sequencing connectives into ordered steps. A step list is accepted only when every step
 * is a recognized non-chat action (checked by the caller), so ordinary sentences with "e" are not split.
 * Limits: at most 5 steps; no loops; each step runs once.
 */
public final class Planner {
    public static final int MAX_STEPS = 5;

    public static List<String> split(String normalized) {
        String[] parts = normalized.split("\\s*(?:,\\s*)?\\b(?:e depois|depois disso|e em seguida|em seguida|e entao|e tambem|depois)\\b(?! de amanha)\\s*|\\s*;\\s*|\\s+e\\s+(?=(?:me |abr|calcul|convert|lembr|anot|guard|traduz|acend|aument|baix|lig|toc|paus|desl|cri|pesquis|procur))");
        List<String> out = new ArrayList<>();
        for (String p : parts) if (!p.trim().isEmpty()) out.add(p.trim());
        return out.size() > MAX_STEPS ? out.subList(0, MAX_STEPS) : out;
    }
}
