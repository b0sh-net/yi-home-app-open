package it.yihome.app.ui

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputLayout
import it.yihome.app.R
import it.yihome.app.core.AppGraph
import it.yihome.app.core.friendlyMessage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class ResetActivity : BaseActivity() {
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
        val back = iconButton(R.drawable.ic_arrow_back, getString(R.string.action_back))
        back.setOnClickListener {
            if (busy) return@setOnClickListener
            if (step == 2) {
                step = 1
                render()
            } else finish()
        }
        top.addView(back)
        top.addView(
            txt(getString(R.string.reset_title), 22f, R.color.text_primary, bold = true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            },
        )
        page.addView(top)
        page.addView(
            txt(
                getString(if (step == 1) R.string.reset_subtitle_step1 else R.string.reset_subtitle_step2),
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
            val accountField = field(getString(R.string.hint_account))
            accountField.setValue(accountValue)
            body.add(accountField, top = 2)
            body.add(localError, top = 10)
            body.add(localProgress, top = 10)
            button = button(getString(R.string.action_send_code), primary = true)
            button.setOnClickListener {
                if (busy) return@setOnClickListener
                val account = accountField.value()
                if (account.isBlank()) {
                    showError(getString(R.string.reset_error_account))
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
                txt(getString(R.string.title_account), 12.5f, R.color.text_secondary),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            accountRow.addView(txt(accountValue, 13f, R.color.text_primary, bold = true))
            body.add(accountRow, top = 2)

            val codeField = field(getString(R.string.hint_code))
            body.add(codeField, top = 12)
            val newPasswordField = field(getString(R.string.hint_new_password_min), password = true)
            body.add(newPasswordField, top = 10)
            val confirmField = field(getString(R.string.hint_confirm_new_password), password = true)
            body.add(confirmField, top = 10)
            body.add(localError, top = 10)
            body.add(localSuccess, top = 10)
            body.add(localProgress, top = 10)

            button = button(getString(R.string.action_reset_password), primary = true)
            button.setOnClickListener {
                if (busy) return@setOnClickListener
                val code = codeField.value()
                val password = newPasswordField.edit().text?.toString().orEmpty()
                val confirm = confirmField.edit().text?.toString().orEmpty()
                if (code.isBlank()) {
                    showError(getString(R.string.reset_error_code))
                    return@setOnClickListener
                }
                if (password.length < 6) {
                    showError(getString(R.string.reset_error_password_short))
                    return@setOnClickListener
                }
                if (password != confirm) {
                    showError(getString(R.string.reset_error_mismatch))
                    return@setOnClickListener
                }
                hideKeyboard()
                setBusy(true)
                localSuccess.visibility = View.GONE
                lifecycleScope.launch {
                    try {
                        AppGraph.api.resetPassword(accountValue, code, password)
                        localProgress.visibility = View.GONE
                        localSuccess.text = getString(R.string.reset_success)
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

            val changeAccount = button(getString(R.string.action_change_account), primary = false)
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
            findText(progress)?.text = getString(if (step == 1) R.string.reset_progress_send else R.string.reset_progress_update)
            progress.visibility = if (value) View.VISIBLE else View.GONE
        }
    }

    private fun showError(message: String) {
        successText?.visibility = View.GONE
        errorText?.text = message
        errorText?.visibility = View.VISIBLE
    }
}
