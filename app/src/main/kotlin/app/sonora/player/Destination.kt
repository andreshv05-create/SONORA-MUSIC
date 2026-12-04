package app.sonora.player

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes

enum class Destination(
    val route: String,
    @StringRes val title: Int,
    @DrawableRes val icon: Int,
) {
    HOME("home", R.string.nav_home, R.drawable.ic_home),
    LIBRARY("library", R.string.nav_library, R.drawable.ic_library),
    SEARCH("search", R.string.nav_search, R.drawable.ic_search),
    REPOSITORIES("repositories", R.string.nav_repositories, R.drawable.ic_repositories),
    SETTINGS("settings", R.string.nav_settings, R.drawable.ic_settings),
}
