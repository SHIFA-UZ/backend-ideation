package com.shifa.chat.application

import com.shifa.auth.domain.Role
import com.shifa.chat.api.ConversationDto
import com.shifa.chat.api.ConversationWithMessagesDto
import com.shifa.chat.api.MessageContentDto
import com.shifa.chat.api.MessageDto
import com.shifa.chat.api.SendMessageRequest
import com.shifa.chat.api.UserSearchResultDto
import com.shifa.chat.domain.Conversation
import com.shifa.chat.domain.Message
import com.shifa.doctors.domain.DoctorProfile
import com.shifa.chat.infrastructure.ConversationRepository
import com.shifa.chat.infrastructure.MessageRepository
import com.shifa.notifications.domain.Notification
import com.shifa.patients.application.PatientProfileMapper
import java.time.OffsetDateTime
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.data.domain.PageRequest
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager


/** A doctor's name as the rest of the backend shows it: first name first. */
private fun DoctorProfile.displayName() = "$firstName $lastName".trim()

@Service
class MessageService(
    private val conversationRepo: ConversationRepository,
    private val messageRepo: MessageRepository,
    private val notificationService: com.shifa.notifications.application.NotificationService,
    private val userRepo: com.shifa.auth.application.Users,
    private val doctorProfileRepo: com.shifa.doctors.application.DoctorProfiles,
    private val patientProfileRepo: com.shifa.patients.application.PatientProfiles,
    private val fileUrlSigner: com.shifa.shared.security.FileUrlSigner,
    private val patientProfileMapper: PatientProfileMapper,
    private val publicUrls: com.shifa.shared.PublicUrls,
    ) {
    private val log = LoggerFactory.getLogger(MessageService::class.java)

    companion object {
        /** Max rows per side (doctors, patients) returned by the chat contact search. */
        const val SEARCH_RESULT_LIMIT = 50
        val ATTACHMENT_PREFIX = setOf(com.shifa.shared.security.FileUrlSigner.CHAT_ATTACHMENTS)
    }
    
        /** [since]: only the conversations whose last message is after it (null: all). */
        @Transactional(readOnly = true)
        fun listConversations(doctorUserId: Long, since: java.time.Instant? = null): List<ConversationDto> {
            val conversations = conversationRepo.findByDoctorUserIdOrderByLastMessageDesc(doctorUserId)
                .filter { since == null || it.lastMessageAt?.toInstant()?.isAfter(since) == true }
            // Three queries for the whole list instead of three per conversation (roadmap P5).
            val conversationIds = conversations.mapNotNull { it.id }
            val lastMessages = lastMessagesByConversation(conversationIds)
            val unreadCounts = unreadCountsByConversation(messageRepo.countUnreadPerConversationForUser(conversationIds, doctorUserId))
            val profiles = doctorProfilesByUserId(
                conversations.filter { it.doctorParticipant != null }.map { otherDoctorUserId(it, doctorUserId) },
            )
            return conversations.map { conv ->
            val participantName = getParticipantName(conv, doctorUserId, profiles)
            val participantPhotoUrl = getParticipantPhotoUrl(conv, doctorUserId, profiles)
            val isDoctor = conv.doctorParticipant != null
            val participantId = if (isDoctor) {
                // If current doctor is the owner, participant is doctorParticipant
                // If current doctor is the participant, participant is doctorUser
                if (conv.doctorUser!!.id == doctorUserId) {
                    conv.doctorParticipant!!.id
                } else {
                    conv.doctorUser!!.id
                }
            } else {
                conv.patientParticipant!!.id!!
            }

            val lastMessage = lastMessages[conv.id]
            val unreadCount = unreadCounts[conv.id] ?: 0

            ConversationDto(
                id = conv.id!!,
                participantName = participantName,
                participantPhotoUrl = participantPhotoUrl,
                isDoctorParticipant = isDoctor,
                participantId = participantId,
                lastMessage = lastMessage?.let { lastMessagePreview(it) },
                lastMessageAt = conv.lastMessageAt,
                unreadCount = unreadCount
            )
        }
        }
    
        /** Start or get a conversation with a recipient without sending any message. */
        @Transactional
        fun startOrGetConversation(
            doctorUserId: Long,
            recipientDoctorId: Long?,
            recipientPatientId: Long?
        ): ConversationDto {
            val conversation = when {
                recipientDoctorId != null -> findOrCreateConversation(doctorUserId, recipientDoctorId, null)
                recipientPatientId != null -> findOrCreateConversation(doctorUserId, null, recipientPatientId)
                else -> throw IllegalArgumentException("Must provide recipientDoctorId or recipientPatientId")
            }
            val participantName = getParticipantName(conversation, doctorUserId)
            val participantPhotoUrl = getParticipantPhotoUrl(conversation, doctorUserId)
            val isDoctor = conversation.doctorParticipant != null
            val participantId = if (isDoctor) {
                if (conversation.doctorUser!!.id == doctorUserId) {
                    conversation.doctorParticipant!!.id
                } else {
                    conversation.doctorUser!!.id
                }
            } else {
                conversation.patientParticipant!!.id!!
            }
            return ConversationDto(
                id = conversation.id!!,
                participantName = participantName,
                participantPhotoUrl = participantPhotoUrl,
                isDoctorParticipant = isDoctor,
                participantId = participantId,
                lastMessage = null,
                lastMessageAt = conversation.lastMessageAt,
                unreadCount = 0
            )
        }

        /** [after]: only the messages with a larger id, oldest first, at most [limit] (see [MessageCursor]). */
        @Transactional(readOnly = true)
        fun getConversationWithMessages(
            conversationId: Long,
            doctorUserId: Long,
            after: Long? = null,
            limit: Int? = null,
        ): ConversationWithMessagesDto {
            val conversation = conversationRepo.findById(conversationId)
                .orElseThrow { IllegalArgumentException("Conversation not found: $conversationId") }

        // Allow access if doctor is either the owner or the participant
        val hasAccess = conversation.doctorUser!!.id == doctorUserId ||
                (conversation.doctorParticipant != null && conversation.doctorParticipant!!.id == doctorUserId)
        
        if (!hasAccess) {
            throw IllegalArgumentException("Access denied")
        }

        val messages = loadMessages(conversationId, after, limit) {
            messageRepo.countUnreadPerConversationForUser(listOf(conversationId), doctorUserId)
        }
        val participantName = getParticipantName(conversation, doctorUserId)
        val participantPhotoUrl = getParticipantPhotoUrl(conversation, doctorUserId)
        val isDoctor = conversation.doctorParticipant != null
        val participantId = if (isDoctor) {
            // If current doctor is the owner, participant is doctorParticipant
            // If current doctor is the participant, participant is doctorUser
            if (conversation.doctorUser!!.id == doctorUserId) {
                conversation.doctorParticipant!!.id
            } else {
                conversation.doctorUser!!.id
            }
        } else {
            conversation.patientParticipant!!.id!!
        }

        val unreadCount = messages.unread ?: messages.page.count { !it.isRead && it.senderUser!!.id != doctorUserId }

        val conversationDto = ConversationDto(
            id = conversation.id!!,
            participantName = participantName,
            participantPhotoUrl = participantPhotoUrl,
            isDoctorParticipant = isDoctor,
            participantId = participantId,
            lastMessage = messages.last?.let { lastMessagePreview(it) },
            lastMessageAt = conversation.lastMessageAt,
            unreadCount = unreadCount
        )

        val doctorUserIdInConv = conversation.doctorUser?.id
        val otherDoctorUserIdInConv = conversation.doctorParticipant?.id
        val patientUserIdInConv = try { conversation.patientParticipant?.user?.id } catch (_: Exception) { null }
        val messageDtos = messages.page.map { msg ->
            messageToDto(msg, doctorUserId, doctorUserIdInConv, otherDoctorUserIdInConv, patientUserIdInConv)
        }

        return ConversationWithMessagesDto(conversation = conversationDto, messages = messageDtos)
    }

    @Transactional
    fun sendMessage(doctorUserId: Long, request: SendMessageRequest): MessageDto {
        val senderUser = userRepo.findById(doctorUserId)
            .orElseThrow { IllegalArgumentException("User not found: $doctorUserId") }

        // Find or create conversation
        val conversation = when {
            request.conversationId != null -> {
                conversationRepo.findById(request.conversationId!!)
                    .orElseThrow { IllegalArgumentException("Conversation not found") }
            }
            request.recipientDoctorId != null -> {
                findOrCreateConversation(doctorUserId, request.recipientDoctorId!!, null)
            }
            request.recipientPatientId != null -> {
                findOrCreateConversation(doctorUserId, null, request.recipientPatientId!!)
            }
            else -> throw IllegalArgumentException("Must provide conversationId or recipient")
        }

        // Allow access if doctor is either the owner or the participant
        val hasAccess = conversation.doctorUser!!.id == doctorUserId ||
                (conversation.doctorParticipant != null && conversation.doctorParticipant!!.id == doctorUserId)
        
        if (!hasAccess) {
            throw IllegalArgumentException("Access denied")
        }

        // Determine recipient based on who the sender is
        // If sender is the owner, recipient is the participant
        // If sender is the participant, recipient is the owner
        val recipientDoctor = when {
            conversation.doctorUser!!.id == doctorUserId -> {
                // Sender is the owner, recipient is the participant (if doctor-to-doctor)
                conversation.doctorParticipant
            }
            conversation.doctorParticipant != null && conversation.doctorParticipant!!.id == doctorUserId -> {
                // Sender is the participant, recipient is the owner
                conversation.doctorUser
            }
            else -> null
        }
        
        val recipientPatient = if (conversation.patientParticipant != null) {
            conversation.patientParticipant
        } else {
            null
        }

        // Determine message type
        val messageType = when {
            request.type != null -> Message.MessageType.valueOf(request.type.uppercase())
            request.attachmentUrl != null -> {
                when {
                    request.attachmentName?.lowercase()?.endsWith(".pdf") == true -> Message.MessageType.DOCUMENT
                    request.attachmentName?.lowercase()?.let { it.endsWith(".doc") || it.endsWith(".docx") } == true -> Message.MessageType.DOCUMENT
                    request.attachmentName?.lowercase()?.let { 
                        it.endsWith(".jpg") || it.endsWith(".jpeg") || it.endsWith(".png") || it.endsWith(".gif")
                    } == true -> Message.MessageType.IMAGE
                    request.attachmentName?.lowercase()?.let {
                        it.endsWith(".mp3") || it.endsWith(".wav") || it.endsWith(".m4a") || it.endsWith(".ogg")
                    } == true -> Message.MessageType.VOICE
                    else -> Message.MessageType.DOCUMENT
                }
            }
            else -> Message.MessageType.TEXT
        }

        // Create message
        val message = Message(
            conversation = conversation,
            senderUser = senderUser,
            recipientDoctor = recipientDoctor,
            recipientPatient = recipientPatient,
            text = request.text,
            messageType = messageType,
            attachmentUrl = ownFileUrl(request.attachmentUrl), // never store a signed URL
            attachmentName = request.attachmentName,
            thumbnailUrl = ownFileUrl(request.thumbnailUrl),
            fileSize = request.fileSize,
            duration = request.duration,
            status = Message.MessageStatus.SENT,
            isRead = false,
            createdAt = OffsetDateTime.now()
        )

        val saved = messageRepo.save(message)

        // Update conversation's last message time
        conversation.lastMessageAt = OffsetDateTime.now()
        conversationRepo.save(conversation)

        // Push notification to patient when doctor sends a chat message.
        // Includes chatId for deep-linking to chat screen in patient app.
        if (recipientPatient != null && senderUser.role == Role.DOCTOR) {
            sendPatientChatMessageNotification(
                senderDoctorUserId = senderUser.id,
                recipientPatient = recipientPatient,
                conversationId = conversation.id,
                message = saved
            )
        }

        val doctorUserIdInConv = conversation.doctorUser?.id
        val otherDoctorUserIdInConv = conversation.doctorParticipant?.id
        val patientUserIdInConv = try { conversation.patientParticipant?.user?.id } catch (_: Exception) { null }
        return messageToDto(saved, doctorUserId, doctorUserIdInConv, otherDoctorUserIdInConv, patientUserIdInConv)
    }

    @Transactional
    fun markAsRead(conversationId: Long, doctorUserId: Long) {
        val conversation = conversationRepo.findById(conversationId)
            .orElseThrow { IllegalArgumentException("Conversation not found") }

        // Allow access if doctor is either the owner or the participant
        val hasAccess = conversation.doctorUser!!.id == doctorUserId ||
                (conversation.doctorParticipant != null && conversation.doctorParticipant!!.id == doctorUserId)
        
        if (!hasAccess) {
            throw IllegalArgumentException("Access denied")
        }

        messageRepo.markReadForUser(conversationId, doctorUserId)
        doctorProfileRepo.findByUserId(doctorUserId).orElse(null)?.id
            ?.let { notificationService.markChatReadForDoctor(it, conversationId) }
    }

    /**
     * What gets stored for an attachment: the path of a file this backend serves, on this backend's own host.
     * Any other URL from the client is refused, because the recipient's app fetches and opens it as it is.
     */
    private fun ownFileUrl(url: String?): String? {
        val canonical = fileUrlSigner.canonical(url)
        if (canonical.isNullOrBlank()) return null
        val path = runCatching { java.net.URI(canonical).rawPath }.getOrNull().orEmpty()
        require(fileUrlSigner.isProtected(path)) { "Attachment must be a file uploaded to Shifa" }
        return publicUrls.absolute(path)
    }

    @Transactional(readOnly = true)
    fun searchUsers(doctorUserId: Long, query: String): List<UserSearchResultDto> {
        val results = mutableListOf<UserSearchResultDto>()

        // Search doctors - use database query instead of loading all
        // Bounded: a contact search is a short list, never the whole directory.
        val limit = org.springframework.data.domain.PageRequest.of(0, SEARCH_RESULT_LIMIT, org.springframework.data.domain.Sort.by("id"))
        val doctorUsers = userRepo.searchByRoleAndQuery(doctorUserId, Role.DOCTOR, query, limit)
        
        doctorUsers.forEach { user ->
            val profile = doctorProfileRepo.findByUserId(user.id).orElse(null)
            if (profile != null) {
                val name = profile.displayName()
                results.add(
                    UserSearchResultDto(
                        id = user.id,
                        name = name,
                        photoUrl = profile.avatarUrl,
                        isDoctor = true,
                        // A contact picker needs a name and a photo; sign-in e-mail and phone stay private.
                        email = null,
                        phone = null
                    )
                )
            }
        }

        // Search patients - use database query instead of loading all
        val patients = patientProfileRepo.searchByQuery(query, limit)

        patients.forEach { patient ->
            results.add(
                UserSearchResultDto(
                    id = patient.id!!,
                    name = patient.fullName,
                    photoUrl = patient.photoUrl,
                    isDoctor = false,
                    email = null,
                    phone = null
                )
            )
        }

        // Doctor ids are user ids and patient ids are profile ids: the same number can be one of each.
        return results.distinctBy { it.isDoctor to it.id }
    }

    @Transactional(readOnly = true)
    fun getUnreadCount(doctorUserId: Long): Long {
        return messageRepo.countUnreadMessagesForDoctor(doctorUserId)
    }

    // -------------------- Patient-facing methods --------------------

    @Transactional(readOnly = true)
    fun listConversationsForPatient(patientProfileId: Long, patientUserId: Long): List<ConversationDto> {
        val conversations = conversationRepo.findByPatientParticipantIdOrderByLastMessageDesc(patientProfileId)
        // Three queries for the whole list instead of three per conversation (roadmap P5).
        val conversationIds = conversations.mapNotNull { it.id }
        val lastMessages = lastMessagesByConversation(conversationIds)
        val unreadCounts = unreadCountsByConversation(messageRepo.countUnreadPerConversationForPatient(conversationIds, patientProfileId))
        val profiles = doctorProfilesByUserId(conversations.map { it.doctorUser!!.id })
        return conversations.map { conv ->
            val doctorUserId = conv.doctorUser!!.id
            val participantName = getDoctorNameForPatient(conv, profiles)
            val participantPhotoUrl = getDoctorPhotoForPatient(conv, profiles)

            val lastMessage = lastMessages[conv.id]
            val unreadCount = unreadCounts[conv.id] ?: 0

            ConversationDto(
                id = conv.id!!,
                participantName = participantName,
                participantPhotoUrl = participantPhotoUrl,
                isDoctorParticipant = true,
                participantId = doctorUserId,
                lastMessage = lastMessage?.let { lastMessagePreview(it) },
                lastMessageAt = conv.lastMessageAt,
                unreadCount = unreadCount
            )
        }
    }

    /** [after] and [limit] as in [getConversationWithMessages]. */
    @Transactional(readOnly = true)
    fun getConversationWithMessagesForPatient(
        conversationId: Long,
        patientProfileId: Long,
        patientUserId: Long,
        after: Long? = null,
        limit: Int? = null,
    ): ConversationWithMessagesDto {
        val conversation = conversationRepo.findById(conversationId)
            .orElseThrow { IllegalArgumentException("Conversation not found: $conversationId") }

        if (conversation.patientParticipant?.id != patientProfileId) {
            throw IllegalArgumentException("Access denied")
        }

        val messages = loadMessages(conversationId, after, limit) {
            messageRepo.countUnreadPerConversationForPatient(listOf(conversationId), patientProfileId)
        }
        val participantName = getDoctorNameForPatient(conversation)
        val participantPhotoUrl = getDoctorPhotoForPatient(conversation)

        val unreadCount = messages.unread ?: messages.page.count { !it.isRead && it.recipientPatient?.id == patientProfileId }

        val conversationDto = ConversationDto(
            id = conversation.id!!,
            participantName = participantName,
            participantPhotoUrl = participantPhotoUrl,
            isDoctorParticipant = true,
            participantId = conversation.doctorUser!!.id,
            lastMessage = messages.last?.let { lastMessagePreview(it) },
            lastMessageAt = conversation.lastMessageAt,
            unreadCount = unreadCount
        )

        val doctorUserIdInConv = conversation.doctorUser?.id
        val otherDoctorUserIdInConv = conversation.doctorParticipant?.id
        val patientUserIdInConv = try { conversation.patientParticipant?.user?.id } catch (_: Exception) { null }
        val messageDtos = messages.page.map { msg ->
            messageToDto(msg, patientUserId, doctorUserIdInConv, otherDoctorUserIdInConv, patientUserIdInConv)
        }

        return ConversationWithMessagesDto(conversation = conversationDto, messages = messageDtos)
    }

    @Transactional
    fun sendMessageAsPatient(
        patientUserId: Long,
        patientProfileId: Long,
        request: SendMessageRequest
    ): MessageDto {
        val senderUser = userRepo.findById(patientUserId)
            .orElseThrow { IllegalArgumentException("User not found: $patientUserId") }

        val conversation = when {
            request.conversationId != null -> {
                conversationRepo.findById(request.conversationId!!)
                    .orElseThrow { IllegalArgumentException("Conversation not found") }
            }
            request.recipientDoctorId != null -> {
                findOrCreateConversationForPatient(request.recipientDoctorId!!, patientProfileId)
            }
            else -> throw IllegalArgumentException("Must provide conversationId or recipientDoctorId")
        }

        if (conversation.patientParticipant?.id != patientProfileId) {
            throw IllegalArgumentException("Access denied")
        }

        val recipientDoctor = conversation.doctorUser

        // Determine message type
        val messageType = when {
            request.type != null -> Message.MessageType.valueOf(request.type.uppercase())
            request.attachmentUrl != null -> {
                when {
                    request.attachmentName?.lowercase()?.endsWith(".pdf") == true -> Message.MessageType.DOCUMENT
                    request.attachmentName?.lowercase()?.let { it.endsWith(".doc") || it.endsWith(".docx") } == true -> Message.MessageType.DOCUMENT
                    request.attachmentName?.lowercase()?.let { 
                        it.endsWith(".jpg") || it.endsWith(".jpeg") || it.endsWith(".png") || it.endsWith(".gif")
                    } == true -> Message.MessageType.IMAGE
                    request.attachmentName?.lowercase()?.let {
                        it.endsWith(".mp3") || it.endsWith(".wav") || it.endsWith(".m4a") || it.endsWith(".ogg")
                    } == true -> Message.MessageType.VOICE
                    else -> Message.MessageType.DOCUMENT
                }
            }
            else -> Message.MessageType.TEXT
        }

        val message = Message(
            conversation = conversation,
            senderUser = senderUser,
            recipientDoctor = recipientDoctor,
            recipientPatient = null,
            text = request.text,
            messageType = messageType,
            attachmentUrl = ownFileUrl(request.attachmentUrl), // never store a signed URL
            attachmentName = request.attachmentName,
            thumbnailUrl = ownFileUrl(request.thumbnailUrl),
            fileSize = request.fileSize,
            duration = request.duration,
            status = Message.MessageStatus.SENT,
            isRead = false,
            createdAt = OffsetDateTime.now()
        )

        val saved = messageRepo.save(message)
        conversation.lastMessageAt = OffsetDateTime.now()
        conversationRepo.save(conversation)

        if (recipientDoctor != null) {
            sendDoctorChatMessageNotification(
                recipientDoctorUserId = recipientDoctor.id,
                senderPatient = conversation.patientParticipant!!,
                conversationId = conversation.id,
                message = saved
            )
        }

        val doctorUserIdInConv = conversation.doctorUser?.id
        val otherDoctorUserIdInConv = conversation.doctorParticipant?.id
        val patientUserIdInConv = try { conversation.patientParticipant?.user?.id } catch (_: Exception) { null }
        return messageToDto(saved, patientUserId, doctorUserIdInConv, otherDoctorUserIdInConv, patientUserIdInConv)
    }

    @Transactional
    fun markAsReadForPatient(conversationId: Long, patientProfileId: Long) {
        val conversation = conversationRepo.findById(conversationId)
            .orElseThrow { IllegalArgumentException("Conversation not found") }

        if (conversation.patientParticipant?.id != patientProfileId) {
            throw IllegalArgumentException("Access denied")
        }

        messageRepo.markReadForPatient(conversationId, patientProfileId)
        notificationService.markChatReadForPatient(patientProfileId, conversationId)
    }

    @Transactional(readOnly = true)
    fun searchDoctorsForPatient(query: String): List<UserSearchResultDto> {
        // Use database query instead of loading all doctors into memory
        val doctors = doctorProfileRepo.searchByQuery(query)

        return doctors.map { profile ->
            val name = profile.displayName()
            UserSearchResultDto(
                id = profile.user.id,
                name = name,
                photoUrl = normalizePhotoUrl(profile.avatarUrl),
                isDoctor = true,
                email = null,
                phone = null
            )
        }.distinctBy { it.id }
    }

    @Transactional(readOnly = true)
    fun getUnreadCountForPatient(patientProfileId: Long): Long {
        return messageRepo.countUnreadMessagesForPatient(patientProfileId)
    }

    private fun findOrCreateConversation(
        doctorUserId: Long,
        doctorParticipantId: Long?,
        patientParticipantId: Long?
    ): Conversation {
        val doctorUser = userRepo.findById(doctorUserId)
            .orElseThrow { IllegalArgumentException("Doctor user not found") }

        val existing = when {
            doctorParticipantId != null -> {
                // Check both directions: current doctor as owner OR as participant
                val asOwner = conversationRepo.findByDoctorUserAndParticipant(doctorUserId, doctorParticipantId)
                if (asOwner != null) return asOwner
                // Check if conversation exists with other doctor as owner
                conversationRepo.findByDoctorUserAndParticipant(doctorParticipantId, doctorUserId)
            }
            patientParticipantId != null -> {
                conversationRepo.findByDoctorUserAndParticipant(doctorUserId, patientParticipantId)
            }
            else -> null
        }

        if (existing != null) {
            return existing
        }

        // Create new conversation with current doctor as owner
        val newConversation = Conversation(
            doctorUser = doctorUser,
            doctorParticipant = doctorParticipantId?.let { userRepo.findById(it).orElse(null) },
            patientParticipant = patientParticipantId?.let { patientProfileRepo.findById(it).orElse(null) },
            createdAt = OffsetDateTime.now(),
            updatedAt = OffsetDateTime.now()
        )

        return conversationRepo.save(newConversation)
    }

    private fun getParticipantName(
        conversation: Conversation,
        currentDoctorId: Long,
        profiles: Map<Long, DoctorProfile> = otherDoctorProfile(conversation, currentDoctorId),
    ): String {
        return when {
            conversation.doctorParticipant != null -> {
                // For doctor-to-doctor: show the OTHER doctor (not the current one)
                val profile = profiles[otherDoctorUserId(conversation, currentDoctorId)]
                if (profile != null) {
                    profile.displayName()
                } else {
                    "Unknown Doctor"
                }
            }
            conversation.patientParticipant != null -> {
                conversation.patientParticipant!!.fullName
            }
            else -> "Unknown"
        }
    }

    private fun getParticipantPhotoUrl(
        conversation: Conversation,
        currentDoctorId: Long,
        profiles: Map<Long, DoctorProfile> = otherDoctorProfile(conversation, currentDoctorId),
    ): String? {
        return when {
            conversation.doctorParticipant != null -> {
                // For doctor-to-doctor: show the OTHER doctor (not the current one)
                val profile = profiles[otherDoctorUserId(conversation, currentDoctorId)]
                normalizePhotoUrl(profile?.avatarUrl)
            }
            conversation.patientParticipant != null -> {
                normalizePhotoUrl(conversation.patientParticipant!!.photoUrl, conversation.patientParticipant!!.id)
            }
            else -> null
        }
    }

    private fun getDoctorNameForPatient(
        conversation: Conversation,
        profiles: Map<Long, DoctorProfile> = doctorProfilesByUserId(listOf(conversation.doctorUser!!.id)),
    ): String {
        val profile = profiles[conversation.doctorUser!!.id]
        return if (profile != null) {
            profile.displayName()
        } else {
            "Unknown Doctor"
        }
    }

    private fun getDoctorPhotoForPatient(
        conversation: Conversation,
        profiles: Map<Long, DoctorProfile> = doctorProfilesByUserId(listOf(conversation.doctorUser!!.id)),
    ): String? {
        val profile = profiles[conversation.doctorUser!!.id]
        return normalizePhotoUrl(profile?.avatarUrl)
    }

    private fun otherDoctorProfile(conversation: Conversation, currentDoctorId: Long): Map<Long, DoctorProfile> =
        doctorProfilesByUserId(listOfNotNull(conversation.doctorParticipant?.let { otherDoctorUserId(conversation, currentDoctorId) }))

    /** The doctor on the other side of a doctor-to-doctor conversation, seen from [currentDoctorUserId]. */
    private fun otherDoctorUserId(conversation: Conversation, currentDoctorUserId: Long): Long =
        if (conversation.doctorUser!!.id == currentDoctorUserId) conversation.doctorParticipant!!.id else conversation.doctorUser!!.id

    private fun doctorProfilesByUserId(userIds: Collection<Long>): Map<Long, DoctorProfile> =
        if (userIds.isEmpty()) emptyMap() else doctorProfileRepo.findByUserIdInWithPracticeClinic(userIds.toSet()).associateBy { it.user.id }

    /** Newest message per conversation. Equal timestamps were undefined before (last row of an unordered tie); now the later id wins. */
    private fun lastMessagesByConversation(conversationIds: Collection<Long>): Map<Long, Message> {
        if (conversationIds.isEmpty()) return emptyMap()
        val result = HashMap<Long, Message>()
        for (row in messageRepo.findLastMessagePerConversation(conversationIds)) {
            val conversationId = row[0] as Long
            val message = row[1] as Message
            val current = result[conversationId]
            if (current == null || (message.id ?: 0L) > (current.id ?: 0L)) result[conversationId] = message
        }
        return result
    }

    /** What a conversation read needs: the messages to return, the newest message, and the unread count (null: count [page]). */
    private class LoadedMessages(val page: List<Message>, val last: Message?, val unread: Int?)

    /**
     * Without [after] the whole conversation, as always. With it only the page after the cursor is read; the newest
     * message and the unread count then come from the conversation list's queries ([unreadRows]) instead of from
     * every message.
     */
    private fun loadMessages(conversationId: Long, after: Long?, limit: Int?, unreadRows: () -> List<Array<Any>>): LoadedMessages {
        if (after == null) {
            val all = messageRepo.findByConversationIdOrderByCreatedAtAsc(conversationId)
            return LoadedMessages(all, all.lastOrNull(), null)
        }
        val page = messageRepo.findByConversationIdAfter(conversationId, after, PageRequest.of(0, MessageCursor.size(limit)))
        return LoadedMessages(
            page = page,
            last = lastMessagesByConversation(listOf(conversationId))[conversationId],
            unread = unreadCountsByConversation(unreadRows())[conversationId] ?: 0,
        )
    }

    private fun unreadCountsByConversation(rows: List<Array<Any>>): Map<Long, Int> =
        rows.associate { (it[0] as Long) to (it[1] as Long).toInt() }

    private fun findOrCreateConversationForPatient(
        doctorUserId: Long,
        patientProfileId: Long
    ): Conversation {
        val existing = conversationRepo.findByDoctorUserAndPatient(doctorUserId, patientProfileId)
        if (existing != null) {
            return existing
        }

        val doctorUser = userRepo.findById(doctorUserId)
            .orElseThrow { IllegalArgumentException("Doctor user not found") }
        val patientProfile = patientProfileRepo.findById(patientProfileId)
            .orElseThrow { IllegalArgumentException("Patient profile not found") }

        val newConversation = Conversation(
            doctorUser = doctorUser,
            doctorParticipant = null,
            patientParticipant = patientProfile,
            createdAt = OffsetDateTime.now(),
            updatedAt = OffsetDateTime.now()
        )

        return conversationRepo.save(newConversation)
    }

    /** Doctor avatars pass through; a patient's own photo is signed by the mapper's ownership check. */
    private fun normalizePhotoUrl(photoUrl: String?, ownerProfileId: Long? = null): String? =
        patientProfileMapper.normalizePhotoUrl(photoUrl, ownerProfileId)

    /** Attachment URLs are stored canonical (no signature) and signed on every read, attachments prefix only. */
    private fun signAttachmentUrl(url: String?): String? {
        val absolute = publicUrls.absolute(url) ?: return null
        return fileUrlSigner.sign(absolute, ATTACHMENT_PREFIX)
    }

    private fun sendPatientChatMessageNotification(
        senderDoctorUserId: Long,
        recipientPatient: com.shifa.patients.domain.PatientProfile,
        conversationId: Long?,
        message: Message
    ) {
        val chatId = conversationId ?: run {
            log.warn("CHAT_PUSH: skipped (conversation id null)")
            return
        }
        val patientProfileId = recipientPatient.id ?: run {
            log.warn("CHAT_PUSH: skipped (patient profile id null)")
            return
        }

        val doctorName = try {
            doctorProfileRepo.findByUserId(senderDoctorUserId)
                .map { it.displayName() }
                .orElse("Doctor")
        } catch (e: Exception) {
            log.warn("CHAT_PUSH: doctor name lookup failed: {}", e.message)
            "Doctor"
        }

        val body = message.text?.trim()?.takeIf { it.isNotEmpty() } ?: lastMessagePreview(message)
        val notificationRow = try {
            notificationService.save(
                Notification(
                    patient = recipientPatient,
                    doctor = null,
                    title = "New message",
                    message = "$doctorName: $body",
                    type = Notification.Type.CHAT_MESSAGE,
                    appointmentId = null,
                    documentAccessRequestId = null,
                    taskId = null,
                    conversationId = chatId,
                )
            )
        } catch (e: Exception) {
            log.warn("CHAT_PUSH: failed to save notification: {}", e.message, e)
            return
        }

        notificationService.flush()

        val notificationId = notificationRow.id
        val extraData = mapOf(
            "chatId" to chatId.toString(),
            "entityId" to chatId.toString(),
            "notificationId" to notificationId.toString()
        )

        deliverChatPushAfterCommit(notificationId, extraData) {
            val token = patientProfileRepo.findById(patientProfileId).orElse(null)?.fcmToken
            if (token.isNullOrBlank()) {
                log.info("CHAT_PUSH: no FCM token for patientProfileId={}", patientProfileId)
                false
            } else {
                val notif = notificationService.findById(notificationId).orElse(null)
                if (notif == null) false
                else notificationService.sendPatientNotification(token, notif, extraData)
            }
        }
    }

    private fun sendDoctorChatMessageNotification(
        recipientDoctorUserId: Long,
        senderPatient: com.shifa.patients.domain.PatientProfile,
        conversationId: Long?,
        message: Message
    ) {
        val chatId = conversationId ?: run {
            log.warn("CHAT_PUSH_DOCTOR: skipped (conversation id null)")
            return
        }
        val doctorProfile = doctorProfileRepo.findByUserId(recipientDoctorUserId).orElse(null)
        if (doctorProfile == null) {
            log.warn("CHAT_PUSH_DOCTOR: no doctor profile for userId={}", recipientDoctorUserId)
            return
        }

        val patientName = senderPatient.fullName.trim().ifEmpty { "Patient" }
        val body = message.text?.trim()?.takeIf { it.isNotEmpty() } ?: lastMessagePreview(message)
        val notificationRow = try {
            notificationService.save(
                Notification(
                    patient = null,
                    doctor = doctorProfile,
                    title = "New message",
                    message = "$patientName: $body",
                    type = Notification.Type.CHAT_MESSAGE,
                    appointmentId = null,
                    documentAccessRequestId = null,
                    taskId = null,
                    conversationId = chatId,
                )
            )
        } catch (e: Exception) {
            log.warn("CHAT_PUSH_DOCTOR: failed to save notification: {}", e.message, e)
            return
        }

        notificationService.flush()
        val notificationId = notificationRow.id
        val extraData = mapOf(
            "chatId" to chatId.toString(),
            "conversationId" to chatId.toString(),
            "entityId" to chatId.toString(),
            "patientId" to senderPatient.id.toString(),
            "notificationId" to notificationId.toString()
        )

        deliverChatPushAfterCommit(notificationId, extraData) {
            // The doctor's legacy token and every device token (sendDoctorNotification fans out; none: no push).
            val notif = notificationService.findById(notificationId).orElse(null)
            if (notif == null) false
            else notificationService.sendDoctorNotification(doctorProfile.fcmToken, notif, extraData)
        }
    }

    private fun deliverChatPushAfterCommit(
        notificationId: Long?,
        extraData: Map<String, String>,
        deliver: () -> Boolean
    ) {
        val deliverPush: () -> Unit = lambda@{
            try {
                val ok = deliver()
                if (!ok) {
                    log.warn("CHAT_PUSH: FCM delivery returned false (notificationId={})", notificationId)
                }
            } catch (e: Exception) {
                log.warn("CHAT_PUSH: FCM delivery failed: {}", e.message, e)
            }
        }

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                object : TransactionSynchronization {
                    override fun afterCommit() {
                        deliverPush()
                    }
                }
            )
        } else {
            deliverPush()
        }
    }

    /** Preview text for conversation list: use message text or a label for image/voice/document. */
    private fun lastMessagePreview(message: Message): String {
        val text = message.text?.trim()
        if (!text.isNullOrBlank()) return text
        val type = when {
            message.messageType == Message.MessageType.IMAGE -> "Photo"
            message.messageType == Message.MessageType.VOICE -> "Voice message"
            message.messageType == Message.MessageType.DOCUMENT -> "Document"
            message.attachmentUrl != null -> {
                when {
                    message.attachmentName?.lowercase()?.endsWith(".pdf") == true -> "Document"
                    message.attachmentName?.lowercase()?.let { it.endsWith(".doc") || it.endsWith(".docx") } == true -> "Document"
                    message.attachmentName?.lowercase()?.let {
                        it.endsWith(".jpg") || it.endsWith(".jpeg") || it.endsWith(".png") || it.endsWith(".gif")
                    } == true -> "Photo"
                    message.attachmentName?.lowercase()?.let {
                        it.endsWith(".mp3") || it.endsWith(".wav") || it.endsWith(".m4a") || it.endsWith(".ogg")
                    } == true -> "Voice message"
                    else -> "Document"
                }
            }
            else -> "Message"
        }
        return type
    }

    /**
     * Convert Message entity to MessageDto with new structure.
     * senderRole is derived from participant user IDs (resolved once at call site to avoid lazy-load issues in loops).
     */
    private fun messageToDto(
        message: Message,
        currentUserId: Long,
        doctorUserIdInConv: Long?,
        otherDoctorUserIdInConv: Long?,
        patientUserIdInConv: Long?
    ): MessageDto {
        val senderId = message.senderUser?.id ?: 0L
        val senderRole = when {
            senderId == doctorUserIdInConv -> "doctor"
            senderId == otherDoctorUserIdInConv -> "doctor"
            senderId == patientUserIdInConv -> "patient"
            else -> "doctor" // fallback for legacy or edge cases
        }
        
        // Determine message type from content
        val messageType = when {
            message.messageType != null -> message.messageType.name.lowercase()
            message.attachmentUrl != null -> {
                when {
                    message.attachmentName?.lowercase()?.endsWith(".pdf") == true -> "document"
                    message.attachmentName?.lowercase()?.let { it.endsWith(".doc") || it.endsWith(".docx") } == true -> "document"
                    message.attachmentName?.lowercase()?.let { 
                        it.endsWith(".jpg") || it.endsWith(".jpeg") || it.endsWith(".png") || it.endsWith(".gif")
                    } == true -> "image"
                    message.attachmentName?.lowercase()?.let {
                        it.endsWith(".mp3") || it.endsWith(".wav") || it.endsWith(".m4a") || it.endsWith(".ogg")
                    } == true -> "voice"
                    else -> "document"
                }
            }
            else -> "text"
        }

        val content = MessageContentDto(
            text = message.text,
            fileUrl = signAttachmentUrl(message.attachmentUrl),
            thumbnailUrl = signAttachmentUrl(message.thumbnailUrl),
            fileName = message.attachmentName,
            fileSize = message.fileSize,
            duration = message.duration
        )

        // Mark-read sets only isRead; the status column stays SENT, so isRead decides "read".
        val status = if (message.isRead) "read" else message.status.name.lowercase()

        return MessageDto(
            id = message.id!!,
            chatId = message.conversation!!.id!!,
            senderId = senderId,
            senderRole = senderRole,
            type = messageType,
            content = content,
            status = status,
            isMine = senderId == currentUserId,
            isRead = message.isRead,
            createdAt = message.createdAt
        )
    }
}
