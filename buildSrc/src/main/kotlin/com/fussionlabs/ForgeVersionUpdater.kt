package com.fussionlabs

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.yaml.snakeyaml.DumperOptions
import org.yaml.snakeyaml.DumperOptions.ScalarStyle
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import org.yaml.snakeyaml.nodes.MappingNode
import org.yaml.snakeyaml.nodes.NodeTuple
import org.yaml.snakeyaml.nodes.ScalarNode
import org.yaml.snakeyaml.nodes.SequenceNode
import org.yaml.snakeyaml.nodes.Tag
import org.yaml.snakeyaml.representer.Representer
import java.io.File
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.COPY_ATTRIBUTES
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.time.Instant

private const val promotionsUrl = "https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json"
private const val manifestUrl = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"
private val versionPattern = Regex("""[0-9]+(?:\.[0-9]+)+""")

private fun readJson(url: String): JsonObject {
    val connection = URL(url).openConnection().apply {
        connectTimeout = 10_000
        readTimeout = 15_000
    }
    return connection.getInputStream().bufferedReader(Charsets.UTF_8).use { JsonParser.parseReader(it).asJsonObject }
}

fun forgeReport(heading: String, results: List<ForgeVersionUpdater.Check>) = buildString {
    appendLine("## $heading")
    appendLine()
    if (results.isEmpty()) {
        appendLine("No new Minecraft releases with Forge support.")
    } else {
        appendLine("| Minecraft | Current Forge | Latest Forge | Status |")
        appendLine("| --- | --- | --- | --- |")
        results.forEach {
            appendLine("| ${it.minecraft} | ${it.current ?: "—"} | ${it.latest} | ${it.status} |")
        }
    }
}

class ForgeVersionUpdater(private val fetch: (String) -> JsonObject = ::readJson) {
    data class Check(val minecraft: String, val current: String?, val latest: String, val newJava: Int? = null) {
        val status: String get() = when {
            newJava != null -> "New (Java $newJava)"
            current != latest -> "Update available"
            else -> "Up to date"
        }
    }

    private val promos by lazy {
        fetch(promotionsUrl).getAsJsonObject("promos")?.takeIf { it.size() > 0 }
            ?: error("Forge promotions feed has no builds")
    }

    private fun latestBuild(version: String): String =
        promos.get("$version-latest")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
            ?.asString?.takeIf { versionPattern.matches(it) }
            ?: error("Forge promotions feed has no valid latest build for Minecraft $version")

    fun update(configFile: File): List<Check> = edit(configFile) { _, servers ->
        servers.value.map { entry ->
            val minecraftVersion = (entry as MappingNode).minecraftVersion()
            val latest = latestBuild(minecraftVersion)
            val fields = entry.value
            val pinIndex = fields.indexOfFirst { it.hasKey("forgeVersion") }
            val pin = fields.getOrNull(pinIndex)
            val previous = pin?.valueNode as? ScalarNode
            val check = Check(minecraftVersion, previous?.value, latest)
            if (previous?.value == latest) return@map check

            val value = ScalarNode(Tag.STR, latest, null, null, previous?.scalarStyle ?: ScalarStyle.PLAIN).apply {
                blockComments = previous?.blockComments
                inLineComments = previous?.inLineComments
                endComments = previous?.endComments
            }
            val key = pin?.keyNode ?: ScalarNode(Tag.STR, "forgeVersion", null, null, ScalarStyle.PLAIN)
            val field = NodeTuple(key, value)
            if (pin == null) fields.add(field) else fields[pinIndex] = field
            check
        }
    }

    fun discover(configFile: File): List<Check> = edit(configFile) { yaml, servers ->
        val configured = servers.value.map { (it as MappingNode).minecraftVersion() }
        val releases = fetch(manifestUrl).getAsJsonArray("versions")
            .map { it.asJsonObject }
            .filter { it["type"].asString == "release" }
            .associateBy { it["id"].asString }
        // Use release dates so 1.21.10 sorts after 1.21.9 and historical gaps stay intentional.
        fun released(id: String) = Instant.parse(releases.getValue(id)["releaseTime"].asString)
        val cutoff = configured.maxOf(::released)
        releases.keys.filter { id ->
            versionPattern.matches(id) && promos.has("$id-latest") && released(id) > cutoff
        }.sortedBy(::released).map { id ->
            val build = latestBuild(id)
            val url = releases.getValue(id)["url"].asString
            require(url.startsWith("https://piston-meta.mojang.com/v1/packages/")) { "Unexpected metadata URL for $id" }
            val metadata = fetch(url)
            require(metadata["id"].asString == id && metadata.getAsJsonObject("downloads").has("server")) {
                "Missing server metadata for $id"
            }
            val java = metadata.getAsJsonObject("javaVersion")["majorVersion"].asString.toInt()
            require(java > 0) { "Invalid Java version for $id" }
            servers.value.add(yaml.represent(linkedMapOf("version" to id, "javaVersion" to java, "forgeVersion" to build)))
            Check(id, null, build, java)
        }
    }

    private fun edit(configFile: File, change: (Yaml, SequenceNode) -> List<Check>): List<Check> {
        // Work with YAML nodes to preserve scalar spellings such as an unquoted Minecraft 1.20.
        val loaderOptions = LoaderOptions().apply { isProcessComments = true }
        val dumperOptions = DumperOptions().apply {
            isProcessComments = true
            indicatorIndent = 2
            indentWithIndicator = true
            defaultFlowStyle = DumperOptions.FlowStyle.BLOCK
        }
        val yaml = Yaml(SafeConstructor(loaderOptions), Representer(dumperOptions), dumperOptions, loaderOptions)
        val config = configFile.reader(Charsets.UTF_8).use { yaml.compose(it) } as MappingNode
        val servers = config.value.first { it.hasKey("serverList") }.valueNode as SequenceNode
        require(servers.value.isNotEmpty()) { "Expected at least one configured Minecraft version" }
        val checks = change(yaml, servers)
        if (checks.none { it.current != it.latest }) return checks

        val path = configFile.toPath().toAbsolutePath()
        val temporary = Files.createTempFile(path.parent, ".forge-versions-", ".yaml")
        try {
            Files.copy(path, temporary, REPLACE_EXISTING, COPY_ATTRIBUTES)
            Files.newBufferedWriter(temporary).use { yaml.serialize(config, it) }
            Files.move(temporary, path, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
        return checks
    }

    private fun MappingNode.minecraftVersion() = (value.first { it.hasKey("version") }.valueNode as ScalarNode).value
    private fun NodeTuple.hasKey(name: String): Boolean = (keyNode as? ScalarNode)?.value == name
}
