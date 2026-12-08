package com.shifa.ai.application

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * What the AI streams call when an answer is complete. Storing the chat must never fail the answer the user already
 * has on screen, so a failure is logged (without any chat text) and the turn is simply not stored.
 */
@Component
class AiChatRecorder(
    private val chats: AiChatService,
) {
    private val log = LoggerFactory.getLogger(AiChatRecorder::class.java)

    fun record(owner: AiChatOwner, turn: AiChatTurn): AiChatSaved? =
        runCatching { chats.record(owner, turn) }
            .onFailure { log.warn("AI chat turn not stored: userId={}, audience={}, {}", owner.userId, owner.audience, it.javaClass.simpleName) }
            .getOrNull()
}
