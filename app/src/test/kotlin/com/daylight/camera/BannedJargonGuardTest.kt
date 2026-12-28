package com.daylight.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Enforces STEVE_JOBS_MANIFESTO.md §4 Banned-Forever Red-Line List:
 * zero technical jargon or legacy names in any user-facing UI string.
 */
class BannedJargonGuardTest {

    private val bannedWholeWords = listOf(
        "AWB",
        "EV",
        "ISO",
        "OKLCh",
        "OKLab",
        "EOTF",
        "OETF",
        "LUT",
        "RAW",
        "HDR",
        "Duv",
        "CCT",
        "Lumen",
    )

    private val bannedSubstrings = listOf(
        "HDR+",
        "Guided Filter",
        "Laplacian",
        "Saliency",
        "Golden Film",
        "Crisp Studio",
        "r=32",
        "ΔE",
        "σ",
        "γ",
    )

    @Test
    fun `strings xml contains zero banned jargon and preserves locked brand identity`() {
        val stringsFile = resolveAppFile("src/main/res/values/strings.xml")
        assertTrue("strings.xml must exist at ${stringsFile.absolutePath}", stringsFile.exists())

        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(stringsFile)
        val nodes = doc.getElementsByTagName("string")
        val stringMap = mutableMapOf<String, String>()
        val violations = mutableListOf<String>()

        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            val name = node.attributes.getNamedItem("name")?.nodeValue ?: continue
            val value = node.textContent ?: ""
            stringMap[name] = value
            findViolations(value).forEach { banned ->
                violations += "strings.xml[$name] = \"$value\" matched banned term '$banned'"
            }
        }

        assertEquals("ClickPro", stringMap["app_name"])
        assertEquals("ClickPro", stringMap["review_clickpro"])
        assertEquals("True Bright", stringMap["look_true_bright"])
        assertEquals("Golden", stringMap["look_golden"])
        assertEquals("Crisp", stringMap["look_crisp"])

        val cueEntries = stringMap.filterKeys { it.startsWith("cue_") }
        assertTrue("Expected cue_* entries in strings.xml", cueEntries.isNotEmpty())
        cueEntries.forEach { (key, value) ->
            val words = value.trim().split(Regex("\\s+"))
            assertTrue("Cue string $key = \"$value\" must be <= 2 words", words.size in 1..2)
        }

