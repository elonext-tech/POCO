package tech.elonext.ai.sdk;

/** Streaming events of one request. oneway: the service never blocks on a slow client. */
oneway interface IElonextCallback {
    void onStage(String requestId, String stage);
    void onPiece(String requestId, String text);
    /** responseJson: {"route","text","intent","confidence","sources","model","latencyMs","action"?,"understood"?}; "understood" is how a follow-up was read ("e amanhã?" → the full request), present only when it differs from the text sent. */
    void onResult(String requestId, String responseJson);
    /** code: not_approved | rate_limited | invalid | busy | timeout | cancelled | unavailable | internal */
    void onError(String requestId, String code, String message);

    // ---- Revision 3 (0.6.0): appended. A revision-1/2 client never receives it (the service checks hello()). ----
    /** Real progress of a request: the stage name and a fraction 0..1, or -1 when it cannot be measured. */
    void onProgress(String requestId, String stage, float fraction);
}
