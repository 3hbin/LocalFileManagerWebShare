package com.localfm.app

/**
 * Danh sách mô hình gợi ý, theo đúng danh sách người dùng cung cấp (mới -> cũ).
 * Khi đã nhập API key và tải được danh sách thật từ nhà cung cấp thì app dùng danh sách đó.
 */
object AiModels {
    data class Group(val title: String, val ids: List<String>)

    private val builtin: Map<String, List<Group>> = mapOf(
        "openai" to listOf(
            Group("Flagship & Chat", listOf(
                "gpt-6.3-astra", "gpt-6.2-sol", "gpt-6.1-terra", "gpt-6-luna", "gpt-5.6-cyber",
                "gpt-5.5", "gpt-5.4", "gpt-5.4-mini", "gpt-5.4-nano", "gpt-5.4-pro",
                "gpt-5.2", "gpt-5.2-pro", "gpt-5.1", "gpt-4.1", "gpt-4.1-mini", "gpt-4.1-nano",
                "gpt-4o", "gpt-4o-mini"
            )),
            Group("Lập trình (Codex)", listOf(
                "gpt-5.3-codex", "gpt-5.2-codex", "gpt-5.1-codex", "gpt-5.1-codex-max", "gpt-5.1-codex-mini"
            )),
            Group("Nghiên cứu & mã nguồn mở", listOf(
                "gpt-rosalind-research", "gpt-oss-120b", "gpt-oss-20b"
            ))
        ),
        "gemini" to listOf(
            Group("Gemini 4 (mới nhất)", listOf("gemini-4-carbon", "gemini-4-neon", "gemini-4-hydrogen")),
            Group("Gemini 3 (còn hỗ trợ)", listOf(
                "gemini-3.8-flash", "gemini-3.6-flash", "gemini-3.5-flash-lite",
                "gemini-3.1-pro-preview", "gemini-3.1-flash-lite-preview", "gemini-3-flash-preview"
            )),
            Group("Nghiên cứu sâu", listOf("deep-research-preview-04-2026", "deep-research-pro-preview-12-2025")),
            Group("Gemma (mã nguồn mở)", listOf(
                "gemma-4-31b-it", "gemma-4-26b-a4b-it", "gemma-3-27b-it", "gemma-3-12b-it", "gemma-3-4b-it"
            ))
        ),
        "anthropic" to listOf(
            Group("Suy luận chuyên sâu", listOf("claude-mythos-5-2", "claude-mythos-5-1")),
            Group("Claude 5.5 – 5.6 (mới nhất)", listOf(
                "claude-opus-5-6", "claude-sonnet-5-6", "claude-haiku-5-5", "claude-opus-5-5", "claude-sonnet-5-5"
            )),
            Group("Claude 5.0 – 5.2", listOf("claude-fable-5-2", "claude-opus-5", "claude-sonnet-5")),
            Group("Claude 4 (cũ nhất còn hoạt động)", listOf(
                "claude-opus-4-8", "claude-opus-4-7", "claude-sonnet-4-6", "claude-opus-4-6", "claude-haiku-4-5"
            ))
        ),
        "grok" to listOf(
            Group("Grok 4.3 – 4.7 (mới nhất)", listOf("grok-4.7", "grok-4.6", "grok-4.5", "grok-4.3")),
            Group("Grok 4.20 & 4.1", listOf(
                "grok-4.20-0309-reasoning", "grok-4.20-0309-non-reasoning", "grok-4.20-multi-agent-0309",
                "grok-4-1-fast-reasoning", "grok-4-1-fast-non-reasoning"
            )),
            Group("Grok 4 & lập trình", listOf(
                "grok-4-fast-reasoning", "grok-4-fast-non-reasoning", "grok-4-0709", "grok-build-0.1", "grok-code-fast-1"
            ))
        ),
        "deepseek" to listOf(
            Group("Chuẩn (tự cập nhật)", listOf("deepseek-reasoner", "deepseek-chat"))
        )
    )

    fun groups(providerId: String): List<Group> = builtin[providerId].orEmpty()
}