        assertTrue("Banned jargon found in strings.xml:\n${violations.joinToString("\n")}", violations.isEmpty())
    }

    @Test
    fun `compose ui kotlin files contain zero banned jargon in user facing string literals`() {
        val uiDir = resolveAppFile("src/main/kotlin/com/daylight/camera/ui")
        val mainActivity = resolveAppFile("src/main/kotlin/com/daylight/camera/MainActivity.kt")

        val files = buildList {
            if (mainActivity.exists()) add(mainActivity)
            if (uiDir.exists()) {
                uiDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { add(it) }
            }
        }
        assertTrue("Expected at least one UI source file to scan", files.isNotEmpty())

        val stringLiteralRegex = Regex("\"([^\"\\\\]|\\\\.)*\"")
        val violations = mutableListOf<String>()

        for (file in files) {
            file.readLines().forEachIndexed { idx, line ->
                val trimmed = line.trim()
                // Ignore comments and package/import lines
                if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) {
                    return@forEachIndexed
                }
                stringLiteralRegex.findAll(line).forEach { match ->
                    val literal = match.value.removeSurrounding("\"")
                    findViolations(literal).forEach { banned ->
                        violations += "${file.name}:${idx + 1} literal \"$literal\" matched banned term '$banned'"
                    }
                }
            }
        }

        assertTrue("Banned jargon found in UI Kotlin literals:\n${violations.joinToString("\n")}", violations.isEmpty())
    }

    @Test
    fun `viewfinder ui contains zero banned material chrome widgets`() {
        val cameraScreen = resolveAppFile("src/main/kotlin/com/daylight/camera/ui/CameraScreen.kt")
        assertTrue("CameraScreen.kt must exist", cameraScreen.exists())

        val source = cameraScreen.readText()
        val bannedChrome = listOf(
            "TopAppBar",
            "CenterAlignedTopAppBar",
            "SmallTopAppBar",
            "FloatingActionButton",
            "NavigationBar",
            "ModalNavigationDrawer",
            "Icons.Filled.Settings",
            "Icons.Rounded.Settings",
            "Icons.Outlined.Settings",
        )
        val hits = bannedChrome.filter { source.contains(it) }
        assertTrue("Banned Material chrome found in CameraScreen.kt: $hits", hits.isEmpty())
    }

    @Test
    fun `live viewfinder never displays rules applied badge or rule report`() {
        val cameraScreen = resolveAppFile("src/main/kotlin/com/daylight/camera/ui/CameraScreen.kt")
        assertTrue("CameraScreen.kt must exist", cameraScreen.exists())

        val source = cameraScreen.readText()
        val forbiddenViewfinderTokens = listOf(
            "Rules applied",
            "review_rules_applied",
            "RulesAppliedPill",
            "lastReport",
            "RuleReport",
        )
        val hits = forbiddenViewfinderTokens.filter { source.contains(it) }
        assertTrue(
            "Rule badges are strictly forbidden on the live viewfinder (CameraScreen.kt): $hits",
            hits.isEmpty(),
        )
    }

    @Test
    fun `brilliance control renders strictly unitless light glyph with zero numeric text`() {
        val brillianceFile = resolveAppFile("src/main/kotlin/com/daylight/camera/ui/BrillianceControl.kt")
        assertTrue("BrillianceControl.kt must exist", brillianceFile.exists())

        val source = brillianceFile.readText()
        val forbiddenBrillianceTokens = listOf(
            "Text(",
            "String.format",
            "EV",
            "%",
        )
        val hits = forbiddenBrillianceTokens.filter { source.contains(it) }
        assertTrue(
            "BrillianceControl must stay silent and unitless (zero Text/numbers/units): $hits",
            hits.isEmpty(),
        )
    }

    @Test
    fun `ship identity wires ClickPro Prism Iris adaptive launcher icon in manifest and resources`() {
        val manifest = resolveAppFile("src/main/AndroidManifest.xml")
        val icLauncher = resolveAppFile("src/main/res/mipmap-anydpi-v26/ic_launcher.xml")
        val icLauncherRound = resolveAppFile("src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml")
        val bg = resolveAppFile("src/main/res/drawable/ic_launcher_background.xml")
        val prismFg = resolveAppFile("src/main/res/drawable-nodpi/ic_launcher_foreground_prism.png")

        assertTrue("AndroidManifest.xml must exist", manifest.exists())
        assertTrue("ic_launcher.xml must exist", icLauncher.exists())
        assertTrue("ic_launcher_round.xml must exist", icLauncherRound.exists())
        assertTrue("ic_launcher_background.xml must exist", bg.exists())
        assertTrue("ic_launcher_foreground_prism.png must exist", prismFg.exists())

        assertTrue("ic_launcher.xml must reference Prism Iris foreground", icLauncher.readText().contains("ic_launcher_foreground_prism"))
        assertTrue("ic_launcher_round.xml must reference Prism Iris foreground", icLauncherRound.readText().contains("ic_launcher_foreground_prism"))

        val manifestText = manifest.readText()
        assertTrue("Manifest must reference @mipmap/ic_launcher", manifestText.contains("@mipmap/ic_launcher"))
        assertTrue("Manifest must reference @mipmap/ic_launcher_round", manifestText.contains("@mipmap/ic_launcher_round"))
    }

    private fun findViolations(text: String): List<String> {
        val hits = mutableListOf<String>()
        for (word in bannedWholeWords) {
            val pattern = Regex("\\b${Regex.escape(word)}\\b", RegexOption.IGNORE_CASE)
            if (pattern.containsMatchIn(text)) {
                hits += word
            }
        }
        for (sub in bannedSubstrings) {
            if (text.contains(sub, ignoreCase = true)) {
                hits += sub
            }
        }
        return hits
    }

    private fun resolveAppFile(relativePath: String): File {
        val direct = File(relativePath)
        if (direct.exists()) return direct
        val fromRoot = File("app", relativePath)
        if (fromRoot.exists()) return fromRoot
        return direct
    }
}
