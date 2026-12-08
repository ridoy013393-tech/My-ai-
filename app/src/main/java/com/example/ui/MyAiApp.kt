package com.example.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ui.components.MemoryTelemetryStrip
import com.example.ui.components.MyAiTopBar
import com.example.ui.components.RuntimeProgressAndErrorBanner
import com.example.ui.navigation.ChatRoute
import com.example.ui.navigation.HistoryRoute
import com.example.ui.navigation.ModelsRoute
import com.example.ui.navigation.SettingsRoute
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.ModelsScreen
import com.example.ui.screens.SettingsScreen
import kotlinx.coroutines.launch

private data class NavTab(
    val route: Any,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
)

@Composable
fun MyAiApp(
    viewModel: MyAiViewModel,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    val modelPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importGgufModel(uri)
        }
    }

    val launchModelPicker = {
        modelPickerLauncher.launch(arrayOf("*/*"))
    }

    LaunchedEffect(uiState.transientNotice) {
        val msg = uiState.transientNotice
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearNotice()
        }
    }

    val tabs = listOf(
        NavTab(
            route = ChatRoute,
            label = uiState.strings.chatTab,
            selectedIcon = Icons.AutoMirrored.Filled.Chat,
            unselectedIcon = Icons.AutoMirrored.Outlined.Chat,
            testTag = "nav_tab_chat",
        ),
        NavTab(
            route = ModelsRoute,
            label = uiState.strings.modelsTab,
            selectedIcon = Icons.Filled.Memory,
            unselectedIcon = Icons.Outlined.Memory,
            testTag = "nav_tab_models",
        ),
        NavTab(
            route = HistoryRoute,
            label = uiState.strings.historyTab,
            selectedIcon = Icons.Filled.History,
            unselectedIcon = Icons.Outlined.History,
            testTag = "nav_tab_history",
        ),
        NavTab(
            route = SettingsRoute,
            label = uiState.strings.settingsTab,
            selectedIcon = Icons.Filled.Tune,
            unselectedIcon = Icons.Outlined.Tune,
            testTag = "nav_tab_settings",
        ),
    )

    fun navigateTo(route: Any) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 720.dp

        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                Column {
                    MyAiTopBar(
                        strings = uiState.strings,
                        language = uiState.language,
                        mode = uiState.inferenceMode,
                        runtimeState = uiState.runtimeState,
                        onToggleMode = { viewModel.setInferenceMode(it) },
                        onToggleLanguage = { viewModel.setLanguage(it) },
                        onStatusClick = { navigateTo(ModelsRoute) },
                    )
                    MemoryTelemetryStrip(
                        memory = uiState.memorySnapshot,
                        runtimeState = uiState.runtimeState,
                        strings = uiState.strings,
                    )
                    RuntimeProgressAndErrorBanner(
                        runtimeState = uiState.runtimeState,
                        importState = uiState.importState,
                        strings = uiState.strings,
                        onRetrySafeMode = { viewModel.retryActiveModelSafeMode() },
                        onDismissImport = { viewModel.dismissImportStatus() },
                    )
                }
            },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        windowInsets = WindowInsets.navigationBars,
                    ) {
                        tabs.forEach { tab ->
                            val selected = currentDestination?.hasRoute(tab.route::class) == true
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTo(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label,
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag(tab.testTag),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (useRail) {
                    NavigationRail(
                        modifier = Modifier
                            .fillMaxHeight()
                            .windowInsetsPadding(WindowInsets.navigationBars),
                    ) {
                        tabs.forEach { tab ->
                            val selected = currentDestination?.hasRoute(tab.route::class) == true
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTo(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label,
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag(tab.testTag),
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    NavHost(
                        navController = navController,
                        startDestination = ChatRoute,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        composable<ChatRoute> {
                            ChatScreen(
                                uiState = uiState,
                                onSendMessage = { viewModel.sendMessage(it) },
                                onStopGeneration = { viewModel.stopGeneration() },
                                onClearChat = { viewModel.clearActiveChat() },
                                onNewChat = { viewModel.startNewChat() },
                                onImportModelClick = launchModelPicker,
                                onOpenModelsTab = { navigateTo(ModelsRoute) },
                                onNotice = { msg ->
                                    coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
                                },
                            )
                        }
                        composable<ModelsRoute> {
                            ModelsScreen(
                                uiState = uiState,
                                onImportModelClick = launchModelPicker,
                                onLoadModel = { viewModel.loadModel(it) },
                                onUnloadModel = { viewModel.unloadCurrentModel() },
                                onDeleteModel = { viewModel.deleteModel(it) },
                            )
                        }
                        composable<HistoryRoute> {
                            HistoryScreen(
                                uiState = uiState,
                                onSelectConversation = { id ->
                                    viewModel.selectConversation(id)
                                    navigateTo(ChatRoute)
                                },
                                onDeleteConversation = { viewModel.deleteConversation(it) },
                                onDeleteAll = { viewModel.deleteAllConversations() },
                                onNewChat = {
                                    viewModel.startNewChat()
                                    navigateTo(ChatRoute)
                                },
                            )
                        }
                        composable<SettingsRoute> {
                            SettingsScreen(
                                uiState = uiState,
                                onSelectLanguage = { viewModel.setLanguage(it) },
                                onSaveConfig = { viewModel.updateInferenceConfig(it) },
                                onNotice = { msg ->
                                    coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
