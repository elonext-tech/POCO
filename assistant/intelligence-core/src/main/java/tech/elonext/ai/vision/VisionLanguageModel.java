package tech.elonext.ai.vision;

import tech.elonext.ai.engine.LlmEngine;

/** A language model that also reads one image per request (llama.cpp + vision projector in elxengine). */
public interface VisionLanguageModel {
    /** Where the image goes in the prompt (mtmd's default media marker). */
    String MEDIA_MARKER = "<__media__>";

    String modelId();

    LlmEngine.Stats describe(String prompt, RgbImage image, int maxTokens, LlmEngine.TokenSink sink) throws Exception;
}
