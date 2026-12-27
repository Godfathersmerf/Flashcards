package com.matt.appupdater

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors

/** The whole app: a list of apps, each with one button that installs, updates or opens it. */
class MainActivity : Activity() {
    private lateinit var list: LinearLayout
    private var afterAllowed: (() -> Unit)? = null
    private var visible = false

    private val night get() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    private val ground get() = Color.parseColor(if (night) "#2A1B36" else "#4A2F5E")
    private val box get() = Color.parseColor(if (night) "#1D1226" else "#382347")
    private val accent = Color.parseColor("#F3CDEB")
    private val onAccent = Color.parseColor("#2B1A38")
    private val soft = Color.parseColor("#D3C6DB")
    private val warning = Color.parseColor("#FFE08A")

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(24)) }
        val scroll = ScrollView(this).apply { setBackgroundColor(ground); addView(list) }
        // Android 15 draws apps under the status and navigation bars.
        if (Build.VERSION.SDK_INT >= 30) scroll.setOnApplyWindowInsetsListener { v, i ->
            val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            WindowInsets.CONSUMED
        } else scroll.fitsSystemWindows = true
        @Suppress("DEPRECATION")
        window.apply { statusBarColor = ground; navigationBarColor = ground }
        setContentView(scroll)
        Daily.watch(this)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    override fun onResume() {
        super.onResume()
        visible = true
        Work.changed = { runOnUiThread { if (visible) draw() } }
        draw()
        val next = afterAllowed
        afterAllowed = null
        if (next != null && Installer.allowed(this)) next()
        else if (Shelf.newest.isEmpty() || System.currentTimeMillis() - Shelf.lastChecked(this) > 60_000) check()
    }

    override fun onPause() {
        visible = false
        Work.changed = null
        super.onPause()
    }

    private fun check() {
        val c = applicationContext
        Work.run("Checking for updates…") { Shelf.refresh(c) }
    }

    // ---- The screen

    private fun draw() {
        val items = Shelf.items(this)
        val ready = items.filter { Shelf.hasUpdate(this, it) }
        if (ready.isEmpty()) Daily.clear(this)
        list.removeAllViews()

        list.addView(text("App Updater", 28f, Color.WHITE, bold = true))
        val checked = Shelf.lastChecked(this)
        val problems = items.count { Shelf.newest[it.pkg]?.problem != null }
        val headline = when {
            Work.busy -> Work.doing
            ready.size == 1 -> "1 update is ready"
            ready.isNotEmpty() -> "${ready.size} updates are ready"
            Shelf.newest.isEmpty() -> "Not checked yet"
            problems > 0 -> "$problems of ${items.size} apps couldn't be checked"
            else -> "Everything is up to date ✓"
        }
        list.addView(text(headline, 18f, accent, bold = true))
        if (checked > 0) list.addView(text("Checked " + DateUtils.formatDateTime(this, checked, DateUtils.FORMAT_SHOW_TIME or if (DateUtils.isToday(checked)) 0 else DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_DATE), 14f, soft))
        if (ready.size > 1) list.addView(button("Update all ${ready.size} apps", filled = true) { install(ready) }, wide(12))

        for (item in items) list.addView(row(item), wide(12))

        list.addView(button("Check for updates", filled = false) { check() }, wide(20))
        list.addView(button("Add an app from GitHub", filled = false) { addDialog() }, wide(8))
        list.addView(text("Updates keep each app's data. Nothing installs until you tap.", 14f, soft), wide(12))
    }

    private fun row(item: Item): View {
        val have = Shelf.installed(this, item.pkg)
        val n = Shelf.newest[item.pkg]
        val update = Shelf.hasUpdate(this, item)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = rounded(box, 20)
        }
        card.addView(text(item.name, 20f, Color.WHITE, bold = true))
        if (item.about.isNotEmpty()) card.addView(text(item.about, 14f, soft))

        fun label(code: Long, version: String) = if (item.repo != null && version.isNotEmpty()) "version $version" else "build $code"
        val status = when {
            have == null && n?.apk != null -> "Not on this phone. ${label(n.code, n.version).replaceFirstChar { it.uppercase() }} is ready to install."
            have == null -> "Not on this phone."
            update -> "${label(n!!.code, n.version).replaceFirstChar { it.uppercase() }} is ready. You have ${label(have.code, have.version)}."
            n?.apk != null -> "${label(have.code, have.version).replaceFirstChar { it.uppercase() }} · up to date ✓"
            else -> label(have.code, have.version).replaceFirstChar { it.uppercase() }
        }
        card.addView(text(status, 16f, if (update) accent else Color.WHITE))
        val note = Work.notes[item.pkg] ?: n?.problem
        if (note != null) card.addView(text(note, 14f, warning))

        val buttons = LinearLayout(this)
        fun add(b: Button) = buttons.addView(b, LinearLayout.LayoutParams(0, -2, 1f).apply { if (buttons.childCount > 0) leftMargin = dp(8) })
        if (update) add(button("Update", filled = true) { install(listOf(item)) })
        else if (have == null && n?.apk != null) add(button("Install", filled = true) { install(listOf(item)) })
        if (have != null && item.pkg != packageName) packageManager.getLaunchIntentForPackage(item.pkg)?.let { open -> add(button("Open", filled = false) { startActivity(open) }) }
        if (item.repo != null) add(button("Remove from list", filled = false) { removeDialog(item) })
        if (buttons.childCount > 0) card.addView(buttons, wide(10))
        return card
    }

    private fun wide(top: Int) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); setPadding(0, dp(2), 0, dp(2))
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun button(s: String, filled: Boolean, onClick: () -> Unit) = Button(this).apply {
        text = s; isAllCaps = false; textSize = 16f; minHeight = dp(48); minimumHeight = dp(48); gravity = Gravity.CENTER
        stateListAnimator = null
        setPadding(dp(12), dp(8), dp(12), dp(8))
        setTextColor(if (filled) onAccent else accent)
        background = rounded(if (filled) accent else Color.TRANSPARENT, 24).apply { if (!filled) setStroke(dp(1), accent) }
        isEnabled = !Work.busy
        alpha = if (Work.busy) 0.5f else 1f
        setOnClickListener { onClick() }
    }

    // ---- Actions

    private fun install(items: List<Item>) {
        if (!Installer.allowed(this)) {
            AlertDialog.Builder(this).setTitle("Allow installs first")
                .setMessage("Android asks for this once. Turn on \"Allow from this source\" for App Updater, then come back. The install carries on by itself.")
                .setPositiveButton("Open the setting") { _, _ -> afterAllowed = { install(items) }; startActivity(Installer.allowScreen(this)) }
                .setNegativeButton("Not now", null).show()
            return
        }
        val c = applicationContext
        // This app goes last, because Android closes it while it is replaced.
        val order = items.sortedBy { it.pkg == packageName }
        Work.run("Starting…") {
            for (item in order) {
                Work.notes.remove(item.pkg)
                val problem = try {
                    Work.say("Downloading ${item.name}…")
                    val apk = Shelf.fetch(c, item) { Work.say("Downloading ${item.name}… $it%") }
                    Work.say("Installing ${item.name}…")
                    Installer.install(c, item.pkg, apk).also { if (it.isEmpty()) apk.delete() }
                } catch (e: Exception) { Shelf.explain(e) }
                if (problem.isNotEmpty()) Work.notes[item.pkg] = problem
            }
        }
    }

    private fun removeDialog(item: Item) {
        AlertDialog.Builder(this).setTitle("Remove ${item.name} from the list?")
            .setMessage("The app and its data stay on your phone. Its saved GitHub key is deleted.")
            .setPositiveButton("Remove") { _, _ -> val c = applicationContext; Work.run("Removing…") { Shelf.remove(c, item); Work.notes.remove(item.pkg) } }
            .setNegativeButton("Keep", null).show()
    }

    private fun addDialog(repo: String = "", tag: String = "", problem: String? = null) {
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0) }
        fun field(hint: String, value: String, secret: Boolean = false) = EditText(this).apply {
            this.hint = hint; setText(value); isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or (if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_URI)
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }.also { form.addView(it, wide(4)) }
        if (problem != null) form.addView(text(problem, 15f, warning))
        val repoField = field("Repository, such as owner/name", repo)
        val tagField = field("Release tag or branch (empty = newest)", tag)
        val keyField = field("Key (only if it's private)", "", secret = true)
        form.addView(text("A private repository needs a read-only key from GitHub. Choose \"Only select repositories\" and pick the app's repository. The key stays on this phone.", 14f, soft))
        form.addView(button("Make a key on GitHub", filled = false) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/settings/personal-access-tokens/new?name=App+Updater&expires_in=366&contents=read")))
        }, wide(8))
        AlertDialog.Builder(this).setTitle("Add an app from GitHub").setView(ScrollView(this).apply { addView(form) })
            .setPositiveButton("Add") { _, _ ->
                val typed = repoField.text.toString()
                val t = tagField.text.toString().trim()
                val name = GitHub.repoName(typed)
                if (name == null) addDialog(typed, t, "Write the repository as owner/name, or paste its GitHub link.")
                else add(name, t, keyField.text.toString().trim().ifEmpty { null })
            }
            .setNegativeButton("Cancel", null).show()
            .setCanceledOnTouchOutside(false) // A stray tap would lose a pasted key.
    }

    private fun add(repo: String, tag: String, key: String?) {
        val c = applicationContext
        Work.run("Looking for an app in $repo…") {
            try {
                Shelf.add(c, repo, tag, key)
                Shelf.refresh(c)
            } catch (e: Exception) {
                runOnUiThread { if (visible) addDialog(repo, tag, Shelf.explain(e)) }
            }
        }
    }
}

/** One job at a time. It carries on if the screen is closed, and the screen shows it again when it comes back. */
object Work {
    private val thread = Executors.newSingleThreadExecutor()
    val notes = java.util.concurrent.ConcurrentHashMap<String, String>()
    @Volatile var busy = false
        private set
    @Volatile var doing = ""
        private set
    @Volatile var changed: (() -> Unit)? = null

    fun say(s: String) { doing = s; changed?.invoke() }

    fun run(what: String, job: () -> Unit) {
        if (busy) return
        busy = true
        say(what)
        thread.execute {
            try { job() } catch (e: Exception) { android.util.Log.w("AppUpdater", what, e) }
            busy = false
            changed?.invoke()
        }
    }
}
