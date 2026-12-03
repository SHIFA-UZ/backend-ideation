package com.shifa

import com.shifa.documents.domain.PatientDocument
import com.shifa.notifications.domain.Notification
import java.time.LocalDate
import java.time.ZoneId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate

/**
 * The repository queries behind the UI-test fixes, against PostgreSQL with the dev seed: chat notifications read per
 * conversation (UIT B86), patient-attached documents for the briefing (B60), the trend's status filter (B73).
 * Same context as [ApplicationContextTest] (cached); every write is rolled back.
 */
@SpringBootTest(
    properties = [
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.open-in-view=false",
        "logging.file.name=build/shifa-backend-test.log",
        "app.dev-seed=true",
        "app.dev-seed-admin-emails=seed.admin@shifa.dev, Seed.Admin2@shifa.dev",
    ],
)
class UitQueriesIntegrationTest {
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var tx: org.springframework.transaction.PlatformTransactionManager
    @Autowired lateinit var notifications: com.shifa.notifications.application.NotificationService
    @Autowired lateinit var documents: com.shifa.documents.application.PatientDocumentService
    @Autowired lateinit var patientProfiles: com.shifa.patients.application.PatientProfiles
    @Autowired lateinit var doctorProfiles: com.shifa.doctors.application.DoctorProfiles
    @Autowired lateinit var appointments: com.shifa.appointments.application.Appointments
    @Autowired lateinit var analytics: com.shifa.doctors.application.DoctorAnalyticsService

    companion object {
        @JvmStatic
        @BeforeAll
        fun requirePostgres() = ApplicationContextTest.requirePostgres()
    }

    private fun doctor1Id(): Long = jdbc.queryForObject(
        "SELECT d.id FROM doctor_profiles d JOIN users u ON u.id = d.user_id WHERE u.email = 'seed.doctor1@shifa.dev'",
        Long::class.java,
    )!!

    /** The dev seed gives doctor 1 one appointment per status between a week ago and three days ahead. */
    private fun seededAppointment() = appointments.findByDoctorIdAndStartAtBetween(
        doctor1Id(), java.time.Instant.now().minus(java.time.Duration.ofDays(30)), java.time.Instant.now().plus(java.time.Duration.ofDays(30)),
    ).first()

    private fun <T> rolledBack(block: () -> T): T =
        TransactionTemplate(tx).execute { status -> block().also { status.setRollbackOnly() } }!!

    @Test
    fun `reading a conversation reads only its unread chat notifications (UIT B86)`() = rolledBack {
        val appointment = seededAppointment()
        val patient = appointment.patient
        val doctor = appointment.doctor
        fun chat(conversationId: Long, toDoctor: Boolean, type: Notification.Type = Notification.Type.CHAT_MESSAGE) = notifications.save(
            Notification(
                patient = if (toDoctor) null else patient, doctor = if (toDoctor) doctor else null,
                title = "New message", message = "m", type = type, conversationId = conversationId,
            ),
        )
        val conversation = -4242L // no foreign key on notifications.conversation_id; a value no real row has
        chat(conversation, toDoctor = false)
        chat(conversation, toDoctor = false)
        chat(conversation - 1, toDoctor = false)
        chat(conversation, toDoctor = false, type = Notification.Type.GENERAL)
        chat(conversation, toDoctor = true)

        assertEquals(2, notifications.markChatReadForPatient(patient.id!!, conversation))
        assertEquals(0, notifications.markChatReadForPatient(patient.id!!, conversation))
        assertEquals(1, notifications.markChatReadForDoctor(doctor.id, conversation))
    }

    @Test
    fun `the doctor's summary counts as attached, the briefing reads only the patient's documents (UIT B60)`() = rolledBack {
        val appointment = seededAppointment()
        val id = appointment.id
        fun count() = documents.countByAppointmentIds(listOf(id)).sumOf { (it[1] as Number).toInt() }
        val before = count()
        val beforeListed = documents.listForAppointment(id).size
        val patient = patientProfiles.findById(appointment.patient.id!!).orElseThrow()
        val doctor = doctorProfiles.findById(appointment.doctor.id).orElseThrow()

        documents.save(
            PatientDocument(
                patient = patient, title = "Summary", filePath = "x/summary.pdf", uploadedByDoctor = doctor,
                category = "APPOINTMENT_NOTE", appointment = appointment,
            ),
        )
        assertEquals(before + 1, count())
        assertEquals(beforeListed, documents.listForAppointment(id).size)
        documents.save(
            PatientDocument(patient = patient, title = "Scan", filePath = "x/scan.pdf", uploadedByPatientProfile = patient, appointment = appointment),
        )
        assertEquals(before + 2, count())
        assertEquals(beforeListed + 1, documents.listForAppointment(id).size)
        assertEquals(true, documents.listForAppointment(id).all { it.uploadedByPatientProfile != null })
    }

    @Test
    fun `the trend over a period adds up to the overview's appointment count (UIT B73)`() {
        val doctor = doctorProfiles.findById(doctor1Id()).orElseThrow()
        val today = LocalDate.now(ZoneId.of(doctor.timeZone))
        val from = today.minusDays(10)
        val to = today.plusDays(5)

        val trend = analytics.appointmentsTrend(doctor, 7, from, to)
        val overview = analytics.overview(doctor, from, to)

        assertEquals(overview.appointmentsToday, trend.sumOf { it.count })
    }
}
