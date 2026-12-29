package it.yihome.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.bottomnavigation.BottomNavigationView
import it.yihome.app.R
import it.yihome.app.core.AppGraph
import it.yihome.app.notifications.EventNotificationScheduler
import it.yihome.app.notifications.EventNotifications
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {
    private lateinit var bottomNav: BottomNavigationView
    private var currentTab = TAB_HOME
    private var suppressNav = false
    private var leaving = false

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            EventNotificationScheduler.enable(this)
        } else {
            EventNotificationScheduler.disable(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppGraph.init(this)
        enableEdgeToEdge(lightSystemBars = true)
        setContentView(buildScreen())
        setupEventNotifications()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    withContext(Dispatchers.IO) {
                        EventNotifications.checkForNewEvents(applicationContext)
                    }
                    delay(60_000L)
                }
            }
        }

        val restoredTab = savedInstanceState?.getString(KEY_TAB)
        val startTab = intent.getStringExtra(EXTRA_TAB) ?: restoredTab ?: TAB_HOME
        val startUid = intent.getStringExtra(EXTRA_UID).orEmpty()
        suppressNav = true
        bottomNav.selectedItemId = itemIdFor(startTab)
        suppressNav = false
        currentTab = normalizeTab(startTab)

        if (savedInstanceState == null || supportFragmentManager.findFragmentById(R.id.main_container) == null) {
            replaceFragment(currentTab, startUid)
        }

        bottomNav.setOnItemSelectedListener { item ->
            if (suppressNav) return@setOnItemSelectedListener true
            val tab = tabFor(item.itemId)
            if (tab != currentTab) {
                selectTab(tab, "")
            }
            true
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                AppGraph.store.session.collect { session ->
                    if (session == null) goToLogin()
                }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (currentTab != TAB_HOME) {
                    val itemId = itemIdFor(TAB_HOME)
                    if (bottomNav.selectedItemId != itemId) {
                        bottomNav.selectedItemId = itemId
                    } else {
                        selectTab(TAB_HOME, "")
                    }
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    private fun buildScreen(): LinearLayout {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(R.color.app_background))
        }
        root.applySafeArea(true)
        val container = FrameLayout(this).apply {
            id = R.id.main_container
            setBackgroundColor(color(R.color.app_background))
        }
        root.addView(
            container,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ),
        )
        bottomNav = BottomNavigationView(this).apply {
            inflateMenu(R.menu.bottom_nav)
            labelVisibilityMode = BottomNavigationView.LABEL_VISIBILITY_LABELED
            isItemActiveIndicatorEnabled = false
            setBackgroundColor(color(R.color.surface_white))
            itemIconTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(color(R.color.brand_primary), color(R.color.text_secondary)),
            )
            itemTextColor = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(color(R.color.brand_primary), color(R.color.text_secondary)),
            )
            itemActiveIndicatorColor = ColorStateList.valueOf(color(R.color.brand_primary_light))
            elevation = dp(8).toFloat()
        }
        root.addView(
            bottomNav,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        return root
    }

    private fun setupEventNotifications() {
        if (!EventNotificationScheduler.isEnabled(this)) return
        val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            if (!EventNotifications.wasPermissionAsked(this)) {
                EventNotifications.markPermissionAsked(this)
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else if (EventNotifications.canPost(this)) {
            EventNotificationScheduler.schedule(this)
        }
    }

    private fun normalizeTab(tab: String?): String = when (tab) {
        TAB_CAMERAS, TAB_EVENTS, TAB_CLOUD, TAB_ACCOUNT -> tab!!
        else -> TAB_HOME
    }

    private fun tabFor(itemId: Int): String = when (itemId) {
        R.id.nav_cameras -> TAB_CAMERAS
        R.id.nav_events -> TAB_EVENTS
        R.id.nav_cloud -> TAB_CLOUD
        R.id.nav_account -> TAB_ACCOUNT
        else -> TAB_HOME
    }

    private fun itemIdFor(tab: String): Int = when (normalizeTab(tab)) {
        TAB_CAMERAS -> R.id.nav_cameras
        TAB_EVENTS -> R.id.nav_events
        TAB_CLOUD -> R.id.nav_cloud
        TAB_ACCOUNT -> R.id.nav_account
        else -> R.id.nav_home
    }

    private fun selectTab(tab: String, uid: String) {
        val normalized = normalizeTab(tab)
        currentTab = normalized
        val targetId = itemIdFor(normalized)
        if (bottomNav.selectedItemId != targetId) {
            suppressNav = true
            bottomNav.selectedItemId = targetId
            suppressNav = false
        }
        replaceFragment(normalized, uid)
    }

    private fun replaceFragment(tab: String, uid: String) {
        val fragment: Fragment = when (tab) {
            TAB_CAMERAS -> CamerasFragment()
            TAB_EVENTS -> EventsFragment.newInstance(uid)
            TAB_CLOUD -> CloudFragment()
            TAB_ACCOUNT -> AccountFragment()
            else -> HomeFragment()
        }
        supportFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .replace(R.id.main_container, fragment, tab)
            .commit()
    }

    /** Apre una scheda dall'esterno o da un'altra schermata (es. eventi di una telecamera). */
    fun openTab(tab: String, uid: String? = null) {
        selectTab(tab, uid.orEmpty())
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val tab = intent.getStringExtra(EXTRA_TAB)
        if (!tab.isNullOrBlank()) {
            openTab(tab, intent.getStringExtra(EXTRA_UID))
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_TAB, currentTab)
    }

    private fun goToLogin() {
        if (leaving) return
        leaving = true
        EventNotificationScheduler.stopForLogout(this)
        val intent = Intent(this, LoginActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        startActivity(intent)
        finish()
    }

    companion object {
        const val EXTRA_TAB = "extra_tab"
        const val EXTRA_UID = "extra_uid"
        const val TAB_HOME = "home"
        const val TAB_CAMERAS = "cameras"
        const val TAB_EVENTS = "events"
        const val TAB_CLOUD = "cloud"
        const val TAB_ACCOUNT = "account"
        private const val KEY_TAB = "selected_tab"
    }
}
