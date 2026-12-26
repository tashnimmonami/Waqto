package com.tashnimmonami.waqto.update

import org.json.JSONException
import org.json.JSONObject

data class Release(val version: String, val notes: String, val apkUrl: String, val size: Long, val sha256: String?) {
    companion object {
        /** Reads GitHub's latest-release response. Returns null when the release has no installable APK. */
        fun parse(json: String): Release? {
            val release = JSONObject(json)
            val assets = release.optJSONArray("assets") ?: return null
            val apk = (0 until assets.length()).map(assets::getJSONObject)
                .filter { it.getString("name").endsWith(".apk", ignoreCase = true) }
                .minByOrNull { if (it.getString("name").equals("waqto.apk", ignoreCase = true)) 0 else 1 }
                ?: return null
            val tag = release.getString("tag_name")
            if (numbers(tag) == null) throw JSONException("Unsupported release tag.")
            return Release(
                version = tag.removePrefix("v"),
                notes = if (release.isNull("body")) "" else release.optString("body"),
                apkUrl = apk.getString("browser_download_url"),
                size = apk.getLong("size"),
                sha256 = apk.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase(),
            )
        }

        fun isNewer(candidate: String, current: String): Boolean {
            val next = numbers(candidate) ?: return false
            val installed = numbers(current) ?: return false
            for (index in 0 until maxOf(next.size, installed.size)) {
                val difference = next.getOrElse(index) { 0 }.compareTo(installed.getOrElse(index) { 0 })
                if (difference != 0) return difference > 0
            }
            return false
        }

        private fun numbers(version: String): List<Int>? =
            version.trim().removePrefix("v").substringBefore('-').substringBefore('+').split('.')
                .map { it.toIntOrNull()?.takeIf { number -> number >= 0 } ?: return null }
    }
}
