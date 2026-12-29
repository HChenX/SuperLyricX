import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File

private val gplHeaderText = """
/*
 * This file is part of SuperLyricX.
 *
 * Copyright (C) 2026 HChenX
 *
 * SuperLyricX is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * SuperLyricX is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with SuperLyricX. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
""".trimIndent()

private val lgplHeaderText = """
/*
 * This file is part of SuperLyricX.
 *
 * Copyright (C) 2026 HChenX
 *
 * SuperLyricX Plugin API is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 2.1 of the License, or
 * (at your option) any later version.
 *
 * SuperLyricX Plugin API is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with SuperLyricX. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
""".trimIndent()

abstract class LicenseHeaderTask : DefaultTask() {
    companion object {
        private val EXISTING_LICENSE_BLOCK = Regex(
            """\A(?:\uFEFF)?/\*[\s\S]*?(?:SPDX-License-Identifier|Copyright\s*\([cC]\))[\s\S]*?\*/[ \t]*\r?\n+""",
        )
    }
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceFiles: ConfigurableFileCollection

    @get:Input
    abstract val headerText: Property<String>

    @get:Input
    abstract val checkOnly: Property<Boolean>

    @TaskAction
    fun run() {
        val canonicalHeader = headerText.get().replace("\r\n", "\n").trimEnd()
        val isCheckOnly = checkOnly.get()
        val files = sourceFiles.files.filter { it.isFile }.sortedBy { it.path }

        val violations = mutableListOf<File>()
        var updatedCount = 0

        for (file in files) {
            val raw = file.readText(Charsets.UTF_8)
            val lineSep = if (raw.contains("\r\n")) "\r\n" else "\n"
            val normalized = raw.removePrefix("\uFEFF").replace("\r\n", "\n")

            if (normalized.startsWith("$canonicalHeader\n\n")) {
                continue
            }

            if (isCheckOnly) {
                violations.add(file)
                continue
            }

            val body = EXISTING_LICENSE_BLOCK.replaceFirst(normalized, "").trimStart('\n')
            val newContent = "$canonicalHeader\n\n$body".replace("\n", lineSep)
            file.writeText(newContent, Charsets.UTF_8)
            updatedCount++
        }

        if (isCheckOnly) {
            if (violations.isNotEmpty()) {
                val list = violations.joinToString("\n") { "  - ${it.path}" }
                throw GradleException(
                    "Missing or mismatched license header in ${violations.size} file(s):\n$list\n" +
                        "Run './gradlew applyLicenseHeaders' to add or update headers automatically.",
                )
            }
            logger.lifecycle("Verified license headers on ${files.size} source file(s).")
        } else {
            logger.lifecycle("Updated license headers on $updatedCount / ${files.size} source file(s).")
        }
    }
}

val rootApply = tasks.register("applyLicenseHeaders") {
    group = "formatting"
    description = "Automatically adds or updates SPDX copyright headers on all Java/Kotlin sources."
}

val rootCheck = tasks.register("checkLicenseHeaders") {
    group = "verification"
    description = "Verifies that all Java/Kotlin sources carry the expected SPDX copyright header."
}

subprojects {
    val isPluginApi = path == ":plugin-api"
    val targetHeader = if (isPluginApi) lgplHeaderText else gplHeaderText
    val subSources = fileTree(layout.projectDirectory.dir("src")) {
        include("**/*.kt", "**/*.java")
    }

    val applyTask = tasks.register<LicenseHeaderTask>("applyLicenseHeaders") {
        group = "formatting"
        description = "Applies SPDX copyright headers to all Java/Kotlin sources in $path."
        sourceFiles.from(subSources)
        headerText.set(targetHeader)
        checkOnly.set(false)
    }

    val checkTask = tasks.register<LicenseHeaderTask>("checkLicenseHeaders") {
        group = "verification"
        description = "Checks SPDX copyright headers on all Java/Kotlin sources in $path."
        mustRunAfter(applyTask)
        sourceFiles.from(subSources)
        headerText.set(targetHeader)
        checkOnly.set(true)
    }

    rootApply.configure { dependsOn(applyTask) }
    rootCheck.configure { dependsOn(checkTask) }

    tasks.matching { it.name == "check" }.configureEach {
        dependsOn(checkTask)
    }
}
