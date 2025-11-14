package com.example.quincyedgepaced.auth

import android.content.Context
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.signin.GoogleSignIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// OAuth scope for Drive "file" access (only files the app creates)
private const val OAUTH_SCOPE = "oauth2:https://www.googleapis.com/auth/drive.file"

object Auth {
    /** Returns a fresh OAuth access token for Drive (call off the main thread). */
    suspend fun driveAccessToken(ctx: Context): String = withContext(Dispatchers.IO) {
        val acct = GoogleSignIn.getLastSignedInAccount(ctx)
            ?: error("Not signed in to Google")
        val account = acct.account ?: error("No Google account on device")
        GoogleAuthUtil.getToken(ctx, account, OAUTH_SCOPE)
    }
}
