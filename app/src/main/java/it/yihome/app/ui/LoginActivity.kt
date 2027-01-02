package it.yihome.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.lifecycle.lifecycleScope
import it.yihome.app.R
import it.yihome.app.core.AppGraph
import it.yihome.app.core.Constants
import it.yihome.app.core.Regions
import it.yihome.app.core.Session
import it.yihome.app.core.friendlyMessage
import kotlinx.coroutines.launch

class LoginActivity : BaseActivity() {
    private lateinit var accountField: com.google.android.material.textfield.TextInputLayout
    private lateinit var passwordField: com.google.android.material.textfield.TextInputLayout
    private lateinit var errorText: android.widget.TextView
    private lateinit var progressRow: View
    private lateinit var loginButton: com.google.android.material.button.MaterialButton
    private lateinit var countrySpinner: android.widget.Spinner
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppGraph.init(this)
        enableEdgeToEdge(lightSystemBars = true)
        if (AppGraph.store.isAuthenticated) {
            openMain()
            return
        }
        AppGraph.resetCaches()
        setContentView(buildScreen())
    }

    private fun buildScreen(): View {
        val root = FrameLayout(this).apply {
            setBackgroundColor(color(R.color.app_background))
        }
        root.applySafeArea(true)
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
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(32), dp(20), dp(24))
        }
        scroll.addView(
            page,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

        page.addView(brandMark(64))
        page.addView(
            txt(getString(R.string.app_name), 28f, R.color.text_primary, bold = true).apply {
                gravity = Gravity.CENTER
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(14) },
        )
        page.addView(
            txt(getString(R.string.app_tagline), 14.5f, R.color.text_secondary).apply {
                gravity = Gravity.CENTER
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(4) },
        )

        val card = card(20, 20)
        val body = vbox()
        body.add(txt(getString(R.string.login_title), 21f, R.color.text_primary, bold = true))
        body.add(txt(getString(R.string.login_subtitle), 13.5f, R.color.text_secondary), top = 4)

        body.add(txt(getString(R.string.hint_country), 12.5f, R.color.text_secondary), top = 18)
        val countries = Regions.countries
        val currentCountry = AppGraph.store.currentCountry
        val selectedIndex = countries.indexOfFirst { it.country == currentCountry.country }.coerceAtLeast(0)
        val labels = countries.map { getString(R.string.country_spinner_format, it.countryName, it.dialCode, Constants.regionLabel(it.server)) }
        countrySpinner = spinner(labels, selectedIndex)
        countrySpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long,
            ) {
                countries.getOrNull(position)?.let { AppGraph.store.setCountry(it) }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        body.add(countrySpinner, top = 6)

        accountField = field(getString(R.string.hint_account))
        body.add(accountField, top = 14)
        passwordField = field(getString(R.string.hint_password), password = true)
        body.add(passwordField, top = 10)

        errorText = txt("", 13f, R.color.error).apply { visibility = View.GONE }
        body.add(errorText, top = 10)

        progressRow = loadingView(getString(R.string.login_progress)).apply { visibility = View.GONE }
        body.add(progressRow, top = 10)

        loginButton = button(getString(R.string.action_login), primary = true)
        loginButton.setOnClickListener { submit() }
        body.add(loginButton, top = 16)

        val registerButton = button(getString(R.string.action_register), primary = false)
        registerButton.setOnClickListener {
            startActivity(Intent(this, RegisterActivity::class.java))
        }
        body.add(registerButton, top = 10)

        val forgot = txt(getString(R.string.action_forgot), 13.5f, R.color.brand_primary, bold = true).apply {
            gravity = Gravity.CENTER
            isClickable = true
            setPadding(dp(8), dp(12), dp(8), dp(8))
            background = rippleDrawable(true)
            setOnClickListener { startActivity(Intent(this@LoginActivity, ResetActivity::class.java)) }
        }
        body.add(forgot, top = 6)

        card.addView(body)
        page.addView(
            card,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(24) },
        )
        page.addView(
            txt(getString(R.string.login_privacy_note), 12f, R.color.text_tertiary).apply {
                gravity = Gravity.CENTER
                setLineSpacing(0f, 1.2f)
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(16) },
        )
        return root
    }

    private fun submit() {
        if (busy) return
        val account = accountField.value()
        val password = passwordField.edit().text?.toString().orEmpty()
        if (account.isBlank()) {
            showError(getString(R.string.login_error_account_required))
            return
        }
        if (password.isBlank()) {
            showError(getString(R.string.login_error_password_required))
            return
        }
        hideKeyboard()
        setBusy(true)
        errorText.visibility = View.GONE
        lifecycleScope.launch {
            try {
                val result = AppGraph.api.login(account, password)
                val region = AppGraph.store.currentCountry
                AppGraph.store.setSession(
                    Session(
                        userId = result.userId,
                        token = result.token,
                        tokenSecret = result.tokenSecret,
                        account = result.account.ifBlank { account },
                        name = result.name,
                        email = result.email,
                        mobile = result.mobile,
                        avatar = result.avatar,
                        country = region.country,
                        server = region.server,
                        aiOptionFlag = result.aiOptionFlag,
                        raw = result.raw,
                    ),
                )
                AppGraph.resetCaches()
                openMain()
            } catch (error: Exception) {
                setBusy(false)
                showError(error.friendlyMessage())
            }
        }
    }

    private fun setBusy(value: Boolean) {
        busy = value
        loginButton.isEnabled = !value
        progressRow.visibility = if (value) View.VISIBLE else View.GONE
    }

    private fun showError(message: String) {
        errorText.text = message
        errorText.visibility = View.VISIBLE
    }

    private fun openMain() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}
