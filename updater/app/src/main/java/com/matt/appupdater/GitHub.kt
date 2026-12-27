package com.matt.appupdater

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** GitHub said no. [code] is its HTTP status. */
class Refused(val code: Int, message: String) : IOException(message)

/** A newer or first APK: where it is, and what it must match. */
class Download(val url: String, val sha256: String?, val size: Long?, val key: String?, val accept: String = "application/octet-stream")

/** What version.json says. */
class Feed(val code: Long, val apk: Download)

/** The APK in a repository. [stamp] changes whenever the file is replaced. */
class Asset(val stamp: String, val apk: Download)

/** Reads releases. Plain Java networking, so the tests can run it against a pretend GitHub. */
object GitHub {
    var api = "https://api.github.com"
    /** When the last key that was used stops working, as GitHub writes it. */
    @Volatile var keyExpires: String? = null
        private set
    private const val MAX_APK = 300L * 1024 * 1024

    fun feed(url: String): Feed = parseFeed(url, text(url, null))

    fun parseFeed(url: String, json: String): Feed {
        val o = JSONObject(json)
        val apk = o.getString("apk")
        val sha = o.getString("sha256")
        if (!apk.matches(Regex("[\\w.-]+")) || !sha.matches(Regex("[0-9a-f]{64}"))) throw JSONException("Unexpected version file")
        return Feed(o.getLong("code"), Download(url.substringBeforeLast('/') + "/" + apk, sha, null, null))
    }

    /** Accepts "owner/name" or a pasted GitHub link. Null when it is neither. */
    fun repoName(typed: String): String? {
        val path = typed.trim().removePrefix("https://").removePrefix("http://").removePrefix("www.").removePrefix("github.com/")
        val m = Regex("^([A-Za-z0-9-]+)/([A-Za-z0-9._-]+)(?:/.*)?$").find(path) ?: return null
        val name = m.groupValues[2].removeSuffix(".git")
        return if (name.isEmpty() || name == "." || name == "..") null else m.groupValues[1] + "/" + name
    }

    /** The APK in the release or branch with this name, or in the newest release that has one when [place] is empty. */
    fun asset(repo: String, place: String, key: String?): Asset {
        val found = if (place.isNotEmpty()) {
            val release = try { text("$api/repos/$repo/releases/tags/${encode(place)}", key) } catch (e: Refused) { if (e.code == 404) null else throw e }
            if (release != null) apkIn(JSONObject(release), key) else apkInBranch(repo, place, key)
        } else {
            releases(repo, key).firstNotNullOfOrNull { apkIn(it, key) }
        }
        return found ?: throw IOException("There is no APK there")
    }

    /** Finished releases first, newest first. A test release counts only when there is nothing else. */
    private fun releases(repo: String, key: String?): List<JSONObject> {
        val all = JSONArray(text("$api/repos/$repo/releases?per_page=30", key))
        return (0 until all.length()).map { all.getJSONObject(it) }.filter { !it.optBoolean("draft") }.sortedBy { it.optBoolean("prerelease") }
    }

    /** The private repositories that this key can read. */
    fun privateRepos(key: String): List<String> {
        val all = JSONArray(text("$api/user/repos?visibility=private&per_page=100", key))
        return (0 until all.length()).map { all.getJSONObject(it) }.filter { it.optBoolean("private") }.map { it.getString("full_name") }
    }

    /** Every place in a repository that holds an APK, best first, with the name to find it by next time. */
    fun candidates(repo: String, key: String?): Sequence<Pair<String, Asset>> = sequence {
        val releases = releases(repo, key)
        var first = true
        for (r in releases) apkIn(r, key)?.let {
            yield((if (first) "" else r.getString("tag_name")) to it)
            first = false
        }
        val tags = releases.map { it.getString("tag_name") }
        val branches = JSONArray(text("$api/repos/$repo/branches?per_page=20", key))
        for (i in 0 until branches.length()) {
            val name = branches.getJSONObject(i).getString("name")
            if (name !in tags) apkInBranch(repo, name, key)?.let { yield(name to it) }
        }
    }

