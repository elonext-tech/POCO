package tech.elonext.ai.core;

import tech.elonext.ai.engine.LlmEngine;
import tech.elonext.ai.governor.ResourceGovernor;
import tech.elonext.neural.core.Router;
import java.util.List;

/** Supplies loaded models on demand. The Android implementation loads/unloads under the Resource Governor. */
public interface LlmProvider {
    /** Installed generative models, as Router candidates (ram estimate and quality rank). */
    List<Router.Model> installed();

    /** Returns a loaded engine for this model, loading it (and unloading others) if needed. */
    LlmEngine acquire(String modelId, ResourceGovernor.Budget budget) throws Exception;

    /** Id of the model currently loaded, or null; the router keeps it when it is good enough (no reload). */
    default String loadedModelId() { return null; }

    /** Frees the other models that are idle (embeddings, voice) so a language model can fit. True when something was freed. */
    default boolean reclaim() { return false; }

    /**
     * Memory that {@link #acquire} may still take back by itself for a language model, from models it can release at once
     * (the recognizer, which nobody uses while the assistant thinks). Counted by the choice of the model, so a loaded
     * recognizer does not make the assistant settle for a smaller one.
     */
    default int reclaimableMb() { return 0; }

    /** Prompt template of the model ("chatml" or "gemma"). */
    String template(String modelId);
}
