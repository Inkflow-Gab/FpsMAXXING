package official.fps.changer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The command deck is the app's most dangerous surface: it runs arbitrary shell on tap. These
 * tests pin the two guarantees that make it safe — every game-scoped command names exactly the
 * selected package, and nothing is a one-way door.
 */
class CommandDeckTest {

    private val game = "com.roblox.client"

    @Test
    fun everyActionHasATitleAndDetail() {
        for (action in CommandDeck.actions()) {
            assertTrue(action.id, action.title.isNotBlank())
            assertTrue(action.id, action.detail.isNotBlank())
            assertTrue(action.id, action.group.name.isNotBlank())
        }
    }

    @Test
    fun actionIdsAreUnique() {
        val ids = CommandDeck.actions().map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun packageActionsRefuseABlankOrMalformedSelection() {
        for (action in CommandDeck.actions().filter { it.needsPackage }) {
            assertNull(action.id, CommandDeck.resolve(action, ""))
            assertNull(action.id, CommandDeck.resolve(action, "roblox"))
            assertNull(action.id, CommandDeck.resolve(action, "com.roblox.client; rm -rf /"))
            assertNull(action.id, CommandDeck.resolve(action, "com.roblox.client all"))
            assertNull(action.id, CommandDeck.resolve(action, "com.roblox.client && reboot"))
            assertNull(action.id, CommandDeck.resolve(action, "com.roblox.client'$(id)"))
            assertNotNull(action.id, CommandDeck.resolve(action, game))
        }
    }

    @Test
    fun packageActionsAddressOnlyTheSelectedGame() {
        for (action in CommandDeck.actions().filter { it.needsPackage }) {
            val command = CommandDeck.resolve(action, game) ?: error("${action.id} did not resolve")
            assertTrue("${action.id}: $command", command.contains(game) || command.contains("com.roblox"))
            // A second package name in a game-scoped command would mean scope leaked.
            val otherPackages = Regex("[a-z]+\\.[a-z]+\\.[a-z]+").findAll(command)
                .map { it.value }
                .filterNot { it == game }
                .toList()
            assertTrue("${action.id} mentions $otherPackages", otherPackages.isEmpty())
        }
    }

    @Test
    fun nothingIteratesEveryApp() {
        for (action in CommandDeck.actions()) {
            val command = CommandDeck.resolve(action, game) ?: continue
            assertFalse("${action.id}: $command", command.contains("pm list packages -3"))
            // A loop that walks installed packages would break the per-game rule; loops over
            // fixed kernel paths or the curated freeze list are fine.
            assertFalse("${action.id}: $command", command.contains("for p in \$(pm"))
            assertFalse("${action.id}: $command", command.contains("for p in \$(cmd package list"))
            assertFalse("${action.id}: $command", command.contains("force-stop"))
        }
    }

    @Test
    fun cleaningNeverTargetsTheSelectedGame() {
        val script = CommandDeck.restoreFrozenScript()
        // The repair loop is built from the curated background list, which must not be able to
        // contain the game being boosted.
        val curated = BackgroundApps.CANDIDATES
        assertFalse(curated.contains(game))
        assertNotNull(script)
    }

    @Test
    fun rootActionsAreMarked() {
        val rootOnly = CommandDeck.actions().filter { it.privilege == CommandDeck.Privilege.ROOT }
        assertTrue(rootOnly.isNotEmpty())
        for (action in rootOnly) {
            assertFalse(CommandDeck.available(action, shizukuReady = true, rootReady = false))
            assertTrue(CommandDeck.available(action, shizukuReady = true, rootReady = true))
        }
    }

    @Test
    fun shellActionsWorkWithShizukuAlone() {
        for (action in CommandDeck.actions().filter { it.privilege == CommandDeck.Privilege.SHELL }) {
            assertTrue(action.id, CommandDeck.available(action, shizukuReady = true, rootReady = false))
            assertFalse(action.id, CommandDeck.available(action, shizukuReady = false, rootReady = false))
        }
    }

    @Test
    fun panelRateActionNeedsAHighRefreshDisplay() {
        val action = CommandDeck.actions().first { it.usesPanelHz }
        assertNull(CommandDeck.resolve(action, game, panelHz = 60))
        assertNull(CommandDeck.resolve(action, game, panelHz = 0))
        val command = CommandDeck.resolve(action, game, panelHz = 120)
        assertNotNull(command)
        assertTrue(command!!.contains("peak_refresh_rate 120"))
        assertTrue(command!!.contains("min_refresh_rate 120"))
    }

    @Test
    fun everyGroupHasActions() {
        for (group in CommandDeck.groups()) {
            assertTrue(group.name, CommandDeck.actionsFor(group).isNotEmpty())
        }
    }

    @Test
    fun systemActionsHaveAnUndo() {
        val ids = CommandDeck.actions().map { it.id }.toSet()
        val reversible = mapOf(
            "dns_on" to "dns_off",
            "zen_on" to "zen_off",
            "wifi_scan_off" to "wifi_scan_on",
            "anims_off" to "anims_on",
            "refresh_max" to "refresh_default",
            "standby_active" to "standby_restore",
            "game_modes" to "game_reset",
        )
        for ((on, off) in reversible) {
            assertTrue("$on missing", ids.contains(on))
            assertTrue("$off missing for $on", ids.contains(off))
        }
    }
}
