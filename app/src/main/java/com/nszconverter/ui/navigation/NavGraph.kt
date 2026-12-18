package com.nszconverter.ui.navigation

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import com.nszconverter.ui.detail.JobDetailScreen
import com.nszconverter.ui.eden.EdenExportScreen
import com.nszconverter.ui.nup.NupScreen
import com.nszconverter.ui.nup.NupTool
import com.nszconverter.ui.cleanup.CleanupScreen
import com.nszconverter.ui.repack.RepackRoutes
import com.nszconverter.ui.repack.RepackScreen
import com.nszconverter.ui.home.HomeScreen
import com.nszconverter.ui.onboarding.OnboardingScreen
import com.nszconverter.ui.settings.SettingsScreen

@Composable
fun NavGraph(
    navController: NavHostController,
    startDestination: String,
    padding: PaddingValues,
) {
    NavHost(
        navController = navController,
        startDestination = startDestination,
    ) {
        composable(Destination.Onboarding.route) {
            OnboardingScreen(
                onFinished = {
                    navController.navigate(Destination.Home.route) {
                        popUpTo(Destination.Onboarding.route) { inclusive = true }
                    }
                },
            )
        }
        composable(Destination.Home.route) {
            HomeScreen(
                padding = padding,
                onJobClicked = { id -> navController.navigate(Destination.JobDetail.build(id)) },
                onOpenEdit = { openInRepack(navController, RepackRoutes.EDIT) },
                // a finished job's file: its page in the Library
                onShowInLibrary = { path ->
                    com.nszconverter.ui.library.LibraryNav.open(path)
                    navController.navigate(Destination.Library.route) {
                        popUpTo(Destination.Home.route) { inclusive = false; saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
            )
        }
        composable(Destination.Library.route) {
            com.nszconverter.ui.library.LibraryScreen(
                padding = padding,
                // opened in the Repack tab, not on top of the Library: the Library tab then always goes back to the Library itself
                onEdit = { openInRepack(navController, RepackRoutes.EDIT) },
                onCompress = { openInRepack(navController, RepackRoutes.COMPRESS) },
                onBuild = { openInRepack(navController, RepackRoutes.GAME) },
                onConvert = { openInRepack(navController, RepackRoutes.TO_EDEN) },
                onSaves = { navController.navigate("saves") },
                onDevices = { navController.navigate("devices") },
            )
        }
        composable(Destination.Repack.route) {
            RepackScreen(padding = padding, open = { navController.navigate(it) })
        }
        // Add games: files, a dump folder and Eden installs are tabs of one page; each old route opens its tab
        composable(RepackRoutes.GAME) { com.nszconverter.ui.repack.AddGamesScreen(padding = padding, start = 0, onBack = { navController.popBackStack() }) }
        composable(RepackRoutes.FOLDER) { com.nszconverter.ui.repack.AddGamesScreen(padding = padding, start = 1, onBack = { navController.popBackStack() }) }
        composable(RepackRoutes.EDEN) { com.nszconverter.ui.repack.AddGamesScreen(padding = padding, start = 2, onBack = { navController.popBackStack() }) }
        composable(RepackRoutes.EDIT) { NupScreen(padding = padding, tool = NupTool.EDIT, onBack = { navController.popBackStack() }) }
        composable(RepackRoutes.TO_EDEN) { NupScreen(padding = padding, tool = NupTool.TO_EDEN, onBack = { navController.popBackStack() }) }
        composable(RepackRoutes.COMPRESS) { NupScreen(padding = padding, tool = NupTool.COMPRESS, onBack = { navController.popBackStack() }) }
        composable(Destination.Cleanup.route) {
            CleanupScreen(padding = padding)
        }
        composable(Destination.Settings.route) {
            SettingsScreen(padding = padding, onLanguage = { navController.navigate("settings/language") })
        }
        composable("devices") { com.nszconverter.ui.devices.DevicesScreen(padding = padding, onBack = { navController.popBackStack() }) }
        composable("saves") { com.nszconverter.ui.saves.SavesScreen(padding = padding, onBack = { navController.popBackStack() }) }
        composable("settings/language") { com.nszconverter.ui.settings.LanguageScreen(padding = padding, onBack = { navController.popBackStack() }) }
        composable(Destination.JobDetail.route) { entry ->
            val id = entry.arguments?.getString("id").orEmpty()
            JobDetailScreen(
                jobId = id,
                onBack = { navController.popBackStack() },
            )
        }
    }
}

/** A Repack tool opened from another tab: switches to the Repack tab first (as its tab button does), then opens the tool there. */
private fun openInRepack(nav: androidx.navigation.NavHostController, route: String) {
    nav.navigate(Destination.Repack.route) {
        popUpTo(Destination.Home.route) { inclusive = false; saveState = true }
        launchSingleTop = true
    }
    nav.navigate(route)
}
