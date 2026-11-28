package official.fps.changer

/**
 * Shared preference names and keys used by the activity, the boost controller and the
 * Game Space service.
 *
 * Everything here is on-device only. Nothing is uploaded, and every per-game value is keyed
 * by the selected package so a boost can never leak onto another game.
 */
object BoostPreferences {
    /** Per-game boost plan (FPS target, resolution scale, per-toggle choices). */
    const val PER_GAME_STORE = "per_game_boost_settings"

    /** Game Space floating HUD settings and session state. */
    const val GAME_SPACE_STORE = "game_space_settings"

    /** Audit log of every ADB shell command this app ran. */
    const val COMMAND_LOG_STORE = "booster_command_log"

    const val KEY_ENABLED = "enabled"
    const val KEY_AUTO_BOOST = "auto_boost"
    const val KEY_PERFORMANCE_PRIORITY = "performance_priority"
    const val KEY_SELECTED_PACKAGE = "selected_game_package"

    /** Floating HUD window. */
    const val KEY_OVERLAY_X = "overlay_x"
    const val KEY_OVERLAY_Y = "overlay_y"
    const val KEY_OVERLAY_EXPANDED = "overlay_expanded"
    const val KEY_OVERLAY_VISIBLE = "overlay_visible"

    /** Bubble scale, 0.6x to 1.8x. Resizing is live from the panel. */
    const val KEY_OVERLAY_SCALE = "overlay_scale"
    const val OVERLAY_SCALE_MIN = 0.6f
    const val OVERLAY_SCALE_MAX = 1.8f
    const val OVERLAY_SCALE_DEFAULT = 1.0f

    /** Whether the bubble takes touch at all. The geometry lives in OverlayGeometry. */
    const val KEY_OVERLAY_PASSTHROUGH = "overlay_passthrough"

    /** HUD opacity (alpha of the whole bubble), 0.35 to 1.0. */
    const val KEY_OVERLAY_ALPHA = "overlay_alpha"
    const val OVERLAY_ALPHA_DEFAULT = 1.0f

    /** Session bookkeeping so system-wide tweaks can always be restored. */
    const val KEY_SESSION_ACTIVE = "session_active"
    const val KEY_SESSION_PACKAGE = "session_package"
    const val KEY_SESSION_STARTED_AT = "session_started_at"
    const val KEY_SESSION_SAVED_ZEN = "session_saved_zen"
    const val KEY_SESSION_SAVED_DNS_MODE = "session_saved_dns_mode"
    const val KEY_SESSION_SAVED_DNS_SPECIFIER = "session_saved_dns_specifier"
    const val KEY_SESSION_STOPPED_APPS = "session_stopped_apps"
    const val KEY_SESSION_SAVED_ANIM_WINDOW = "session_saved_window_animation_scale"
    const val KEY_SESSION_SAVED_ANIM_TRANSITION = "session_saved_transition_animation_scale"
    const val KEY_SESSION_SAVED_ANIM_DURATION = "session_saved_animator_duration_scale"
    const val KEY_SESSION_SAVED_PEAK_HZ = "session_saved_peak_refresh_rate"
    const val KEY_SESSION_SAVED_MIN_HZ = "session_saved_min_refresh_rate"
    const val KEY_SESSION_SAVED_WIFI_SCAN = "session_saved_wifi_scan_always_enabled"

    /** Cached SurfaceFlinger layer name per package. */
    const val KEY_LAYER_PREFIX = "layer:"

    const val KEY_FIRST_RUN = "first_run_done"

    fun fpsKey(packageName: String) = "fps:$packageName"
    fun scaleKey(packageName: String) = "scale:$packageName"
    fun layerKey(packageName: String) = "$KEY_LAYER_PREFIX$packageName"
    fun planKey(packageName: String, field: String) = "plan:$packageName:$field"
}
