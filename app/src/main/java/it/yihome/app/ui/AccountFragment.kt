package it.yihome.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import it.yihome.app.R
import it.yihome.app.core.AppGraph
import it.yihome.app.core.Constants
import it.yihome.app.core.Formatters
import it.yihome.app.core.Regions
import it.yihome.app.core.ServerRegion
import it.yihome.app.core.ShareInvite
import it.yihome.app.core.UserProfile
import it.yihome.app.core.friendlyMessage
import it.yihome.app.notifications.EventNotificationScheduler
import it.yihome.app.notifications.EventNotifications
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class AccountFragment : Fragment() {
    private lateinit var avatarImage: ImageView
    private lateinit var nameLabel: TextView
    private lateinit var contactLabel: TextView
    private lateinit var accountMetaLabel: TextView
    private lateinit var profileLoadingRow: View
    private lateinit var profileErrorText: TextView
    private lateinit var profileRetryButton: MaterialButton
    private lateinit var firstNameField: TextInputLayout
    private lateinit var lastNameField: TextInputLayout
    private lateinit var mobileField: TextInputLayout
    private lateinit var avatarField: TextInputLayout
    private lateinit var aiSwitch: SwitchCompat
    private lateinit var saveButton: MaterialButton
    private lateinit var currentPasswordField: TextInputLayout
    private lateinit var newPasswordField: TextInputLayout
    private lateinit var confirmPasswordField: TextInputLayout
    private lateinit var changePasswordButton: MaterialButton
    private lateinit var sharesContainer: LinearLayout
    private lateinit var sharesLoadingRow: View
    private lateinit var sharesErrorText: TextView
    private lateinit var eventNotifySwitch: SwitchCompat

    private var suppressNotifyToggle = false
    private var profile: UserProfile? = null
    private var profileLoading = false
    private var profileSaving = false
    private var passwordBusy = false
    private var sharesLoading = false

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val ctx = context ?: return@registerForActivityResult
        if (granted) {
            EventNotificationScheduler.enable(ctx)
            setNotifySwitchChecked(true)
            ctx.toast("Notifiche eventi attivate.")
        } else {
            EventNotificationScheduler.disable(ctx)
            setNotifySwitchChecked(false)
            ctx.toast("Permesso notifiche negato. Puoi abilitarlo dalle impostazioni dell'app.")
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        parent: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val context = requireContext()
        val (scroll, content) = context.pageScroll()

        // Intestazione
        val header = context.hbox(android.view.Gravity.CENTER)
        val titleBox = context.vbox()
        titleBox.add(context.txt("Account", 23f, R.color.text_primary, bold = true))
        titleBox.add(
            context.txt(
                "Profilo, sicurezza, condivisioni e gateway YI.",
                13.5f,
                R.color.text_secondary,
            ),
            top = 3,
        )
        header.addView(titleBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val refresh = context.iconButton(R.drawable.ic_refresh, "Aggiorna profilo e condivisioni")
        refresh.setOnClickListener {
            loadProfile()
            loadShares()
        }
        header.addView(refresh)
        content.addView(header)

        // Scheda profilo
        val profileCard = context.card(18)
        val profileBody = context.vbox()
        val profileTop = context.hbox(android.view.Gravity.CENTER)

        val avatarFrame = FrameLayout(context).apply {
            background = context.roundedBg(context.color(R.color.surface_variant), 32)
            clipToOutline = true
        }
        val avatarPlaceholder = ImageView(context).apply {
            setImageResource(R.drawable.ic_person)
            setColorFilter(context.color(R.color.text_tertiary))
            layoutParams = FrameLayout.LayoutParams(context.dp(30), context.dp(30), android.view.Gravity.CENTER)
        }
        avatarFrame.addView(avatarPlaceholder)
        avatarImage = ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        avatarFrame.addView(avatarImage)
        profileTop.addView(avatarFrame, LinearLayout.LayoutParams(context.dp(64), context.dp(64)))

        val identity = context.vbox()
        nameLabel = context.txt("Account YI", 18f, R.color.text_primary, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        contactLabel = context.txt("", 13f, R.color.text_secondary).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        identity.addView(nameLabel)
        identity.addView(contactLabel, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = context.dp(3) })
        profileTop.addView(identity, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = context.dp(14)
        })
        profileBody.addView(profileTop)

        accountMetaLabel = context.txt("", 12f, R.color.text_tertiary)
        profileBody.add(accountMetaLabel, top = 10)
        profileLoadingRow = context.loadingView("Caricamento profilo...").apply { visibility = View.GONE }
        profileBody.add(profileLoadingRow, top = 8)
        profileErrorText = context.txt("", 13f, R.color.error).apply { visibility = View.GONE }
        profileBody.add(profileErrorText, top = 8)
        profileRetryButton = context.button("Riprova", primary = false).apply {
            visibility = View.GONE
            setOnClickListener { loadProfile() }
        }
        profileBody.add(profileRetryButton, width = LinearLayout.LayoutParams.WRAP_CONTENT, top = 8)
        profileBody.add(context.dividerLine(), top = 14, bottom = 6)

        profileBody.add(context.txt("Dati profilo", 14f, R.color.text_primary, bold = true), top = 2)
        val nameRow = context.hbox(android.view.Gravity.TOP)
        firstNameField = context.field("Nome")
        lastNameField = context.field("Cognome")
        nameRow.add(firstNameField, width = 0, end = 5, weight = 1f)
        nameRow.add(lastNameField, width = 0, start = 5, weight = 1f)
        profileBody.add(nameRow, top = 10)
        mobileField = context.field("Telefono", android.text.InputType.TYPE_CLASS_PHONE)
        profileBody.add(mobileField, top = 10)
        avatarField = context.field("URL immagine profilo")
        profileBody.add(avatarField, top = 10)

        aiSwitch = SwitchCompat(context).apply {
            text = "Abilita funzioni AI"
            textSize = 13.5f
            setTextColor(context.color(R.color.text_secondary))
            setPadding(context.dp(2), context.dp(10), context.dp(2), context.dp(4))
        }
        profileBody.add(aiSwitch, top = 4)

        saveButton = context.button("Salva profilo", primary = true)
        saveButton.setOnClickListener { saveProfile() }
        profileBody.add(saveButton, width = LinearLayout.LayoutParams.WRAP_CONTENT, top = 10)

        profileCard.addView(profileBody)
        content.add(profileCard, top = 14, bottom = 12)

        // Sicurezza
        val passwordCard = context.card(18)
        val passwordBody = context.vbox()
        passwordBody.add(context.txt("Cambia password", 16f, R.color.text_primary, bold = true))
        passwordBody.add(
            context.txt(
                "La nuova password viene inviata cifrata (hash) al cloud YI come nell'app originale.",
                13f,
                R.color.text_secondary,
            ),
            top = 4,
        )
        currentPasswordField = context.field("Password attuale", password = true)
        passwordBody.add(currentPasswordField, top = 12)
        newPasswordField = context.field("Nuova password (almeno 6 caratteri)", password = true)
        passwordBody.add(newPasswordField, top = 10)
        confirmPasswordField = context.field("Conferma nuova password", password = true)
        passwordBody.add(confirmPasswordField, top = 10)
        changePasswordButton = context.button("Cambia password", primary = true)
        changePasswordButton.setOnClickListener { changePassword() }
        passwordBody.add(changePasswordButton, width = LinearLayout.LayoutParams.WRAP_CONTENT, top = 12)
        passwordCard.addView(passwordBody)
        content.add(passwordCard, bottom = 12)

        // Gateway / regione
        val gatewayCard = context.card(18)
        val gatewayBody = context.vbox()
        gatewayBody.add(context.txt("Gateway YI", 16f, R.color.text_primary, bold = true))
        gatewayBody.add(
            context.txt(
                "Regione del server usata per l'accesso. Se la cambi, esci e accedi di nuovo per usare il nuovo gateway.",
                13f,
                R.color.text_secondary,
            ),
            top = 4,
        )
        val currentCountry = AppGraph.store.currentCountry
        gatewayBody.add(
            context.txt(
                "Gateway attuale: ${Constants.regionHost(currentCountry.server)} • ${Constants.regionLabel(currentCountry.server)}",
                13f,
                R.color.text_primary,
                bold = true,
            ),
            top = 10,
        )
        val countries = Regions.countries
        val selectedIndex = countries.indexOfFirst { it.country == currentCountry.country }.coerceAtLeast(0)
        val countrySpinner = context.spinner(
            countries.map { "${it.countryName} (${it.dialCode}) • ${Constants.regionLabel(it.server)}" },
            selectedIndex,
        )
        countrySpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: android.widget.AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long,
            ) {
                val chosen = countries.getOrNull(position) ?: return
                if (chosen.country != AppGraph.store.currentCountry.country) {
                    AppGraph.store.setCountry(chosen)
                    context.toast("Regione aggiornata. Esci e accedi di nuovo per usare il nuovo gateway.")
                }
            }

            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }
        gatewayBody.add(countrySpinner, top = 8)
        gatewayCard.addView(gatewayBody)
        content.add(gatewayCard, bottom = 12)

        // Condivisioni
        val sharesCard = context.card(18)
        val sharesBody = context.vbox()
        val sharesHeader = context.hbox()
        sharesHeader.addView(
            context.txt("Condivisioni", 16f, R.color.text_primary, bold = true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        val refreshShares = context.iconButton(
            R.drawable.ic_refresh,
            "Aggiorna condivisioni",
            R.color.brand_primary,
        )
        refreshShares.setOnClickListener { loadShares() }
        sharesHeader.addView(refreshShares)
        sharesBody.addView(sharesHeader)
        sharesBody.add(
            context.txt(
                "Persone con cui condividi le telecamere o inviti di condivisione ricevuti.",
                13f,
                R.color.text_secondary,
            ),
            top = 2,
        )
        sharesLoadingRow = context.loadingView("Caricamento condivisioni...").apply { visibility = View.GONE }
        sharesBody.add(sharesLoadingRow, top = 8)
        sharesErrorText = context.txt("", 13f, R.color.error).apply { visibility = View.GONE }
        sharesBody.add(sharesErrorText, top = 8)
        sharesContainer = context.vbox()
        sharesBody.add(sharesContainer, top = 4)
        sharesCard.addView(sharesBody)
        content.add(sharesCard, bottom = 12)

        // Notifiche nuovi eventi
        val notifyCard = context.card(18)
        val notifyBody = context.vbox()
        notifyBody.add(context.txt("Notifiche eventi", 16f, R.color.text_primary, bold = true))
        notifyBody.add(
            context.txt(
                "Ricevi una notifica quando il cloud YI segnala un nuovo evento, ad esempio un movimento. " +
                    "L'app controlla il cloud ogni 15 minuti in background e più spesso quando è aperta.",
                13f,
                R.color.text_secondary,
            ),
            top = 4,
        )
        eventNotifySwitch = SwitchCompat(context).apply {
            text = "Notifica nuovi eventi"
            textSize = 13.5f
            setTextColor(context.color(R.color.text_secondary))
            setPadding(context.dp(2), context.dp(10), context.dp(2), context.dp(4))
            isChecked = EventNotificationScheduler.isEnabled(context) && EventNotifications.canPost(context)
        }
        eventNotifySwitch.setOnCheckedChangeListener { _, checked ->
            if (suppressNotifyToggle) return@setOnCheckedChangeListener
            val ctx = context
            if (checked) {
                val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(
                        ctx,
                        Manifest.permission.POST_NOTIFICATIONS,
                    ) == PackageManager.PERMISSION_GRANTED
                if (granted) {
                    EventNotificationScheduler.enable(ctx)
                    EventNotifications.ensureChannel(ctx)
                    ctx.toast("Notifiche eventi attivate.")
                } else {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            } else {
                EventNotificationScheduler.disable(ctx)
                ctx.toast("Notifiche eventi disattivate.")
            }
        }
        notifyBody.add(eventNotifySwitch, top = 8)
        notifyCard.addView(notifyBody)
        content.add(notifyCard, bottom = 12)

        // Logout
        val logoutButton = context.button("Esci dall'account", primary = false).apply {
            setTextColor(context.color(R.color.error))
            strokeColor = ColorStateList.valueOf(context.color(R.color.error))
        }
        logoutButton.setOnClickListener { confirmLogout() }
        content.add(logoutButton, top = 2, bottom = 14)

        return scroll
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val session = AppGraph.store.currentSession
        nameLabel.text = Formatters.greetingName(session)
        contactLabel.text = session?.email?.takeIf { it.isNotBlank() }
            ?: session?.mobile?.takeIf { it.isNotBlank() }
            ?: session?.account.orEmpty()
        accountMetaLabel.text = buildMetaLine(session?.userId.orEmpty(), session?.server)
        loadProfile()
        loadShares()
    }

    private fun buildMetaLine(userId: String, server: ServerRegion?): String {
        val region = server ?: AppGraph.store.currentCountry.server
        val idPart = if (userId.isNotBlank()) "ID account: $userId • " else ""
        return "${idPart}Gateway: ${Constants.regionHost(region)}"
    }

    private fun loadProfile() {
        if (profileLoading) return
        profileLoading = true
        profileLoadingRow.visibility = View.VISIBLE
        profileErrorText.visibility = View.GONE
        profileRetryButton.visibility = View.GONE
        saveButton.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = AppGraph.api.getProfile()
                profile = result
                applyProfile(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                profileErrorText.text = error.friendlyMessage()
                profileErrorText.visibility = View.VISIBLE
                profileRetryButton.visibility = View.VISIBLE
            } finally {
                profileLoading = false
                profileLoadingRow.visibility = View.GONE
                saveButton.isEnabled = !profileSaving
            }
        }
    }

    private fun applyProfile(value: UserProfile) {
        val session = AppGraph.store.currentSession
        val combined = listOf(value.firstName, value.lastName)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .trim()
        val displayName = value.name.ifBlank { combined }
            .ifBlank { session?.name.orEmpty() }
            .ifBlank { "Account YI" }
        nameLabel.text = displayName
        val contacts = listOf(value.email, value.mobile)
            .filter { it.isNotBlank() }
            .distinct()
        contactLabel.text = contacts.joinToString(" • ").ifBlank {
            session?.account.orEmpty().ifBlank { "—" }
        }
        accountMetaLabel.text = buildMetaLine(
            value.userId.ifBlank { session?.userId.orEmpty() },
            session?.server,
        )
        firstNameField.setValue(
            value.firstName.ifBlank { displayName.trim().substringBefore(' ', "").takeUnless { it == displayName } ?: "" },
        )
        lastNameField.setValue(
            value.lastName.ifBlank {
                displayName.trim().split(Regex("\\s+")).drop(1).joinToString(" ")
            },
        )
        mobileField.setValue(value.mobile)
        avatarField.setValue(value.avatar)
        aiSwitch.isChecked = value.aiOptionFlag == 1
        avatarImage.loadMedia(
            url = value.avatar,
            key = "",
            maxSize = 256,
            scope = viewLifecycleOwner.lifecycleScope,
        )
    }

    private fun saveProfile() {
        if (profileSaving || profileLoading) return
        val first = firstNameField.value()
        val last = lastNameField.value()
        val mobile = mobileField.value()
        val avatar = avatarField.value()
        if (first.isBlank() && last.isBlank()) {
            requireContext().toast("Inserisci almeno il nome del profilo.")
            return
        }
        val fullName = "$first $last".trim()
        val aiFlag = aiSwitch.isChecked
        profileSaving = true
        saveButton.isEnabled = false
        saveButton.text = "Salvataggio..."
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                AppGraph.api.updateProfile(
                    name = fullName,
                    avatar = avatar,
                    mobile = mobile,
                    firstName = first,
                    lastName = last,
                    aiOptionFlag = aiFlag,
                )
                AppGraph.store.patchSession {
                    it.copy(name = fullName, mobile = mobile, avatar = avatar)
                }
                profile = profile?.copy(
                    name = fullName,
                    firstName = first,
                    lastName = last,
                    mobile = mobile,
                    avatar = avatar,
                    aiOptionFlag = if (aiFlag) 1 else 0,
                )
                nameLabel.text = fullName
                val contacts = listOfNotNull(
                    profile?.email?.takeIf { it.isNotBlank() },
                    mobile.takeIf { it.isNotBlank() },
                ).distinct()
                if (contacts.isNotEmpty()) contactLabel.text = contacts.joinToString(" • ")
                avatarImage.loadMedia(
                    url = avatar,
                    key = "",
                    maxSize = 256,
                    scope = viewLifecycleOwner.lifecycleScope,
                )
                requireContext().toast("Profilo aggiornato.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                requireContext().toast(error.friendlyMessage())
            } finally {
                profileSaving = false
                saveButton.isEnabled = true
                saveButton.text = "Salva profilo"
            }
        }
    }

    private fun changePassword() {
        if (passwordBusy) return
        val current = currentPasswordField.edit().text?.toString().orEmpty()
        val next = newPasswordField.edit().text?.toString().orEmpty()
        val confirm = confirmPasswordField.edit().text?.toString().orEmpty()
        if (current.isBlank() || next.isBlank()) {
            requireContext().toast("Inserisci la password attuale e la nuova password.")
            return
        }
        if (next.length < 6) {
            requireContext().toast("Usa una nuova password di almeno 6 caratteri.")
            return
        }
        if (next != confirm) {
            requireContext().toast("Le due nuove password non coincidono.")
            return
        }
        passwordBusy = true
        changePasswordButton.isEnabled = false
        changePasswordButton.text = "Aggiornamento..."
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                AppGraph.api.changePassword(current, next)
                currentPasswordField.setValue("")
                newPasswordField.setValue("")
                confirmPasswordField.setValue("")
                requireContext().toast("Password aggiornata.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                requireContext().toast(error.friendlyMessage())
            } finally {
                passwordBusy = false
                changePasswordButton.isEnabled = true
                changePasswordButton.text = "Cambia password"
            }
        }
    }

    private fun loadShares() {
        if (sharesLoading) return
        sharesLoading = true
        sharesLoadingRow.visibility = View.VISIBLE
        sharesErrorText.visibility = View.GONE
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val shares = AppGraph.api.getShares()
                renderShares(shares)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                sharesErrorText.text = error.friendlyMessage()
                sharesErrorText.visibility = View.VISIBLE
            } finally {
                sharesLoading = false
                sharesLoadingRow.visibility = View.GONE
            }
        }
    }

    private fun renderShares(shares: List<ShareInvite>) {
        val context = requireContext()
        sharesContainer.removeAllViews()
        if (shares.isEmpty()) {
            sharesContainer.add(
                context.txt("Nessuna condivisione presente per questo account.", 13f, R.color.text_secondary),
                top = 8,
            )
            return
        }
        shares.forEachIndexed { index, share ->
            val item = context.vbox()
            val top = context.hbox(android.view.Gravity.TOP)
            val displayName = share.name.ifBlank {
                share.email.ifBlank { share.mobile.ifBlank { share.uid.ifBlank { "Condivisione" } } }
            }
            top.add(
                context.txt(displayName, 14f, R.color.text_primary, bold = true).apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                },
                width = 0,
                weight = 1f,
            )
            val (bg, fg) = when (share.state) {
                1 -> R.color.warning_bg to R.color.warning
                2 -> R.color.success_bg to R.color.success
                3 -> R.color.error_bg to R.color.error
                else -> R.color.brand_primary_light to R.color.brand_primary_dark
            }
            top.add(
                context.badge(Formatters.shareStateLabel(share.state), context.color(bg), context.color(fg)),
                start = 8,
            )
            item.addView(top)
            val details = ArrayList<String>()
            if (share.email.isNotBlank() && share.email != displayName) details.add(share.email)
            if (share.mobile.isNotBlank() && share.mobile != displayName) details.add(share.mobile)
            if (share.uid.isNotBlank()) details.add("Telecamera: ${share.uid}")
            if (details.isNotEmpty()) {
                item.add(
                    context.txt(details.joinToString(" • "), 12f, R.color.text_secondary),
                    top = 3,
                )
            }
            sharesContainer.add(item, top = 10)
            if (index != shares.lastIndex) {
                sharesContainer.add(context.dividerLine(), top = 10)
            }
        }
    }

    private fun confirmLogout() {
        val context = requireContext()
        MaterialAlertDialogBuilder(context)
            .setTitle("Uscire dall'account?")
            .setMessage(
                "Dovrai accedere di nuovo con email/telefono e password. La sessione e i dati temporanei " +
                    "verranno rimossi dal dispositivo.",
            )
            .setNegativeButton("Annulla", null)
            .setPositiveButton("Esci") { _, _ ->
                EventNotificationScheduler.stopForLogout(context)
                AppGraph.store.clear()
                AppGraph.resetCaches()
            }
            .show()
    }

    private fun setNotifySwitchChecked(checked: Boolean) {
        suppressNotifyToggle = true
        eventNotifySwitch.isChecked = checked
        suppressNotifyToggle = false
    }
}
