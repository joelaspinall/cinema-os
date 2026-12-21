package com.joelaspinall.cinemaos.data

import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import kotlinx.serialization.json.JsonObject

/**
 * Opens a film in Netflix / Prime Video / Disney+ / HBO Max / Apple TV.
 * The service's own ID for the film comes from Wikidata (looked up by TMDB id);
 * if there isn't one, the app's search opens with the title filled in, and failing
 * that the app's home screen.
 */
class Launcher(private val context: Context) {
    private val pm = context.packageManager
    private val idCache = HashMap<Int, Map<String, String>>()

    data class InstalledApp(val packageName: String, val label: String)

    private val installed: List<InstalledApp> by lazy {
        val tv = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        val phone = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        (pm.queryIntentActivities(tv, 0) + pm.queryIntentActivities(phone, 0))
            .map { InstalledApp(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .distinctBy { it.packageName }
    }

    /** The installed app for a service, matched by its name on the home screen. */
    fun appFor(service: Service): InstalledApp? {
        val apps = installed.filter { it.packageName != context.packageName }
        for (want in service.appLabels) {
            apps.firstOrNull { it.label.lowercase() == want }?.let { return it }
        }
        for (want in service.appLabels.filter { it.length > 3 }) {
            apps.firstOrNull { it.label.lowercase().contains(want) }?.let { return it }
        }
        return null
    }

    fun isInstalled(service: Service) = appFor(service) != null

    /**
     * Looks up each service's own ID for this film on Wikidata.
     * A failed lookup is not cached, so the next try can still succeed.
     */
    suspend fun serviceIds(tmdbId: Int): Map<String, String> {
        idCache[tmdbId]?.let { return it }
        val props = SERVICES.mapNotNull { s -> s.wikidataProp?.let { s.id to it } }
        val vars = props.joinToString(" ") { "?${it.first}" }
        val optionals = props.joinToString(" ") { "OPTIONAL { ?item wdt:${it.second} ?${it.first} . }" }
        val query = "SELECT $vars WHERE { ?item wdt:P4947 \"$tmdbId\" . $optionals } LIMIT 1"
        val url = "https://query.wikidata.org/sparql?format=json&query=" + Uri.encode(query)
        val result = runCatching {
            // Wikidata's query service is often slower than the 5 second "quick" client allows.
            val row = Http.getJson(url, mapOf("User-Agent" to "CinemaOS/1.0 (personal Android TV app)"))
                .obj()?.get("results").obj()?.get("bindings").arr().firstOrNull().obj()
            props.mapNotNull { (id, _) ->
                (row?.get(id) as? JsonObject).str("value")?.let { id to it }
            }.toMap()
        }.getOrNull() ?: return emptyMap()
        idCache[tmdbId] = result
        return result
    }

    /** Starts the lookup early (when the film page opens) so it is ready by the time Watch is pressed. */
    suspend fun prefetch(tmdbId: Int) {
        serviceIds(tmdbId)
    }

    /** Starts [intent] if the app has something that handles it. */
    private fun tryStart(intent: Intent): Boolean {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (intent.resolveActivity(pm) == null) return false
        return try {
            context.startActivity(intent); true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    /**
     * Opens the film in the service, trying in order:
     * 1. the film's own page in the app (needs the service's ID for the film),
     * 2. the app's search, already filled in with the title,
     * 3. the app's home screen.
     * Returns a short message for the screen when it couldn't go straight to the film.
     */
    suspend fun open(service: Service, film: Film): String? {
        val app = appFor(service)
            ?: return "${service.label} isn't installed on this TV."
        val pkg = app.packageName
        val serviceId = film.tmdbId?.let { serviceIds(it)[service.id] }

        if (serviceId != null) {
            for (link in service.linksFor(serviceId)) {
                val deep = Intent(Intent.ACTION_VIEW, Uri.parse(link))
                    .setPackage(pkg)
                    .putExtra("source", "30") // Netflix's "opened from another app" hint
                if (tryStart(deep)) return null
            }
        }

        // Google Assistant's "search for … on <app>" intent, which most TV apps support,
        // then Android's own search intent.
        val searches = listOf(
            Intent("com.google.android.gms.actions.SEARCH_ACTION"),
            Intent(Intent.ACTION_SEARCH),
        )
        for (search in searches) {
            if (tryStart(search.setPackage(pkg).putExtra(SearchManager.QUERY, film.title))) {
                return "Searched ${service.label} for “${film.title}”."
            }
        }

        val launch = pm.getLeanbackLaunchIntentForPackage(pkg)
            ?: pm.getLaunchIntentForPackage(pkg)
            ?: return "Couldn't open ${service.label}."
        if (!tryStart(launch)) return "Couldn't open ${service.label}."
        return "Opened ${service.label} — search for “${film.title}”."
    }

    fun installedVersion(): String = runCatching {
        pm.getPackageInfo(context.packageName, PackageManager.GET_META_DATA).versionName ?: "?"
    }.getOrDefault("?")
}
