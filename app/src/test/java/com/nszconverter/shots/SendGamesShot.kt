package com.nszconverter.shots

import androidx.compose.material3.Surface
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.ScreenOrientation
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

    @Test
    fun sendGamesList() {
        val files = games.flatMap { gm -> gm.all.map { gm.name to it } }
        val picked = setOf(files[0].second.path, files[3].second.path)
        paparazzi.snapshot {
            NSZConverterTheme(ThemeMode.DARK) {
                Surface { GamePickerContent(false, files, picked, {}, {}, { _, _ -> }) }
            }
        }
    }
}
