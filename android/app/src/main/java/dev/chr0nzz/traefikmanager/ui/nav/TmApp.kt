package dev.chr0nzz.traefikmanager.ui.nav

import dev.chr0nzz.traefikmanager.data.model.RouteKey
import dev.chr0nzz.traefikmanager.data.store.MigrationNotice
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.Icon
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.ui.components.ProvideTopBarMenu
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteItem
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.NavType
import androidx.navigation.compose.rememberNavController
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.navigation.navArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import dev.chr0nzz.traefikmanager.data.model.SavedItem
import android.net.Uri
import dev.chr0nzz.traefikmanager.data.api.ApiState
import dev.chr0nzz.traefikmanager.ui.components.LoadingState
import dev.chr0nzz.traefikmanager.ui.components.LocalNetworkAccess
import dev.chr0nzz.traefikmanager.ui.components.rememberLocalNetworkRequest
import dev.chr0nzz.traefikmanager.ui.components.asString
import dev.chr0nzz.traefikmanager.ui.connect.ConnectScreen
import dev.chr0nzz.traefikmanager.ui.certs.CertificatesScreen
import dev.chr0nzz.traefikmanager.ui.backups.BackupsScreen
import dev.chr0nzz.traefikmanager.ui.crowdsec.CrowdSecScreen
import dev.chr0nzz.traefikmanager.ui.dashboard.DashboardScreen
import dev.chr0nzz.traefikmanager.ui.logs.LogsScreen
import dev.chr0nzz.traefikmanager.ui.plugins.PluginsScreen
import dev.chr0nzz.traefikmanager.ui.middlewares.MiddlewareFormScreen
import dev.chr0nzz.traefikmanager.ui.middlewares.MiddlewareTemplatesScreen
import dev.chr0nzz.traefikmanager.ui.middlewares.MiddlewaresScreen
import dev.chr0nzz.traefikmanager.ui.routes.RouteFormScreen
import dev.chr0nzz.traefikmanager.ui.routes.RouteRawScreen
import dev.chr0nzz.traefikmanager.ui.routes.RoutesScreen
import dev.chr0nzz.traefikmanager.ui.settings.AppearanceScreen
import dev.chr0nzz.traefikmanager.ui.settings.ConnectionSettingsScreen
import dev.chr0nzz.traefikmanager.ui.settings.SettingsRoutes
import dev.chr0nzz.traefikmanager.ui.settings.StaticConfigScreen
import dev.chr0nzz.traefikmanager.ui.settings.AboutScreen
import dev.chr0nzz.traefikmanager.ui.settings.AuthSettingsScreen
import dev.chr0nzz.traefikmanager.ui.settings.DiagnosticsScreen
import dev.chr0nzz.traefikmanager.ui.settings.AgentConfigScreen
import dev.chr0nzz.traefikmanager.ui.settings.NotificationHistoryScreen
import dev.chr0nzz.traefikmanager.ui.settings.NotificationsScreen
import dev.chr0nzz.traefikmanager.ui.settings.ServersScreen
import dev.chr0nzz.traefikmanager.ui.settings.SettingsScreen
import dev.chr0nzz.traefikmanager.ui.providers.ProviderScreen
import dev.chr0nzz.traefikmanager.ui.routemap.RouteMapScreen
import dev.chr0nzz.traefikmanager.ui.services.ServicesScreen
import kotlinx.coroutines.launch
import dev.chr0nzz.traefikmanager.data.repo.ServerEntry
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.IconButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.automirrored.outlined.MenuOpen
import dev.chr0nzz.traefikmanager.ui.components.ProvideContentWidth
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.style.TextOverflow
import dev.chr0nzz.traefikmanager.data.model.fmt

private const val ROUTE_FORM = "route_form"
private const val ROUTE_RAW = "route_raw"
private const val MW_FORM = "middleware_form"
private const val MW_TEMPLATES = "middleware_templates"
private const val SAVED = "saved"

private fun NavHostController.closeSaved(item: SavedItem?) {
    if (item != null) previousBackStackEntry?.savedStateHandle?.set(SAVED, item.encode())
    popBackStack()
}

@Composable
private fun NavBackStackEntry.saved(): SavedItem? {
    val text by savedStateHandle.getStateFlow<String?>(SAVED, null).collectAsStateWithLifecycle()
    return remember(text) { SavedItem.decode(text) }
}

private fun NavBackStackEntry.savedShown() = savedStateHandle.set<String?>(SAVED, null)

