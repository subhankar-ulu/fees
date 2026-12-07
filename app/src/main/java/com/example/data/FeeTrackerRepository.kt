package com.example.data

import android.content.Context
import android.util.Log
import com.example.R
import com.example.domain.BillingCalculator
import com.example.model.AdminConfig
import com.example.model.ApprovalStatus
import com.example.model.ApprovedEmailRecord
import com.example.model.PaymentCommitResult
import com.example.model.PaymentMode
import com.example.model.PaymentRecord
import com.example.model.PendingPaymentIntent
import com.example.model.Student
import com.example.model.TeacherProfile
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject

enum class OperationType(val value: String) {
    CREATE("create"),
    UPDATE("update"),
    DELETE("delete"),
    LIST("list"),
    GET("get"),
    WRITE("write"),
}

fun handleFirestoreError(exception: Throwable, operationType: OperationType, path: String?): String {
    val causes = generateSequence(exception) { it.cause }
    val rootError = causes.firstOrNull { it is FirebaseFirestoreException }
        ?: causes.firstOrNull { it !is CancellationException }
        ?: exception

    val auth = try {
        FirebaseAuth.getInstance()
    } catch (_: Exception) {
        null
    }
    val currentUser = auth?.currentUser

    val providerInfoList = currentUser?.providerData?.map { provider ->
        JSONObject().apply {
            put("providerId", provider.providerId)
            put("email", provider.email)
        }
    } ?: emptyList()

    val authInfoJson = JSONObject().apply {
        put("userId", currentUser?.uid)
        put("email", currentUser?.email)
        put("emailVerified", currentUser?.isEmailVerified)
        put("tenantId", currentUser?.tenantId)
        put("providerInfo", JSONArray(providerInfoList))
    }

    val errorInfoJson = JSONObject().apply {
        put("error", rootError.message ?: rootError.toString())
        put("operationType", operationType.value)
        put("path", path)
        put("authInfo", authInfoJson)
    }

    val jsonString = errorInfoJson.toString()
    Log.e("FirestoreError", "Firestore Error: $jsonString")
    return jsonString
}

/**
 * Single centralized configuration for the Firestore database ID.
 * Always resolves from R.string.firestore_database_id (never uses the unprovisioned (default) database).
 */
object FirestoreDatabaseConfig {
    fun resolveDatabaseId(context: Context): String {
        return context.applicationContext.getString(R.string.firestore_database_id)
    }

    fun getDatabase(context: Context): FirebaseFirestore {
        return FirebaseFirestore.getInstance(resolveDatabaseId(context))
    }
}

interface FeeTrackerDataSource {
    fun observeTeacherProfile(uid: String): Flow<TeacherProfile?>
    fun observeApprovalRecord(normalizedEmail: String): Flow<ApprovedEmailRecord?>
    fun observeStudents(teacherUid: String): Flow<List<Student>>
    fun observePayments(teacherUid: String): Flow<List<PaymentRecord>>
    fun observeAllTeachersForAdmin(): Flow<List<TeacherProfile>>
    fun observeAllApprovalsForAdmin(): Flow<List<ApprovedEmailRecord>>

    suspend fun createOrCompleteTeacherProfile(
        uid: String,
        email: String,
        name: String,
        mobile: String,
        centreName: String,
        address: String,
        language: String,
        isPreApprovedOrAdmin: Boolean
    ): Result<Unit>

    suspend fun syncTeacherApprovedStatus(uid: String): Result<Unit>

    suspend fun updateTeacherSettings(
        uid: String,
        name: String,
        mobile: String,
        centreName: String,
        address: String,
        tagline: String,
        profilePhotoBase64: String,
        bannerBase64: String,
        currencySymbol: String,
        defaultMonthlyFee: Long,
        monthlyDueDay: Long,
        language: String
    ): Result<Unit>

    suspend fun addStudent(
        teacherUid: String,
        name: String,
        rollNumber: String,
        className: String,
        batch: String,
        guardianPhone: String,
        monthlyFee: Long,
        admissionDate: String,
        active: Boolean,
        photoBase64: String
    ): Result<String>

