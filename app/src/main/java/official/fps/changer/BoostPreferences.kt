package official.fps.changer

/** Shared preference names/keys used by the activity and Game Space service. */
object BoostPreferences {
    const val PER_GAME_STORE = "per_game_boost_settings"
    const val GAME_SPACE_STORE = "game_space_settings"

    const val KEY_ENABLED = "enabled"
    const val KEY_AUTO_BOOST = "auto_boost"
    const val KEY_PERFORMANCE_PRIORITY = "performance_priority"
    const val KEY_SELECTED_PACKAGE = "selected_game_package"

    fun fpsKey(packageName: String) = "fps:$packageName"
    fun scaleKey(packageName: String) = "scale:$packageName"
}
