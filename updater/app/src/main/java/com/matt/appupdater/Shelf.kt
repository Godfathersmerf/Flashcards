package com.matt.appupdater

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.json.JSONArray
import org.json.JSONObject

/** One app on the list. It has a [feed] when it comes from apps.json, and a [repo] when it was added on this phone. */
data class Item(
    val pkg: String,
    val name: String,
    val about: String = "",
    val feed: String? = null,
    val repo: String? = null,
    val tag: String = "",
    val key: String? = null,
    // What the last APK seen in the repository was, so that it is downloaded again only when it changes.
    val stamp: String = "",
    val code: Long = 0,
    val version: String = "",
)

/** The newest build of an app, or the reason it isn't known. */
class Newest(val code: Long, val version: String, val apk: Download?, val problem: String?)

/** The version on the phone. */
class Have(val code: Long, val version: String)

/** The list of apps, what is installed and what is newest. */
object Shelf {
    private const val LIST = "https://raw.githubusercontent.com/Godfathersmerf/Flashcards/main/updater/app/src/main/assets/apps.json"
    val newest = java.util.concurrent.ConcurrentHashMap<String, Newest>()

    fun items(c: Context): List<Item> {
        val added = added(c)
        return added + catalog(c).filter { a -> added.none { it.pkg == a.pkg } }
    }

    private fun catalog(c: Context): List<Item> {
        val bundled = JSONObject(c.assets.open("apps.json").use { it.readBytes().toString(Charsets.UTF_8) })
        val saved = runCatching { JSONObject(File(c.filesDir, "apps.json").readText()) }.getOrNull()
        if (saved != null && saved.optInt("version") >= bundled.getInt("version")) runCatching { return parse(saved) }
        return parse(bundled)
    }

    private fun parse(o: JSONObject): List<Item> {
        val a = o.getJSONArray("apps")
        return (0 until a.length()).map { a.getJSONObject(it) }.map {
            Item(it.getString("package"), it.getString("name"), it.optString("about"), feed = it.getString("feed"))
        }
    }

    // ---- Apps added on this phone

    private fun prefs(c: Context) = c.getSharedPreferences("added", Context.MODE_PRIVATE)

    fun added(c: Context): List<Item> {
        val a = JSONArray(prefs(c).getString("apps", "[]"))
        return (0 until a.length()).map { a.getJSONObject(it) }.map {
            Item(
                it.getString("package"), it.getString("name"), "From ${it.getString("repo")}", repo = it.getString("repo"), tag = it.optString("tag"),
                key = it.optString("key").ifEmpty { null }, stamp = it.optString("stamp"), code = it.optLong("code"), version = it.optString("version"),
            )
        }
    }

    private fun save(c: Context, items: List<Item>) {
        val a = JSONArray()
        for (i in items) a.put(
            JSONObject().put("package", i.pkg).put("name", i.name).put("repo", i.repo).put("tag", i.tag)
                .put("key", i.key ?: "").put("stamp", i.stamp).put("code", i.code).put("version", i.version),
        )
        prefs(c).edit().putString("apps", a.toString()).apply()
    }

    @Synchronized
    fun remove(c: Context, item: Item) {
        save(c, added(c).filter { it.pkg != item.pkg })
        newest.remove(item.pkg)
        file(c, item.pkg).delete()
    }

    /** Finds the app in a repository's releases and puts it on the list. Downloads the APK once, to learn what it is. */
    @Synchronized
    fun add(c: Context, repo: String, tag: String, key: String?): Item {
        // With no key typed, one saved for another app may also cover this repository.
        val keys = if (key != null) listOf(key) else listOf(null) + added(c).mapNotNull { it.key }.distinct()
        var refusal: Exception? = null
        for (k in keys) {
            val asset = try { GitHub.asset(repo, tag, k) } catch (e: Refused) { if (refusal == null) refusal = e; continue }
            val item = look(c, Item("", "", repo = repo, tag = tag, key = k), asset)
            save(c, added(c).filter { it.pkg != item.pkg } + item)
            return item
        }
        throw if (key == null && (refusal as? Refused)?.code == 404) IOException("GitHub can't find that. If the repository is private, it needs a key.") else refusal!!
    }