    suspend fun updateStudent(
        teacherUid: String,
        student: Student,
        name: String,
        rollNumber: String,
        className: String,
        batch: String,
        guardianPhone: String,
        newMonthlyFee: Long,
        feeEffectiveMonth: String,
        admissionDate: String,
        newActive: Boolean,
        statusEffectiveMonth: String,
        photoBase64: String
    ): Result<Unit>

    suspend fun toggleStudentActiveStatus(
        teacherUid: String,
        student: Student,
        newActive: Boolean,
        effectiveMonth: String
    ): Result<Unit>

    suspend fun permanentlyDeleteStudent(
        teacherUid: String,
        studentId: String
    ): Result<Unit>

    suspend fun fetchPaymentByRequestId(
        teacherUid: String,
        requestId: String
    ): Result<PaymentRecord?>

    suspend fun commitInstallmentPayment(
        teacherUid: String,
        requestId: String,
        student: Student,
        billingMonth: String,
        amount: Long,
        paymentDate: String,
        mode: PaymentMode,
        note: String
    ): Result<PaymentCommitResult>

    suspend fun deleteSingleInstallment(
        teacherUid: String,
        paymentId: String
    ): Result<Unit>

    suspend fun deleteAllInstallmentsForStudentMonth(
        teacherUid: String,
        studentId: String,
        billingMonth: String,
        installments: List<PaymentRecord>
    ): Result<Int>

    suspend fun adminSetTeacherApproval(
        adminEmail: String,
        targetEmail: String,
        targetTeacherUid: String?,
        newStatus: ApprovalStatus,
        note: String
    ): Result<Unit>
}

class FeeTrackerRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) : FeeTrackerDataSource {

    constructor(context: Context) : this(
        FirestoreDatabaseConfig.getDatabase(context),
        Firebase.auth
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("Authenticated user session required before accessing Firestore.")
    }

