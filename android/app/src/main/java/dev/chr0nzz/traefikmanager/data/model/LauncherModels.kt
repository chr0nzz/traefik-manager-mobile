package dev.chr0nzz.traefikmanager.data.model

import dev.chr0nzz.traefikmanager.R

data class LauncherGroup(
    val name: String,
    val apps: List<LauncherApp>,
    val custom: Boolean = false,
)

data class LauncherApp(
    val route: Route,
    val name: String,
    val host: String,
    val url: String?,
    val reason: UiText?,
    val hidden: Boolean,
    val group: String,
) {
    val id: String get() = route.id
}

object LauncherBuilder {

    private val RULES = listOf(
        "Media" to listOf(
            "plex", "jellyfin", "emby", "navidrome", "kavita", "komga", "audiobookshelf", "sonarr",
            "radarr", "lidarr", "readarr", "whisparr", "prowlarr", "qbittorrent", "transmission",
            "deluge", "sabnzbd", "nzbget", "bazarr", "tautulli", "overseerr", "requestrr", "immich",
            "photoprism", "pigallery", "damselfly",
        ),
        "Monitoring" to listOf(
            "grafana", "prometheus", "alertmanager", "loki", "uptime", "kuma", "glances", "netdata",
            "zabbix", "influx", "telegraf", "speedtest", "myspeed", "healthchecks", "statping",
            "gatus", "scrutiny",
        ),
        "Infrastructure" to listOf(
            "traefik", "portainer", "proxmox", "cockpit", "nginx", "caddy", "haproxy", "watchtower",
            "dozzle", "komodo", "flint", "gitea", "gitlab", "forgejo", "drone", "jenkins", "vault",
            "consul", "nomad", "ansible", "terraform", "penpot", "n8n", "windmill",
        ),
        "Security" to listOf(
            "authentik", "authelia", "vaultwarden", "bitwarden", "crowdsec", "fail2ban", "wireguard",
            "vpn", "keycloak", "zitadel", "casdoor", "lldap", "kanidm",
        ),
        "Home" to listOf(
            "homeassistant", "home-assistant", "nodered", "node-red", "esphome", "zigbee2mqtt",
            "z2m", "frigate", "scrypted", "wyze", "tuya", "matter", "openhabing",
        ),
        "Files & Data" to listOf(
            "nextcloud", "seafile", "filebrowser", "syncthing", "paperless", "mealie", "tandoor",
            "grocy", "bookstack", "wiki", "notion", "obsidian", "miniflux", "freshrss", "wallabag",
            "linkding", "shlink",
        ),
        "Network" to listOf(
            "pihole", "adguard", "unifi", "technitium", "bind", "nginx-proxy", "ddclient",
            "cloudflare", "tailscale", "zerotier", "headscale", "netbird",
        ),
        "Dev" to listOf(
            "gitea", "gitlab", "forgejo", "github", "gogs", "drone", "jenkins", "argocd", "harbor",
            "registry", "sonar", "nexus", "artifactory", "semaphore", "woodpecker", "act",
            "renovate", "dependabot", "code-server", "coder", "vscode", "jupyter", "jupyterlab",
            "mlflow", "airflow", "prefect", "dagster",
        ),
        "Servers" to listOf(
            "proxmox", "cockpit", "idrac", "ilo", "ipmi", "esxi", "xcp", "xen", "hyperv", "kvm",
            "pve", "unraid", "truenas", "freenas", "opnsense", "pfsense", "mikrotik", "synology",
            "qnap", "asustor",
        ),
    )

    private const val OTHER = "Other"

    fun order(config: DashboardConfig): List<String> =
        config.customGroups.map { it.name } + RULES.map { it.first } + OTHER

    private fun sections(config: DashboardConfig, used: Set<String>): List<String> {
        val chosen = config.groupOrder.orEmpty()
        if (chosen.isEmpty()) return order(config)
        val custom = config.customGroups.map { it.name }.distinct()
        val shown = (builtInGroups - custom.toSet()).filter { it in used } + custom + listOf(OTHER).filter { it in used && it !in custom }
        return sorted(shown, chosen)
    }

    private fun sorted(shown: List<String>, chosen: List<String>): List<String> {
        val out = chosen.distinct().filter { it in shown }.toMutableList()
        shown.forEachIndexed { index, name ->
            if (name in out) return@forEachIndexed
            val before = shown.take(index).lastOrNull { it in out }
            out.add(if (before == null) 0 else out.indexOf(before) + 1, name)
        }
        return out
    }

    fun build(routes: List<Route>, config: DashboardConfig, includeHidden: Boolean): List<LauncherGroup> {
        val customNames = config.customGroups.map { it.name }.toSet()
        val apps = routes.map { route -> app(route, config) }
            .filter { includeHidden || !it.hidden }
        val byGroup = apps.groupBy { it.group }
        return sections(config, byGroup.keys).mapNotNull { name ->
            val members = byGroup[name].orEmpty()
            if (members.isEmpty()) {
                null
            } else {
                LauncherGroup(
                    name = name,
                    apps = members.sortedBy { it.name.lowercase() },
                    custom = name in customNames,
                )
            }
        }
    }

    fun app(route: Route, config: DashboardConfig): LauncherApp {
        val override = config.routeOverrides[route.id]
        val launch = launchUrl(route, override)
        return LauncherApp(
            route = route,
            name = override?.displayName?.takeIf { it.isNotEmpty() } ?: route.name,
            host = launch?.removePrefix("https://")?.removePrefix("http://")
                ?: route.target.ifEmpty { route.serviceName },
            url = launch,
            reason = if (launch == null) reason(route, override) else null,
            hidden = override?.hidden == true,
            group = groupFor(route, config),
        )
    }

    private fun launchUrl(route: Route, override: RouteOverride?): String? {
        if (override?.linkDisabled == true) return null
        val custom = override?.url.orEmpty()
        if (custom.isNotEmpty()) {
            return custom.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        }
        if (route.protocol.equals("tcp", true) || route.protocol.equals("udp", true)) return null
        val host = route.hosts.firstOrNull { !it.contains('*') } ?: return null
        return "https://$host"
    }

    private fun reason(route: Route, override: RouteOverride?): UiText = UiText.of(
        when {
            override?.linkDisabled == true -> R.string.dashboard_no_link_disabled
            override?.url?.isNotEmpty() == true -> R.string.dashboard_no_link_bad_override
            route.protocol.equals("tcp", true) || route.protocol.equals("udp", true) -> R.string.dashboard_no_link_stream
            route.rule.isEmpty() -> R.string.dashboard_no_link_no_rule
            route.hosts.any { it.contains('*') } -> R.string.dashboard_no_link_wildcard
            route.hosts.isEmpty() -> R.string.dashboard_no_link_no_host
            else -> R.string.dashboard_no_link_pattern
        },
    )

    fun groupFor(route: Route, config: DashboardConfig): String {
        val chosen = config.routeOverrides[route.id]?.group.orEmpty()
        if (chosen.isNotEmpty()) {
            if (config.customGroups.any { it.name == chosen }) return chosen
            if (RULES.any { it.first == chosen }) return chosen
        }
        val name = route.name.lowercase().replace("-", "").replace("_", "")
        val service = route.serviceName.lowercase().replace("-", "").replace("_", "")
        RULES.forEach { (group, keywords) ->
            if (keywords.any { keyword ->
                    val k = keyword.replace("-", "").replace("_", "")
                    name.contains(k) || service.contains(k)
                }
            ) {
                return group
            }
        }
        return OTHER
    }

    val builtInGroups: List<String> get() = RULES.map { it.first }
}
