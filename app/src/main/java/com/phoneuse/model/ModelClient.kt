package com.phoneuse.model

interface ModelClient {
    /** [onTextDelta] may be invoked on a background (IO) thread. */
    suspend fun next(
        instructions: String,
        input: List<InputItem>,
        tools: List<ToolSpec>,
        onTextDelta: (String) -> Unit = {},
    ): ModelTurn

    /**
     * Like [next], also reporting each hosted web search as it runs, once per search. [onSearch] may be invoked
     * on a background thread. Clients without hosted tools never call it.
     */
    suspend fun next(
        instructions: String,
        input: List<InputItem>,
        tools: List<ToolSpec>,
        onTextDelta: (String) -> Unit,
        onSearch: (WebSearchCall) -> Unit,
    ): ModelTurn = next(instructions, input, tools, onTextDelta)

    /**
     * This client with a different reasoning effort and/or output ceiling for its calls; null keeps the client's
     * own option. The agent loop asks for a cheap effort on an ordinary step and a tight ceiling while it acts on
     * the phone (see `StepEffort`), and for the full ones where the run needs to think. Clients that take neither
     * return this, so the loop works the same everywhere.
     */
    fun tuned(effort: String?, maxOutputTokens: Int?): ModelClient = this
}
