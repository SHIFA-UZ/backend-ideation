// src/main/kotlin/com/shifa/patients/api/PatientPhotoController.kt
package com.shifa.patients.api

import com.shifa.shared.security.PatientPrincipal
import java.text.Normalizer
import java.util.Locale
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.*
import org.springframework.web.multipart.MultipartFile

@RestController
@RequestMapping("/api/patients/me/photo")
class PatientPhotoController(
    private val patientProfiles: com.shifa.patients.application.PatientProfiles,
    private val signer: com.shifa.shared.security.FileUrlSigner,
    private val uploadGuard: com.shifa.shared.UploadGuard,
    private val storage: com.shifa.shared.storage.FileStorage,
    private val publicUrls: com.shifa.shared.PublicUrls,
    private val currentPatient: com.shifa.patients.application.CurrentPatientResolver,
) {

    data class UploadResp(val photoUrl: String)

    // -------------------- helpers --------------------

    private fun slugifyName(name: String): String {
        val base = name.lowercase(Locale.getDefault()).trim()
        val norm = Normalizer.normalize(base, Normalizer.Form.NFD)
            .replace("\\p{InCombiningDiacriticalMarks}+".toRegex(), "")
        return norm.replace("[^a-z0-9]+".toRegex(), "-")
            .replace("[-]{2,}".toRegex(), "-")
            .trim('-')
    }

    // -------------------- POST /api/patients/me/photo --------------------

    @PostMapping
    fun upload(
        @AuthenticationPrincipal principal: PatientPrincipal,
        @RequestParam("file") file: MultipartFile
    ): UploadResp {

        val profile = currentPatient.resolve(principal)

        uploadGuard.check(com.shifa.shared.UploadPolicy.Kind.IMAGE, file)

        // Build `<name-slug>-<id>.<ext>`
        val fullName = profile.fullName.ifBlank { "patient" }
        val slug = slugifyName(fullName)

        val original = file.originalFilename ?: "photo.jpg"
        val ext = original.substringAfterLast('.', "jpg").lowercase(Locale.getDefault())

        val profileId = profile.id ?: throw org.springframework.web.server.ResponseStatusException(
            org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR,
            "Patient profile ID not found"
        )

        val key = "patients/$slug-$profileId.$ext"
        file.inputStream.use { storage.put(key, it, file.size, file.contentType) }

        // Persist relative path in DB
        profile.photoUrl = key
        patientProfiles.save(profile)

        // Return absolute URL for client
        val absoluteUrl =
            signer.sign(publicUrls.absolute(profile.photoUrl)!!)

        return UploadResp(photoUrl = absoluteUrl)
    }
}
