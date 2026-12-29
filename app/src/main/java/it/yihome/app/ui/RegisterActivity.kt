package it.yihome.app.ui

import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.textfield.TextInputLayout
import it.yihome.app.R
import it.yihome.app.core.AppGraph
import it.yihome.app.core.Constants
import it.yihome.app.core.Regions
import it.yihome.app.core.RegisterPayload
import it.yihome.app.core.friendlyMessage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class RegisterActivity : AppCompatActivity() {
    private lateinit var firstNameField: TextInputLayout
    private lateinit var lastNameField: TextInputLayout
    private lateinit var emailField: TextInputLayout
    private lateinit var mobileField: TextInputLayout
    private lateinit var passwordField: TextInputLayout
    private lateinit var confirmField: TextInputLayout
    private lateinit var termsCheck: MaterialCheckBox
    private lateinit var formButton: MaterialButton
    private lateinit var errorText: android.widget.TextView
    private lateinit var successText: android.widget.TextView
    private lateinit var progressRow: View
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppGraph.init(this)
        enableEdgeToEdge(lightSystemBars = true)
        setContentView(buildScreen())
    }

    private fun buildScreen(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(color(R.color.app_background)) }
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
            setPadding(dp(20), dp(28), dp(20), dp(24))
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
        back.setOnClickListener { finish() }
        top.addView(back)
        top.addView(
            txt("Crea account", 22f, R.color.text_primary, bold = true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            },
        )
        page.addView(
            top,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        page.addView(
            txt(
                "Registrati sul gateway YI della tua regione. Dopo la creazione potresti dover confermare l'email.",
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

        val nameRow = hbox(gravity = Gravity.TOP)
        firstNameField = field("Nome")
        lastNameField = field("Cognome")
        nameRow.add(firstNameField, width = 0, end = 5, weight = 1f)
        nameRow.add(lastNameField, width = 0, start = 5, weight = 1f)
        body.add(nameRow, top = 2)

        emailField = field("Email", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        body.add(emailField, top = 10)
        mobileField = field("Telefono (opzionale)", InputType.TYPE_CLASS_PHONE)
        body.add(mobileField, top = 10)

        body.add(txt("Paese / regione del server", 12.5f, R.color.text_secondary), top = 14)
        val countries = Regions.countries
        val currentCountry = AppGraph.store.currentCountry
        val selectedIndex = countries.indexOfFirst { it.country == currentCountry.country }.coerceAtLeast(0)
        val countrySpinner = spinner(
            countries.map { "${it.countryName} (${it.dialCode}) • ${Constants.regionLabel(it.server)}" },
            selectedIndex,
        )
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
        body.add(countrySpinner, top = 4)

        passwordField = field("Password (almeno 6 caratteri)", password = true)
        body.add(passwordField, top = 14)
        confirmField = field("Conferma password", password = true)
        body.add(confirmField, top = 10)

        termsCheck = MaterialCheckBox(this).apply {
            text = "Accetto i termini di servizio e l'informativa privacy di YI."
            textSize = 13f
            setTextColor(color(R.color.text_secondary))
            setPadding(dp(4), dp(12), dp(4), dp(4))
        }
        body.add(termsCheck, top = 10)

        errorText = txt("", 13f, R.color.error).apply { visibility = View.GONE }
        body.add(errorText, top = 8)
        successText = txt("", 13f, R.color.success).apply { visibility = View.GONE }
        body.add(successText, top = 8)
        progressRow = loadingView("Creazione account...").apply { visibility = View.GONE }
        body.add(progressRow, top = 8)

        formButton = button("Registrati", primary = true)
        formButton.setOnClickListener { submit() }
        body.add(formButton, top = 10)

        val note = txt(
            "La registrazione viene inviata direttamente al gateway YI della regione scelta.",
            12f,
            R.color.text_tertiary,
        )
        body.add(note, top = 10)

        card.addView(body)
        page.addView(
            card,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(16) },
        )
        return root
    }

    private fun submit() {
        if (busy) return
        val firstName = firstNameField.value()
        val lastName = lastNameField.value()
        val email = emailField.value()
        val mobile = mobileField.value()
        val password = passwordField.edit().text?.toString().orEmpty()
        val confirm = confirmField.edit().text?.toString().orEmpty()
        if (firstName.isBlank() || lastName.isBlank()) {
            showError("Inserisci nome e cognome.")
            return
        }
        if (email.isBlank() || !email.contains("@")) {
            showError("Inserisci un indirizzo email valido.")
            return
        }
        if (password.length < 6) {
            showError("Usa una password di almeno 6 caratteri.")
            return
        }
        if (password != confirm) {
            showError("Le due password non coincidono.")
            return
        }
        if (!termsCheck.isChecked) {
            showError("Accetta i termini e l'informativa privacy per continuare.")
            return
        }
        hideKeyboard()
        setBusy(true)
        errorText.visibility = View.GONE
        successText.visibility = View.GONE
        val country = AppGraph.store.currentCountry
        lifecycleScope.launch {
            try {
                AppGraph.api.register(
                    RegisterPayload(
                        firstName = firstName,
                        lastName = lastName,
                        account = email,
                        mobile = mobile,
                        mobileRegion = country.dialCode,
                        password = password,
                        country = country.country,
                        language = Constants.defaultLanguage(),
                    ),
                )
                progressRow.visibility = View.GONE
                successText.text =
                    "Account creato. Se YI richiede la verifica email, confermala prima di accedere."
                successText.visibility = View.VISIBLE
                delay(1800)
                finish()
            } catch (error: Exception) {
                setBusy(false)
                showError(error.friendlyMessage())
            }
        }
    }

    private fun setBusy(value: Boolean) {
        busy = value
        formButton.isEnabled = !value
        progressRow.visibility = if (value) View.VISIBLE else View.GONE
    }

    private fun showError(message: String) {
        errorText.text = message
        errorText.visibility = View.VISIBLE
    }
}
