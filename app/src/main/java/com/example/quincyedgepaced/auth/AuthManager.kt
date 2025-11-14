package com.example.quincyedgepaced.auth

import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInClient
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.Scope
import com.google.api.client.googleapis.extensions.android.gms.auth.GoogleAccountCredential
import com.google.api.client.http.javanet.NetHttpTransport
import com.google.api.client.json.gson.GsonFactory
import com.google.api.services.drive.Drive
import com.google.api.services.drive.DriveScopes

object AuthManager {

    // If you need ID token for a backend, set your web client id and uncomment .requestIdToken()
    private const val WEB_CLIENT_ID = "" // optional

    private val DRIVE_SCOPES = arrayOf(DriveScopes.DRIVE_FILE)

    fun signInClient(context: Context): GoogleSignInClient {
        val builder = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestScopes(Scope(DriveScopes.DRIVE_FILE))
        if (WEB_CLIENT_ID.isNotEmpty()) {
            builder.requestIdToken(WEB_CLIENT_ID)
        }
        return GoogleSignIn.getClient(context, builder.build())
    }

    fun lastAccount(context: Context): GoogleSignInAccount? =
        GoogleSignIn.getLastSignedInAccount(context)?.takeIf {
            GoogleSignIn.hasPermissions(it, Scope(DriveScopes.DRIVE_FILE))
        }

    fun isSignedIn(context: Context): Boolean = lastAccount(context) != null

    /** Build Drive REST v3 service for the signed-in account (or null if not signed in). */
    fun buildDriveService(context: Context): Drive? {
        val acct = lastAccount(context) ?: return null
        val credential = GoogleAccountCredential.usingOAuth2(context, DRIVE_SCOPES.toList()).apply {
            selectedAccount = acct.account
        }
        return Drive.Builder(
            NetHttpTransport(),
            GsonFactory.getDefaultInstance(),
            credential
        ).setApplicationName("QuincyEdgePaced").build()
    }

    fun signOut(context: Context) = signInClient(context).signOut()

    /** Convenience: start the Google Sign-In intent. */
    fun signInIntent(context: Context): Intent = signInClient(context).signInIntent
}
