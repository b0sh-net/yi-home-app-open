package it.yihome.app.ui

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputLayout
import it.yihome.app.R
import it.yihome.app.core.AppGraph
import it.yihome.app.core.friendlyMessage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class ResetActivity : AppCompatActivity() {
    private lateinit var root: FrameLayout
    private var step = 1
    private var accountValue = ""
    private var busy = false
    private var errorText: android.widget.TextView? = null
    private var successText: android.widget.TextView? = null
    private var progressRow: View? = null
    private var actionButton: MaterialButton? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppGraph.init(this)
        enableEdgeToEdge(lightSystemBars = true)
        root = FrameLayout(this).apply { setBackgroundColor(color(R.color.app_background)) }
        root.applySafeArea(true)
        setContentView(root)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (busy) return
                if (step == 2) {
                    step = 1
                    render()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
        render()
    }

    private fun render() {
        root.removeAllViews()
        val scroll = ScrollView(this).apply { isFillViewport = true }
        root.addView(
            scroll,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }
        scroll.addView(
            page,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

        val top = hbox()
        val back = iconButton(R.drawable.ic_arrow_back, "Indietro")
        back.setOnClickListener {
            if (busy) return@setOnClickListener
            if (step == 2) {
                step = 1
                render()
            } else finish()
        }
        top.addView(back)
        top.addView(
            txt("Recupera password", 22f, R.color.text_primary, bold = true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            },
        )
        page.addView(top)
        page.addView(
            txt(
                if (step == 1) {
                    "Inserisci l'email o il numero associato all'account: ti invieremo un codice di verifica."
                } else {
                    "Inserisci il codice ricevuto e scegli una nuova password."
                },
                13.5f,
                R.color.text_secondary,
            ),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) },
        )

        val card = card(18, 20)
        val body = vbox()
        val localError = txt("", 13f, R.color.error).apply { visibility = View.GONE }
        val localSuccess = txt("", 13f, R.color.success).apply { visibility = View.GONE }
        val localProgress = loadingView("").apply { visibility = View.GONE }
        errorText = localError
        successText = localSuccess
        progressRow = localProgress

        val button: MaterialButton
        if (step == 1) {
            val accountField = field("Email o numero di telefono")
            accountField.setValue(accountValue)
            body.add(accountField, top = 2)
            body.add(localError, top = 10)
            body.add(localProgress, top = 10)
            button = button("Invia codice", primary = true)
            button.setOnClickListener {
                if (busy) return@setOnClickListener
                val account = accountField.value()
                if (account.isBlank()) {
                    showError("Inserisci l'email o il numero associato all'account.")
                    return@setOnClickListener
                }
                hideKeyboard()
                setBusy(true)
                lifecycleScope.launch {
                    try {
                        AppGraph.api.requestPasswordReset(account)
                        accountValue = account
                        step = 2
                        busy = false
                        render()
                    } catch (error: Exception) {
                        setBusy(false)
                        showError(error.friendlyMessage())
                    }
                }
            }
            body.add(button, top = 14)
        } else {
            val accountRow = hbox()
            accountRow.addView(
                txt("Account", 12.5f, R.color.text_secondary),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            accountRow.addView(txt(accountValue, 13f, R.color.text_primary, bold = true))
            body.add(accountRow, top = 2)

            val codeField = field("Codice di verifica")
            body.add(codeField, top = 12)
            val newPasswordField = field("Nuova password (almeno 6 caratteri)", password = true)
            body.add(newPasswordField, top = 10)
            val confirmField = field("Conferma nuova password", password = true)
            body.add(confirmField, top = 10)
            body.add(localError, top = 10)
            body.add(localSuccess, top = 10)
            body.add(localProgress, top = 10)

            button = button("Reimposta password", primary = true)
            button.setOnClickListener {
                if (busy) return@setOnClickListener
                val code = codeField.value()
                val password = newPasswordField.edit().text?.toString().orEmpty()
                val confirm = confirmField.edit().text?.toString().orEmpty()
                if (code.isBlank()) {
                    showError("Inserisci il codice di verifica ricevuto.")
                    return@setOnClickListener
                }
                if (password.length < 6) {
                    showError("Usa una nuova password di almeno 6 caratteri.")
                    return@setOnClickListener
                }
                if (password != confirm) {
                    showError("Le due nuove password non coincidono.")
                    return@setOnClickListener
                }
                hideKeyboard()
                setBusy(true)
                localSuccess.visibility = View.GONE
                lifecycleScope.launch {
                    try {
                        AppGraph.api.resetPassword(accountValue, code, password)
                        localProgress.visibility = View.GONE
                        localSuccess.text = "Password aggiornata. Ora puoi accedere."
                        localSuccess.visibility = View.VISIBLE
                        delay(1500)
                        finish()
                    } catch (error: Exception) {
                        setBusy(false)
                        showError(error.friendlyMessage())
                    }
                }
            }
            body.add(button, top = 14)

            val changeAccount = button("Cambia account", primary = false)
            changeAccount.setOnClickListener {
                if (busy) return@setOnClickListener
                step = 1
                render()
            }
            body.add(changeAccount, top = 10)
        }
        actionButton = button
        card.addView(body)
        page.addView(
            card,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(18) },
        )
    }

    private fun setBusy(value: Boolean) {
        busy = value
        actionButton?.isEnabled = !value
        val progress = progressRow
        if (progress != null) {
            fun findText(view: View): android.widget.TextView? {
                if (view is android.widget.TextView) return view
                if (view is ViewGroup) {
                    for (i in 0 until view.childCount) {
                        findText(view.getChildAt(i))?.let { return it }
                    }
                }
                return null
            }
            findText(progress)?.text = if (step == 1) "Invio del codice..." else "Aggiornamento password..."
            progress.visibility = if (value) View.VISIBLE else View.GONE
        }
    }

    private fun showError(message: String) {
        successText?.visibility = View.GONE
        errorText?.text = message
        errorText?.visibility = View.VISIBLE
    }
}
