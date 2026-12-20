package com.fussionlabs

import com.fussionlabs.data.ServerConfig
import com.fussionlabs.data.TaskMatrix
import java.io.File

/** Compare the inputs of each registered Docker task, never raw YAML lines. */
object ImagePlan {
    private val loaders = listOf("Vanilla", "Forge", "Fabric")
    private val sharedFiles = setOf(
        "build.gradle.kts", "settings.gradle.kts", "gradle.properties", "gradlew", "gradlew.bat",
        ".dockerignore", "buildSrc/build.gradle.kts", "buildSrc/gradle.properties",
        "buildSrc/src/main/kotlin/com/fussionlabs/data/ServerConfig.kt"
    )

    data class Selection(val task: String, val image: String, val reason: String)

    fun select(
        tasks: List<String>,
        current: Map<String, List<ServerConfig>>,
        previous: Map<String, List<ServerConfig>>,
        paths: Set<String>,
        requested: String
    ): List<Selection> {
        val targets = requested.split(',').map { it.trim() }.toSet()
        val shared = paths.any { path ->
            path.startsWith("files/") || path.startsWith("gradle/") || path in sharedFiles
        }
        val available = mutableSetOf<String>()
        val selected = mutableListOf<Selection>()
        val registered = tasks.toSet()
        require(tasks.isNotEmpty() && registered.size == tasks.size) { "Invalid image task list" }
        val prefix = if (tasks.first().startsWith("push")) "push" else "build"
        for (loader in loaders) {
            val family = loader.lowercase()
            val loaderChanged = paths.any { it.startsWith("$family/") }
            val old = previous[family].orEmpty().associateBy { it.version }
            for (server in current.getValue(family)) {
                val image = "$family-${server.version}"
                val task = "$prefix$loader${server.version}"
                require(available.add(image) && task in registered) { "Missing or duplicate image task: $task" }
                val before = old[server.version]
                val reason = when {
                    requested == "all" -> "Full rebuild"
                    requested != "changed" -> if (image in targets) "Manual selection" else continue
                    shared -> "Shared image inputs changed"
                    loaderChanged -> "Loader build files changed"
                    before == null -> "New version"
                    before != server -> "Configuration changed"
                    else -> continue
                }
                selected.add(Selection(task, image, reason))
            }
        }
        require(available.size == tasks.size) { "Unexpected task in image matrix" }
        if (requested != "all" && requested != "changed") {
            require(available.containsAll(targets)) { "Unknown image selection: ${targets - available}" }
        }
        return selected
    }

    private fun readMap(file: File): Map<String, String> =
        Utils.mapper.readTree(file).fields().asSequence().associate { it.key to it.value.asText() }

    private fun compare(
        tasks: List<String>, current: Map<String, List<ServerConfig>>, directory: File
    ): List<Selection> {
        val paths = File(directory, "paths").readText().split('\u0000').filter { it.isNotEmpty() }.toSet()
        val previous = current.mapValues { (family, _) ->
            Utils.readConfig(File(directory, "config/$family-versions.yaml"))
        }
        return select(tasks, current, previous, paths, "changed")
    }

    // Compare each distinct revision once, then take only the results for
    // images whose last successful publish actually used that revision.
    internal fun selectPublished(
        tasks: List<String>, current: Map<String, List<ServerConfig>>, directory: File
    ): List<Selection> {
        val baselines = readMap(File(directory, "baselines.json"))
        val refresh = File(directory, "refresh.json").takeIf { it.exists() }?.let(::readMap).orEmpty()
        val inventory = select(tasks, current, emptyMap(), emptySet(), "all")
        val comparisons = baselines.values.distinct().associateWith { sha ->
            compare(tasks, current, File(directory, sha)).associateBy { it.task }
        }
        return inventory.mapNotNull { image ->
            val sha = baselines[image.task]
            if (sha == null) image.copy(reason = "No usable successful publish")
            else comparisons.getValue(sha)[image.task]
                ?: refresh[image.task]?.let { image.copy(reason = it) }
        }
    }

    fun filter(matrix: TaskMatrix, directory: File): TaskMatrix {
        val requested = File(directory, "selection").readText().trim()
        val current = loaders.associate { loader ->
            val family = loader.lowercase()
            family to Utils.readConfig(File("config/$family-versions.yaml"))
        }
        val tasks = matrix.include.map { it.task }
        val rows = if (requested == "per-image") {
            selectPublished(tasks, current, directory)
        } else if (requested == "changed") {
            compare(tasks, current, directory)
        } else {
            select(tasks, current, emptyMap(), emptySet(), requested)
        }
        val chosen = rows.map { it.task }.toSet()
        val total = matrix.include.size
        File(directory, "summary.md").writeText(buildString {
            appendLine("## Docker image selection")
            appendLine()
            appendLine("Selected **${rows.size} of $total** images. Skipped **${total - rows.size}**.")
            if (rows.isNotEmpty()) {
                appendLine()
                appendLine("| Image | Reason |")
                appendLine("| --- | --- |")
                rows.forEach { appendLine("| `${it.image}` | ${it.reason} |") }
            }
        })
        return TaskMatrix(matrix.include.filter { it.task in chosen }.toMutableList())
    }
}
