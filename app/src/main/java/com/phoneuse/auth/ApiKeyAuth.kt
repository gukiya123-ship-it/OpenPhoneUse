package com.phoneuse.auth

import com.phoneuse.i18n.tr
import com.phoneuse.model.ModelAuth

class ApiKeyAuth(key: String) : ModelAuth {
    override val baseUrl = "https://api.openai.com/v1/"
    override val unauthorizedMessage = tr("Check your API key", "API 키를 확인해 주세요")
    // Cleaned here too (v0.0.56, see com.phoneuse.app.KeyText): a line break in a header is refused by the server.
    private val key: String = com.phoneuse.app.KeyText.key(key)
    override suspend fun headers() = mapOf("Authorization" to "Bearer $key")
    override suspend fun onUnauthorized() = false
}
