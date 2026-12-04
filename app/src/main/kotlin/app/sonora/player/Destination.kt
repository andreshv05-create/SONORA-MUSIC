package app.sonora.player

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes

enum class Destination(
    val route: String,
    @StringRes val title: Int,
    @StringRes val emptyMessage: Int,
    @DrawableRes val icon: Int,
) {
    HOME("home", R.string.nav_home, R.string.empty_home, R.drawable.ic_home),
    LIBRARY("library", R.string.nav_library, R.string.empty_library, R.drawable.ic_library),
    SEARCH("search", R.string.nav_search, R.string.empty_search, R.drawable.ic_search),
    SETTINGS("settings", R.string.nav_settings, R.string.empty_settings, R.drawable.ic_settings),
}
