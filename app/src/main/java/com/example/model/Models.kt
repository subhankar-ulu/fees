package com.example.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

object AdminConfig {
    val ADMIN_EMAILS = setOf(
        "admin-one@example.invalid",
        "admin-two@example.invalid"
    )

    fun normalizeEmail(raw: String?): String {
        return raw?.trim()?.lowercase() ?: ""
    }

    fun isVerifiedAdmin(email: String?, emailVerified: Boolean): Boolean {
        if (!emailVerified) return false
        return normalizeEmail(email) in ADMIN_EMAILS
    }
}

enum class ApprovalStatus {
    PENDING,
    APPROVED,
    REJECTED,
    REVOKED;

    companion object {
        fun fromRaw(raw: String?): ApprovalStatus {
            return entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: PENDING
        }
    }
}

enum class PaymentMode {
    CASH,
    UPI;

    companion object {
        fun fromRaw(raw: String?): PaymentMode {
            return entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: CASH
        }
    }
}

enum class AppLanguage(val code: String, val nativeLabel: String) {
    ENGLISH("en", "English"),
    BENGALI("bn", "বাংলা"),
    HINDI("hi", "हिन्दी");

    companion object {
        fun fromCode(code: String?): AppLanguage {
            return entries.firstOrNull { it.code.equals(code?.trim(), ignoreCase = true) } ?: ENGLISH
        }
    }
}

@Keep
@IgnoreExtraProperties
data class TeacherProfile(
    @DocumentId val id: String = "",
    val uid: String = "",
    val email: String = "",
    val name: String = "",
    val mobile: String = "",
    val centreName: String = "",
    val address: String = "",
    val tagline: String = "",
    val profilePhotoBase64: String = "",
    val bannerBase64: String = "",
    val currencySymbol: String = "₹",
    val defaultMonthlyFee: Long = 0L,
    val monthlyDueDay: Long = 10L,
    val language: String = "en",
    val status: String = ApprovalStatus.PENDING.name,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val approvalStatus: ApprovalStatus
        get() = ApprovalStatus.fromRaw(status)

    val appLanguage: AppLanguage
        get() = AppLanguage.fromCode(language)
}

@Keep
@IgnoreExtraProperties
data class ApprovedEmailRecord(
    @DocumentId val id: String = "",
    val email: String = "",
    val status: String = ApprovalStatus.APPROVED.name,
    val updatedBy: String = "",
    val note: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val approvalStatus: ApprovalStatus
        get() = ApprovalStatus.fromRaw(status)
}

@Keep
@IgnoreExtraProperties
data class Student(
    @DocumentId val id: String = "",
    val teacherUid: String = "",
    val name: String = "",
    val rollNumber: String = "",
    val className: String = "",
    val batch: String = "",
    val guardianPhone: String = "",
    val monthlyFee: Long = 0L,
    val admissionDate: String = "", // YYYY-MM-DD
    val admissionMonth: String = "", // YYYY-MM
    val active: Boolean = true,
    val photoBase64: String = "",
    val feeHistory: String = "", // e.g. "2026-10:500|2026-12:650"
    val statusHistory: String = "", // e.g. "2026-10:ACTIVE|2026-12:INACTIVE"
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class PaymentRecord(
    @DocumentId val id: String = "",
    val teacherUid: String = "",
    val requestId: String = "",
    val studentId: String = "",
    val studentNameSnapshot: String = "",
    val studentRollSnapshot: String = "",
    val billingMonth: String = "", // YYYY-MM
    val amount: Long = 0L,
    val paymentDate: String = "", // YYYY-MM-DD
    val mode: String = PaymentMode.CASH.name,
    val note: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val paymentMode: PaymentMode
        get() = PaymentMode.fromRaw(mode)
}

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String, val isPermissionDenied: Boolean = false) : UiState<Nothing>
}

enum class PaymentSubmissionState {
    IDLE,
    SUBMITTING,
    CONFIRMED,
    FAILED,
    UNCERTAIN_NEEDS_CONFIRMATION,
    CONFLICT
}

data class PendingPaymentIntent(
    val teacherUid: String,
    val requestId: String,
    val studentId: String,
    val studentNameSnapshot: String = "",
    val studentRollSnapshot: String = "",
    val billingMonth: String,
    val amount: Long,
    val paymentDate: String,
    val mode: PaymentMode,
    val note: String = "",
    val submissionState: PaymentSubmissionState = PaymentSubmissionState.IDLE,
    val statusMessage: String = "",
    val conflictDetails: String = "",
    val createdAtEpochMs: Long = 0L
)

sealed interface PaymentCommitResult {
    data class Confirmed(val alreadyExisted: Boolean = false) : PaymentCommitResult
    data class Conflict(
        val existingRecord: PaymentRecord,
        val mismatchSummary: String
    ) : PaymentCommitResult
}

