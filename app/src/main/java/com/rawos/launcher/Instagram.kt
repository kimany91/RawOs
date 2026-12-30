package com.rawos.launcher

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * People the user follows. Instagram gives no app access to that list, so it is read from
 * the user's own data export (a ZIP, or the file inside it), which stays on the phone.
 */
class Instagram(c: Context) {
    class Person(val name: String, val followed: Boolean) {
        /** Names are full of separators: aymeric.o_ is also aymerico. */
        val search = name.lowercase()
        val plain = plain(name)
    }

    private val file = File(c.noBackupFilesDir, "instagram.txt")
    @Volatile var people = load(); private set

    private fun load() = if (!file.exists()) emptyList() else file.readLines().filter { it.length > 1 }.map { Person(it.drop(1), it[0] == '+') }

    // Accounts opened from here, latest first: no need to type them again
    private val met = File(c.noBackupFilesDir, "instagram-met.txt")
    @Volatile var recent = if (met.exists()) met.readLines().filter { it.isNotEmpty() } else emptyList(); private set

    fun meet(name: String) {
        val n = name.removePrefix("@").lowercase()
        recent = (listOf(n) + (recent - n)).take(60)
        met.writeText(recent.joinToString("\n"))
    }

    fun forget() { file.delete(); met.delete(); people = emptyList(); recent = emptyList() }

    /** True when the list was in there. The previous one is replaced. */
    fun import(from: InputStream): Boolean {
        val following = LinkedHashSet<String>()
        val followers = LinkedHashSet<String>()
        fun read(name: String, s: InputStream) {
            val file = name.substringAfterLast('/').lowercase()
            val to = if (Regex("following(_\\d+)?\\.(json|html)").matches(file)) following else if (Regex("followers(_\\d+)?\\.(json|html)").matches(file)) followers else return
            to += names(s.readBytes().decodeToString())
        }
        val s = BufferedInputStream(from)
        s.mark(4)
        val zip = s.read() == 'P'.code && s.read() == 'K'.code
        s.reset()
        if (zip) ZipInputStream(s).let { z -> while (true) { val e = z.nextEntry ?: break; read(e.name, z) } }
        else following += names(s.readBytes().decodeToString())
        if (following.isEmpty() && followers.isEmpty()) return false
        file.writeText((following.map { "+$it" } + (followers - following).map { "-$it" }).joinToString("\n"))
        people = load()
        return true
    }

    /** [exact] answers for a name that is not in the list but could be an account. */
    fun find(q: String): List<Pair<Person, Int>> {
        val bare = plain(q)
        if (bare.isEmpty()) return emptyList()
        val known = people.mapTo(HashSet()) { it.name.lowercase() }
        return (people + recent.filter { it !in known }.map { Person(it, true) }).mapNotNull { p ->
            val r = listOf(Search.rank(p.search, q.removePrefix("@")), Search.rank(p.plain, bare)).filter { it >= 0 }.minOrNull() ?: return@mapNotNull null
            p to r
        }.sortedBy { it.second * 2 + if (it.first.followed) 0 else 1 }
    }

    companion object {
        const val PACKAGE = "com.instagram.android"
        const val EXPORT = "https://accountscenter.instagram.com/info_and_permissions/dyi/"

        private fun plain(s: String) = Search.normalize(s).filter { it.isLetterOrDigit() }
        fun isName(s: String) = Regex("@?[A-Za-z0-9._]{3,30}").matches(s) && s.any { it.isLetter() }

        /** Account names in one file of the export, JSON (old or new layout) or HTML. */
        fun names(text: String): List<String> {
            val link = Regex("https?://(?:www\\.)?instagram\\.com/(?:_u/)?([A-Za-z0-9._]{1,30})/?")
            if (text.trimStart().startsWith("<")) return link.findAll(text).map { it.groupValues[1] }.distinct().toList()
            val t = text.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
            val list = try {
                if (t.startsWith("[")) JSONArray(t) else JSONObject(t).let { o -> o.keys().asSequence().firstNotNullOfOrNull { o.optJSONArray(it) } }
            } catch (e: org.json.JSONException) { null } ?: return emptyList()
            return (0 until list.length()).mapNotNull { i ->
                val e = list.optJSONObject(i) ?: return@mapNotNull null
                val d = e.optJSONArray("string_list_data")?.optJSONObject(0)
                listOf(d?.optString("value"), e.optString("title"), link.find(d?.optString("href").orEmpty())?.groupValues?.get(1))
                    .firstOrNull { !it.isNullOrEmpty() && isAccount(it) }
            }.distinct()
        }

        private fun isAccount(s: String) = Regex("[A-Za-z0-9._]{1,30}").matches(s)

        private fun open(url: String) = Uri.parse(url).let { listOf(Intent(Intent.ACTION_VIEW, it).setPackage(PACKAGE), Intent(Intent.ACTION_VIEW, it)) }
        fun profile(name: String) = open("https://www.instagram.com/${Uri.encode(name)}/")
        fun message(name: String) = open("https://ig.me/m/${Uri.encode(name)}")
    }
}