    /** Downloads the APK in the release and reads its name and version from the file itself. */
    private fun look(c: Context, item: Item, asset: Asset): Item {
        val tmp = File(c.cacheDir, "look.apk")
        try {
            GitHub.download(asset.apk, tmp)
            val p = read(c, tmp)
            if (!signed(c, tmp)) throw IOException("That APK isn't signed, so Android can't install it. If the signed one is in another release or branch, write its name.")
            if (item.pkg.isNotEmpty() && p.packageName != item.pkg) throw IOException("It now holds a different app (${p.packageName})")
            val info = p.applicationInfo!!.apply { sourceDir = tmp.path; publicSourceDir = tmp.path }
            val name = info.loadLabel(c.packageManager).toString()
            tmp.renameTo(file(c, p.packageName))
            return item.copy(pkg = p.packageName, name = name, about = "From ${item.repo}", stamp = asset.stamp, code = code(p), version = p.versionName ?: "")
        } finally { tmp.delete() }
    }

    // ---- Versions

    fun installed(c: Context, pkg: String): Have? = try {
        c.packageManager.getPackageInfo(pkg, 0).let { Have(code(it), it.versionName ?: "") }
    } catch (e: PackageManager.NameNotFoundException) { null }

    fun hasUpdate(c: Context, item: Item): Boolean {
        val n = newest[item.pkg] ?: return false
        val h = installed(c, item.pkg) ?: return false
        return n.problem == null && newer(h, n)
    }

    /** An app added from a repository may raise only its version name, so that counts too. */
    fun newer(have: Have, n: Newest) = n.code > have.code || (n.code == have.code && n.version.isNotEmpty() && n.version != have.version)

    /** Asks GitHub about every app. One that fails doesn't stop the others. Call off the main thread. */
    @Synchronized
    fun refresh(c: Context) {
        runCatching {
            val list = GitHub.text(LIST, null)
            parse(JSONObject(list))
            File(c.filesDir, "apps.json").writeText(list)
        }
        for (item in items(c)) newest[item.pkg] = try {
            if (item.feed != null) GitHub.feed(item.feed).let { Newest(it.code, "", it.apk, null) }
            else {
                val asset = GitHub.asset(item.repo!!, item.tag, item.key)
                val seen = if (asset.stamp == item.stamp) item else look(c, item, asset).also { new ->
                    save(c, added(c).map { if (it.pkg == new.pkg) new else it })
                }
                Newest(seen.code, seen.version, asset.apk, null)
            }
        } catch (e: Exception) {
            Newest(0, "", null, explain(e) + if (e is Refused && e.code == 401) " Remove this app from the list and add it again with a new key." else "")
        }
        prefs(c).edit().putLong("checked", System.currentTimeMillis()).apply()
    }

    fun lastChecked(c: Context) = prefs(c).getLong("checked", 0)

    /** Downloads the newest APK unless it is already here, and makes sure that it is the app it should be. */
    fun fetch(c: Context, item: Item, progress: (Int) -> Unit): File {
        val n = newest[item.pkg]
        val apk = n?.apk ?: throw IOException(n?.problem ?: "Check for updates first")
        val f = file(c, item.pkg)
        // Only an added app's file is kept from the check. It is used again if it is still the newest one.
        val kept = f.exists() && item.repo != null && runCatching { read(c, f).let { code(it) == n.code && (it.versionName ?: "") == n.version } }.getOrDefault(false)
        if (!kept) GitHub.download(apk, f, progress)
        val p = read(c, f)
        if (p.packageName != item.pkg || code(p) != n.code) {
            f.delete()
            throw IOException("The download isn't the ${item.name} build it should be. Try again in a minute.")
        }
        return f
    }

    private fun file(c: Context, pkg: String) = File(c.cacheDir, "$pkg.apk")

    private fun read(c: Context, f: File): PackageInfo =
        c.packageManager.getPackageArchiveInfo(f.path, 0) ?: throw IOException("Android can't read that APK")

    @Suppress("DEPRECATION")
    private fun signed(c: Context, f: File) = !c.packageManager.getPackageArchiveInfo(f.path, PackageManager.GET_SIGNATURES)?.signatures.isNullOrEmpty()

    private fun code(p: PackageInfo): Long = if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else @Suppress("DEPRECATION") p.versionCode.toLong()

    fun explain(e: Throwable): String = when (e) {
        is UnknownHostException -> "No internet"
        is SocketTimeoutException -> "GitHub took too long. Try again."
        else -> e.message ?: "Something went wrong (${e.javaClass.simpleName})"
    }
}
