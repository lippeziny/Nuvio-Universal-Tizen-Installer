package com.nuvio.installer

import org.json.JSONArray
import java.io.File
import java.net.URI
import java.net.URLEncoder

/** GitHub-backed catalog for third-party Samsung Tizen WGT releases. */
object WgtCatalog {
    private val repositoryPattern = Regex("^[A-Za-z0-9_.-]{1,100}/[A-Za-z0-9_.-]{1,100}$")
    private val allowedDownloadHosts = setOf("github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com")
    private val repositoryFile: File get() = File(Paths.userData, "wgt-repositories.json")

    fun repositories(): List<String> = try {
        val array = JSONArray(repositoryFile.readText())
        (0 until array.length()).map { array.optString(it) }
            .filter { repositoryPattern.matches(it) }.distinct()
    } catch (_: Exception) { emptyList() }

    fun addRepository(value: String): List<String> {
        val repo = value.trim().removePrefix("https://github.com/").trimEnd('/')
        if (!repositoryPattern.matches(repo)) throw InstallerError("Use a GitHub repository in owner/repository format.")
        val updated = (repositories() + repo).distinct().sorted()
        saveRepositories(updated)
        return updated
    }

    fun removeRepository(value: String): List<String> {
        val updated = repositories().filterNot { it.equals(value.trim(), ignoreCase = true) }
        saveRepositories(updated)
        return updated
    }

    private fun saveRepositories(items: List<String>) {
        repositoryFile.parentFile?.mkdirs()
        repositoryFile.writeText(JSONArray(items).toString())
    }

    private fun releaseAssets(repository: String): List<Map<String, Any?>> {
        if (!repositoryPattern.matches(repository)) throw InstallerError("Invalid GitHub repository. Use owner/repository.")
        val releases = Http.fetchJson("https://api.github.com/repos/$repository/releases?per_page=20").asList().map { it.asMap() }
        return releases.filter { it["draft"] != true }.flatMap { release ->
            val tag = release["tag_name"].str()
            val title = release["name"].str().ifEmpty { tag }
            release["assets"].asList().map { it.asMap() }
                .filter { it["name"].str().endsWith(".wgt", ignoreCase = true) }
                .map { asset ->
                    mapOf(
                        "repository" to repository,
                        "release" to title,
                        "tag" to tag,
                        "assetName" to asset["name"].str(),
                        "downloadUrl" to asset["browser_download_url"].str(),
                        "size" to (asset["size"] ?: 0),
                        "publishedAt" to release["published_at"].str(),
                        "prerelease" to (release["prerelease"] == true)
                    )
                }
        }
    }

    fun releases(repository: String): List<Map<String, Any?>> = releaseAssets(repository)

    fun search(query: String): List<Map<String, Any?>> {
        val term = query.trim()
        if (term.length < 2) throw InstallerError("Enter at least two characters to search the WGT catalog.")
        val encoded = URLEncoder.encode("$term tizen smart tv", "UTF-8")
        val response = Http.fetchJson("https://api.github.com/search/repositories?q=$encoded&sort=stars&order=desc&per_page=12").asMap()
        val repos = response["items"].asList().map { it.asMap()["full_name"].str() }
            .filter { repositoryPattern.matches(it) }.distinct()
        val results = mutableListOf<Map<String, Any?>>()
        for (repo in repos) {
            try { results.addAll(releaseAssets(repo)) } catch (_: Exception) { }
            if (results.size >= 40) break
        }
        return results.take(40)
    }

    fun download(emit: Emit, url: String, requestedName: String): String {
        val uri = try { URI(url) } catch (_: Exception) { throw InstallerError("Invalid WGT download URL.") }
        val host = uri.host?.lowercase().orEmpty()
        if (uri.scheme != "https" || host !in allowedDownloadHosts) {
            throw InstallerError("For security, WGT downloads must come from GitHub release assets over HTTPS.")
        }
        val name = requestedName.substringAfterLast('/').substringAfterLast('\\')
        if (name.isBlank() || !name.endsWith(".wgt", ignoreCase = true) || name.contains("..") || name.any { it.code < 32 }) {
            throw InstallerError("The selected catalog asset is not a valid .wgt filename.")
        }
        val directory = File(Paths.userData, "catalog-downloads").apply { mkdirs() }
        val target = File(directory, name)
        Http.downloadFile(emit, url, target, "Downloading $name")
        val entries = try { Zip.read(target) } catch (error: Exception) {
            target.delete()
            throw InstallerError("Downloaded file is not a readable WGT archive: ${errorMessage(error)}")
        }
        if (entries.none { !it.isDirectory && it.name == "config.xml" }) {
            target.delete()
            throw InstallerError("Downloaded archive does not contain config.xml and is not a Samsung TV WGT.")
        }
        emit("success", "WGT downloaded and package structure verified: ${target.name}")
        return target.absolutePath
    }
}
