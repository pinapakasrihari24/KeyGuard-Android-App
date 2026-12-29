package com.keyguard.vault

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.view.autofill.AutofillId
import android.view.autofill.AutofillManager
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity

class AutofillAuthActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)

        val repository = VaultRepository(this)
        val usernameId: AutofillId? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_USERNAME_ID, AutofillId::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_USERNAME_ID)
        }
        val passwordId: AutofillId? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_PASSWORD_ID, AutofillId::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_PASSWORD_ID)
        }
        val webDomain = intent.getStringExtra(EXTRA_WEB_DOMAIN)

        setContent {
            KeyGuardVaultTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = VaultColors.NavyDeep) {
                    MasterPasswordAuthScreen(
                        repository = repository,
                        activity = this,
                        onUnlocked = {
                            val response = KeyGuardAutofillService.buildFillResponse(
                                context = this,
                                logins = VaultSessionBridge.getUnlockedLogins(),
                                usernameId = usernameId,
                                passwordId = passwordId,
                                webDomain = webDomain
                            )
                            val reply = Intent().apply {
                                putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, response)
                            }
                            setResult(Activity.RESULT_OK, reply)
                            finish()
                        }
                    )
                }
            }
        }
    }

    companion object {
        const val EXTRA_USERNAME_ID = "extra_username_id"
        const val EXTRA_PASSWORD_ID = "extra_password_id"
        const val EXTRA_WEB_DOMAIN = "extra_web_domain"
    }
}