@Composable
fun TmApp(
    apiState: ApiState,
    migrationNotice: String? = null,
    onNoticeShown: () -> Unit = {},
    widgetDestination: String? = null,
    widgetServerId: String? = null,
    onWidgetTargetHandled: () -> Unit = {},
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current

    LaunchedEffect(migrationNotice) {
        val notice = migrationNotice ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(
            message = MigrationNotice.text(notice).resolve(resources),
            withDismissAction = true,
        )
        onNoticeShown()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        when (apiState) {
            ApiState.Loading -> LoadingState()
            ApiState.Disconnected -> ConnectScreen()
            is ApiState.Ready -> ConnectedApp(
                widgetDestination = widgetDestination,
                widgetServerId = widgetServerId,
                onWidgetTargetHandled = onWidgetTargetHandled,
            )
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .safeDrawingPadding(),
        )
    }
}

@Composable
private fun ConnectedApp(
    widgetDestination: String? = null,
    widgetServerId: String? = null,
    onWidgetTargetHandled: () -> Unit = {},
    viewModel: RootViewModel = hiltViewModel(),
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    val badges by viewModel.badges.collectAsStateWithLifecycle()
    val destinations by viewModel.destinations.collectAsStateWithLifecycle()
    val servers by viewModel.servers.collectAsStateWithLifecycle()
    val activeServer by viewModel.activeServer.collectAsStateWithLifecycle()
    val switchingServer by viewModel.switching.collectAsStateWithLifecycle()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle(RootViewModel.DefaultPreferences)
    var serverListExpanded by rememberSaveable { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val biometricAvailable = remember(context) { AppLock.available(context) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val withLocalNetwork = rememberLocalNetworkRequest()

    LaunchedEffect(Unit) {
        if (!LocalNetworkAccess.askedOnLaunch) {
            LocalNetworkAccess.askedOnLaunch = true
            withLocalNetwork {}
        }
    }

    LaunchedEffect(drawerState.isOpen) {
        if (drawerState.isOpen) viewModel.loadServers()
    }

    val goTo: (TmDestination, String?) -> Unit = { destination, query ->
        navController.navigate(destination.route + query?.let { "?$it" }.orEmpty()) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    val suiteType = NavigationSuiteScaffoldDefaults.navigationSuiteType(currentWindowAdaptiveInfo())
    val bar = suiteType == NavigationSuiteType.ShortNavigationBarCompact ||
        suiteType == NavigationSuiteType.ShortNavigationBarMedium ||
        suiteType == NavigationSuiteType.NavigationBar

    var sidebarOpen by rememberSaveable { mutableStateOf(true) }
    val sidebar = !bar && sidebarOpen
    LaunchedEffect(bar) { if (!bar) drawerState.close() }

    val navMenu: @Composable (inDrawer: Boolean) -> Unit = { inDrawer ->
        NavMenu(
            servers = servers,
            activeServer = activeServer,
            serverListExpanded = serverListExpanded,
            switchingServer = switchingServer,
            onToggleServers = { serverListExpanded = !serverListExpanded },
            onSelectServer = { id ->
                serverListExpanded = false
                viewModel.switchServer(id)
                if (inDrawer) scope.launch { drawerState.close() }
            },
            destinations = destinations,
            badges = badges,
            isSelected = { destination ->
                currentDestination?.hierarchy?.any { it.route?.substringBefore('?') == destination.route } == true
            },
            onSelect = { destination ->
                if (inDrawer) scope.launch { drawerState.close() }
                goTo(destination, null)
            },
            onCollapse = if (inDrawer) null else ({ sidebarOpen = false }),
        )
    }

    LaunchedEffect(sidebar) { if (sidebar) viewModel.loadServers() }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = bar,
        drawerContent = {
            ModalDrawerSheet(drawerState = drawerState) { navMenu(true) }
        },
    ) {
    Row(modifier = Modifier.fillMaxSize()) {
    if (sidebar) {
        PermanentDrawerSheet(
            modifier = Modifier.width(SidebarWidth),
            drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) { navMenu(false) }
    }

    val activeAgentId by viewModel.activeAgentId.collectAsStateWithLifecycle()
    val navScope = navScopeOf(activeAgentId, bar)
    val savedRoutes = preferences.navScopes[navScope] ?: preferences.navItems
    val chosen = savedRoutes
        .mapNotNull { route -> destinations.firstOrNull { it.route == route } }
    val suiteDestinations = when {
        chosen.isNotEmpty() -> chosen.take(if (bar) 5 else 8)
        bar -> {
            val primary = destinations.filter { it.primary }
            (primary + destinations.filterNot { it.primary }).take(5)
        }
        else -> destinations
    }
    var navEditorOpen by rememberSaveable { mutableStateOf(false) }
    val editorRequested by viewModel.navEditorOpen.collectAsStateWithLifecycle()
    LaunchedEffect(editorRequested) {
        if (editorRequested) {
            navEditorOpen = true
            viewModel.consumeNavEditor()
        }
    }

    if (navEditorOpen) {
        NavBarEditorSheet(
            available = destinations,
            chosen = chosen.map { it.route },
            railLayout = !bar,
            onSave = { routes ->
                navEditorOpen = false
                scope.launch { viewModel.setNavItems(navScope, routes) }
            },
            onDismiss = { navEditorOpen = false },
        )
    }

    LaunchedEffect(widgetDestination, widgetServerId) {
        val route = widgetDestination ?: return@LaunchedEffect
        if (widgetServerId != null) viewModel.switchServer(widgetServerId.takeIf { it.isNotEmpty() })
        TmDestination.entries.firstOrNull { it.route == route }?.let { goTo(it, null) }
        onWidgetTargetHandled()
    }

    LaunchedEffect(destinations, currentDestination?.route) {
        val route = currentDestination?.route ?: return@LaunchedEffect
        val known = TmDestination.entries.firstOrNull { it.route == route } ?: return@LaunchedEffect
        if (known !in destinations) goTo(TmDestination.Home, null)
    }

    NavigationSuiteScaffold(
        containerColor = MaterialTheme.colorScheme.background,
        navigationSuiteType = when {
            sidebar -> NavigationSuiteType.None
            preferences.hideNavBar && bar -> NavigationSuiteType.None
            else -> suiteType
        },
        navigationItemVerticalArrangement = if (bar) Arrangement.Center else Arrangement.Top,
        navigationItems = {
            if (!bar) {
                NavigationSuiteItem(
                    selected = false,
                    onClick = { sidebarOpen = true },
                    icon = { Icon(Icons.Outlined.Menu, contentDescription = null) },
                    label = { Text(stringResource(R.string.nav_menu), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationSuiteType = suiteType,
                )
            }
            suiteDestinations.forEach { destination ->
                NavigationSuiteItem(
                    selected = currentDestination?.hierarchy?.any { it.route?.substringBefore('?') == destination.route } == true,
                    onClick = { goTo(destination, null) },
                    icon = { Icon(destination.icon, contentDescription = null) },
                    label = { Text(destination.label.asString(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationSuiteType = suiteType,
                    badge = railBadge(badges.forRoute(destination.route), counted = !bar),
                )
            }
        },
    ) {
        val fade = tween<Float>(durationMillis = 200)
        ProvideTopBarMenu(bar) {
        ProvideContentWidth(Modifier.fillMaxSize()) {
        NavHost(
            navController = navController,
            startDestination = TmDestination.Home.route,
            modifier = Modifier.fillMaxSize(),
            enterTransition = { fadeIn(fade) + scaleIn(initialScale = 0.94f, animationSpec = fade) },
            exitTransition = { fadeOut(fade) },
            popEnterTransition = { fadeIn(fade) + scaleIn(initialScale = 0.94f, animationSpec = fade) },
            popExitTransition = { fadeOut(fade) },
        ) {
            composable(TmDestination.Home.route) {
                DashboardScreen(
                    onOpenRoutes = { status, proto ->
                        val query = listOfNotNull(
                            status?.let { "status=$it" },
                            proto?.let { "proto=$it" },
                        ).joinToString("&")
                        goTo(TmDestination.Routes, query.ifEmpty { null })
                    },
                    onOpenDrawer = { scope.launch { drawerState.open() } },
                    onOpenNotifications = { navController.navigate(SettingsRoutes.NOTIFICATION_HISTORY) },
                    onOpenServices = { status ->
                        goTo(TmDestination.Services, status?.let { "status=$it" })
                    },
                    onOpenMiddlewares = { goTo(TmDestination.Middlewares, null) },
                )
            }
            composable(
                route = "${TmDestination.Routes.route}?status={status}&proto={proto}&id={id}",
                arguments = listOf(
                    navArgument("status") { nullable = true; defaultValue = null },
                    navArgument("proto") { nullable = true; defaultValue = null },
                    navArgument("id") { nullable = true; defaultValue = null },
                ),
            ) { entry ->
                RoutesScreen(
                    initialStatus = entry.arguments?.getString("status"),
                    initialProto = entry.arguments?.getString("proto"),
                    initialRouteId = entry.arguments?.getString("id"),
                    saved = entry.saved(),
                    onSavedShown = { entry.savedShown() },
                    onOpenDrawer = { scope.launch { drawerState.open() } },
                    onCreateRoute = { navController.navigate(ROUTE_FORM) },
                    onEditRoute = { key ->
                        navController.navigate("$ROUTE_FORM?routeId=${Uri.encode(key.encode())}")
                    },
                    onEditYaml = { key ->
                        navController.navigate("$ROUTE_RAW/${Uri.encode(key.encode())}")
                    },
                )
            }
            composable(
                route = "$ROUTE_FORM?routeId={routeId}",
                arguments = listOf(
                    navArgument("routeId") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                ),
            ) { entry ->
                val route = RouteKey.saved(entry.arguments?.getString("routeId"))
                RouteFormScreen(
                    route = route,
                    onClose = { navController.popBackStack() },
                    onSaved = { navController.closeSaved(it.takeIf { route != null }) },
                )
            }
            composable(
                route = "$ROUTE_RAW/{routeId}",
                arguments = listOf(navArgument("routeId") { type = NavType.StringType }),
            ) { entry ->
                val route = RouteKey.saved(entry.arguments?.getString("routeId")) ?: return@composable
                RouteRawScreen(
                    route = route,
                    onClose = { navController.popBackStack() },
                    onSaved = { navController.closeSaved(SavedItem(route.id.substringAfter("::"))) },
                )
            }
            composable(TmDestination.Middlewares.route) { entry ->
                MiddlewaresScreen(
                    saved = entry.saved(),
                    onSavedShown = { entry.savedShown() },
                    onOpenDrawer = { scope.launch { drawerState.open() } },
                    onCreate = { navController.navigate(MW_FORM) },
                    onEdit = { choice -> navController.navigate("$MW_FORM?name=${Uri.encode(choice)}") },
                    onOpenTemplates = { navController.navigate(MW_TEMPLATES) },
                )
            }
            composable(
                route = "$MW_FORM?name={name}",
                arguments = listOf(
                    navArgument("name") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                ),
            ) { entry ->
                val middleware = entry.arguments?.getString("name")
                MiddlewareFormScreen(
                    middleware = middleware,
                    onClose = { navController.popBackStack() },
                    onSaved = { navController.closeSaved(it.takeIf { middleware != null }) },
                )
            }
            composable(MW_TEMPLATES) {
                MiddlewareTemplatesScreen(onClose = { navController.popBackStack() })
            }
            composable(
                route = "${TmDestination.Services.route}?status={status}",
                arguments = listOf(navArgument("status") { nullable = true; defaultValue = null }),
            ) { entry ->
                ServicesScreen(
                    onOpenDrawer = { scope.launch { drawerState.open() } },
                    initialStatus = entry.arguments?.getString("status"),
                )
            }
            composable(TmDestination.Certificates.route) {
                CertificatesScreen(
                    onOpenDrawer = { scope.launch { drawerState.open() } },
                )
            }
            composable(TmDestination.Plugins.route) {
                PluginsScreen(
                    onOpenDrawer = { scope.launch { drawerState.open() } },
                )
            }
            composable(TmDestination.RouteMap.route) {
                RouteMapScreen(onOpenDrawer = { scope.launch { drawerState.open() } })
            }
            composable(TmDestination.Logs.route) {
                LogsScreen(
                    onOpenDrawer = { scope.launch { drawerState.open() } },
                )
            }
            composable(TmDestination.Settings.route) {
                SettingsScreen(
                    onOpenDrawer = { scope.launch { drawerState.open() } },
                    onOpen = { route -> navController.navigate(route) },
                    onDisconnect = { viewModel.disconnect() },
                    activeServerName = activeServer?.label?.asString() ?: stringResource(R.string.common_host),
                    hostSelected = activeServer?.isHost ?: true,
                )
            }
            composable(SettingsRoutes.STATIC_CONFIG) {
                StaticConfigScreen(onClose = { navController.popBackStack() })
            }
            composable(SettingsRoutes.DIAGNOSTICS) {
                DiagnosticsScreen(onClose = { navController.popBackStack() })
            }
            composable(SettingsRoutes.ABOUT) {
                AboutScreen(onClose = { navController.popBackStack() })
            }
            composable(SettingsRoutes.AUTH) {
                AuthSettingsScreen(onClose = { navController.popBackStack() })
            }
            composable(SettingsRoutes.NOTIFICATION_HISTORY) {
                NotificationHistoryScreen(onClose = { navController.popBackStack() })
            }
            composable(SettingsRoutes.NOTIFICATIONS) {
                NotificationsScreen(onClose = { navController.popBackStack() })
            }
            composable(SettingsRoutes.AGENTS) {
                ServersScreen(
                    onClose = { navController.popBackStack() },
                    onConfigure = { agentId -> navController.navigate(SettingsRoutes.agentConfig(agentId)) },
                )
            }
            composable(
                route = SettingsRoutes.AGENT_CONFIG,
                arguments = listOf(navArgument("agentId") { type = NavType.StringType }),
            ) {
                AgentConfigScreen(onClose = { navController.popBackStack() })
            }
            composable(SettingsRoutes.CONNECTION) {
                ConnectionSettingsScreen(onClose = { navController.popBackStack() })
            }
            composable(SettingsRoutes.APPEARANCE) {
                AppearanceScreen(
                    onClose = { navController.popBackStack() },
                    biometricAvailable = biometricAvailable,
                )
            }
            composable(TmDestination.Backups.route) {
                BackupsScreen(onOpenDrawer = { scope.launch { drawerState.open() } })
            }
            composable(TmDestination.CrowdSec.route) {
                CrowdSecScreen(
                    onOpenDrawer = { scope.launch { drawerState.open() } },
                )
            }
            TmDestination.entries.forEach { destination ->
                val page = destination.provider ?: return@forEach
                composable(destination.route) {
                    ProviderScreen(
                        page = page,
                        onOpenDrawer = { scope.launch { drawerState.open() } },
                    )
                }
            }
        }
        }
        }
    }
    }
    }
}

private val SidebarWidth = 280.dp

@Composable
private fun NavMenu(
    servers: List<ServerEntry>,
    activeServer: ServerEntry?,
    serverListExpanded: Boolean,
    switchingServer: Boolean,
    onToggleServers: () -> Unit,
    onSelectServer: (String?) -> Unit,
    destinations: List<TmDestination>,
    badges: NavBadges,
    isSelected: (TmDestination) -> Boolean,
    onSelect: (TmDestination) -> Unit,
    onCollapse: (() -> Unit)?,
) {
    if (onCollapse != null) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(end = 8.dp, top = 8.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            IconButton(onClick = onCollapse) {
                Icon(Icons.AutoMirrored.Outlined.MenuOpen, contentDescription = stringResource(R.string.common_collapse))
            }
        }
    }
    ServerSwitcherHeader(
        servers = servers,
        active = activeServer,
        expanded = serverListExpanded,
        switching = switchingServer,
        onToggle = onToggleServers,
        onSelect = onSelectServer,
    )
    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        TmSection.entries.filter { section -> destinations.any { it.section == section } }.forEach { section ->
            Text(
                text = stringResource(section.label).uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 28.dp, end = 28.dp, top = 12.dp, bottom = 6.dp),
            )
            destinations.filter { it.section == section }.forEach { destination ->
                NavigationDrawerItem(
                    label = { Text(destination.label.asString()) },
                    icon = { Icon(destination.icon, contentDescription = null) },
                    badge = drawerBadge(badges.forRoute(destination.route)),
                    selected = isSelected(destination),
                    onClick = { onSelect(destination) },
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
            }
        }
    }
}

private fun badgeLabel(value: Int): String = if (value > 999) "${999.fmt()}+" else value.fmt()

private fun drawerBadge(badge: NavBadge): (@Composable () -> Unit)? = when {
    badge.alerts > 0 -> {
        {
            val description = alertLabel(badge.alerts)
            Badge(modifier = Modifier.semantics { contentDescription = description }) {
                Text(badgeLabel(badge.alerts))
            }
        }
    }
    badge.count > 0 -> {
        {
            val description = totalLabel(badge.count)
            Text(
                text = badgeLabel(badge.count),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { contentDescription = description },
            )
        }
    }
    else -> null
}

private fun railBadge(badge: NavBadge, counted: Boolean): (@Composable () -> Unit)? = when {
    badge.alerts > 0 -> {
        {
            val description = alertLabel(badge.alerts)
            Badge(modifier = Modifier.semantics { contentDescription = description }) {
                Text(badgeLabel(badge.alerts))
            }
        }
    }
    counted && badge.count > 0 -> {
        {
            val description = totalLabel(badge.count)
            Badge(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.semantics { contentDescription = description },
            ) {
                Text(badgeLabel(badge.count))
            }
        }
    }
    else -> null
}

@Composable
private fun alertLabel(alerts: Int): String = pluralStringResource(R.plurals.nav_badge_alerts, alerts, alerts)

@Composable
private fun totalLabel(count: Int): String = pluralStringResource(R.plurals.nav_badge_total, count, count)

private fun navScopeOf(serverId: String?, bar: Boolean): String =
    (serverId?.takeIf { it.isNotBlank() } ?: "host") + "|" + if (bar) "bar" else "rail"
