package com.craftforge.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Власні іконки: сітка 24, лише контур товщиною 2 із заокругленими кінцями, поля щонайменше 2.
 * Колір задає місце використання. Кожен розділ має свою іконку, і вона всюди та сама.
 */
object AppIcons {

    // Нижня панель і розділи
    val Tweaks = icon("Tweaks", "M6 4v4 M6 12v8 M12 4v8 M12 16v4 M18 4v1 M18 9v11 M4 10a2 2 0 1 0 4 0a2 2 0 1 0 -4 0zM10 14a2 2 0 1 0 4 0a2 2 0 1 0 -4 0zM16 7a2 2 0 1 0 4 0a2 2 0 1 0 -4 0z")
    val System = icon("System", "M12 4l8 4-8 4-8-4z M4 12l8 4 8-4 M4 16l8 4 8-4")
    val Device = icon("Device", "M9 3h6a2 2 0 0 1 2 2v14a2 2 0 0 1 -2 2h-6a2 2 0 0 1 -2 -2v-14a2 2 0 0 1 2 -2zM11 18h2")
    val Appearance = icon("Appearance", "M12 3c-3 3.5-7 7.5-7 11.5a7 7 0 0 0 14 0c0-4-4-8-7-11.5z M12 18a3.5 3.5 0 0 1-3.5-3.5")
    val Update = icon("Update", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0zM12 16v-8 M8.5 11.5l3.5-3.5 3.5 3.5")

    // Твіки
    val Profiles = icon("Profiles", "M6 10h12a2 2 0 0 1 2 2v6a2 2 0 0 1 -2 2h-12a2 2 0 0 1 -2 -2v-6a2 2 0 0 1 2 -2zM7 7h10 M9 4h6")
    val AutoProfiles = icon("AutoProfiles", "M4 12a8 8 0 0 1 14-5.3 M18 3v4h-4 M20 12a8 8 0 0 1-14 5.3 M6 21v-4h4 M12.5 9l-2 3h3l-2 3")
    val Cpu = icon("Cpu", "M8 6h8a2 2 0 0 1 2 2v8a2 2 0 0 1 -2 2h-8a2 2 0 0 1 -2 -2v-8a2 2 0 0 1 2 -2zM11 10h2a1 1 0 0 1 1 1v2a1 1 0 0 1 -1 1h-2a1 1 0 0 1 -1 -1v-2a1 1 0 0 1 1 -1zM9 3v3 M15 3v3 M9 18v3 M15 18v3 M3 9h3 M3 15h3 M18 9h3 M18 15h3")
    val Tasks = icon("Tasks", "M4 6h16 M4 12h11 M4 18h6")
    val RefreshRate = icon("RefreshRate", "M4 5h16a1.5 1.5 0 0 1 1.5 1.5v9a1.5 1.5 0 0 1 -1.5 1.5h-16a1.5 1.5 0 0 1 -1.5 -1.5v-9a1.5 1.5 0 0 1 1.5 -1.5z M9 20.5h6 M6.5 11h2.5l1.5-3 3 6 1.5-3h2.5")
    val Gpu = icon("Gpu", "M5 6h14a2 2 0 0 1 2 2v7a2 2 0 0 1 -2 2h-14a2 2 0 0 1 -2 -2v-7a2 2 0 0 1 2 -2zM12.5 11.5a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0 -5 0zM7 10v3 M7 17v3 M11 17v3")
    val Storage = icon("Storage", "M5 6a7 3 0 1 0 14 0a7 3 0 1 0-14 0z M5 6v12a7 3 0 0 0 14 0v-12 M5 12a7 3 0 0 0 14 0")
    val Network = icon("Network", "M8 19v-14 M4.5 8.5l3.5-3.5 3.5 3.5 M16 5v14 M12.5 15.5l3.5 3.5 3.5-3.5")
    val Support = icon("Support", "M4 7l1.5 1.5 3-3 M12 7h8 M4 17l1.5 1.5 3-3 M12 17h8")
    val Measure = icon("Measure", "M5.5 18.5a9 9 0 1 1 13 0 M12 13l4-4 M12 13h0.01")
    val BatteryHistory = icon("BatteryHistory", "M4 7h13a2 2 0 0 1 2 2v6a2 2 0 0 1 -2 2h-13a2 2 0 0 1 -2 -2v-6a2 2 0 0 1 2 -2zM22 11v2 M6 13l2.5-2.5 3 3 3.5-3.5")
    val BatteryLimit = icon("BatteryLimit", "M4 7h13a2 2 0 0 1 2 2v6a2 2 0 0 1 -2 2h-13a2 2 0 0 1 -2 -2v-6a2 2 0 0 1 2 -2zM22 11v2 M10.5 10v2 M10.5 14.5h0.01")
    val Reset = icon("Reset", "M4 5v5h5 M4.3 10a8 8 0 1 1-0.3 4")

    // Система
    val Hidden = icon("Hidden", "M3 12c2.5-4 5.5-6 9-6s6.5 2 9 6c-2.5 4-5.5 6-9 6s-6.5-2-9-6z M9.5 12a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0 -5 0z")
    val HiddenRoot = icon("HiddenRoot", "M4 16a4 4 0 1 0 8 0a4 4 0 1 0 -8 0zM11 13l8-8 M15.5 8.5l3 3")
    val Apps = icon("Apps", "M5.5 4h3a1.5 1.5 0 0 1 1.5 1.5v3a1.5 1.5 0 0 1 -1.5 1.5h-3a1.5 1.5 0 0 1 -1.5 -1.5v-3a1.5 1.5 0 0 1 1.5 -1.5zM15.5 4h3a1.5 1.5 0 0 1 1.5 1.5v3a1.5 1.5 0 0 1 -1.5 1.5h-3a1.5 1.5 0 0 1 -1.5 -1.5v-3a1.5 1.5 0 0 1 1.5 -1.5zM5.5 14h3a1.5 1.5 0 0 1 1.5 1.5v3a1.5 1.5 0 0 1 -1.5 1.5h-3a1.5 1.5 0 0 1 -1.5 -1.5v-3a1.5 1.5 0 0 1 1.5 -1.5zM14 17a3 3 0 1 0 6 0a3 3 0 1 0 -6 0z")
    val Root = icon("Root", "M12 3l7 3v5c0 5-3 8-7 10-4-2-7-5-7-10v-5z M10.5 10.5a1.5 1.5 0 1 0 3 0a1.5 1.5 0 1 0 -3 0zM12 12v3")
    val Shizuku = icon("Shizuku", "M5 5h14a2 2 0 0 1 2 2v10a2 2 0 0 1 -2 2h-14a2 2 0 0 1 -2 -2v-10a2 2 0 0 1 2 -2zM7 10l2.5 2-2.5 2 M13 14.5h4")
    val Developer = icon("Developer", "M9 4c-2 0-2.5 1-2.5 3v2c0 2-1 3-2.5 3 1.5 0 2.5 1 2.5 3v2c0 2 0.5 3 2.5 3 M15 4c2 0 2.5 1 2.5 3v2c0 2 1 3 2.5 3-1.5 0-2.5 1-2.5 3v2c0 2-0.5 3-2.5 3")
    val Guide = icon("Guide", "M12 7c-2-1.5-5-2-8-2v13c3 0 6 0.5 8 2 2-1.5 5-2 8-2v-13c-3 0-6 0.5-8 2z M12 7v13")

    // Інформація про пристрій
    val Info = icon("Info", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0zM12 11v5 M12 8h0.01")
    val Memory = icon("Memory", "M5 7h14a2 2 0 0 1 2 2v5a2 2 0 0 1 -2 2h-14a2 2 0 0 1 -2 -2v-5a2 2 0 0 1 2 -2zM8 10v3 M12 10v3 M16 10v3 M7 16v3 M12 16v3 M17 16v3")
    val Battery = icon("Battery", "M4 7h13a2 2 0 0 1 2 2v6a2 2 0 0 1 -2 2h-13a2 2 0 0 1 -2 -2v-6a2 2 0 0 1 2 -2zM22 11v2 M6 11v2 M10 11v2")
    val Camera = icon("Camera", "M5 8h3l1.5-2.5h5l1.5 2.5h3a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2h-14a2 2 0 0 1-2-2v-7a2 2 0 0 1 2-2z M9 13a3 3 0 1 0 6 0a3 3 0 1 0 -6 0z")
    val Wifi = icon("Wifi", "M3.5 9.5a12 12 0 0 1 17 0 M6.5 13a8 8 0 0 1 11 0 M9.5 16.2a4 4 0 0 1 5 0 M12 19.5h0.01")

    // Програма
    val History = icon("History", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0zM12 7v5l3.5 2")
    val Code = icon("Code", "M8 7l-5 5 5 5 M16 7l5 5-5 5")
    val Search = icon("Search", "M4 10.5a6.5 6.5 0 1 0 13 0a6.5 6.5 0 1 0 -13 0z M15.5 15.5l4.5 4.5")
    val Backup = icon("Backup", "M4 5h16v4h-16z M5.5 9v9a2 2 0 0 0 2 2h9a2 2 0 0 0 2-2v-9 M10 13h4")
    val Refresh = icon("Refresh", "M20 5v5h-5 M19.7 10a8 8 0 1 0 0.3 4")
    val Crash = icon("Crash", "M12 8h0a4 4 0 0 1 4 4v4a4 4 0 0 1 -4 4h0a4 4 0 0 1 -4 -4v-4a4 4 0 0 1 4 -4zM8 12h-4 M16 12h4 M8 16h-4 M16 16h4 M9.5 8l-1.5-3 M14.5 8l1.5-3")

    // Дії та стани
    val Share = icon("Share", "M12 15v-11 M8 8l4-4 4 4 M5 13v5a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-5")
    val Import = icon("Import", "M12 4v11 M8 11l4 4 4-4 M5 13v5a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-5")
    val Download = icon("Download", "M12 4v11 M8 11l4 4 4-4 M5 20h14")
    val Add = icon("Add", "M12 5v14 M5 12h14")
    val Delete = icon("Delete", "M4 7h16 M9 7v-3h6v3 M6 7l1 13h10l1-13 M10 11v5 M14 11v5")
    val Play = icon("Play", "M8 5l11 7-11 7z")
    val Lock = icon("Lock", "M7 11h10a2 2 0 0 1 2 2v6a2 2 0 0 1 -2 2h-10a2 2 0 0 1 -2 -2v-6a2 2 0 0 1 2 -2zM8 11v-3a4 4 0 0 1 8 0v3")
    val Check = icon("Check", "M5 12.5l5 5 9-10")
    val Available = icon("Available", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0zM8 12.5l3 3 5-6")
    val Missing = icon("Missing", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0zM8 12h8")
    val Warning = icon("Warning", "M12 4l9 16h-18z M12 10v4 M12 17h0.01")
    val Better = icon("Better", "M4 17l6-6 3.5 3.5 6.5-6.5 M15 8h5v5")
    val Worse = icon("Worse", "M4 7l6 6 3.5-3.5 6.5 6.5 M15 16h5v-5")
    val Same = icon("Same", "M5 9h14 M5 15h14")
    val Dropdown = icon("Dropdown", "M7 10l5 5 5-5")
    val Next = icon("Next", "M9 6l6 6-6 6", isMirrored = true)
    val Back = icon("Back", "M19 12h-14 M11 6l-6 6 6 6", isMirrored = true)

    /** @param isMirrored віддзеркалити в мовах із письмом справа наліво. */
    private fun icon(name: String, path: String, isMirrored: Boolean = false): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f, autoMirror = isMirrored)
            .addPath(
                pathData = addPathNodes(path),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            )
            .build()
}
