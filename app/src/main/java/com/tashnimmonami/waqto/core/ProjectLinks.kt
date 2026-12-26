package com.tashnimmonami.waqto.core

object ProjectLinks {
    const val PROFILE = "https://github.com/tashnimmonami"
    const val REPOSITORY = "$PROFILE/Waqto"
    const val ISSUES = "$REPOSITORY/issues"
    const val RELEASES = "$REPOSITORY/releases"

    /** GitHub redirects this to the newest release, as long as its APK is named waqto.apk. */
    const val LATEST_APK = "$RELEASES/latest/download/waqto.apk"
    const val UNEVEN_WIDGETS = "$PROFILE/Uneven-Widgets"
    const val DOC_TM = "$PROFILE/doc.TM"
}
