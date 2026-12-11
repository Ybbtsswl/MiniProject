package com.example.miniproject.repository

import com.example.miniproject.SupabaseClient
import com.example.miniproject.data.AuthRequest
import com.example.miniproject.data.Profile
import com.example.miniproject.offline.OfflineSync
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.OtpType
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Locale

sealed interface AuthOutcome {
    data object SignedIn : AuthOutcome
    data object RegistrationOtpRequired : AuthOutcome
}

class AuthRepository(
    private val profileRepository: ProfileRepository = ProfileRepository()
) {
    private val supabase = SupabaseClient.instance

    suspend fun authenticate(request: AuthRequest): Result<AuthOutcome> {
        if (!request.isRegister && OfflineSync.ready && !OfflineSync.isOnlineNow() &&
            OfflineSync.verifyOfflineLogin(request.email, request.password)
        ) {
            return Result.success(AuthOutcome.SignedIn)
        }
        return try {
            val normalizedEmail = request.email
                .replace("\u00A0", "")
                .replace("\u200B", "")
                .trim()
                .lowercase(Locale.ROOT)

            if (request.isRegister) {
                supabase.auth.signUpWith(Email) {
                    email = normalizedEmail
                    password = request.password
                    data = buildJsonObject {
                        put("full_name", request.name)
                    }
                }

                // With email confirmation enabled, signUpWith sends the code but
                // does not create an active session yet. The profile is created
                // only after the user enters a valid OTP.
                Result.success(AuthOutcome.RegistrationOtpRequired)
            } else {
                supabase.auth.signInWith(Email) {
                    email = normalizedEmail
                    password = request.password
                }

                val user = supabase.auth.currentUserOrNull()
                    ?: error("Login succeeded but no user session was returned")

                // Keep the authenticated user associated with the local cache.
                // Supabase persists this session on the device, so a previously
                // signed-in user can reopen the app and continue offline.
                OfflineSync.rememberUser(user.id)
                OfflineSync.saveOfflineLogin(user.id, normalizedEmail, request.password)

                // Read the profile after login so the account data is verified and available.
                profileRepository.getById(user.id).getOrThrow()
                Result.success(AuthOutcome.SignedIn)
            }
        } catch (error: Exception) {
            // The network monitor can briefly report online while the actual
            // Supabase request fails (for example, DNS is unavailable). Try
            // the encrypted local account record before showing the network
            // error to the user.
            if (!request.isRegister && OfflineSync.ready &&
                OfflineSync.verifyOfflineLogin(request.email, request.password)
            ) {
                return Result.success(AuthOutcome.SignedIn)
            }
            // Do not save or compare plaintext passwords. If Supabase has a
            // persisted session, allow the same account to continue offline;
            // otherwise an offline login must fail safely.
            if (!request.isRegister && OfflineSync.ready && !OfflineSync.isOnlineNow() &&
                supabase.auth.currentSessionOrNull() != null
            ) {
                val user = supabase.auth.currentUserOrNull()
                val normalizedEmail = request.email.trim().lowercase(Locale.ROOT)
                val cachedProfile = user?.id?.let { OfflineSync.readProfile(it) }
                if (user != null && cachedProfile?.email?.equals(normalizedEmail, ignoreCase = true) == true) {
                    OfflineSync.rememberUser(user.id)
                    return Result.success(AuthOutcome.SignedIn)
                }
            }
            Result.failure(error)
        }
    }

    suspend fun verifyRegistrationOtp(
        email: String,
        token: String,
        name: String
    ): Result<Unit> {
        return try {
            supabase.auth.verifyEmailOtp(
                type = OtpType.Email.SIGNUP,
                email = email,
                token = token
            )

            val user = supabase.auth.currentUserOrNull()
                ?: error("OTP verified but no user session was returned")

            profileRepository.upsert(
                Profile(
                    id = user.id,
                    fullName = name,
                    email = email
                )
            ).getOrThrow()

            Result.success(Unit)
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    suspend fun resendRegistrationOtp(email: String): Result<Unit> {
        return try {
            supabase.auth.resendEmail(OtpType.Email.SIGNUP, email)
            Result.success(Unit)
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    suspend fun requestPasswordRecovery(email: String): Result<Unit> {
        return try {
            val normalizedEmail = email.trim().lowercase(Locale.ROOT)
            // The RPC is only an optional account check. A decoding issue must
            // not prevent the actual Supabase recovery request from running.
            val emailExists = runCatching {
                supabase.postgrest.rpc(
                    "email_exists_for_recovery",
                    parameters = buildJsonObject { put("email_input", normalizedEmail) }
                ).decodeSingle<Boolean>()
            }.getOrNull()

            if (emailExists == false) {
                error("Email not found. Please check the email address and try again.")
            }

            // This sends the recovery email/OTP through Supabase Auth.
            supabase.auth.resetPasswordForEmail(normalizedEmail)
            Result.success(Unit)
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    suspend fun verifyRecoveryOtp(email: String, token: String): Result<Unit> {
        return try {
            supabase.auth.verifyEmailOtp(
                type = OtpType.Email.RECOVERY,
                email = email,
                token = token
            )
            Result.success(Unit)
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    suspend fun updateRecoveredPassword(password: String): Result<Unit> {
        return try {
            supabase.auth.updateUser { this.password = password }
            // Force the user to log in again with the new password.
            supabase.auth.signOut()
            Result.success(Unit)
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    suspend fun updatePassword(password: String): Result<Unit> {
        return try {
            supabase.auth.updateUser { this.password = password }
            Result.success(Unit)
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    suspend fun deleteAccount(): Result<Unit> {
        return try {
            supabase.postgrest.rpc("delete_my_account")
            supabase.auth.signOut()
            OfflineSync.clearOfflineLogin()
            Result.success(Unit)
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
}
