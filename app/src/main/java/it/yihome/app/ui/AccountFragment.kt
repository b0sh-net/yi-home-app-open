package it.yihome.app.ui

import android.content.res.ColorStateList
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.fragment.app.Fragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import it.yihome.app.R
import it.yihome.app.core.AppGraph
import it.yihome.app.core.AppLocale
import it.yihome.app.core.Formatters
import it.yihome.app.notifications.EventNotificationScheduler

class AccountFragment : Fragment() {
    override fun onCreateView(
        inflater: LayoutInflater,
        parent: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val context = requireContext()
        val (scroll, content) = context.pageScroll()

        // Intestazione
        val header = context.vbox()
        header.add(context.txt(context.getString(R.string.title_account), 23f, R.color.text_primary, bold = true))
        header.add(
            context.txt(context.getString(R.string.account_subtitle), 13.5f, R.color.text_secondary),
            top = 3,
        )
        content.add(header)

        // Account in uso
        val session = AppGraph.store.currentSession
        val accountCard = context.card(18)
        val accountBody = context.vbox()
        accountBody.add(
            context.txt(context.getString(R.string.account_in_use_title), 12.5f, R.color.text_secondary),
        )

        val accountTop = context.hbox(Gravity.CENTER)
        val avatarFrame = FrameLayout(context).apply {
            background = context.roundedBg(context.color(R.color.brand_primary_light), 28)
            clipToOutline = true
        }
        val avatar = ImageView(context).apply {
            setImageResource(R.drawable.ic_person)
            setColorFilter(context.color(R.color.brand_primary_dark))
            layoutParams = FrameLayout.LayoutParams(context.dp(28), context.dp(28), Gravity.CENTER)
        }
        avatarFrame.addView(avatar)
        accountTop.addView(avatarFrame, LinearLayout.LayoutParams(context.dp(56), context.dp(56)))

        val identity = context.vbox()
        identity.addView(
            context.txt(Formatters.greetingName(session), 18f, R.color.text_primary, bold = true).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            },
        )
        val accountId = session?.account.orEmpty().trim()
        if (accountId.isNotBlank()) {
            identity.addView(
                context.txt(accountId, 13f, R.color.text_secondary).apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                },
            )
        }
        val contacts = listOfNotNull(
            session?.email?.trim()?.takeIf { it.isNotBlank() && it != accountId },
            session?.mobile?.trim()?.takeIf { it.isNotBlank() && it != accountId },
        ).joinToString(context.getString(R.string.separator_bullet))
        if (contacts.isNotBlank()) {
            identity.addView(context.txt(contacts, 12.5f, R.color.text_tertiary))
        }
        accountTop.addView(
            identity,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = context.dp(14)
            },
        )
        accountBody.add(accountTop, top = 8)
        accountCard.addView(accountBody)
        content.add(accountCard, top = 14, bottom = 12)

        // Lingua dell'app
        val languageCard = context.card(18)
        val languageBody = context.vbox()
        languageBody.add(context.sectionTitle(context.getString(R.string.account_language_title)))
        languageBody.add(
            context.txt(context.getString(R.string.account_language_note), 13f, R.color.text_secondary),
            top = 4,
        )
        val supported = AppLocale.supportedTags
        val languageLabels = supported.map { tag ->
            context.getString(
                if (tag == AppLocale.ENGLISH) R.string.language_english else R.string.language_italian,
            )
        }
        val currentTag = AppLocale.currentTag(context)
        val selectedIndex = supported.indexOf(currentTag).coerceAtLeast(0)
        val languageSpinner = context.spinner(languageLabels, selectedIndex)
        languageSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long,
            ) {
                val chosen = supported.getOrNull(position) ?: return
                if (chosen == AppLocale.currentTag(context)) return
                AppLocale.apply(context, chosen)
                requireActivity().recreate()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        languageBody.add(languageSpinner, top = 10)
        languageCard.addView(languageBody)
        content.add(languageCard, bottom = 12)

        // Logout
        val logoutButton = context.button(context.getString(R.string.action_logout_account), primary = false).apply {
            setTextColor(context.color(R.color.error))
            strokeColor = ColorStateList.valueOf(context.color(R.color.error))
        }
        logoutButton.setOnClickListener { confirmLogout() }
        content.add(logoutButton, top = 2, bottom = 14)

        return scroll
    }

    private fun confirmLogout() {
        val context = requireContext()
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.logout_title)
            .setMessage(R.string.logout_message)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_logout) { _, _ ->
                EventNotificationScheduler.stopForLogout(context)
                AppGraph.store.clear()
                AppGraph.resetCaches()
            }
            .show()
    }
}
