package com.example.honortvnav

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object ListRepository {
    private const val PREF_NAME = "tvnav_prefs"
    private const val KEY_REMOTE_URL = "remote_list_url"

    fun getRemoteUrl(context: Context): String =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getString(KEY_REMOTE_URL, "") ?: ""

    fun setRemoteUrl(context: Context, url: String) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_REMOTE_URL, url.trim()).apply()
    }

    private fun getCacheFile(context: Context): File = File(context.filesDir, "cached_list.json")

    fun loadLocalOrDefault(context: Context): NavConfig {
        val cache = getCacheFile(context)
        val raw = if (cache.exists()) {
            cache.readText(Charsets.UTF_8)
        } else {
            context.assets.open("default_list.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
        }
        return parseContent(raw)
    }

    fun saveCustomContent(context: Context, raw: String): NavConfig {
        val config = parseContent(raw)
        getCacheFile(context).writeText(raw, Charsets.UTF_8)
        return config
    }

    fun fetchRemoteAndSave(context: Context, urlStr: String): NavConfig {
        val targetUrl = urlStr.trim()
        if (targetUrl.isEmpty()) throw RuntimeException("尚未设置远程列表 URL")
        val body = downloadText(targetUrl)
        val config = parseContent(body)
        getCacheFile(context).writeText(body, Charsets.UTF_8)
        return config
    }

    private fun downloadText(urlStr: String): String {
        val urlsToTry = mutableListOf(urlStr)
        if (urlStr.startsWith("https://raw.githubusercontent.com/") || urlStr.startsWith("https://github.com/")) {
            urlsToTry.add("https://gh-proxy.com/$urlStr")
        }
        var lastError: Throwable? = null
        for (u in urlsToTry) {
            try {
                val conn = (URL(u).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 12000
                    readTimeout = 15000
                    setRequestProperty("User-Agent", "HonorTVNav/1.0")
                }
                if (conn.responseCode in 200..299) {
                    val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    conn.disconnect()
                    return text
                }
                conn.disconnect()
            } catch (t: Throwable) {
                lastError = t
            }
        }
        throw RuntimeException("拉取远程列表失败: ${lastError?.message ?: "网络不可达"}")
    }

    fun parseContent(raw: String): NavConfig {
        val trimmed = raw.trim().removePrefix("\uFEFF")
        return if (trimmed.startsWith("#EXTM3U")) parseM3u(trimmed) else parseJson(trimmed)
    }

    private fun parseJson(jsonStr: String): NavConfig {
        val root = JSONObject(jsonStr)
        val name = root.optString("name", "荣耀TV导航")
        val version = root.optString("version", "1.0")
        val notice = root.optString("notice", "")
        val catsArr = root.optJSONArray("categories")
        val categories = mutableListOf<NavCategory>()

        if (catsArr != null) {
            for (i in 0 until catsArr.length()) {
                val catObj = catsArr.getJSONObject(i)
                val catName = catObj.optString("name", "未分类")
                val itemsArr = catObj.optJSONArray("items")
                val items = mutableListOf<NavItem>()
                if (itemsArr != null) {
                    for (j in 0 until itemsArr.length()) {
                        val itObj = itemsArr.getJSONObject(j)
                        items.add(
                            NavItem(
                                title = itObj.optString("title", "未命名"),
                                desc = itObj.optString("desc", ""),
                                type = itObj.optString("type", "interface"),
                                url = itObj.optString("url", "")
                            )
                        )
                    }
                }
                categories.add(NavCategory(catName, items))
            }
        }
        if (categories.isEmpty()) throw RuntimeException("JSON 中未包含有效分类")
        return NavConfig(name, version, notice, categories)
    }

    private fun parseM3u(m3u: String): NavConfig {
        val groupMap = LinkedHashMap<String, MutableList<NavItem>>()
        var currentTitle = "频道"
        var currentGroup = "直播频道"

        for (line in m3u.lines()) {
            val l = line.trim()
            if (l.startsWith("#EXTINF")) {
                val groupMatch = Regex("group-title=\"([^\"]*)\"").find(l)
                currentGroup = groupMatch?.groupValues?.getOrNull(1)?.ifEmpty { "直播频道" } ?: "直播频道"
                currentTitle = l.substringAfterLast(",").trim().ifEmpty { "未命名频道" }
            } else if (l.startsWith("http://") || l.startsWith("https://")) {
                val list = groupMap.getOrPut(currentGroup) { mutableListOf() }
                list.add(NavItem(currentTitle, "M3U 直播流", "stream", l))
            }
        }
        val categories = groupMap.map { NavCategory(it.key, it.value) }
        if (categories.isEmpty()) throw RuntimeException("M3U 中未解析出有效频道")
        return NavConfig("M3U 直播源", "M3U", "共 ${categories.sumOf { it.items.size }} 个频道", categories)
    }
}
