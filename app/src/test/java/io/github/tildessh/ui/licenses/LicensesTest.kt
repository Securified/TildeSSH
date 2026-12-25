package io.github.tildessh.ui.licenses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LicensesTest {

    private val sample = """
        # A comment.

        @@ component Widget
        version: 1.2.3
        license: Apache License 2.0
        copyright: Copyright 2020 A
        copyright: Copyright 2021 B
        text: apache

           =====
           NOTICE for Widget
           =====

        @@ component Gadget
        license: Apache License 2.0
        text: apache

        @@ text apache

        Licensed under the Apache License.

    """.trimIndent()

    @Test fun parsesComponentsAndSharedTexts() {
        val (widget, gadget) = parseLicenses(sample)
        assertEquals(
            LicensedComponent(
                name = "Widget",
                version = "1.2.3",
                license = "Apache License 2.0",
                copyrights = listOf("Copyright 2020 A", "Copyright 2021 B"),
                notice = "   =====\n   NOTICE for Widget\n   =====",
                text = "Licensed under the Apache License.",
            ),
            widget,
        )
        assertNull(gadget.version)
        assertNull(gadget.notice)
        assertEquals(widget.text, gadget.text)
    }

    @Test fun valueMayContainColons() {
        val source = "@@ component A\nversion: 1.0 (group:artifact)\nlicense: MIT\ntext: t\n@@ text t\nx"
        assertEquals("1.0 (group:artifact)", parseLicenses(source).single().version)
    }

    @Test fun rejectsMalformedComponents() {
        listOf(
            "@@ component A\nlicense: MIT\n@@ text t\nx",
            "@@ component A\ntext: t\n@@ text t\nx",
            "@@ component A\nlicense: MIT\ntext: missing\n@@ text t\nx",
            "@@ component A\nlicense: MIT\nlicence: MIT\ntext: t\n@@ text t\nx",
            "@@ component A\nlicense: MIT\nlicense: BSD\ntext: t\n@@ text t\nx",
            "@@ component A\nMIT\ntext: t\n@@ text t\nx",
        ).forEach { source -> assertThrows(IllegalArgumentException::class.java) { parseLicenses(source) } }
    }

    @Test fun unwrapsHardWrappedLines() {
        assertEquals(
            listOf("Redistribution and use in source and binary forms, with or without modification, are permitted.", "Second."),
            paragraphs("Redistribution and use in source and binary forms, with or without\n  modification, are permitted.\n\nSecond.\n"),
        )
    }

    @Test fun listItemsStartParagraphs() {
        val text = """
            conditions:
              1. Redistributions of source
                 code must retain;
              2. Binary forms:
                (a) You must give.
                b) Prominent;
                (iii) beneficial.
                * Neither the name
            last
        """.trimIndent()
        assertEquals(
            listOf(
                "conditions:",
                "1. Redistributions of source code must retain;",
                "2. Binary forms:",
                "(a) You must give.",
                "b) Prominent;",
                "(iii) beneficial.",
                "* Neither the name last",
            ),
            paragraphs(text),
        )
    }

    @Test fun wrappedWordsAreNotListItems() {
        assertEquals(
            listOf("version 2.0 of the License (an example is provided) law) applies"),
            paragraphs("version\n2.0 of the License\n(an example is provided)\nlaw) applies"),
        )
        // GPL section 5(b).
        assertEquals(
            listOf("added under section 7.  This requirement"),
            paragraphs("added under section\n    7.  This requirement"),
        )
    }

    @Test fun copyrightAndAddressLinesKeepTheirBreak() {
        val text = """
             Copyright (C) 2007 Free Software Foundation, Inc. <https://fsf.org/>
             Everyone is permitted to copy
             of this license document.

                <one line to give the program's name>
                Copyright (C) <year>  <name of author>

            For more, see
            <https://www.gnu.org/licenses/>.
        """.trimIndent()
        assertEquals(
            listOf(
                "Copyright (C) 2007 Free Software Foundation, Inc. <https://fsf.org/>\nEveryone is permitted to copy of this license document.",
                "<one line to give the program's name>\nCopyright (C) <year>  <name of author>",
                "For more, see <https://www.gnu.org/licenses/>.",
            ),
            paragraphs(text),
        )
    }

    @Test fun ruleLinesSeparateAndCenteredLinesStandAlone() {
        val text = "Preface line.\n-----\n                    TITLE\n                    Version 3\nBody one\nbody two."
        assertEquals(listOf("Preface line.", "TITLE", "Version 3", "Body one body two."), paragraphs(text))
    }

    @Test fun bundledNoticesParse() {
        val components = parseLicenses(file("src/main/res/raw/third_party_licenses.txt").readText())
        assertTrue(components.size >= 10)
        components.forEach { assertTrue(it.name, it.text.isNotBlank() && paragraphs(it.text).isNotEmpty()) }
        assertEquals(components.size, components.map { it.name }.toSet().size)
    }

    /** Code copied into another library is in no dependency list. */
    @Test fun repackagedCodeIsListed() {
        val names = parseLicenses(file("src/main/res/raw/third_party_licenses.txt").readText()).map { it.name }
        listOf("JZlib", "jBCrypt", "Protocol Buffers", "ThreeTen-BP", "FlatBuffers").forEach { library ->
            assertTrue(library, names.any { it.startsWith(library) })
        }
    }

    @Test fun bundledNoticesListCatalogVersions() {
        val components = parseLicenses(file("src/main/res/raw/third_party_licenses.txt").readText())
        val entry = Regex("^\\s*([\\w-]+)\\s*=\\s*\"([^\"]+)\"")
        val catalog = file("../gradle/libs.versions.toml").readLines()
            .dropWhile { it.trim() != "[versions]" }.drop(1)
            .takeWhile { !it.trim().startsWith("[") }
            .mapNotNull { line -> entry.find(line)?.destructured?.let { (name, version) -> name to version } }
        assertTrue(catalog.isNotEmpty())
        catalog.filter { (name) -> name !in BUILD_ONLY }.forEach { (name, version) ->
            val (component, label) = requireNotNull(LISTED_AS[name]) { "$name: add it to LISTED_AS (or BUILD_ONLY)" }
            val listed = components.single { it.name.startsWith(component) }.version.orEmpty()
            assertTrue(
                "$name $version is missing from the $component entry in third_party_licenses.txt",
                Regex("""(^|[^\d.])${Regex.escape(label + version)}($|[^\d.])""").containsMatchIn(listed),
            )
        }
    }

    @Test fun bundledGplMatchesRepositoryLicense() {
        assertEquals(file("../LICENSE").readText(), file("src/main/res/raw/gpl_3_0.txt").readText())
    }

    private fun file(path: String) = File(path).takeIf { it.exists() } ?: File("app", path).also { assertTrue(path, it.exists()) }

    private companion object {
        /** Not shipped in the app. */
        val BUILD_ONLY = setOf("agp", "junit", "test-ext-junit", "test-runner")

        /** Catalog version to the start of its component's name and its label in a shared version line. */
        val LISTED_AS = mapOf(
            "kotlin" to ("Kotlin standard library" to ""),
            "compose-bom" to ("Jetpack Compose" to "BOM "),
            "activity" to ("AndroidX libraries" to "Activity "),
            "core" to ("AndroidX libraries" to "Core "),
            "fragment" to ("AndroidX libraries" to "Fragment "),
            "lifecycle" to ("AndroidX libraries" to "Lifecycle "),
            "navigation" to ("AndroidX libraries" to "Navigation "),
            "datastore" to ("AndroidX libraries" to "DataStore "),
            "biometric" to ("AndroidX libraries" to "Biometric "),
            "serialization" to ("kotlinx.serialization" to ""),
            "coroutines" to ("kotlinx.coroutines" to ""),
            "jsch" to ("JSch" to ""),
            "bouncycastle" to ("Bouncy Castle" to ""),
        )
    }
}
