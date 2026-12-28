package com.nightread.app

import android.content.Intent
import android.os.Bundle
import android.widget.FrameLayout
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.animation.AnimatorSet
import android.view.animation.AccelerateDecelerateInterpolator
import com.nightread.app.ui.BaseActivity
import com.nightread.app.ui.LibraryFragment
import com.nightread.app.ui.CustomToast
import android.widget.Toast
import com.google.android.material.navigation.NavigationView
import android.graphics.Color
import android.widget.TextView
import android.widget.ImageView
import android.widget.LinearLayout
import android.view.View
import android.view.animation.OvershootInterpolator
import android.view.animation.DecelerateInterpolator
import java.io.File

class MainActivity : BaseActivity() {

    private lateinit var drawerLayout: DrawerLayout
    private lateinit var navView: NavigationView

    private var isMainUiInitialized = false
    private var lastResumeDiscoveryMs = 0L

    override fun shouldApplyGalaxyBackground(): Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        if (com.nightread.app.util.StartupCrashGuard.shouldShowRecovery(this)) {
            inCrashRecoveryMode = true
            super.onCreate(null)
            com.nightread.app.util.StartupCrashGuard.showRecoveryScreen(this)
            return
        }
        runCatching { com.nightread.app.data.ThemeHelper.applyTheme(this) }
        super.onCreate(savedInstanceState)
        com.nightread.app.util.StartupCrashGuard.scheduleHealthyCheck(this)

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            splashScreen.setOnExitAnimationListener { splashScreenView ->
                splashScreenView.remove()
            }
        }

        val nightMode = androidx.appcompat.app.AppCompatDelegate.getDefaultNightMode()
        val isNightMode = when (nightMode) {
            androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES -> true
            androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO -> false
            else -> com.nightread.app.data.ThemeHelper.shouldBeNightMode(this)
        }

        if (hasShownSplash) {
            window.statusBarColor = Color.TRANSPARENT
            setContentView(R.layout.activity_main)
            initMainUI(savedInstanceState)
        } else {
            window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.parseColor("#0F1523")))
            window.statusBarColor = Color.parseColor("#0F1523")
            setContentView(R.layout.activity_splash)
            hasShownSplash = true
            isSplashActive = true
            runSplashAndLoadData(savedInstanceState, isNightMode)
        }
    }

    private fun runSplashAndLoadData(savedInstanceState: Bundle?, isNightMode: Boolean) {
        val starryBg = findViewById<com.nightread.app.ui.StarryNightView>(R.id.splash_starry_view)
        starryBg?.visibility = View.VISIBLE
        starryBg?.setFireflyThemeColor(Color.parseColor("#FFE3A8"))

        runSplashAnimation()

        val preventAutoOpen = intent.getBooleanExtra("PREVENT_AUTO_OPEN", false)
        var lastReadBookSha1: String? = null
        var shouldAutoOpen = false

        lifecycleScope.launch {
            val startTime = System.currentTimeMillis()

            val taskLoadBooks = async(Dispatchers.IO) {
                if (!preventAutoOpen && !hasAutoOpenedInSession) {
                    try {
                        val progressMgr = com.nightread.app.data.SafeProgressManager.getInstance(this@MainActivity)
                        val safeSha1 = progressMgr.getLastOpenedBookId()
                        val syncSha1 = com.nightread.app.data.SyncSettingsManager.getLastReadBookSha1(this@MainActivity)
                        val settingsSha1 = com.nightread.app.data.SettingsManager.getLastReadBookSha1(this@MainActivity)
                        val db = com.nightread.app.data.AppDatabase.getDatabase(this@MainActivity)
                        val bookDao = db.bookDao()
                        val uniqueSha1s = listOfNotNull(syncSha1, settingsSha1, safeSha1)
                            .filter { it.isNotEmpty() }
                            .distinct()

                        val booksBySha1Deferred = uniqueSha1s.associateWith { id ->
                            async(Dispatchers.IO) { bookDao.getBookBySha1(id) }
                        }
                        val lastActiveDeferred = async(Dispatchers.IO) { bookDao.getLastActiveReadingBook() }
                        val lastReadDeferred = async(Dispatchers.IO) { bookDao.getLastReadBook() }

                        val syncBook = syncSha1?.let { booksBySha1Deferred[it]?.await() }
                        val settingsBook = settingsSha1?.let { booksBySha1Deferred[it]?.await() }
                        val safeBook = safeSha1?.let { booksBySha1Deferred[it]?.await() }
                        val dbLastActive = lastActiveDeferred.await()
                        val dbLastRead = lastReadDeferred.await()

                        // Собираем кандидатов в порядке приоритета источников, отбирая самую свежую активную (недочитанную) книгу
                        val orderedCandidates = listOfNotNull(
                            syncBook,
                            dbLastActive,
                            dbLastRead,
                            settingsBook,
                            safeBook
                        ).distinctBy { it.sha1 }

                        val nonFinished = orderedCandidates.filter {
                            !com.nightread.app.data.BookReadingStatus.isFinished(it)
                        }

                        val candidate = when {
                            nonFinished.isNotEmpty() -> {
                                // Если есть явно последняя открытая незавершённая книга (syncBook),
                                // но в БД есть книга с более свежим lastReadTime — берём ту, что свежее по времени чтения
                                val topByTime = nonFinished.maxByOrNull { it.lastReadTime }
                                if (syncBook != null && !com.nightread.app.data.BookReadingStatus.isFinished(syncBook) &&
                                    (topByTime == null || syncBook.lastReadTime >= topByTime.lastReadTime)
                                ) {
                                    syncBook
                                } else {
                                    topByTime ?: nonFinished.first()
                                }
                            }
                            else -> orderedCandidates.maxByOrNull { it.lastReadTime }
                        }

                        if (candidate != null && candidate.sha1.isNotEmpty()) {
                            lastReadBookSha1 = candidate.sha1
                            progressMgr.saveLastOpenedBookId(candidate.sha1)
                            com.nightread.app.data.SettingsManager.setLastReadBookSha1(this@MainActivity, candidate.sha1)
                            com.nightread.app.data.SyncSettingsManager.recordLastReadBook(this@MainActivity, candidate.sha1)
                            shouldAutoOpen = true
                            hasAutoOpenedInSession = true
                        }
                    } catch (e: Exception) {
                        android.util.Log.w("MainActivity", "Startup last-book lookup failed", e)
                    }
                }
            }

            try {
                withTimeoutOrNull(1500L) {
                    taskLoadBooks.await()
                }
            } catch (e: Exception) {
                android.util.Log.w("MainActivity", "Startup splash wait interrupted", e)
            }

            val elapsed = System.currentTimeMillis() - startTime
            if (elapsed < 250L) {
                delay(250L - elapsed)
            }

            if (shouldAutoOpen && lastReadBookSha1 != null) {
                isSplashActive = false
                val openIntent = Intent(this@MainActivity, com.nightread.app.ui.BookReaderActivity::class.java).apply {
                    putExtra("BOOK_SHA1", lastReadBookSha1)
                    putExtra("FROM_SPLASH", true)
                }
                startActivity(openIntent)
                overridePendingTransition(0, 0)
            } else {
                isSplashActive = false
                window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.BLACK))
                window.statusBarColor = Color.TRANSPARENT
                setContentView(R.layout.activity_main)
                val mainRoot = findViewById<View>(R.id.drawer_layout) ?: findViewById<View>(R.id.fragment_container)
                mainRoot?.alpha = 1f
                initMainUI(savedInstanceState)
            }

            launch(Dispatchers.IO) {
                try {
                    if (hasStoragePermission()) {
                        com.nightread.app.service.AutoDiscoveryWorker.schedule(this@MainActivity)
                        com.nightread.app.service.AutoDiscoveryWorker.scheduleContentTriggered(this@MainActivity)
                        withContext(Dispatchers.Main) {
                            val bookViewModel = androidx.lifecycle.ViewModelProvider(this@MainActivity).get(com.nightread.app.ui.BookViewModel::class.java)
                            bookViewModel.startIncrementalBookScan(silent = true)
                        }
                    }
                    if (com.nightread.app.data.SettingsManager.isAnyAutoSyncEnabled(this@MainActivity)) {
                        com.nightread.app.service.AutoSyncScheduler.scheduleAutoSync(this@MainActivity, forceReplace = false)
                    }
                } catch (e: Exception) {
                    // Ignore background sync errors
                }
            }
        }
    }

    private fun runSplashAnimation() {
        val tvSplashTitle = findViewById<TextView>(R.id.tv_splash_title)
        val tvSplashSubtitle = findViewById<TextView>(R.id.tv_splash_subtitle)
        val cardMood = findViewById<View>(R.id.card_mood)
        val layoutGlowingIcon = findViewById<View>(R.id.layout_glowing_icon)
        val viewIconGlow = findViewById<View>(R.id.view_icon_glow)
        val ivLogo = findViewById<ImageView>(R.id.iv_splash_logo)
        val layoutSplashLoading = findViewById<LinearLayout>(R.id.layout_splash_loading)

        viewIconGlow?.let { glow ->
            val scaleXAnimator = ObjectAnimator.ofFloat(glow, "scaleX", 1.0f, 1.25f).apply {
                duration = 2000
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                interpolator = AccelerateDecelerateInterpolator()
            }
            val scaleYAnimator = ObjectAnimator.ofFloat(glow, "scaleY", 1.0f, 1.25f).apply {
                duration = 2000
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                interpolator = AccelerateDecelerateInterpolator()
            }
            val alphaAnimator = ObjectAnimator.ofFloat(glow, "alpha", 0.18f, 0.45f).apply {
                duration = 2000
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                interpolator = AccelerateDecelerateInterpolator()
            }
            AnimatorSet().apply {
                playTogether(scaleXAnimator, scaleYAnimator, alphaAnimator)
                start()
            }
        }

        layoutGlowingIcon?.let { iconContainer ->
            ObjectAnimator.ofFloat(iconContainer, "translationY", -12f, 12f).apply {
                duration = 2500
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                interpolator = AccelerateDecelerateInterpolator()
                start()
            }
        }

        ivLogo?.let { logo ->
            ObjectAnimator.ofFloat(logo, "rotation", 0f, 360f).apply {
                duration = 32000
                repeatCount = ValueAnimator.INFINITE
                interpolator = android.view.animation.LinearInterpolator()
                start()
            }
        }

        tvSplashTitle?.alpha = 0f
        tvSplashTitle?.translationY = -30f
        tvSplashSubtitle?.alpha = 0f
        tvSplashSubtitle?.translationY = -30f
        cardMood?.alpha = 0f
        cardMood?.scaleX = 0.88f
        cardMood?.scaleY = 0.88f
        layoutSplashLoading?.alpha = 0f
        layoutSplashLoading?.translationY = 40f

        tvSplashTitle?.animate()?.alpha(1f)?.translationY(0f)?.setDuration(800)?.setInterpolator(DecelerateInterpolator())?.start()
        tvSplashSubtitle?.animate()?.alpha(1f)?.translationY(0f)?.setDuration(800)?.setStartDelay(150)?.setInterpolator(DecelerateInterpolator())?.start()
        cardMood?.animate()?.alpha(1f)?.scaleX(1.0f)?.scaleY(1.0f)?.setDuration(950)?.setStartDelay(300)?.setInterpolator(OvershootInterpolator(1.1f))?.start()
        layoutSplashLoading?.animate()?.alpha(1f)?.translationY(0f)?.setDuration(850)?.setStartDelay(750)?.setInterpolator(OvershootInterpolator(1.2f))?.start()
    }

    private fun initMainUI(savedInstanceState: Bundle?) {
        if (isMainUiInitialized) return
        isMainUiInitialized = true

        findViewById<android.view.View>(R.id.starry_bg)?.let {
            com.nightread.app.ui.GalaxyBgHelper.applyBackground(it)
        }

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val db = com.nightread.app.data.AppDatabase.getDatabase(this@MainActivity)
                com.nightread.app.scanner.LibraryScanner.getInstance(this@MainActivity, db.bookDao())
                    .quickCleanupInvalidEntries()
            } catch (_: Throwable) {
                // Ignore startup cleanup errors
            }
        }

        drawerLayout = findViewById(R.id.drawer_layout)
        navView = findViewById(R.id.nav_view)
        navView.itemIconTintList = null

        fun refreshDrawerHeader() {
            val header = navView.getHeaderView(0) ?: return
            val tvStat = header.findViewById<TextView>(R.id.tvDrawerReadingStat)
            val cardCurrent = header.findViewById<View>(R.id.cardDrawerCurrentBook)
            val tvCurrentTitle = header.findViewById<TextView>(R.id.tvDrawerCurrentBook)
            val tvCurrentProgress = header.findViewById<TextView>(R.id.tvDrawerCurrentProgress)

            lifecycleScope.launch(Dispatchers.IO) {
                val db = com.nightread.app.data.AppDatabase.getDatabase(this@MainActivity)
                val totalBooks = runCatching { db.bookDao().getBooksCount() }.getOrDefault(0)
                val activeBook = runCatching {
                    db.bookDao().getLastActiveReadingBook() ?: db.bookDao().getLastReadBook()
                }.getOrNull()

                withContext(Dispatchers.Main) {
                    if (isDestroyed || isFinishing) return@withContext
                    tvStat?.text = if (totalBooks > 0) {
                        val word = when {
                            totalBooks % 100 in 11..14 -> "книг"
                            totalBooks % 10 == 1 -> "книга"
                            totalBooks % 10 in 2..4 -> "книги"
                            else -> "книг"
                        }
                        "В библиотеке · $totalBooks $word"
                    } else {
                        "Космическая библиотека"
                    }

                    if (activeBook != null && activeBook.title.isNotBlank()) {
                        val pct = if (activeBook.totalCharacters > 0) {
                            ((activeBook.currentProgressChar.toDouble() / activeBook.totalCharacters) * 100)
                                .toInt().coerceIn(0, 100)
                        } else 0
                        tvCurrentTitle?.text = activeBook.title
                        tvCurrentProgress?.text = if (pct > 0) "$pct%" else "Открыть"
                        cardCurrent?.visibility = View.VISIBLE
                        cardCurrent?.setOnClickListener {
                            drawerLayout.closeDrawer(GravityCompat.START)
                            val detailIntent = Intent(
                                this@MainActivity,
                                com.nightread.app.ui.BookDetailActivity::class.java
                            ).apply {
                                putExtra("BOOK_SHA1", activeBook.sha1)
                            }
                            startActivity(detailIntent)
                        }
                    } else {
                        cardCurrent?.visibility = View.GONE
                    }
                }
            }
        }
        refreshDrawerHeader()

        val starryBg = findViewById<android.view.View>(R.id.starry_bg)?.findViewById<com.nightread.app.ui.StarryNightView>(R.id.starryOverlay)
        val sunbeamBg = findViewById<android.view.View>(R.id.starry_bg)?.findViewById<com.nightread.app.ui.SunbeamParticlesView>(R.id.sunbeamOverlay)
        drawerLayout.addDrawerListener(object : DrawerLayout.DrawerListener {
            override fun onDrawerSlide(drawerView: android.view.View, slideOffset: Float) {
                starryBg?.setDrawerSlideOffset(slideOffset)
                sunbeamBg?.setDrawerSlideOffset(slideOffset)
                drawerView.alpha = 0.2f + 0.8f * slideOffset
                val innerLayout = drawerView.findViewById<android.view.View>(R.id.nav_view)?.parent as? android.view.View
                innerLayout?.alpha = slideOffset
                innerLayout?.translationX = -40f * (1f - slideOffset)
            }
            override fun onDrawerOpened(drawerView: android.view.View) {
                drawerView.alpha = 1f
                val innerLayout = drawerView.findViewById<android.view.View>(R.id.nav_view)?.parent as? android.view.View
                innerLayout?.alpha = 1f
                innerLayout?.translationX = 0f
                refreshDrawerHeader()
            }
            override fun onDrawerClosed(drawerView: android.view.View) {
                drawerView.alpha = 0.2f
            }
            override fun onDrawerStateChanged(newState: Int) {}
        })

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (drawerLayout.isDrawerOpen(GravityCompat.START)) {
                    drawerLayout.closeDrawer(GravityCompat.START)
                } else {
                    val currentFragment = supportFragmentManager.findFragmentById(R.id.fragment_container)
                    if (currentFragment !is LibraryFragment) {
                        openLibraryFragment("all")
                        navView.setCheckedItem(R.id.nav_library)
                    } else {
                        finish()
                    }
                }
            }
        })

        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        val fragmentContainer = findViewById<FrameLayout>(R.id.fragment_container)
        val drawerLayoutContainer = findViewById<FrameLayout>(R.id.drawer_layout_container)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(drawerLayout) { _, windowInsets ->
            val insets = windowInsets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            fragmentContainer.setPadding(0, insets.top, 0, insets.bottom)
            drawerLayoutContainer?.setPadding(0, insets.top, 0, insets.bottom)
            windowInsets
        }

        findViewById<View>(R.id.btn_searchfloor)?.setOnClickListener {
            val url = "https://searchfloor.org"
            try {
                val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))
                startActivity(intent)
            } catch (e: Exception) {
                CustomToast.show(this, "Не удалось открыть браузер", Toast.LENGTH_SHORT)
            }
            drawerLayout.closeDrawer(GravityCompat.START)
        }

        navView.setNavigationItemSelectedListener { menuItem ->
            when (menuItem.itemId) {
                R.id.nav_recommended -> openRecommendedFragment()
                R.id.nav_quotes -> openQuotesFragment()
                R.id.nav_stats -> openStatsFragment()
                R.id.nav_opds -> openOpdsFragment()
                R.id.nav_sync -> openSyncFragment()
                R.id.nav_favorites -> openFavoritesFragment()
                R.id.nav_new_books -> openNewBooksFragment()
                R.id.nav_want_to_read -> openWantToReadFragment()
                R.id.nav_settings -> openSettingsFragment()
                else -> {
                    val filter = when (menuItem.itemId) {
                        R.id.nav_reading -> "reading"
                        R.id.nav_read -> "read"
                        else -> "all"
                    }
                    getSharedPreferences("nav_prefs", MODE_PRIVATE).edit()
                        .putString("last_selected_filter", filter)
                        .apply()
                    openLibraryFragment(filter)
                }
            }
            drawerLayout.closeDrawer(GravityCompat.START)
            true
        }

        if (savedInstanceState == null) {
            val lastFilter = getSharedPreferences("nav_prefs", MODE_PRIVATE)
                .getString("last_selected_filter", "all") ?: "all"

            val menuId = when (lastFilter) {
                "reading" -> R.id.nav_reading
                "read" -> R.id.nav_read
                else -> R.id.nav_library
            }
            navView.setCheckedItem(menuId)

            if (intent.getBooleanExtra("OPEN_SYNC", false)) {
                openSyncFragment()
                navView.setCheckedItem(R.id.nav_sync)
            } else {
                openLibraryFragment(lastFilter)
            }
        }

        if (com.nightread.app.data.SyncSettingsManager.wasInterrupted(this)) {
            com.nightread.app.data.SyncSettingsManager.setInterruptedFlag(this, false)
            CustomToast.show(this, "Предыдущая фоновая синхронизация была прервана")
        }

        handleIncomingBookIntent(intent)
        handleContinueReadingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (inCrashRecoveryMode) return
        if (!isSplashActive && !isMainUiInitialized) {
            window.statusBarColor = Color.TRANSPARENT
            setContentView(R.layout.activity_main)
            initMainUI(null)
        } else if (!isSplashActive) {
            findViewById<android.view.View>(R.id.starry_bg)?.let {
                com.nightread.app.ui.GalaxyBgHelper.applyBackground(it)
            }
        }
        com.nightread.app.service.ReminderWorker.updateLastOpenTime(this)
        com.nightread.app.service.ReminderWorker.schedule(this)
        com.nightread.app.service.SilentBookPrefetchWorker.schedulePeriodic(this)

        if (!isSplashActive && hasStoragePermission()) {
            val now = System.currentTimeMillis()
            if (now - lastResumeDiscoveryMs >= 5 * 60 * 1000L) {
                lastResumeDiscoveryMs = now
                val bookViewModel = androidx.lifecycle.ViewModelProvider(this).get(com.nightread.app.ui.BookViewModel::class.java)
                bookViewModel.startIncrementalBookScan(silent = true)
            }
        }
    }

    override fun onPause() {
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        if (inCrashRecoveryMode) return
        com.nightread.app.service.ProgressSyncWorker.schedulePendingSync(
            context = applicationContext,
            delaySeconds = 3L
        )
    }

    fun openLibraryFragment(filterType: String = "all") {
        val fragment = com.nightread.app.ui.LibraryFragment().apply {
            arguments = android.os.Bundle().apply {
                putString("FILTER_TYPE", filterType)
            }
        }
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, fragment)
            .commit()
    }

    fun openRecommendedFragment() {
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, com.nightread.app.ui.RecommendedBooksFragment())
            .commit()
    }

    fun openQuotesFragment() {
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, com.nightread.app.ui.QuotesFragment())
            .commit()
    }

    fun openStatsFragment() {
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, com.nightread.app.ui.ReadingStatsFragment())
            .commit()
    }

    fun openOpdsFragment() {
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, com.nightread.app.ui.OpdsCatalogFragment())
            .commit()
    }

    fun openSyncFragment() {
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, com.nightread.app.ui.YandexSyncFragment())
            .commit()
    }

    fun openFavoritesFragment() {
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, com.nightread.app.ui.FavoriteBooksFragment())
            .commit()
    }

    fun openNewBooksFragment() {
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, com.nightread.app.ui.NewBooksFragment())
            .commit()
    }

    fun openWantToReadFragment() {
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, com.nightread.app.ui.WantToReadFragment())
            .commit()
    }

    fun openSettingsFragment() {
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, com.nightread.app.ui.SettingsFragment())
            .commit()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (inCrashRecoveryMode) return
        setIntent(intent)
        if (::drawerLayout.isInitialized && intent.getBooleanExtra("OPEN_DRAWER", false)) {
            drawerLayout.openDrawer(androidx.core.view.GravityCompat.START)
        }
        handleIncomingBookIntent(intent)
        handleContinueReadingIntent(intent)
    }

    private fun handleContinueReadingIntent(intent: Intent?) {
        val sha1 = intent?.getStringExtra("OPEN_BOOK_SHA1")?.takeIf { it.isNotBlank() } ?: return
        intent.removeExtra("OPEN_BOOK_SHA1")
        val readerIntent = Intent(this, com.nightread.app.ui.BookReaderActivity::class.java).apply {
            putExtra("BOOK_SHA1", sha1)
        }
        startActivity(readerIntent)
    }

    private fun handleIncomingBookIntent(intent: Intent?) {
        if (intent == null) return
        val action = intent.action
        val uri = intent.data
        if (Intent.ACTION_VIEW == action && uri != null) {
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val rootDir = android.os.Environment.getExternalStorageDirectory()
                    var booksDir = File(rootDir, "Books")
                    if (!booksDir.exists()) {
                        val created = booksDir.mkdirs()
                        if (!created) {
                            val extFiles = getExternalFilesDir(null)
                            booksDir = File(extFiles ?: filesDir, "Books").apply { if (!exists()) mkdirs() }
                        }
                    }

                    var fileName = "imported_book"
                    val cursor = contentResolver.query(uri, null, null, null, null)
                    cursor?.use {
                        if (it.moveToFirst()) {
                            val nameIndex = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                            if (nameIndex != -1) {
                                val name = it.getString(nameIndex)
                                if (!name.isNullOrEmpty()) fileName = name
                            }
                        }
                    }
                    if (fileName == "imported_book" && uri.path != null) {
                        val pathName = File(uri.path!!).name
                        if (pathName.isNotBlank()) fileName = pathName
                    }

                    val targetFile = File(booksDir, fileName)
                    contentResolver.openInputStream(uri)?.use { inputStream ->
                        java.io.FileOutputStream(targetFile).use { outputStream ->
                            inputStream.copyTo(outputStream)
                        }
                    }

                    val fileUri = android.net.Uri.fromFile(targetFile)
                    withContext(Dispatchers.Main) {
                        val bookViewModel = androidx.lifecycle.ViewModelProvider(this@MainActivity).get(com.nightread.app.ui.BookViewModel::class.java)
                        bookViewModel.importBookFromUri(fileUri, this@MainActivity) { success, message ->
                            if (success) {
                                CustomToast.show(this@MainActivity, "Книга \"$fileName\" успешно импортирована!", Toast.LENGTH_SHORT)
                            } else {
                                CustomToast.show(this@MainActivity, message, Toast.LENGTH_SHORT)
                            }
                        }
                    }
                } catch (e: Exception) {
                    android.util.Log.e("MainActivity", "Error importing book from intent", e)
                    withContext(Dispatchers.Main) {
                        CustomToast.show(this@MainActivity, "Ошибка импорта книги: ${e.localizedMessage}")
                    }
                }
            }
        }
    }

    fun openDrawer() {
        if (::drawerLayout.isInitialized) {
            drawerLayout.openDrawer(androidx.core.view.GravityCompat.START)
        }
    }

    fun isDrawerOpen(): Boolean {
        return ::drawerLayout.isInitialized && drawerLayout.isDrawerOpen(androidx.core.view.GravityCompat.START)
    }

    fun closeDrawer() {
        if (::drawerLayout.isInitialized) {
            drawerLayout.closeDrawer(androidx.core.view.GravityCompat.START)
        }
    }

    fun hasStoragePermission(): Boolean {
        return com.nightread.app.util.StoragePermissionHelper.hasStoragePermission(this)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == com.nightread.app.util.StoragePermissionHelper.REQUEST_CODE_ALL_FILES) {
            if (hasStoragePermission()) {
                com.nightread.app.service.AutoDiscoveryWorker.schedule(this)
                com.nightread.app.service.AutoDiscoveryWorker.scheduleContentTriggered(this)
                val bookViewModel = androidx.lifecycle.ViewModelProvider(this).get(com.nightread.app.ui.BookViewModel::class.java)
                bookViewModel.startLocalBookScan()
                CustomToast.show(this, "Разрешение получено. Запуск сканирования...")
            } else {
                CustomToast.show(this, getString(R.string.storage_permission_denied))
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == com.nightread.app.util.StoragePermissionHelper.REQUEST_CODE_LEGACY_STORAGE) {
            if (hasStoragePermission()) {
                com.nightread.app.service.AutoDiscoveryWorker.schedule(this)
                com.nightread.app.service.AutoDiscoveryWorker.scheduleContentTriggered(this)
                val bookViewModel = androidx.lifecycle.ViewModelProvider(this).get(com.nightread.app.ui.BookViewModel::class.java)
                bookViewModel.startLocalBookScan()
                CustomToast.show(this, "Разрешение получено. Запуск сканирования...")
            } else {
                CustomToast.show(this, getString(R.string.storage_permission_denied))
            }
        }
    }

    companion object {
        var isSplashActive = true
        var hasShownSplash = false
        var hasAutoOpenedInSession = false
    }
}