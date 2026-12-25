package com.nszconverter.shots

import androidx.compose.material3.Surface
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.ScreenOrientation
import com.nszconverter.link.GameCompare
import com.nszconverter.ui.devices.GamePickerContent
import com.nszconverter.ui.library.LibGame
import com.nszconverter.ui.theme.NSZConverterTheme
import com.nszconverter.domain.model.ThemeMode
import org.junit.Rule
import org.junit.Test

/** The Send games list as a library with a few games, several of them in more than one file, drawn at the Odin 3's size. */
class SendGamesShot {
    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_5.copy(screenWidth = 1920, screenHeight = 1080, xdpi = 400, ydpi = 400,
            density = com.android.resources.Density.create(400), orientation = ScreenOrientation.LANDSCAPE, softButtons = false),
    )

    private fun g(name: String, id: String, format: String, update: String, v: Long, dlc: Int, gb: Double, others: List<LibGame> = emptyList()) =
        LibGame("/sd/switch/$name.$format", format, name, id, update, v, dlc, (gb * (1L shl 30)).toLong(), "done", "supported", null,
            "SD card", "switch", files = others)

    private val games = listOf(
        g("Super Mario Odyssey", "x100000000010000", "nup", "1.3.0", 196608, 0, 4.9,
            listOf(g("Super Mario Odyssey", "x100000000010000", "nsz", "1.3.0", 196608, 0, 5.1))),
        g("Mario Kart 8 Deluxe", "x1000000000fc000", "nup", "3.0.3", 1835008, 1, 13.2,
            listOf(g("Mario Kart 8 Deluxe", "x1000000000fc000", "nsz", "3.0.3", 1835008, 1, 13.9),
                g("Mario Kart 8 Deluxe", "x1000000000fc000", "nsp", "", 0, 0, 6.8))),
        g("Xenoblade Chronicles: Definitive Edition – Nintendo Switch 2 Edition", "x400ff500e34a000", "nup", "2.0.0", 0, 1, 30.5),
        g("The Legend of Zelda: Breath of the Wild", "x1000000000fc001", "nup", "1.9.0", 1, 2, 13.4),
        g("Fire Emblem: Three Houses", "x10055d009f78000", "nsz", "1.2.0", 7, 4, 11.0),
        g("Fire Emblem: Fortune's Weave", "x400fe90123ff000", "nup", "", 0, 0, 22.1),
    )

    // the other device: Odyssey as .nup with the same update (hidden), Kart only as .nsz, Zelda with an older update
    private val theirs = listOf(
        GameCompare.Entry("x100000000010000", "Super Mario Odyssey", 196608, "1.3.0", setOf("nup"), 0),
        GameCompare.Entry("x1000000000fc000", "Mario Kart 8 Deluxe", 1835008, "3.0.3", setOf("nsz"), 0),
        GameCompare.Entry("x1000000000fc001", "The Legend of Zelda: Breath of the Wild", 0, "1.6.0", setOf("nup"), 0),
    ).associateBy { it.app }

    private fun shot(hide: Boolean) {
        val picked = setOf(games[1].path, games[5].path)
        paparazzi.snapshot {
            NSZConverterTheme(ThemeMode.DARK) {
                Surface {
                    GamePickerContent(false, games, "Thor", theirs, "Thor's games as of its last Library scan (23.12.2026, 21:40).",
                        hide, {}, false, {}, "", {}, mapOf(games[1].path to games[1].files[0].path), { _, _ -> }, picked, {}, {}, { _, _ -> })
                }
            }
        }
    }

    @Test fun sendGamesHiding() = shot(hide = true)
    @Test fun sendGamesAll() = shot(hide = false)

    // a tall screen, to see the tiles' lines whole
    @Test fun sendGamesPortrait() {
        paparazzi.unsafeUpdateConfig(deviceConfig = DeviceConfig.PIXEL_5)
        shot(hide = true)
    }
}
