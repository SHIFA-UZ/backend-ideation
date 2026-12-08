package com.shifa.ai.infrastructure

import com.shifa.ai.domain.AiChatAudience
import com.shifa.ai.domain.AiChatConversation
import com.shifa.ai.domain.AiChatMessage
import com.shifa.ai.domain.AiTrainingConsent
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

/** Every query names the owner (account and app side); there is no unscoped read. */
interface AiChatConversationRepository : JpaRepository<AiChatConversation, Long> {
    fun findFirstByUserIdAndAudienceAndClientId(userId: Long, audience: AiChatAudience, clientId: String): AiChatConversation?

    fun findByUserIdAndAudienceOrderByUpdatedAtDescIdDesc(userId: Long, audience: AiChatAudience): List<AiChatConversation>

    /** The messages go with their chats (the foreign key cascades). */
    @Modifying
    @Query("DELETE FROM AiChatConversation c WHERE c.userId = :userId AND c.audience = :audience")
    fun deleteAllOf(@Param("userId") userId: Long, @Param("audience") audience: AiChatAudience): Int
}

interface AiChatMessageRepository : JpaRepository<AiChatMessage, Long> {
    fun findByConversationIdOrderByIdAsc(conversationId: Long): List<AiChatMessage>
}

interface AiTrainingConsentRepository : JpaRepository<AiTrainingConsent, Long> {
    fun findFirstByUserIdAndAudienceOrderByIdDesc(userId: Long, audience: AiChatAudience): AiTrainingConsent?
}
