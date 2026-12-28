package tech.elonext.ai.language;

import java.util.Set;

/** An incrementally trained intent classifier over normalized text (Naive Bayes alone, or the §10 ensemble). */
public interface IntentModel {
    void learn(String intent, String normalized);
    /** Removes one previously learned example (rollback). */
    void unlearn(String intent, String normalized);
    IntentClassifier.Prediction predict(String normalized);
    Set<String> intents();
}
