package com.matt.appupdater

import java.io.File
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Runs against a pretend GitHub, where only "good" is a valid key. */
class GitHubTest {
    private val apk = ByteArray(200_000) { (it % 251).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    private val server = ServerSocket(0)
    private val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
    private var listing = ""
    private val dir = File.createTempFile("test", "").let { it.delete(); it.mkdirs(); it }

    @Before
    fun start() {
        GitHub.api = "http://localhost:${server.localPort}/api"
        listing = release("v1", 1, false)
        thread(isDaemon = true) { while (!server.isClosed) runCatching { server.accept().use { answer(it) } } }
    }

    @After
    fun stop() { server.close(); dir.deleteRecursively() }

    private fun answer(s: Socket) {
        val lines = s.getInputStream().bufferedReader().let { r -> generateSequence { r.readLine()?.ifEmpty { null } }.toList() }
        val path = lines[0].split(" ")[1].substringBefore('?')
        val key = lines.firstOrNull { it.startsWith("Authorization:", true) }?.substringAfter(':')?.trim()
        asked += path
        val (code, body) = when {
            key != null && key != "Bearer good" -> 401 to ByteArray(0)
            path.startsWith("/api/repos/me/private") && key == null -> 404 to ByteArray(0)
            path.endsWith("/releases") -> 200 to "[$listing]".toByteArray()
            path.endsWith("/releases/tags/v1") -> 200 to release("v1", 1, false).toByteArray()
            path.contains("/assets/") -> 200 to apk
            path == "/api/repos/me/private/contents" && "ref=app " in lines[0] -> 200 to """[{"type":"dir","name":"old.apk","sha":"d","size":0},
                {"type":"file","name":"app-unsigned.apk","sha":"u","size":5},{"type":"file","name":"signed.apk","sha":"abc","size":${apk.size}}]""".toByteArray()
            path == "/api/user/repos" -> 200 to """[{"full_name":"me/private","private":true},{"full_name":"me/open","private":false}]""".toByteArray()
            path == "/api/repos/me/private/branches" -> 200 to """[{"name":"main"},{"name":"app"}]""".toByteArray()
            path == "/api/repos/me/private/contents" && "ref=main" in lines[0] -> 200 to "[]".toByteArray()
            path == "/api/repos/me/private/git/blobs/abc" && lines.any { it.equals("Accept: application/vnd.github.raw+json", true) } -> 200 to apk
            path == "/api/away" -> 302 to ByteArray(0)
            else -> 404 to ByteArray(0)
        }
        s.getOutputStream().apply {
            write("HTTP/1.1 $code X\r\nContent-Length: ${body.size}\r\nConnection: close\r\ngithub-authentication-token-expiration: 2027-12-27 02:46:35 UTC\r\nLocation: http://127.0.0.1:${server.localPort}/files\r\n\r\n".toByteArray())
            write(body)
            flush()
        }
    }

    private fun release(tag: String, id: Int, pre: Boolean, name: String = "App.apk") =
        """{"tag_name":"$tag","draft":false,"prerelease":$pre,"assets":[{"id":${id}0,"name":"notes.txt","url":"x","size":1,"updated_at":"t"},
           {"id":$id,"name":"$name","url":"${GitHub.api}/repos/me/app/releases/assets/$id","size":${apk.size},"updated_at":"t","digest":"sha256:$sha"}]}"""

    @Test
    fun feedPointsAtTheApkBesideIt() {
        val f = GitHub.parseFeed("https://github.com/o/r/releases/download/latest/version.json", """{"code":12,"apk":"A.apk","sha256":"$sha"}""")
        assertEquals(12, f.code)
        assertEquals("https://github.com/o/r/releases/download/latest/A.apk", f.apk.url)
    }

    @Test
    fun feedCannotPointSomewhereElse() {
        assertThrows(Exception::class.java) { GitHub.parseFeed("https://x/v.json", """{"code":1,"apk":"../../evil.apk","sha256":"$sha"}""") }
    }

    @Test
    fun repositoryNames() {
        assertEquals("me/app", GitHub.repoName(" me/app "))
        assertEquals("me/app", GitHub.repoName("https://github.com/me/app"))
        assertEquals("me/app", GitHub.repoName("https://github.com/me/app/releases/tag/v1"))
        assertEquals("me/app", GitHub.repoName("github.com/me/app.git"))
        assertNull(GitHub.repoName("app"))
        assertNull(GitHub.repoName("me/.."))
    }

    @Test
    fun newestReleaseWithAnApkWins() {
        listing = listOf(release("beta", 9, true), release("docs", 8, false, "a.zip"), release("v7", 7, false), release("v6", 6, false)).joinToString()
        assertEquals("7@t", GitHub.asset("me/app", "", null).stamp)
        listing = release("beta", 9, true)
        assertEquals("9@t", GitHub.asset("me/app", "", null).stamp)
        listing = release("docs", 8, false, "a.zip")
        assertThrows(IOException::class.java) { GitHub.asset("me/app", "", null) }
    }

    @Test
    fun privateRepositoryNeedsAGoodKey() {
        assertEquals("1@t", GitHub.asset("me/private", "v1", "good").stamp)
        assertEquals(404, assertThrows(Refused::class.java) { GitHub.asset("me/private", "v1", null) }.code)
        val expired = assertThrows(Refused::class.java) { GitHub.asset("me/private", "v1", "old") }
        assertEquals(401, expired.code)
        assertTrue(expired.message!!.contains("expired"))
    }

    @Test
    fun branchOfAPrivateRepository() {
        val a = GitHub.asset("me/private", "app", "good")
        assertEquals("abc", a.stamp)
        val f = File(dir, "signed.apk")
        GitHub.download(a.apk, f)
        assertArrayEquals(apk, f.readBytes())
        assertEquals(404, assertThrows(Refused::class.java) { GitHub.asset("me/private", "app", null) }.code)
        assertEquals(404, assertThrows(Refused::class.java) { GitHub.asset("me/private", "nothing", "good") }.code)
    }

    @Test
    fun everyPlaceIsTriedInOrder() {
        assertEquals(listOf("me/private"), GitHub.privateRepos("good"))
        listing = listOf(release("beta", 9, true), release("v7", 7, false), release("v6", 6, false)).joinToString()
        assertEquals(listOf("" to "7@t", "v6" to "6@t", "beta" to "9@t", "app" to "abc"), GitHub.candidates("me/private", "good").map { it.first to it.second.stamp }.toList())
        assertEquals("2027-12-27 02:46:35 UTC", GitHub.keyExpires)
    }

    @Test
    fun unsignedApkIsPassedOver() {
        listing = listOf(release("build", 9, false, "app-release-unsigned.apk"), release("v7", 7, false)).joinToString()
        assertEquals("7@t", GitHub.asset("me/app", "", null).stamp)
    }

    @Test
    fun downloadIsChecked() {
        val f = File(dir, "a.apk")
        GitHub.download(GitHub.asset("me/private", "v1", "good").apk, f)
        assertArrayEquals(apk, f.readBytes())
        assertThrows(IOException::class.java) { GitHub.download(Download("${GitHub.api}/assets/1", "0".repeat(64), null, null), f) }
        assertFalse(f.exists())
    }

    @Test
    fun insecureRedirectIsRefusedAndNeverGetsTheKey() {
        assertThrows(IOException::class.java) { GitHub.download(Download("${GitHub.api}/away", null, null, "good"), File(dir, "a.apk")) }
        assertEquals(listOf("/api/away"), asked)
    }

    @Test
    fun whatCountsAsAnUpdate() {
        fun n(code: Long, v: String) = Newest(code, v, null, null)
        assertTrue(Shelf.newer(Have(10, "1.0.10"), n(11, "")))
        assertFalse(Shelf.newer(Have(11, "1.0.11"), n(11, "")))
        assertFalse(Shelf.newer(Have(12, "1.0.12"), n(11, "")))
        assertTrue(Shelf.newer(Have(1, "0.1.9"), n(1, "0.1.10")))
        assertFalse(Shelf.newer(Have(2, "0.2"), n(1, "0.1")))
    }
}