    override fun observeTeacherProfile(uid: String): Flow<TeacherProfile?> = flow {
        val currentUid = requireUserId()
        check(currentUid == uid) { "Session UID mismatch" }
        val path = "teachers/$uid"
        emitAll(
            db.collection("teachers").document(uid)
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(TeacherProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    } else {
                        null
                    }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val ex = firestoreError ?: (error as? Exception)
                    if (ex != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(ex, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    override fun observeApprovalRecord(normalizedEmail: String): Flow<ApprovedEmailRecord?> = flow {
        requireUserId()
        val cleanEmail = AdminConfig.normalizeEmail(normalizedEmail)
        require(cleanEmail.isNotBlank()) { "Normalized email required" }
        val path = "approved_emails/$cleanEmail"
        emitAll(
            db.collection("approved_emails").document(cleanEmail)
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(ApprovedEmailRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    } else {
                        null
                    }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val ex = firestoreError ?: (error as? Exception)
                    if (ex != null && auth.currentUser != null) {
                        handleFirestoreError(ex, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    override fun observeStudents(teacherUid: String): Flow<List<Student>> = flow {
        val currentUid = requireUserId()
        check(currentUid == teacherUid) { "Cannot observe another teacher's students" }
        val path = "teachers/$teacherUid/students"
        emitAll(
            db.collection("teachers").document(teacherUid).collection("students")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(Student::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val ex = firestoreError ?: (error as? Exception)
                    if (ex != null && auth.currentUser?.uid == teacherUid) {
                        handleFirestoreError(ex, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    override fun observePayments(teacherUid: String): Flow<List<PaymentRecord>> = flow {
        val currentUid = requireUserId()
        check(currentUid == teacherUid) { "Cannot observe another teacher's payments" }
        val path = "teachers/$teacherUid/payments"
        emitAll(
            db.collection("teachers").document(teacherUid).collection("payments")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(PaymentRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val ex = firestoreError ?: (error as? Exception)
                    if (ex != null && auth.currentUser?.uid == teacherUid) {
                        handleFirestoreError(ex, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    override fun observeAllTeachersForAdmin(): Flow<List<TeacherProfile>> = flow {
        requireUserId()
        val path = "teachers"
        emitAll(
            db.collection("teachers")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(TeacherProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val ex = firestoreError ?: (error as? Exception)
                    if (ex != null && auth.currentUser != null) {
                        handleFirestoreError(ex, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    override fun observeAllApprovalsForAdmin(): Flow<List<ApprovedEmailRecord>> = flow {
        requireUserId()
        val path = "approved_emails"
        emitAll(
            db.collection("approved_emails")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(ApprovedEmailRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val ex = firestoreError ?: (error as? Exception)
                    if (ex != null && auth.currentUser != null) {
                        handleFirestoreError(ex, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    override suspend fun createOrCompleteTeacherProfile(
        uid: String,
        email: String,
        name: String,
        mobile: String,
        centreName: String,
        address: String,
        language: String,
        isPreApprovedOrAdmin: Boolean
    ): Result<Unit> {
        val docPath = "teachers/$uid"
        return try {
            val currentUid = requireUserId()
            check(currentUid == uid) { "UID mismatch during profile creation" }
            val normalizedEmail = AdminConfig.normalizeEmail(email)
            require(normalizedEmail.length in 3..160) { "Valid email is required" }
            require(name.trim().length in 1..120) { "Teacher name is required (max 120 chars)" }
            require(mobile.trim().length in 1..40) { "Mobile number is required (max 40 chars)" }
            require(centreName.trim().length in 1..160) { "Centre name is required (max 160 chars)" }
            require(address.trim().length <= 300) { "Address must be 300 chars or fewer" }

            val initialStatus = if (isPreApprovedOrAdmin) {
                ApprovalStatus.APPROVED.name
            } else {
                ApprovalStatus.PENDING.name
            }

            val payload = mutableMapOf<String, Any>(
                "uid" to uid,
                "email" to normalizedEmail,
                "name" to name.trim(),
                "mobile" to mobile.trim(),
                "centreName" to centreName.trim(),
                "currencySymbol" to "₹",
                "defaultMonthlyFee" to 0L,
                "monthlyDueDay" to 10L,
                "language" to language.ifBlank { "en" },
                "status" to initialStatus,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (address.trim().isNotEmpty()) {
                payload["address"] = address.trim()
            }

            db.collection("teachers").document(uid).set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun syncTeacherApprovedStatus(uid: String): Result<Unit> {
        val docPath = "teachers/$uid"
        return try {
            val currentUid = requireUserId()
            check(currentUid == uid) { "UID mismatch" }
            db.collection("teachers").document(uid).update(
                mapOf(
                    "status" to ApprovalStatus.APPROVED.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun updateTeacherSettings(
        uid: String,
        name: String,
        mobile: String,
        centreName: String,
        address: String,
        tagline: String,
        profilePhotoBase64: String,
        bannerBase64: String,
        currencySymbol: String,
        defaultMonthlyFee: Long,
        monthlyDueDay: Long,
        language: String
    ): Result<Unit> {
        val docPath = "teachers/$uid"
        return try {
            val currentUid = requireUserId()
            check(currentUid == uid) { "UID mismatch" }
            require(name.trim().length in 1..120) { "Name must be 1–120 characters" }
            require(mobile.trim().length in 1..40) { "Mobile number must be 1–40 characters" }
            require(centreName.trim().length in 1..160) { "Centre name must be 1–160 characters" }
            require(address.trim().length <= 300) { "Address must be 300 characters or fewer" }
            require(tagline.trim().length <= 160) { "Tagline must be 160 characters or fewer" }
            require(currencySymbol.trim().length in 1..10) { "Currency symbol must be 1–10 characters" }
            require(defaultMonthlyFee in 0L..10_000_000L) { "Default fee must be 0 or greater" }
            require(monthlyDueDay in 1L..31L) { "Monthly due day must be between 1 and 31" }
            require(language in listOf("en", "bn", "hi")) { "Unsupported language" }

            val updates = mapOf<String, Any>(
                "name" to name.trim(),
                "mobile" to mobile.trim(),
                "centreName" to centreName.trim(),
                "address" to address.trim(),
                "tagline" to tagline.trim(),
                "profilePhotoBase64" to profilePhotoBase64,
                "bannerBase64" to bannerBase64,
                "currencySymbol" to currencySymbol.trim(),
                "defaultMonthlyFee" to defaultMonthlyFee, // 0 stays 0
                "monthlyDueDay" to monthlyDueDay,
                "language" to language,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("teachers").document(uid).update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun addStudent(
        teacherUid: String,
        name: String,
        rollNumber: String,
        className: String,
        batch: String,
        guardianPhone: String,
        monthlyFee: Long,
        admissionDate: String,
        active: Boolean,
        photoBase64: String
    ): Result<String> {
        var docPath = "teachers/$teacherUid/students"
        return try {
            val currentUid = requireUserId()
            check(currentUid == teacherUid) { "UID mismatch" }
            require(name.trim().length in 1..120) { "Student name is required" }
            require(rollNumber.trim().length in 1..40) { "Roll number is required" }
            require(className.trim().length in 1..60) { "Class is required" }
            require(batch.trim().length in 1..60) { "Batch is required" }
            require(guardianPhone.trim().length in 1..40) { "Guardian phone is required" }
            require(monthlyFee in 0L..10_000_000L) { "Monthly fee must be 0 or greater" }
            require(BillingCalculator.isValidDate(admissionDate)) {
                "Admission date must be a valid calendar date (YYYY-MM-DD)"
            }

            val admissionMonth = BillingCalculator.monthFromDate(admissionDate)
            val feeHistory = BillingCalculator.serializeFeeHistory(listOf(admissionMonth to monthlyFee))
            val statusHistory = BillingCalculator.serializeStatusHistory(listOf(admissionMonth to active))

            val docRef = db.collection("teachers").document(teacherUid).collection("students").document()
            docPath = docRef.path

            val payload = mutableMapOf<String, Any>(
                "teacherUid" to teacherUid,
                "name" to name.trim(),
                "rollNumber" to rollNumber.trim(),
                "className" to className.trim(),
                "batch" to batch.trim(),
                "guardianPhone" to guardianPhone.trim(),
                "monthlyFee" to monthlyFee,
                "admissionDate" to admissionDate.trim(),
                "admissionMonth" to admissionMonth,
                "active" to active,
                "feeHistory" to feeHistory,
                "statusHistory" to statusHistory,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (photoBase64.isNotBlank()) {
                payload["photoBase64"] = photoBase64
            }

            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun updateStudent(
        teacherUid: String,
        student: Student,
        name: String,
        rollNumber: String,
        className: String,
        batch: String,
        guardianPhone: String,
        newMonthlyFee: Long,
        feeEffectiveMonth: String,
        admissionDate: String,
        newActive: Boolean,
        statusEffectiveMonth: String,
        photoBase64: String
    ): Result<Unit> {
        val docPath = "teachers/$teacherUid/students/${student.id}"
        return try {
            val currentUid = requireUserId()
            check(currentUid == teacherUid) { "UID mismatch" }
            require(student.id.isNotBlank()) { "Student ID required" }
            require(name.trim().length in 1..120) { "Student name is required" }
            require(rollNumber.trim().length in 1..40) { "Roll number is required" }
            require(className.trim().length in 1..60) { "Class is required" }
            require(batch.trim().length in 1..60) { "Batch is required" }
            require(guardianPhone.trim().length in 1..40) { "Guardian phone is required" }
            require(newMonthlyFee in 0L..10_000_000L) { "Monthly fee must be 0 or greater" }
            require(BillingCalculator.isValidDate(admissionDate)) {
                "Admission date must be a valid calendar date (YYYY-MM-DD)"
            }
            require(BillingCalculator.isValidMonth(feeEffectiveMonth)) { "Effective month must be YYYY-MM" }
            require(BillingCalculator.isValidMonth(statusEffectiveMonth)) { "Status effective month must be YYYY-MM" }

            val newAdmissionMonth = BillingCalculator.monthFromDate(admissionDate)

            val updatedFeeHistory = if (newMonthlyFee != student.monthlyFee || student.feeHistory.isBlank()) {
                BillingCalculator.appendOrUpdateFeeHistory(
                    existingRaw = student.feeHistory.ifBlank { "$newAdmissionMonth:${student.monthlyFee}" },
                    effectiveMonth = feeEffectiveMonth,
                    newFee = newMonthlyFee
                )
            } else {
                student.feeHistory
            }

            val currentEffectiveForStatusMonth = BillingCalculator.isStudentActiveInMonth(student, statusEffectiveMonth)
            val currentEffectiveNow = BillingCalculator.isStudentActiveInMonth(student, BillingCalculator.currentLocalMonth())
            val updatedStatusHistory = if (
                newActive != currentEffectiveForStatusMonth ||
                newActive != currentEffectiveNow ||
                student.statusHistory.isBlank()
            ) {
                BillingCalculator.appendOrUpdateStatusHistory(
                    existingRaw = student.statusHistory.ifBlank { "$newAdmissionMonth:${if (student.active) "ACTIVE" else "INACTIVE"}" },
                    effectiveMonth = statusEffectiveMonth,
                    isActive = newActive
                )
            } else {
                student.statusHistory
            }

            val candidateStudent = student.copy(
                admissionDate = admissionDate.trim(),
                admissionMonth = newAdmissionMonth,
                active = newActive,
                statusHistory = updatedStatusHistory
            )
            val syncedCurrentActive = BillingCalculator.isStudentActiveInMonth(
                candidateStudent,
                BillingCalculator.currentLocalMonth()
            )

            val updates = mapOf<String, Any>(
                "name" to name.trim(),
                "rollNumber" to rollNumber.trim(),
                "className" to className.trim(),
                "batch" to batch.trim(),
                "guardianPhone" to guardianPhone.trim(),
                "monthlyFee" to newMonthlyFee,
                "admissionDate" to admissionDate.trim(),
                "admissionMonth" to newAdmissionMonth,
                "active" to syncedCurrentActive,
                "photoBase64" to photoBase64,
                "feeHistory" to updatedFeeHistory,
                "statusHistory" to updatedStatusHistory,
                "updatedAt" to FieldValue.serverTimestamp()
            )

            db.collection("teachers").document(teacherUid)
                .collection("students").document(student.id)
                .update(updates)
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun toggleStudentActiveStatus(
        teacherUid: String,
        student: Student,
        newActive: Boolean,
        effectiveMonth: String
    ): Result<Unit> {
        val docPath = "teachers/$teacherUid/students/${student.id}"
        return try {
            val currentUid = requireUserId()
            check(currentUid == teacherUid) { "UID mismatch" }
            require(student.id.isNotBlank()) { "Student ID required" }
            require(BillingCalculator.isValidMonth(effectiveMonth)) { "Effective month must be YYYY-MM" }

            val baseHistory = student.statusHistory.ifBlank {
                "${student.admissionMonth.ifBlank { effectiveMonth }}:${if (student.active) "ACTIVE" else "INACTIVE"}"
            }
            val updatedStatusHistory = BillingCalculator.appendOrUpdateStatusHistory(
                existingRaw = baseHistory,
                effectiveMonth = effectiveMonth,
                isActive = newActive
            )
            val syncedCurrentActive = BillingCalculator.isStudentActiveInMonth(
                student.copy(active = newActive, statusHistory = updatedStatusHistory),
                BillingCalculator.currentLocalMonth()
            )

            db.collection("teachers").document(teacherUid)
                .collection("students").document(student.id)
                .update(
                    mapOf(
                        "active" to syncedCurrentActive,
                        "statusHistory" to updatedStatusHistory,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun permanentlyDeleteStudent(
        teacherUid: String,
        studentId: String
    ): Result<Unit> {
        val docPath = "teachers/$teacherUid/students/$studentId"
        return try {
            val currentUid = requireUserId()
            check(currentUid == teacherUid) { "UID mismatch" }
            require(studentId.isNotBlank()) { "Student ID required" }
            // Payments are stored in teachers/{uid}/payments with studentNameSnapshot and studentRollSnapshot,
            // so deleting the student document preserves all payment records and their saved student names.
            db.collection("teachers").document(teacherUid)
                .collection("students").document(studentId)
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun fetchPaymentByRequestId(
        teacherUid: String,
        requestId: String
    ): Result<PaymentRecord?> {
        val cleanRequestId = requestId.trim()
        val docPath = "teachers/$teacherUid/payments/$cleanRequestId"
        return try {
            val currentUid = requireUserId()
            check(currentUid == teacherUid) { "UID mismatch" }
            require(cleanRequestId.matches(Regex("^[a-zA-Z0-9_\\-]{1,128}$"))) { "Invalid request ID" }
            val snapshot = db.collection("teachers").document(teacherUid)
                .collection("payments").document(cleanRequestId)
                .get()
                .await()
            val record = if (snapshot.exists()) {
                snapshot.toObject(PaymentRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            } else {
                null
            }
            Result.success(record)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, docPath)
            Result.failure(e)
        }
    }

    /**
     * Retry-safe payment submission:
     * Uses [requestId] as the Firestore document ID and commits inside a transaction.
     * If a record already exists for [requestId], compares studentId, billingMonth, amount,
     * paymentDate, and mode against the intent, returning Confirmed only on full match and
     * Conflict if any field differs.
     */
    override suspend fun commitInstallmentPayment(
        teacherUid: String,
        requestId: String,
        student: Student,
        billingMonth: String,
        amount: Long,
        paymentDate: String,
        mode: PaymentMode,
        note: String
    ): Result<PaymentCommitResult> {
        val cleanRequestId = requestId.trim()
        val docPath = "teachers/$teacherUid/payments/$cleanRequestId"
        return try {
            val currentUid = requireUserId()
            check(currentUid == teacherUid) { "UID mismatch" }
            require(cleanRequestId.matches(Regex("^[a-zA-Z0-9_\\-]{1,128}$"))) { "Invalid request ID" }
            require(student.id.isNotBlank()) { "Valid student is required" }
            require(BillingCalculator.isValidMonth(billingMonth)) { "Billing month must be YYYY-MM" }
            require(amount in 1L..10_000_000L) { "Installment amount must be greater than 0" }
            require(BillingCalculator.isValidDate(paymentDate)) {
                "Payment date must be a valid calendar date (YYYY-MM-DD)"
            }

            val intent = PendingPaymentIntent(
                teacherUid = teacherUid,
                requestId = cleanRequestId,
                studentId = student.id,
                studentNameSnapshot = student.name.trim(),
                studentRollSnapshot = student.rollNumber.trim(),
                billingMonth = billingMonth.trim(),
                amount = amount,
                paymentDate = paymentDate.trim(),
                mode = mode,
                note = note.trim()
            )

            val docRef = db.collection("teachers").document(teacherUid)
                .collection("payments").document(cleanRequestId)

            val outcome = db.runTransaction { transaction ->
                val snapshot = transaction.get(docRef)
                if (snapshot.exists()) {
                    val existingRecord = snapshot.toObject(
                        PaymentRecord::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ) ?: PaymentRecord(id = cleanRequestId, requestId = cleanRequestId)
                    val conflict = BillingCalculator.detectPaymentIntentConflict(intent, existingRecord)
                    if (conflict != null) {
                        PaymentCommitResult.Conflict(existingRecord, conflict)
                    } else {
                        PaymentCommitResult.Confirmed(alreadyExisted = true)
                    }
                } else {
                    val payload = mutableMapOf<String, Any>(
                        "teacherUid" to teacherUid,
                        "requestId" to cleanRequestId,
                        "studentId" to student.id,
                        "studentNameSnapshot" to student.name.trim(),
                        "studentRollSnapshot" to student.rollNumber.trim(),
                        "billingMonth" to billingMonth.trim(),
                        "amount" to amount,
                        "paymentDate" to paymentDate.trim(),
                        "mode" to mode.name,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    if (note.trim().isNotEmpty()) {
                        payload["note"] = note.trim().take(200)
                    }
                    transaction.set(docRef, payload)
                    PaymentCommitResult.Confirmed(alreadyExisted = false)
                }
            }.await()

            Result.success(outcome)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun deleteSingleInstallment(
        teacherUid: String,
        paymentId: String
    ): Result<Unit> {
        val docPath = "teachers/$teacherUid/payments/$paymentId"
        return try {
            val currentUid = requireUserId()
            check(currentUid == teacherUid) { "UID mismatch" }
            require(paymentId.isNotBlank()) { "Payment ID required" }
            db.collection("teachers").document(teacherUid)
                .collection("payments").document(paymentId)
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun deleteAllInstallmentsForStudentMonth(
        teacherUid: String,
        studentId: String,
        billingMonth: String,
        installments: List<PaymentRecord>
    ): Result<Int> {
        val docPath = "teachers/$teacherUid/payments"
        return try {
            val currentUid = requireUserId()
            check(currentUid == teacherUid) { "UID mismatch" }
            val matching = installments.filter {
                it.studentId == studentId && it.billingMonth == billingMonth && it.id.isNotBlank()
            }
            if (matching.isEmpty()) return Result.success(0)

            val batch = db.batch()
            for (item in matching) {
                val ref = db.collection("teachers").document(teacherUid)
                    .collection("payments").document(item.id)
                batch.delete(ref)
            }
            batch.commit().await()
            Result.success(matching.size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    /**
     * Atomically creates/updates `approved_emails/{normalizedEmail}` and, if a matching `teachers/{uid}`
     * profile exists, updates its status in the same WriteBatch. Protects both administrator accounts.
     */
    override suspend fun adminSetTeacherApproval(
        adminEmail: String,
        targetEmail: String,
        targetTeacherUid: String?,
        newStatus: ApprovalStatus,
        note: String
    ): Result<Unit> {
        val cleanTargetEmail = AdminConfig.normalizeEmail(targetEmail)
        val cleanAdminEmail = AdminConfig.normalizeEmail(adminEmail)
        val docPath = "approved_emails/$cleanTargetEmail"
        return try {
            requireUserId()
            require(cleanTargetEmail.matches(Regex("^[a-z0-9._%+\\-]+@[a-z0-9.\\-]+\\.[a-z]{2,}$"))) {
                "Please enter a valid lowercase email address"
            }
            require(newStatus in listOf(ApprovalStatus.APPROVED, ApprovalStatus.REJECTED, ApprovalStatus.REVOKED)) {
                "Invalid approval status"
            }
            if (cleanTargetEmail in AdminConfig.ADMIN_EMAILS && newStatus != ApprovalStatus.APPROVED) {
                throw IllegalArgumentException("Protected administrator accounts cannot be rejected or revoked.")
            }

            val approvalRef = db.collection("approved_emails").document(cleanTargetEmail)
            val existingApproval = approvalRef.get().await()

            val batch = db.batch()
            if (existingApproval.exists()) {
                val updates = mutableMapOf<String, Any>(
                    "status" to newStatus.name,
                    "updatedBy" to cleanAdminEmail,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (note.trim().isNotEmpty()) {
                    updates["note"] = note.trim().take(200)
                }
                batch.update(approvalRef, updates)
            } else {
                val payload = mutableMapOf<String, Any>(
                    "email" to cleanTargetEmail,
                    "status" to newStatus.name,
                    "updatedBy" to cleanAdminEmail,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (note.trim().isNotEmpty()) {
                    payload["note"] = note.trim().take(200)
                }
                batch.set(approvalRef, payload)
            }

            if (!targetTeacherUid.isNullOrBlank()) {
                val teacherRef = db.collection("teachers").document(targetTeacherUid)
                batch.update(
                    teacherRef,
                    mapOf(
                        "status" to newStatus.name,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }

            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }
}