    private fun encode(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun isApk(name: String) = name.endsWith(".apk", ignoreCase = true) && !name.contains("unsigned", ignoreCase = true)

    /** An APK kept as a file at the top of a branch. It is fetched by its content id, so it can't change halfway. */
    private fun apkInBranch(repo: String, branch: String, key: String?): Asset? {
        val files = JSONArray(text("$api/repos/$repo/contents?ref=${encode(branch)}", key))
        val f = (0 until files.length()).map { files.getJSONObject(it) }.firstOrNull { it.getString("type") == "file" && isApk(it.getString("name")) } ?: return null
        val id = f.getString("sha")
        return Asset(id, Download("$api/repos/$repo/git/blobs/$id", null, f.getLong("size"), key, "application/vnd.github.raw+json"))
    }

    private fun apkIn(release: JSONObject, key: String?): Asset? {
        val assets = release.getJSONArray("assets")
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (!isApk(a.getString("name"))) continue
            val sha = a.optString("digest").removePrefix("sha256:").takeIf { it.matches(Regex("[0-9a-f]{64}")) }
            return Asset("${a.getLong("id")}@${a.getString("updated_at")}", Download(a.getString("url"), sha, a.getLong("size"), key))
        }
        return null
    }

    /** Saves the APK in [to] and checks it. A file that fails the check is deleted. */
    fun download(d: Download, to: File, progress: (Int) -> Unit = {}) {
        val sha = MessageDigest.getInstance("SHA-256")
        var done = 0L
        try {
            val h = open(d.url, d.key, d.accept)
            try {
                val total = d.size ?: h.contentLengthLong
                h.inputStream.use { input ->
                    to.outputStream().use { out ->
                        val buf = ByteArray(65536)
                        var last = -1
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            sha.update(buf, 0, n)
                            done += n
                            if (done > MAX_APK) throw IOException("That file is too large to be one of your apps")
                            val percent = if (total > 0) (done * 100 / total).toInt() else 0
                            if (percent != last) { last = percent; progress(percent) }
                        }
                    }
                }
            } finally { h.disconnect() }
            val hex = sha.digest().joinToString("") { "%02x".format(it) }
            if ((d.sha256 != null && hex != d.sha256) || (d.size != null && done != d.size)) throw IOException("The download was damaged. Try again.")
        } catch (e: Exception) {
            to.delete()
            throw e
        }
    }

    fun text(url: String, key: String?): String {
        val h = open(url, key, if (url.startsWith(api)) "application/vnd.github+json" else "*/*")
        try { return h.inputStream.use { it.readBytes().toString(Charsets.UTF_8) } } finally { h.disconnect() }
    }

    /** Follows redirects itself, so that the key goes to GitHub's API and never to the server that holds the file. */
    private fun open(first: String, key: String?, accept: String): HttpURLConnection {
        var url = first
        repeat(6) {
            if (!url.startsWith("https://") && !url.startsWith("$api/")) throw IOException("That address isn't secure")
            val h = URL(url).openConnection() as HttpURLConnection
            h.instanceFollowRedirects = false
            h.connectTimeout = 15_000
            h.readTimeout = 30_000
            h.useCaches = false
            h.setRequestProperty("Accept", accept)
            h.setRequestProperty("User-Agent", "app-updater")
            if (key != null && url.startsWith("$api/")) h.setRequestProperty("Authorization", "Bearer $key")
            val code = h.responseCode
            if (key != null && url.startsWith("$api/")) keyExpires = h.getHeaderField("github-authentication-token-expiration")
            if (code == 200) return h
            val next = h.getHeaderField("Location")
            h.disconnect()
            if (code !in 300..399 || next == null) throw Refused(code, explain(code, key != null))
            url = URL(URL(url), next).toString()
        }
        throw IOException("GitHub kept redirecting. Try again later.")
    }

    private fun explain(code: Int, withKey: Boolean) = when (code) {
        401 -> "GitHub didn't accept the key. It has expired, or wasn't copied in full."
        403, 429 -> "GitHub is limiting requests. Try again in an hour."
        404 -> if (withKey) "GitHub found no release or branch there, or the key can't see that repository" else "GitHub has no download there yet"
        else -> "GitHub answered $code. Try again later."
    }
}
