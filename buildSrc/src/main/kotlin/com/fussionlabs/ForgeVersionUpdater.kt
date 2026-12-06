package com.fussionlabs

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

object ForgeVersionUpdater {
    private const val promotionsUrl = "https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json"

    fun update(configFile: File): List<String> {
        val connection = URL(promotionsUrl).openConnection().apply {
            connectTimeout = 10_000
            readTimeout = 15_000
        }
        val promos = connection.getInputStream().bufferedReader(Charsets.UTF_8).use { reader ->
            JsonParser.parseReader(reader).asJsonObject.getAsJsonObject("promos")
                ?: error("Forge promotions feed has no promos object")
        }

        // Work with YAML nodes to preserve scalar spellings such as an unquoted Minecraft 1.20.
        val loaderOptions = LoaderOptions().apply { isProcessComments = true }
        val dumperOptions = DumperOptions().apply {
            isProcessComments = true
            indicatorIndent = 2
            indentWithIndicator = true
        }
        val yaml = Yaml(SafeConstructor(loaderOptions), Representer(dumperOptions), dumperOptions, loaderOptions)
        val config = configFile.reader(Charsets.UTF_8).use { yaml.compose(it) } as MappingNode
        val servers = config.value.first { it.hasKey("serverList") }.valueNode as SequenceNode
        val changes = mutableListOf<String>()

        for (entry in servers.value) {
            val fields = (entry as MappingNode).value
            val minecraftVersion = (fields.first { it.hasKey("version") }.valueNode as ScalarNode).value
            val latest = promos.get("$minecraftVersion-latest")
                ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                ?.asString?.takeIf { it.isNotBlank() }
                ?: error("Forge promotions feed has no latest build for Minecraft $minecraftVersion")

            val pinIndex = fields.indexOfFirst { it.hasKey("forgeVersion") }
            val pin = fields.getOrNull(pinIndex)
            val previous = pin?.valueNode as? ScalarNode
            if (previous?.value == latest) continue

            val value = ScalarNode(Tag.STR, latest, null, null, previous?.scalarStyle ?: ScalarStyle.PLAIN).apply {
                blockComments = previous?.blockComments
                inLineComments = previous?.inLineComments
                endComments = previous?.endComments
            }
            val key = pin?.keyNode ?: ScalarNode(Tag.STR, "forgeVersion", null, null, ScalarStyle.PLAIN)
            val field = NodeTuple(key, value)
            if (pin == null) fields.add(field) else fields[pinIndex] = field
            changes.add("Minecraft $minecraftVersion: ${previous?.value ?: "unset"} -> $latest")
        }

        if (changes.isEmpty()) return changes

        val path = configFile.toPath().toAbsolutePath()
        val temporary = Files.createTempFile(path.parent, ".forge-versions-", ".yaml")
        try {
            Files.copy(path, temporary, REPLACE_EXISTING, COPY_ATTRIBUTES)
            Files.newBufferedWriter(temporary).use { yaml.serialize(config, it) }
            Files.move(temporary, path, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
        return changes
    }

    private fun NodeTuple.hasKey(name: String): Boolean = (keyNode as? ScalarNode)?.value == name
}
