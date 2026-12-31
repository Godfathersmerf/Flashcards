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
import android.widget.Switch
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

        for (item in items.filter { !it.private }) list.addView(row(item), wide(12))

        privateApps(items.filter { it.private })
        list.addView(text("Updates", 20f, Color.WHITE, bold = true), wide(24))
        if (Build.VERSION.SDK_INT >= 31) autoSwitch()

        list.addView(button("Check for updates", filled = false) { check() }, wide(12))
        list.addView(button("Add an app from GitHub", filled = false) { addDialog() }, wide(8))
        list.addView(text("Updates keep each app's data. " + if (Shelf.auto(this)) "" else "Nothing installs until you tap.", 14f, soft), wide(12))
    }

    private fun privateApps(items: List<Item>) {
        list.addView(text("Private apps", 20f, Color.WHITE, bold = true), wide(24))
        for (item in items) list.addView(row(item), wide(8))
        if (Shelf.key(this) == null) {
            list.addView(text("Enter one GitHub key once. App Updater then finds the apps in your private repositories by itself.", 14f, soft))
            list.addView(button("Set up private apps", filled = true) { keyDialog() }, wide(8))
            return
        }
        Shelf.privateNote?.let { list.addView(text(it, 14f, warning), wide(8)) }
        val ends = Shelf.keyExpires(this)
        val soon = ends != null && ends - System.currentTimeMillis() < 14 * DateUtils.DAY_IN_MILLIS
        val date = ends?.let { " It works until " + DateUtils.formatDateTime(this, it, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR) + "." } ?: ""
        list.addView(text("Your key is saved on this phone.$date New apps in the repositories it can read show up here by themselves.", 14f, if (soon) warning else soft), wide(8))
        list.addView(button("Change or remove the key", filled = false) { keyDialog() }, wide(8))
    }

    private fun autoSwitch() {
        val s = Switch(this).apply {
            text = "Update apps by themselves"; textSize = 16f; setTextColor(Color.WHITE); minHeight = dp(48)
            isChecked = Shelf.auto(this@MainActivity)
            isEnabled = !Work.busy
            setOnCheckedChangeListener { _, on ->
                val set = { Shelf.setAuto(this@MainActivity, on); Daily.watch(this@MainActivity); draw() }
                if (on && !Installer.allowed(this@MainActivity)) { isChecked = false; askToAllow { set() } } else set()
            }
        }
        list.addView(s, wide(4))
        list.addView(text("Once a day, while the phone isn't in use. Android may ask you to confirm the first update of each app, and you get a notification when it does.", 14f, soft))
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
            askToAllow { install(items) }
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

    private fun askToAllow(then: () -> Unit) {
        AlertDialog.Builder(this).setTitle("Allow installs first")
            .setMessage("Android asks for this once. Turn on \"Allow from this source\" for App Updater, then come back. It carries on by itself.")
            .setPositiveButton("Open the setting") { _, _ -> afterAllowed = then; startActivity(Installer.allowScreen(this)) }
            .setNegativeButton("Not now", null).show()
    }

    private fun removeDialog(item: Item) {
        AlertDialog.Builder(this).setTitle("Remove ${item.name} from the list?")
            .setMessage("The app and its data stay on your phone.")
            .setPositiveButton("Remove") { _, _ -> val c = applicationContext; Work.run("Removing…") { Shelf.remove(c, item); Work.notes.remove(item.pkg) } }
            .setNegativeButton("Keep", null).show()
    }

    private fun form() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0) }

    private fun LinearLayout.field(hint: String, value: String, secret: Boolean = false) = EditText(this@MainActivity).apply {
        this.hint = hint; setText(value); isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or (if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_URI)
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
    }.also { addView(it, wide(4)) }

    private fun open(url: String) = startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    private fun keyDialog(problem: String? = null) {
        val c = applicationContext
        val form = form()
        if (problem != null) form.addView(text(problem, 15f, warning))
        form.addView(text("1. Make a key. On GitHub, choose \"Only select repositories\" and pick every private repository that holds an app.", 15f, Color.WHITE))
        form.addView(button("Make a key on GitHub", filled = false) {
            open("https://github.com/settings/personal-access-tokens/new?name=App+Updater&expires_in=366&contents=read")
        }, wide(4))
        form.addView(text("2. Copy it, come back and paste it here.", 15f, Color.WHITE), wide(8))
        val field = form.field("Paste the key", "", secret = true)
        form.addView(text("The key can only read. It stays on this phone and goes only to GitHub. To add an app later, edit the key on GitHub and pick its repository too.", 14f, soft))
        val d = AlertDialog.Builder(this).setTitle("Private apps").setView(ScrollView(this).apply { addView(form) })
            .setPositiveButton("Save") { _, _ ->
                val key = field.text.toString().trim()
                if (key.isEmpty()) keyDialog("Paste the key first.")
                else Work.run("Looking for your private apps…") {
                    try {
                        Shelf.setKey(c, key)
                        Shelf.refresh(c)
                    } catch (e: Exception) { runOnUiThread { if (visible) keyDialog(Shelf.explain(e)) } }
                }
            }
            .setNegativeButton("Cancel", null)
        if (Shelf.key(this) != null) d.setNeutralButton("Remove key") { _, _ ->
            AlertDialog.Builder(this).setTitle("Remove the key?")
                .setMessage("Your private apps leave this list and stop getting updates. The apps and their data stay on your phone.")
                .setPositiveButton("Remove") { _, _ -> Work.run("Removing…") { Shelf.forgetKey(c) } }.setNegativeButton("Keep", null).show()
        }
        d.show().setCanceledOnTouchOutside(false) // A stray tap would lose a pasted key.
    }

    private fun addDialog(repo: String = "", tag: String = "", problem: String? = null) {
        val form = form()
        if (problem != null) form.addView(text(problem, 15f, warning))
        val repoField = form.field("Repository, such as owner/name", repo)
        val tagField = form.field("Release tag or branch (empty = newest)", tag)
        form.addView(text("For one app that isn't on the list. Private ones are found by themselves once you set up private apps.", 14f, soft))
        AlertDialog.Builder(this).setTitle("Add an app from GitHub").setView(ScrollView(this).apply { addView(form) })
            .setPositiveButton("Add") { _, _ ->
                val typed = repoField.text.toString()
                val t = tagField.text.toString().trim()
                val name = GitHub.repoName(typed)
                if (name == null) addDialog(typed, t, "Write the repository as owner/name, or paste its GitHub link.")
                else add(name, t)
            }
            .setNegativeButton("Cancel", null).show().setCanceledOnTouchOutside(false)
    }

    private fun add(repo: String, tag: String) {
        val c = applicationContext
        Work.run("Looking for an app in $repo…") {
            try {
                Shelf.add(c, repo, tag)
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
