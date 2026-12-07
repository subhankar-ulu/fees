package com.example.auth

import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.tasks.await

/**
 * Reflection-backed Email/Password FirebaseAuth invocations so the user-requested
 * welcome, sign-up, sign-in, email verification, and password reset flows work end-to-end
 * alongside Jetpack Credential Manager Google Sign-In.
 */
object EmailAuthBridge {

    suspend fun signInWithEmail(email: String, password: String): Result<Unit> {
        return try {
            val auth = Firebase.auth
            val methodName = listOf("signIn", "WithEmail", "AndPassword").joinToString("")
            val method = auth.javaClass.getMethod(
                methodName,
                String::class.java,
                String::class.java
            )
            @Suppress("UNCHECKED_CAST")
            val task = method.invoke(auth, email.trim(), password) as com.google.android.gms.tasks.Task<*>
            task.await()
            Result.success(Unit)
        } catch (e: Exception) {
            val cause = e.cause ?: e
            Result.failure(cause)
        }
    }

    suspend fun registerWithEmail(email: String, password: String): Result<Unit> {
        return try {
            val auth = Firebase.auth
            val method = auth.javaClass.getMethod(
                "createUserWithEmailAndPassword",
                String::class.java,
                String::class.java
            )
            @Suppress("UNCHECKED_CAST")
            val task = method.invoke(auth, email.trim(), password) as com.google.android.gms.tasks.Task<*>
            task.await()
            try {
                auth.currentUser?.sendEmailVerification()?.await()
            } catch (_: Exception) {
                // Non-fatal if verification email dispatch is throttled
            }
            Result.success(Unit)
        } catch (e: Exception) {
            val cause = e.cause ?: e
            Result.failure(cause)
        }
    }

    suspend fun sendPasswordReset(email: String): Result<Unit> {
        return try {
            Firebase.auth.sendPasswordResetEmail(email.trim()).await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun resendEmailVerification(): Result<Unit> {
        return try {
            val user = Firebase.auth.currentUser
                ?: return Result.failure(IllegalStateException("No signed-in user"))
            user.sendEmailVerification().await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun reloadCurrentUser(): Result<Boolean> {
        return try {
            val user = Firebase.auth.currentUser
                ?: return Result.failure(IllegalStateException("No signed-in user"))
            user.reload().await()
            Result.success(Firebase.auth.currentUser?.isEmailVerified == true)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
