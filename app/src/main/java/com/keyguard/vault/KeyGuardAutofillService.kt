package com.keyguard.vault

import android.app.PendingIntent
import android.app.assist.AssistStructure
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import android.view.View
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews

class KeyGuardAutofillService : AutofillService() {

    data class ParsedFields(
        var usernameId: AutofillId? = null,
        var passwordId: AutofillId? = null,
        var webDomain: String? = null
    )

    @Suppress("DEPRECATION")
    override fun onFillRequest(
        request: FillRequest,
        cancellationSignal: CancellationSignal,
        callback: FillCallback
    ) {
        val structure = request.fillContexts.lastOrNull()?.structure ?: run {
            callback.onSuccess(null)
            return
        }

        val fields = parseStructure(structure)
        val ids = listOfNotNull(fields.usernameId, fields.passwordId)
        if (ids.isEmpty()) {
            callback.onSuccess(null)
            return
        }

        val logins = VaultSessionBridge.getUnlockedLogins()
        if (logins.isEmpty()) {
            // Vault is locked: offer Interactive Autofill Unlock via AutofillAuthActivity
            val authIntent = Intent(this, AutofillAuthActivity::class.java).apply {
                putExtra(AutofillAuthActivity.EXTRA_USERNAME_ID, fields.usernameId)
                putExtra(AutofillAuthActivity.EXTRA_PASSWORD_ID, fields.passwordId)
                putExtra(AutofillAuthActivity.EXTRA_WEB_DOMAIN, fields.webDomain)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val sender = PendingIntent.getActivity(this, 1001, authIntent, flags).intentSender

            val presentation = RemoteViews(packageName, R.layout.autofill_item).apply {
                setTextViewText(R.id.autofill_title, "Unlock KeyGuard Vault")
                setTextViewText(R.id.autofill_subtitle, "Tap to authenticate & autofill")
            }

            val response = FillResponse.Builder()
                .setAuthentication(ids.toTypedArray(), sender, presentation)
                .build()
            callback.onSuccess(response)
            return
        }

        callback.onSuccess(buildFillResponse(this, logins, fields.usernameId, fields.passwordId, fields.webDomain))
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        callback.onSuccess()
    }

    companion object {
        fun parseStructure(structure: AssistStructure): ParsedFields {
            val fields = ParsedFields()
            for (i in 0 until structure.windowNodeCount) {
                traverseNode(structure.getWindowNodeAt(i).rootViewNode, fields)
            }
            return fields
        }

        private fun traverseNode(node: AssistStructure.ViewNode, fields: ParsedFields) {
            if (!node.webDomain.isNullOrBlank()) {
                fields.webDomain = node.webDomain
            }
            val hints = node.autofillHints.orEmpty().map { it.lowercase() }
            val hintText = node.hint?.lowercase().orEmpty()
            val idEntry = node.idEntry?.lowercase().orEmpty()

            val isPassword = hints.any { it.contains(View.AUTOFILL_HINT_PASSWORD) || it.contains("password") } ||
                hintText.contains("password") || idEntry.contains("password")
            val isUsername = hints.any {
                it.contains(View.AUTOFILL_HINT_USERNAME) ||
                    it.contains(View.AUTOFILL_HINT_EMAIL_ADDRESS) ||
                    it.contains("email") || it.contains("user")
            } || hintText.contains("email") || hintText.contains("username") || idEntry.contains("email")

            val autofillId = node.autofillId
            if (autofillId != null) {
                if (isPassword && fields.passwordId == null) fields.passwordId = autofillId
                else if (isUsername && fields.usernameId == null) fields.usernameId = autofillId
            }

            for (i in 0 until node.childCount) {
                traverseNode(node.getChildAt(i), fields)
            }
        }

        @Suppress("DEPRECATION")
        fun buildFillResponse(
            context: Context,
            logins: List<LoginCredential>,
            usernameId: AutofillId?,
            passwordId: AutofillId?,
            webDomain: String?
        ): FillResponse? {
            if (logins.isEmpty()) return null
            val domain = webDomain?.lowercase().orEmpty()
            val matching = if (domain.isNotBlank()) {
                logins.filter {
                    it.websiteOrApp.lowercase().contains(domain) ||
                        it.title.lowercase().contains(domain)
                }.ifEmpty { logins.take(6) }
            } else {
                logins.take(6)
            }

            val builder = FillResponse.Builder()
            matching.forEach { cred ->
                val presentation = RemoteViews(context.packageName, R.layout.autofill_item).apply {
                    setTextViewText(R.id.autofill_title, cred.title)
                    setTextViewText(R.id.autofill_subtitle, cred.username)
                }
                val ds = Dataset.Builder(presentation)
                usernameId?.let { ds.setValue(it, AutofillValue.forText(cred.username)) }
                passwordId?.let { ds.setValue(it, AutofillValue.forText(cred.password)) }
                builder.addDataset(ds.build())
            }
            return builder.build()
        }
    }
}
